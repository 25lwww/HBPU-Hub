package edu.fjjxu.hub

import android.app.*
import android.content.*
import android.os.Build
import androidx.core.app.NotificationCompat
import java.time.*
import java.util.Locale

class Alerts: BroadcastReceiver() {
 override fun onReceive(context: Context, intent: Intent) {
  if(intent.action=="edu.fjjxu.hub.ALERT.REPLAN"){reschedule(context);refreshWidgets(context);return}
  if(intent.action=="edu.fjjxu.hub.ALERT.KEEPALIVE"){KeepAliveService.updateNotification(context);return}
  if(intent.action=="edu.fjjxu.hub.ALERT.LIVE"){LiveUpdateTicker.onAlarm(context);return}
  if(intent.action=="edu.fjjxu.hub.LIVE_DISMISS"){KeepAliveService.dismissLive(context,intent.getStringExtra("live_key").orEmpty());return}
  if(intent.action=="edu.fjjxu.hub.ALERT.WAKE"){ReminderTicker.schedule(context);return}
  // 部分厂商的闹钟会提前投递；带计划时间的提醒只有到点（留 1.5 秒容差）才发，提前到的按原时间重排一次。
  val plannedAt=intent.getLongExtra("at",0L)
  if(plannedAt>0L&&System.currentTimeMillis()+1500L<plannedAt){
   runCatching{
    val am=context.getSystemService(AlarmManager::class.java)
    val key=intent.getStringExtra("notifyKey")?:intent.action?:return@runCatching
    val pi=PendingIntent.getBroadcast(context,key.hashCode(),Intent(intent),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    if(Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms())am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,plannedAt,pi)
    else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,plannedAt,pi)
   }
   return
  }
  if(intent.action==ACTION_FIRE){
   val title=intent.getStringExtra("title")?:"课程提醒";val body=intent.getStringExtra("body")?:"课程即将开始"
   val day=intent.getStringExtra("date")?:LocalDate.now().toString();val lesson=intent.getStringExtra("lesson")?:""
   val key=intent.getStringExtra("notifyKey")?:""
   postReminderNotification(context,title,body,day,lesson,key)
   reschedule(context)
   return
  }
  val title=intent.getStringExtra("title")?:"课程提醒"
  val body=intent.getStringExtra("body")?:"课程即将开始"
  val day=intent.getStringExtra("date")?:LocalDate.now().toString()
  val lesson=intent.getStringExtra("lesson")?:""
  val key=intent.getStringExtra("notifyKey")?:intent.action?:""
  postReminderNotification(context,title,body,day,lesson,key)
  reschedule(context)
 }
}

class BootReceiver:BroadcastReceiver(){ override fun onReceive(context:Context,intent:Intent){ if(intent.action==Intent.ACTION_BOOT_COMPLETED&&KeepAliveService.enabled(context)){KeepAliveService.start(context)}; reschedule(context)} }

/** 提示方式三档：0 强（响铃+震动+锁屏+横幅+角标）、1 中（震动+锁屏+横幅）、2 弱（静音+锁屏+横幅） */
fun channelFor(sound:Int):String=when(sound){0->"classes_strong";1->"classes_medium";else->"classes_weak"}

/** 确保三个通知渠道已创建（应用启动、排程与收到广播时都会调用）。 */
fun ensureChannels(c:Context){
 if(Build.VERSION.SDK_INT<26)return
 val nm=c.getSystemService(NotificationManager::class.java)
 // 清理旧版本的三档渠道（旧 ID 与新档位语义不同，避免设置里出现重复渠道）
 runCatching{nm.deleteNotificationChannel("classes")}
 runCatching{nm.deleteNotificationChannel("classes_vibrate")}
 runCatching{nm.deleteNotificationChannel("classes_silent")}
 if(nm.getNotificationChannel("classes_strong")==null) nm.createNotificationChannel(NotificationChannel("classes_strong","课程提醒 · 强",NotificationManager.IMPORTANCE_HIGH).apply{
  description="响铃、震动、锁屏、横幅、桌面角标"
  enableVibration(true)
  setShowBadge(true)
  lockscreenVisibility=Notification.VISIBILITY_PUBLIC
 })
 if(nm.getNotificationChannel("classes_medium")==null) nm.createNotificationChannel(NotificationChannel("classes_medium","课程提醒 · 中",NotificationManager.IMPORTANCE_HIGH).apply{
  description="震动、锁屏、横幅（静音）"
  setSound(null,null)
  enableVibration(true)
  setShowBadge(false)
  lockscreenVisibility=Notification.VISIBILITY_PUBLIC
 })
 if(nm.getNotificationChannel("classes_weak")==null) nm.createNotificationChannel(NotificationChannel("classes_weak","课程提醒 · 弱",NotificationManager.IMPORTANCE_HIGH).apply{
  description="静音、锁屏、横幅"
  setSound(null,null)
  enableVibration(false)
  setShowBadge(false)
  lockscreenVisibility=Notification.VISIBILITY_PUBLIC
 })
}

