package edu.fjjxu.hub

import android.app.*
import android.content.*
import android.os.Build
import android.os.IBinder
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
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
  LiveUpdateTicker.cancel(this)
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
  if(intent?.action==ACTION_DISMISS_LIVE){
   val key=intent.getStringExtra(EXTRA_LIVE_KEY).orEmpty()
   if(key.isNotBlank())getSharedPreferences(PREF,0).edit().putString(KEY_DISMISSED_LIVE,key).apply()
   updateNotification(this)
   return START_STICKY
  }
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
  runCatching{LiveUpdateTicker.schedule(this)}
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
  const val ACTION_STOP="edu.fjjxu.hub.KEEPALIVE_STOP"
  const val PREF="hub_keepalive"
  const val KEY_ENABLED="enabled"
  const val ACTION_DISMISS_LIVE="edu.fjjxu.hub.KEEPALIVE_DISMISS_LIVE"
  const val ACTION_DISMISS_LIVE_EPHEMERAL="edu.fjjxu.hub.LIVE_DISMISS"
  const val EXTRA_LIVE_KEY="live_key"
  const val KEY_DISMISSED_LIVE="dismissed_live_key"
  @Volatile var running=false
  @Volatile private var instance:KeepAliveService?=null
  @Volatile private var lastText:String=""

  private data class LiveInfo(
   val lesson:Lesson,val startMs:Long,val endMs:Long,val beginMs:Long,
   val startText:String,val endText:String,val durationMin:Long,val remain:Long,val key:String
  )

  private fun dismissedKey(c:Context):String=
   c.getSharedPreferences(PREF,0).getString(KEY_DISMISSED_LIVE,"").orEmpty()

  private fun liveInfo(plan:Plan,nowMs:Long):LiveInfo?{
   if(!(plan.enabled&&plan.start&&plan.minutes>0))return null
   val today=java.time.LocalDate.now()
   return plan.on(today).mapNotNull{l->
    val rawStart=times.getOrElse(l.first-1){times.last()}
    val rawEnd=times.getOrElse(l.last-1){times.last()}
    val st=if(l.customStart.isNotBlank())l.customStart else rawStart.substringBefore('-')
    val et=if(l.customEnd.isNotBlank())l.customEnd else rawEnd.substringAfter('-')
    val start=runCatching{java.time.LocalTime.parse(st)}.getOrNull()?:return@mapNotNull null
    val end=runCatching{java.time.LocalTime.parse(et)}.getOrNull()?:return@mapNotNull null
    val startMs=today.atTime(start).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val endMs=today.atTime(end).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val beginMs=startMs-plan.minutes*60_000L
    if(nowMs>=beginMs&&nowMs<startMs&&endMs>startMs){
     val remain=((startMs-nowMs+59_999L)/60_000L).coerceAtLeast(1L)
     LiveInfo(l,startMs,endMs,beginMs,st,et,((endMs-startMs+59_999L)/60_000L).coerceAtLeast(1L),remain,"${l.id}|$startMs")
    }else null
   }.minByOrNull{it.startMs}
  }

  private fun defaultText(plan:Plan):String{
   val today=java.time.LocalDate.now()
   val lessons=runCatching{plan.on(today)}.getOrDefault(emptyList())
   val now=java.time.LocalTime.now()
   return when{
    lessons.isEmpty()->"今天没有课，时间由你把握"
    else->{
     val remaining=lessons.count{l->
      runCatching{
       val raw=times.getOrElse(l.last-1){times.last()}
       java.time.LocalTime.parse(if(l.customEnd.isNotBlank())l.customEnd else raw.substringAfter('-')).isAfter(now)
      }.getOrDefault(false)
     }
     when{ remaining<=0->"课都上完了，好好休息一下吧"; else->"还剩 $remaining 门课" }
    }
   }
  }

  private fun countdownText(live:LiveInfo):String=
   "距离${live.lesson.name}上课还有${live.remain}分钟，上课地点在${live.lesson.room.ifBlank{"待定"}}"

  private fun keepAliveText(c:Context):String{
   val plan=runCatching{PlanStore.load(c)}.getOrElse{return "今天没有课，时间由你把握"}
   val live=liveInfo(plan,System.currentTimeMillis())
   return if(live!=null&&dismissedKey(c)!=live.key)countdownText(live)else defaultText(plan)
  }

  /** 只有课表/倒计时/流体云授权状态变化时才刷新通知，避免每秒 notify。 */
  private fun stateKey(c:Context):String{
   val plan=runCatching{PlanStore.load(c)}.getOrElse{return "empty"}
   val live=liveInfo(plan,System.currentTimeMillis())
   val dismissed=live!=null&&dismissedKey(c)==live.key
   val promoted=live!=null&&!dismissed&&canPostPromoted(c)
   val text=if(live!=null&&!dismissed)countdownText(live)else defaultText(plan)
   return "${live?.key.orEmpty()}|$dismissed|$promoted|$text"
  }

  private fun syncCountdownNotification(c:Context){
   if(stateKey(c)!=lastText)updateNotification(c)
  }

  fun canPostPromoted(c:Context):Boolean{
   if(Build.VERSION.SDK_INT<36)return false
   return runCatching{
    val nm=c.getSystemService(NotificationManager::class.java)
    (nm.javaClass.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean)?:false
   }.getOrDefault(false)
  }

  fun openPromotionSettings(c:Context):Boolean{
   if(Build.VERSION.SDK_INT<36)return false
   val i=Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,c.packageName)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
   return runCatching{c.startActivity(i);true}.getOrDefault(false)
  }

  private fun dismissPendingIntent(c:Context,key:String):PendingIntent{
   val i=Intent(c,KeepAliveService::class.java).setAction(ACTION_DISMISS_LIVE).putExtra(EXTRA_LIVE_KEY,key)
   return PendingIntent.getService(c,0x4A584C,i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  }

  @Volatile private var leftIconCache:android.graphics.Bitmap?=null
  private fun countdownLeftIcon(c:Context):android.graphics.Bitmap?=runCatching{
   leftIconCache?.let{return it}
   val size=(40*c.resources.displayMetrics.density).toInt().coerceAtLeast(64)
   val bmp=android.graphics.Bitmap.createBitmap(size,size,android.graphics.Bitmap.Config.ARGB_8888)
   val canvas=android.graphics.Canvas(bmp)
   val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
    color=android.graphics.Color.WHITE;textAlign=android.graphics.Paint.Align.CENTER
    typeface=android.graphics.Typeface.DEFAULT_BOLD;textSize=size*0.30f
   }
   canvas.drawText("准备",size/2f,size*0.43f,paint)
   canvas.drawText("上课",size/2f,size*0.76f,paint)
   leftIconCache=bmp;bmp
  }.getOrNull()

  private fun buildNotification(c:Context):Notification{
   val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   val plan=runCatching{PlanStore.load(c)}.getOrElse{Plan()}
   val live=liveInfo(plan,System.currentTimeMillis())
   val dismissed=live!=null&&dismissedKey(c)==live.key
   val promoted=live!=null&&!dismissed&&canPostPromoted(c)
   val text=if(live!=null&&!dismissed)countdownText(live)else defaultText(plan)
   val builder=NotificationCompat.Builder(c,CHANNEL_ID)
    .setSmallIcon(R.drawable.ic_stat_hub)
    .setOngoing(true)
    .setShowWhen(false)
    .setOnlyAlertOnce(true)
    .setPriority(NotificationCompat.PRIORITY_LOW)
    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    .setContentIntent(open)
   if(promoted){
    val info=live!!
    val l=info.lesson
    val room=l.room.ifBlank{"地点待定"}
    val title="${info.startText}-${info.endText}（${info.durationMin}分钟）"
    val line="$room  ${l.name}"
    val big=SpannableStringBuilder().append(line).append("\n").append("${info.remain}分钟后上课")
    val countdownStart=line.length+1
    big.setSpan(RelativeSizeSpan(1.35f),countdownStart,big.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    big.setSpan(StyleSpan(Typeface.BOLD),countdownStart,big.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    builder.setContentTitle(title)
     .setContentText(line)
     .setStyle(NotificationCompat.BigTextStyle().bigText(big))
     .setCategory(android.app.Notification.CATEGORY_PROGRESS)
     .addAction(android.R.drawable.ic_menu_close_clear_cancel,"关闭该提醒",dismissPendingIntent(c,info.key))
    // ColorOS 第三方胶囊左侧使用通知大图标；用“准备上课”文字图代替默认的圆圈 i。
    countdownLeftIcon(c)?.let{builder.setLargeIcon(it)}
   }else{
    builder.setContentTitle("江夏校园通 · 后台运行中").setContentText(text)
    if(text.startsWith("距离"))builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))
   }
   val notification=builder.build()
   if(promoted&&live!=null){
    notification.extras.putBoolean("android.requestPromotedOngoing",true)
    notification.extras.putCharSequence("android.shortCriticalText","${live.remain}分钟后")
   }
   lastText="${live?.key.orEmpty()}|$dismissed|$promoted|$text"
   return notification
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
    val intent=Intent(c,Alerts::class.java).setAction("edu.fjjxu.hub.ALERT.KEEPALIVE")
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

  @Volatile private var ephemeralIcon:android.graphics.Bitmap?=null
  private fun ephemeralLeftIcon(c:Context):android.graphics.Bitmap?=runCatching{
   ephemeralIcon?.let{return it}
   val size=(40*c.resources.displayMetrics.density).toInt().coerceAtLeast(64)
   val bmp=android.graphics.Bitmap.createBitmap(size,size,android.graphics.Bitmap.Config.ARGB_8888)
   val canvas=android.graphics.Canvas(bmp)
   val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
    color=android.graphics.Color.WHITE;textAlign=android.graphics.Paint.Align.CENTER
    typeface=android.graphics.Typeface.DEFAULT_BOLD;textSize=size*0.30f
   }
   canvas.drawText("准备",size/2f,size*0.43f,paint)
   canvas.drawText("上课",size/2f,size*0.76f,paint)
   ephemeralIcon=bmp;bmp
  }.getOrNull()

  private fun ephemeralDismissPendingIntent(c:Context,key:String):PendingIntent{
   val i=Intent(c,Alerts::class.java).setAction(ACTION_DISMISS_LIVE_EPHEMERAL).putExtra(EXTRA_LIVE_KEY,key)
   return PendingIntent.getBroadcast(c,0x4A584D,i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  }

  /** 不开后台常驻时，由 LiveUpdateTicker 闹钟在课前窗口直接发布流体云通知。 */
  fun postLiveNotification(c:Context):Boolean=runCatching{
   if(!canPostPromoted(c))return false
   val plan=PlanStore.load(c)
   val live=liveInfo(plan,System.currentTimeMillis())?:return false
   if(dismissedKey(c)==live.key)return false
   val l=live.lesson
   val room=l.room.ifBlank{"地点待定"}
   val line="$room  ${l.name}"
   val title="${live.startText}-${live.endText}（${live.durationMin}分钟）"
   val big=SpannableStringBuilder().append(line).append("\n").append("${live.remain}分钟后上课")
   val start=line.length+1
   big.setSpan(RelativeSizeSpan(1.35f),start,big.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
   big.setSpan(StyleSpan(Typeface.BOLD),start,big.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
   val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   val builder=NotificationCompat.Builder(c,CHANNEL_ID)
    .setSmallIcon(R.drawable.ic_stat_hub).setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
    .setPriority(NotificationCompat.PRIORITY_LOW).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).setContentIntent(open)
    .setContentTitle(title).setContentText(line).setStyle(NotificationCompat.BigTextStyle().bigText(big))
    .setCategory(android.app.Notification.CATEGORY_PROGRESS)
    .addAction(android.R.drawable.ic_menu_close_clear_cancel,"关闭该提醒",ephemeralDismissPendingIntent(c,live.key))
   ephemeralLeftIcon(c)?.let{builder.setLargeIcon(it)}
   val n=builder.build()
   n.extras.putBoolean("android.requestPromotedOngoing",true)
   n.extras.putCharSequence("android.shortCriticalText","${live.remain}分钟后")
   c.getSystemService(NotificationManager::class.java).notify(NOTIFY_ID,n)
   true
  }.getOrDefault(false)

  fun cancelLiveNotification(c:Context){
   if(running)return
   runCatching{c.getSystemService(NotificationManager::class.java).cancel(NOTIFY_ID)}
  }

  fun dismissLive(c:Context,key:String){
   if(key.isNotBlank())c.getSharedPreferences(PREF,0).edit().putString(KEY_DISMISSED_LIVE,key).apply()
   if(running)updateNotification(c)else cancelLiveNotification(c)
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
   LiveUpdateTicker.cancel(c)
   runCatching{
    val i=Intent(c,KeepAliveService::class.java)
    if(Build.VERSION.SDK_INT>=26)c.startForegroundService(i) else c.startService(i)
   }
  }

  fun stop(c:Context){
   setEnabled(c,false)
   runCatching{LiveUpdateTicker.schedule(c)}
   runCatching{
    val am=c.getSystemService(AlarmManager::class.java)
    val intent=Intent(c,Alerts::class.java).setAction("edu.fjjxu.hub.ALERT.KEEPALIVE")
    PendingIntent.getBroadcast(c,0x4A584A,intent,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let{am.cancel(it)}
   }
   runCatching{c.stopService(Intent(c,KeepAliveService::class.java))}
  }
 }
}
