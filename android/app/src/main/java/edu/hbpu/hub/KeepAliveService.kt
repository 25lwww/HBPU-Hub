package edu.hbpu.hub

import android.app.*
import android.content.*
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * 后台常驻服务（参考 GKD 的 specialUse 前台服务策略）：
 * 维持一条低优先级常驻通知；进入课前提醒窗口后每秒检查、按分钟刷新倒计时文案。
 */
class KeepAliveService:Service(){
 private val handler=android.os.Handler(android.os.Looper.getMainLooper())
 private var serviceWake:android.os.PowerManager.WakeLock?=null
 private val refreshTick=Runnable{ updateNotification(this) }
 private val reminderWatch=object:Runnable{
  override fun run(){
   if(!running)return
   runCatching{ReminderTicker.watchDue(this@KeepAliveService)}
   runCatching{syncCountdownNotification(this@KeepAliveService)}
   handler.postDelayed(this,1000L)
  }
 }

 override fun onBind(intent:Intent?):IBinder?=null

 override fun onCreate(){
  super.onCreate()
  running=true
  instance=this
  ensureChannel(this)
  startForeground(NOTIFY_ID,buildNotification(this))
  scheduleNextRefresh(this)
  scheduleHandlerRefresh()
  ReminderTicker.schedule(this)
  // 「霸道」保活：常驻服务存活期间持续持有 PARTIAL_WAKE_LOCK，并每秒检查到期提醒，
  // 不依赖厂商可能拦截的 AlarmManager 广播投递。（用户可在权限设置里关闭后台常驻来停止）
  runCatching{
   val pm=getSystemService(android.os.PowerManager::class.java)
   val w=pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"jiangxia:keepalive")
   w.setReferenceCounted(false)
   w.acquire()
   serviceWake=w
  }
  handler.postDelayed(reminderWatch,1000L)
 }

 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
  if(intent?.action==ACTION_STOP){stopSelf();return START_NOT_STICKY}
  return START_STICKY
 }

 override fun onDestroy(){
  handler.removeCallbacks(refreshTick)
  handler.removeCallbacks(reminderWatch)
  runCatching{if(serviceWake?.isHeld==true)serviceWake?.release()}
  serviceWake=null
  instance=null
  running=false
  ReminderTicker.cancel()
  super.onDestroy()
 }

 /** 前台服务存活期间用 Handler 在下一节课结束点精确刷新（不依赖 AlarmManager/Doze 策略，开销极低）。 */
 private fun scheduleHandlerRefresh(){
  handler.removeCallbacks(refreshTick)
  runCatching{
   val plan=PlanStore.load(this)
   val now=java.time.LocalTime.now()
   val today=java.time.LocalDate.now()
   val nextEnd=plan.on(today).mapNotNull{l->
    val raw=times.getOrElse(l.last-1){times.last()}
    runCatching{java.time.LocalTime.parse(raw.substringAfter('-'))}.getOrNull()
   }.filter{it.isAfter(now)}.minOrNull()?:return
   val at=today.atTime(nextEnd).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
   val delay=at-System.currentTimeMillis()
   if(delay>0)handler.postDelayed(refreshTick,delay)
  }
 }

 companion object{
  const val CHANNEL_ID="hub_keep_alive"
  const val NOTIFY_ID=8801
  const val ACTION_STOP="edu.hbpu.hub.KEEPALIVE_STOP"
  const val PREF="hub_keepalive"
  const val KEY_ENABLED="enabled"
  @Volatile var running=false
  @Volatile private var instance:KeepAliveService?=null
  @Volatile private var lastText:String=""

  /** 常驻通知正文：课前提醒窗口内显示“距离某课上课还有X分钟，上课地点在…”，否则显示剩余课程数。 */
  private fun keepAliveText(c:Context):String{
   val plan=runCatching{PlanStore.load(c)}.getOrElse{return "今天没有课，时间由你把握"}
   val today=java.time.LocalDate.now()
   val lessons=runCatching{plan.on(today)}.getOrDefault(emptyList())
   val nowMs=System.currentTimeMillis()
   if(plan.enabled&&plan.start&&plan.minutes>0){
    val active=lessons.mapNotNull{l->
     val start=runCatching{
      val raw=if(l.customStart.isNotBlank())l.customStart else times.getOrElse(l.first-1){times.last()}.substringBefore('-')
      java.time.LocalTime.parse(raw)
     }.getOrNull()?:return@mapNotNull null
     val startMs=today.atTime(start).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
     val beginMs=startMs-plan.minutes*60_000L
     if(nowMs>=beginMs&&nowMs<startMs)Triple(l,startMs,beginMs)else null
    }.minByOrNull{it.second}
    if(active!=null){
     val l=active.first
     val remain=((active.second-nowMs+59_999L)/60_000L).coerceAtLeast(1L)
     return "距离${l.name}上课还有${remain}分钟，上课地点在${l.room.ifBlank{"待定"}}"
    }
   }
   val now=java.time.LocalTime.now()
   // 按每节课的「结束时间」判断：最后一节课进行中仍算剩余（还剩 1 节课），
   // 直到下课时间过了才显示“课都上完了”。
   return when{
    lessons.isEmpty()->"今天没有课，时间由你把握"
    else->{
     val remaining=lessons.count{ l->
      runCatching{
       val raw=times.getOrElse(l.last-1){times.last()}
       java.time.LocalTime.parse(raw.substringAfter('-')).isAfter(now)
      }.getOrDefault(false)
     }
     when{ remaining<=0->"课都上完了，好好休息一下吧"; else->"还剩 $remaining 节课" }
    }
   }
  }

  private fun syncCountdownNotification(c:Context){
   val text=keepAliveText(c)
   if(text!=lastText)updateNotification(c)
  }

  private fun buildNotification(c:Context):Notification{
   val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   val text=keepAliveText(c)
   lastText=text
   val builder=NotificationCompat.Builder(c,CHANNEL_ID)
    .setSmallIcon(android.R.drawable.ic_menu_info_details)
    .setContentTitle("湖理校园通 · 后台运行中")
    .setContentText(text)
    .setOngoing(true)
    .setShowWhen(false)
    .setPriority(NotificationCompat.PRIORITY_LOW)
    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    .setContentIntent(open)
   if(text.startsWith("距离"))builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))
   return builder.build()
  }

  /** 课程数据变化/重排时刷新常驻通知里的“今天有 X 门课”。 */
  fun updateNotification(c:Context){
   if(!running)return
   runCatching{
    ensureChannel(c)
    c.getSystemService(NotificationManager::class.java).notify(NOTIFY_ID,buildNotification(c))
   }
   instance?.scheduleHandlerRefresh()
   scheduleNextRefresh(c)
  }

  /** 在下一节课的结束时间点提醒自己刷新常驻通知（无需轮询，全天次数很少）。 */
  private fun scheduleNextRefresh(c:Context){
   runCatching{
    val plan=PlanStore.load(c)
    val now=java.time.LocalTime.now()
    val today=java.time.LocalDate.now()
    val nextEnd=plan.on(today).mapNotNull{l->
     val raw=times.getOrElse(l.last-1){times.last()}
     runCatching{java.time.LocalTime.parse(raw.substringAfter('-'))}.getOrNull()
    }.filter{it.isAfter(now)}.minOrNull()?:return
    val at=today.atTime(nextEnd).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val intent=Intent(c,Alerts::class.java).setAction("edu.hbpu.hub.ALERT.KEEPALIVE")
    val pi=PendingIntent.getBroadcast(c,0x4A584A,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val am=c.getSystemService(AlarmManager::class.java)
    val canExact=Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms()
    try{
     if(canExact)am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi)
     else if(Build.VERSION.SDK_INT>=23)am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi)
     else am.set(AlarmManager.RTC_WAKEUP,at,pi)
    }catch(_:Exception){
     try{
      if(Build.VERSION.SDK_INT>=23)am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi)
      else am.set(AlarmManager.RTC_WAKEUP,at,pi)
     }catch(_:SecurityException){
      try{ if(Build.VERSION.SDK_INT>=23)am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi) else am.set(AlarmManager.RTC_WAKEUP,at,pi) }catch(_:Exception){}
     }
    }
   }
  }

  fun ensureChannel(c:Context){
   if(Build.VERSION.SDK_INT<26)return
   val nm=c.getSystemService(NotificationManager::class.java)
   if(nm.getNotificationChannel(CHANNEL_ID)==null) nm.createNotificationChannel(NotificationChannel(CHANNEL_ID,"后台常驻通知",NotificationManager.IMPORTANCE_LOW).apply{
    description="后台常驻通知（静默、低耗电）"
    setSound(null,null)
    enableVibration(false)
    setShowBadge(false)
   })
  }

  fun enabled(c:Context):Boolean=c.getSharedPreferences(PREF,0).getBoolean(KEY_ENABLED,false)
  fun setEnabled(c:Context,on:Boolean){c.getSharedPreferences(PREF,0).edit().putBoolean(KEY_ENABLED,on).apply()}

  fun start(c:Context){
   setEnabled(c,true)
   ensureChannel(c)
   runCatching{
    val i=Intent(c,KeepAliveService::class.java)
    if(Build.VERSION.SDK_INT>=26)c.startForegroundService(i) else c.startService(i)
   }
  }

  fun stop(c:Context){
   setEnabled(c,false)
   runCatching{
    val am=c.getSystemService(AlarmManager::class.java)
    val intent=Intent(c,Alerts::class.java).setAction("edu.hbpu.hub.ALERT.KEEPALIVE")
    PendingIntent.getBroadcast(c,0x4A584A,intent,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let{am.cancel(it)}
   }
   runCatching{c.stopService(Intent(c,KeepAliveService::class.java))}
  }
 }
}