/** 重新创建三档通知渠道为默认设置（响铃/震动/锁屏/横幅/角标），用于通知权限刚授予时。 */
fun resetNotificationChannels(c:Context){
 if(Build.VERSION.SDK_INT<26)return
 val nm=c.getSystemService(NotificationManager::class.java)
 listOf("classes_strong","classes_medium","classes_weak").forEach{runCatching{nm.deleteNotificationChannel(it)}}
 ensureChannels(c)
}

const val ACTION_FIRE="edu.fjjxu.hub.ALERT.FIRE"
const val RC_FIRE=0x4A5850

/** 恢复为多闹钟全量排程：为未来 7 天每个提醒各设一枚闹钟；每次变更/触发后整体重排。 */
fun reschedule(c:Context){
 val p=PlanStore.load(c); val am=c.getSystemService(AlarmManager::class.java)
 ensureChannels(c)
 // 取消旧的单闹钟链
 runCatching{PendingIntent.getBroadcast(c,RC_FIRE,Intent(c,Alerts::class.java).setAction(ACTION_FIRE),PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let{am.cancel(it)}}
 val canExact=Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms()
 // 每日 04:05 重排兜底
 val daily=Intent(c,Alerts::class.java).setAction("edu.fjjxu.hub.ALERT.REPLAN")
 val dailyPi=PendingIntent.getBroadcast(c,0x4A5848,daily,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
 val dailyAt=LocalDate.now().plusDays(if(LocalTime.now().hour>=4)1 else 0).atTime(4,5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
 runCatching{if(canExact)am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,dailyAt,dailyPi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,dailyAt,dailyPi)}
 val now=ZonedDateTime.now(); val today=now.toLocalDate()
 val prefs=c.getSharedPreferences("scheduled_alerts",0)
 prefs.getStringSet("ids", emptySet()).orEmpty().forEach { value -> runCatching { val id=value.toInt(); val old=Intent(c,Alerts::class.java).setAction("edu.fjjxu.hub.ALERT.$id");am.cancel(PendingIntent.getBroadcast(c,id,old,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)) } }
 val scheduled=mutableSetOf<String>()
 var nextAt=Long.MAX_VALUE; var nextLabel=""; var exactUsed=false
 val specs=reminderSpecs(p,today).filter{java.time.Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).isAfter(now.plusSeconds(5))}
 val nearestKey=specs.minByOrNull{it.at}?.key
 for(spec in specs){
  val code=spec.key.hashCode()
  scheduled+=code.toString()
  if(spec.at<nextAt){nextAt=spec.at;nextLabel=spec.title+" · "+java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(java.util.Date(spec.at))}
  val intent=Intent(c,Alerts::class.java).setAction("edu.fjjxu.hub.ALERT.$code")
   .putExtra("title",spec.title).putExtra("body",spec.body).putExtra("date",spec.day).putExtra("lesson",spec.lesson).putExtra("notifyKey",spec.key)
   .putExtra("at",spec.at)
  val pi=PendingIntent.getBroadcast(c,code,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  var ok=false
  if(canExact){try{am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,spec.at,pi);ok=true;exactUsed=true}catch(_:SecurityException){}}
  if(!ok&&spec.key==nearestKey){
   // 参考开源的「两轮注册」：全局只让最近的一条用 setAlarmClock，其余用普通精确/近似，
   // 避免多个 setAlarmClock 互相覆盖导致后面的提醒丢失；最近的触发后 reschedule 会把下一条提升为最近。
   try{
    val show=Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    val showPi=PendingIntent.getActivity(c,0x4A584B,show,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    am.setAlarmClock(AlarmManager.AlarmClockInfo(spec.at,showPi),pi);exactUsed=true;ok=true
   }catch(_:Exception){}
  }
  if(!ok){runCatching{if(Build.VERSION.SDK_INT>=23)am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,spec.at,pi) else am.set(AlarmManager.RTC_WAKEUP,spec.at,pi)}}
 }
 prefs.edit().putStringSet("ids",scheduled).putInt("count",scheduled.size)
  .putString("next",if(nextAt==Long.MAX_VALUE) "" else nextLabel).putBoolean("exact",exactUsed).apply()
 runCatching{KeepAliveService.updateNotification(c)}
 runCatching{LiveUpdateTicker.schedule(c)}
 runCatching{ReminderTicker.schedule(c)}
}

/** 未开启后台常驻时，用一条精确闹钟链在课前窗口每分钟刷新流体云；常驻服务运行时完全交给服务。 */
object LiveUpdateTicker {
 private const val ACTION="edu.fjjxu.hub.ALERT.LIVE"
 private const val RC=0x4A5861
 fun cancel(c:Context){
  runCatching{
   val am=c.getSystemService(AlarmManager::class.java)
   val i=Intent(c,Alerts::class.java).setAction(ACTION)
   PendingIntent.getBroadcast(c,RC,i,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let{am.cancel(it)}
  }
 }
 fun schedule(c:Context){
  if(KeepAliveService.running||Build.VERSION.SDK_INT<36||!KeepAliveService.canPostPromoted(c)){cancel(c);return}
  val plan=PlanStore.load(c)
  val next=nextAlarm(plan,System.currentTimeMillis())
  if(next==null){cancel(c);return}
  runCatching{
   val am=c.getSystemService(AlarmManager::class.java)
   val i=Intent(c,Alerts::class.java).setAction(ACTION)
   val pi=PendingIntent.getBroadcast(c,RC,i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   val canExact=Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms()
   if(canExact)am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,pi)
   else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,pi)
  }
 }
 private fun nextAlarm(p:Plan,now:Long):Long?{
  if(!(p.enabled&&p.start&&p.minutes>0))return null
  val z=ZoneId.systemDefault();val today=Instant.ofEpochMilli(now).atZone(z).toLocalDate()
  var best=Long.MAX_VALUE
  for(offset in 0..6){
   val d=today.plusDays(offset.toLong())
   for(l in p.currentTerm(d).on(d)){
    val raw=times.getOrElse(l.first-1){times.last()}
    val st=if(l.customStart.isNotBlank())l.customStart else raw.substringBefore('-')
    val start=runCatching{LocalTime.parse(st)}.getOrNull()?:continue
    val startMs=d.atTime(start).atZone(z).toInstant().toEpochMilli()
    val begin=startMs-p.minutes*60_000L
    if(now<begin){if(begin<best)best=begin}
    else if(now<startMs){val tick=minOf(now+60_000L,startMs);if(tick<best)best=tick}
   }
  }
  return if(best==Long.MAX_VALUE)null else best
 }
 fun onAlarm(c:Context){
  if(KeepAliveService.running){cancel(c);return}
  val posted=KeepAliveService.postLiveNotification(c)
  if(!posted)KeepAliveService.cancelLiveNotification(c)
  schedule(c)
 }
}

/** 立即发一条测试通知，用来确认通知渠道与权限是否正常。 */
fun sendTestNotification(c:Context){
 ensureChannels(c)
 val p=PlanStore.load(c)
 val channel=channelFor(p.sound)
 val nm=c.getSystemService(NotificationManager::class.java)
 val intent=Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
 val pi=PendingIntent.getActivity(c,999001,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
 val text="这是一条来自江夏校园通的测试通知，说明通知渠道工作正常。"
 nm.notify(999001,NotificationCompat.Builder(c,channel)
  .setSmallIcon(R.drawable.ic_stat_hub)
  .setContentTitle("测试通知")
  .setContentText(text)
  .setStyle(NotificationCompat.BigTextStyle().bigText(text))
  .setContentIntent(pi)
  .setAutoCancel(true)
  .build())
}

/** 调试用：在指定秒数后排一条测试通知，返回排程结果信息（精确/近似、触发时刻、通知权限）。 */
fun scheduleDebugNotification(c:Context,seconds:Long,title:String,body:String):String{
 ensureChannels(c)
 val am=c.getSystemService(AlarmManager::class.java)
 val canExact=Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms()
 val trigger=System.currentTimeMillis()+seconds*1000L
 val fmt=java.text.SimpleDateFormat("HH:mm:ss",Locale.CHINA)
 val code=("debug|$trigger").hashCode()
 val intent=Intent(c,Alerts::class.java).setAction("edu.fjjxu.hub.ALERT.$code")
  .putExtra("title",title).putExtra("body",body)
  .putExtra("date",LocalDate.now().toString()).putExtra("lesson","debug")
 val pi=PendingIntent.getBroadcast(c,code,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
 var usedExact=false
 if(canExact){
  try{ am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi); usedExact=true }catch(_:SecurityException){ usedExact=false }
 }
 if(!usedExact){
  try{ if(Build.VERSION.SDK_INT>=23)am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi) else am.set(AlarmManager.RTC_WAKEUP,trigger,pi) }catch(_:Exception){}
 }
 val notifOk=Build.VERSION.SDK_INT<33||c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED
 return "已排程 ${fmt.format(java.util.Date(trigger))} · ${if(usedExact)"精确闹钟" else "近似闹钟"} · 通知权限${if(notifOk)"已允许" else "未允许"}"
}

private fun cnNum(n:Int):String=listOf("零","一","二","三","四","五","六","七","八","九","十","十一","十二","十三").getOrElse(n){n.toString()}

/** 一条待提醒（标题/正文/触发毫秒/日期/课程 id/去重 key）。 */
data class ReminderSpec(val at:Long,val title:String,val body:String,val day:String,val lesson:String,val key:String)

/** 生成从现在起 7 天内的全部课程提醒（上课提前提醒、下课提醒、前晚汇总），Alerts 与后台服务共用。 */
fun reminderSpecs(p:Plan,today:LocalDate):List<ReminderSpec>{
 val out=mutableListOf<ReminderSpec>()
 fun atMs(d:LocalDate,t:LocalTime)=d.atTime(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
 for(offset in 0..6){
  val d=today.plusDays(offset.toLong())
  val term=p.currentTerm(d)
  for(l in term.on(d)){
   val startRaw=times.getOrElse(l.first-1){times.last()}; val endRaw=times.getOrElse(l.last-1){times.last()}
   val start=if(l.customStart.isNotBlank())runCatching{LocalTime.parse(l.customStart)}.getOrNull()?:LocalTime.parse(startRaw.substringBefore('-')) else LocalTime.parse(startRaw.substringBefore('-'))
   val end=if(l.customEnd.isNotBlank())runCatching{LocalTime.parse(l.customEnd)}.getOrNull()?:LocalTime.parse(endRaw.substringAfter('-')) else LocalTime.parse(endRaw.substringAfter('-'))
   val timeText=if(l.customStart.isNotBlank()&&l.customEnd.isNotBlank())"${l.customStart}-${l.customEnd}" else "${startRaw.substringBefore('-')}-${endRaw.substringAfter('-')}"
   val courseText="${l.name}${if(l.room.isNotBlank())" · "+l.room else ""} · $timeText"
   if(p.enabled){
    val title="上课提醒：第${cnNum(l.first)}节开始上课"
    out+=ReminderSpec(atMs(d,start),title,courseText,d.toString(),l.id,"class|${l.id}|$d|start")
   }
   if(p.enabled&&p.start&&p.minutes>0){
    val lead=p.minutes
    val title="上课提醒：距离第${cnNum(l.first)}节上课还有${lead}分钟"
    out+=ReminderSpec(atMs(d,start.minusMinutes(lead.toLong())),title,courseText,d.toString(),l.id,"class|${l.id}|$d|pre")
   }
   if(p.enabled&&p.end){
    val lead=p.endMinutes.coerceAtLeast(0)
    val title=if(lead>0)"下课提醒：距离第${cnNum(l.last)}节下课还有${lead}分钟" else "下课提醒：第${cnNum(l.last)}节已下课，放松下眼睛吧"
    out+=ReminderSpec(atMs(d,end.minusMinutes(lead.toLong())),title,courseText,d.toString(),l.id,"class|${l.id}|$d|end")
   }
  }
 }
 if(p.summary){
  val parts=p.summaryTime.split(":")
  val sh=parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0,23)?:21
  val sm=parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0,59)?:0
  for(offset in 0..6){
   val d=today.plusDays(offset.toLong())
   val tomorrow=d.plusDays(1)
   val nextList=p.on(tomorrow)
   if(nextList.isEmpty())continue
   val lines=nextList.take(4).map{l-> val st=times.getOrElse(l.first-1){""}.substringBefore('-'); st+" "+l.name+(if(l.room.isNotBlank())" · "+l.room else "")}
   var bodyText=lines.joinToString("\n")
   if(nextList.size>4)bodyText+="\n等 ${nextList.size} 门课"
   out+=ReminderSpec(atMs(d,LocalTime.of(sh,sm)),"明天有 ${nextList.size} 门课",bodyText,tomorrow.toString(),"","summary|$d")
  }
 }
 return out.sortedBy{it.at}
}

/** 发一条提醒通知（带去重：同一 key 10 分钟内只发一次，避免 AlarmManager 与前台服务重复）。 */

fun postReminderNotification(context:Context,title:String,body:String,day:String,lesson:String,key:String){
 val prefs=context.getSharedPreferences("posted_reminders",0)
 if(key.isNotBlank()&&prefs.getBoolean(key,false))return
 if(key.isNotBlank())prefs.edit().putBoolean(key,true).apply()
 val go=Intent(context,MainActivity::class.java).putExtra("date",day).putExtra("lesson",lesson).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
 val pi=PendingIntent.getActivity(context,lesson.hashCode(),go,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
 val p=PlanStore.load(context)
 val channel=channelFor(p.sound)
 ensureChannels(context)
 val nm=context.getSystemService(NotificationManager::class.java)
 val nid=if(key.isNotBlank())key.hashCode() else lesson.hashCode()
 nm.notify(nid,NotificationCompat.Builder(context,channel).setSmallIcon(R.drawable.ic_stat_hub).setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body)).setContentIntent(pi).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).setPriority(NotificationCompat.PRIORITY_HIGH).build())
}

/** 两段式唤醒（前台常驻服务存活期间保证准点）：
 *  距离下一提醒 >3 分钟：静默省电，只用 AlarmManager 在「提醒前 3 分钟」唤醒一次；
 *  进入 3 分钟窗口：获取 PARTIAL_WAKE_LOCK 并用 Handler 精确到点发通知，发完释放 WakeLock。 */
object ReminderTicker{
 private val handler=android.os.Handler(android.os.Looper.getMainLooper())
 private var task:Runnable?=null
 @Volatile private var wakeLock:android.os.PowerManager.WakeLock?=null
 // 提前唤醒只用于在闹钟前拿到短时 WakeLock，不能把提前量当成提醒时间；20 秒足够，也不会出现提前几分钟发通知。
 private const val NEAR_MS=20_000L
 private const val RC_WAKE=0x4A5852
 fun schedule(c:Context){
  val ctx=c.applicationContext
  task?.let{handler.removeCallbacks(it)};task=null
  val am=ctx.getSystemService(AlarmManager::class.java)
  val oldWake=Intent(ctx,Alerts::class.java).setAction("edu.fjjxu.hub.ALERT.WAKE")
  PendingIntent.getBroadcast(ctx,RC_WAKE,oldWake,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let{runCatching{am.cancel(it)}}
  val now=System.currentTimeMillis()
  val next=reminderSpecs(PlanStore.load(ctx),LocalDate.now()).firstOrNull{it.at>now+500L}
  if(next==null){releaseWakeLock();return}
  val delay=next.at-now
  if(delay<=NEAR_MS){
   acquireWakeLock(ctx)
   val r=Runnable{
    val t=System.currentTimeMillis()
    runCatching{reminderSpecs(PlanStore.load(ctx),LocalDate.now()).filter{it.at<=t+1500L&&it.at>=t-600_000L}.forEach{spec->
     postReminderNotification(ctx,spec.title,spec.body,spec.day,spec.lesson,spec.key)
    }}
    schedule(ctx)
   }
   task=r
   handler.postDelayed(r,maxOf(50L,delay))
  }else{
   releaseWakeLock()
   val wakeAt=next.at-NEAR_MS
   val wi=Intent(ctx,Alerts::class.java).setAction("edu.fjjxu.hub.ALERT.WAKE")
   val pi=PendingIntent.getBroadcast(ctx,RC_WAKE,wi,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   val canExact=Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms()
   runCatching{
    if(canExact)am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,wakeAt,pi)
    else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,wakeAt,pi)
   }
  }
 }
 /** 后台常驻服务每秒调用：在 CPU 保持唤醒时直接检查并发送到期提醒（绕过厂商拦截闹钟投递）。 */
 fun watchDue(c:Context){
  val ctx=c.applicationContext
  val now=System.currentTimeMillis()
  runCatching{reminderSpecs(PlanStore.load(ctx),LocalDate.now()).filter{it.at<=now+1500L&&it.at>=now-40*60_000L}.forEach{spec->
   postReminderNotification(ctx,spec.title,spec.body,spec.day,spec.lesson,spec.key)
  }}
 }
 private fun acquireWakeLock(ctx:Context){
  runCatching{
   if(wakeLock?.isHeld==true)return
   val pm=ctx.getSystemService(android.os.PowerManager::class.java)
   val wl=pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"jiangxia:reminder")
   wl.setReferenceCounted(false)
   wl.acquire(6*60_000L)
   wakeLock=wl
  }
 }
 private fun releaseWakeLock(){runCatching{if(wakeLock?.isHeld==true)wakeLock?.release()};wakeLock=null}
 fun cancel(){task?.let{handler.removeCallbacks(it)};task=null;releaseWakeLock()}
}
