package edu.fjjxu.hub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import org.json.JSONObject
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** 教务课表自动同步设置与 WorkManager 排程。 */
object JwxtSync {
    private const val PREF="jwxt_sync"
    private const val KEY_ENABLED="auto_enabled"
    private const val KEY_DAYS="auto_days"
    private const val KEY_LAST_HASH="last_online_hash"
    private const val KEY_LAST_RESULT="last_result"
    private const val KEY_LAST_TIME="last_time"
    private const val KEY_MANUAL_MIGRATED="manual_migrated_v1"
    private const val WORK_NAME="jwxt_auto_refresh"
    private const val CHANNEL="jwxt_sync"

    private fun sp(c:Context)=c.getSharedPreferences(PREF,0)
    fun enabled(c:Context):Boolean=sp(c).getBoolean(KEY_ENABLED,false)
    fun intervalDays(c:Context):Int=sp(c).getInt(KEY_DAYS,1).coerceIn(1,30)
    fun lastResult(c:Context):String=sp(c).getString(KEY_LAST_RESULT,"").orEmpty()
    fun lastTime(c:Context):Long=sp(c).getLong(KEY_LAST_TIME,0L)
    fun lastHash(c:Context):String=sp(c).getString(KEY_LAST_HASH,"").orEmpty()
    fun setLastHash(c:Context,v:String){sp(c).edit().putString(KEY_LAST_HASH,v).apply()}
    fun record(c:Context,msg:String){sp(c).edit().putString(KEY_LAST_RESULT,msg).putLong(KEY_LAST_TIME,System.currentTimeMillis()).apply()}

    fun manualMigrated(c:Context):Boolean=sp(c).getBoolean(KEY_MANUAL_MIGRATED,false)
    fun setManualMigrated(c:Context){sp(c).edit().putBoolean(KEY_MANUAL_MIGRATED,true).apply()}
    fun statusLine(c:Context):String{
        val t=lastTime(c);val r=lastResult(c)
        if(t<=0L)return "上次课表更新：暂无记录"
        val fmt=java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(t))
        return "上次课表更新：$fmt"+if(r.isNotBlank())" · $r" else ""
    }
    fun setAuto(c:Context,enabled:Boolean,days:Int){
        val d=days.coerceIn(1,30)
        sp(c).edit().putBoolean(KEY_ENABLED,enabled).putInt(KEY_DAYS,d).apply()
        val wm=WorkManager.getInstance(c)
        if(!enabled){wm.cancelUniqueWork(WORK_NAME);return}
        val req=PeriodicWorkRequestBuilder<JwxtRefreshWorker>(d.toLong(),TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME,ExistingPeriodicWorkPolicy.UPDATE,req)
    }

    fun exportBackup(c:Context):JSONObject{
        val s=sp(c);val o=JSONObject().put("autoEnabled",enabled(c)).put("intervalDays",intervalDays(c))
            .put("lastHash",lastHash(c)).put("lastResult",lastResult(c)).put("lastTime",s.getLong(KEY_LAST_TIME,0L))
            .put("manualMigrated",manualMigrated(c))
        return o
    }
    fun importBackup(c:Context,o:JSONObject){
        setAuto(c,o.optBoolean("autoEnabled",enabled(c)),o.optInt("intervalDays",intervalDays(c)).coerceIn(1,30))
        val s=sp(c);s.edit().putString(KEY_LAST_HASH,o.optString("lastHash",lastHash(c)))
            .putString(KEY_LAST_RESULT,o.optString("lastResult",lastResult(c)))
            .putLong(KEY_LAST_TIME,o.optLong("lastTime",s.getLong(KEY_LAST_TIME,0L)))
            .putBoolean(KEY_MANUAL_MIGRATED,o.optBoolean("manualMigrated",manualMigrated(c))).apply()
    }
    fun notify(c:Context,title:String,text:String){
        runCatching{
            val nm=c.getSystemService(NotificationManager::class.java)
            if(android.os.Build.VERSION.SDK_INT>=26&&nm.getNotificationChannel(CHANNEL)==null){
                nm.createNotificationChannel(NotificationChannel(CHANNEL,"教务同步",NotificationManager.IMPORTANCE_DEFAULT).apply{
                    description="课表自动更新的结果通知"
                })
            }
            val pi=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nm.notify(0x4A5853,NotificationCompat.Builder(c,CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_hub)
                .setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pi).setAutoCancel(true).build())
        }
    }
}

/** 后台定时刷新当前学期课表：优先复用 Cookie，失效时用本地账密静默登录，失败则通知用户。 */
class JwxtRefreshWorker(appContext:Context,params:WorkerParameters):CoroutineWorker(appContext,params){
    override suspend fun doWork():Result{
        val c=applicationContext
        try{
            val plan=PlanStore.load(c)
            val term=plan.currentTerm()
            if(term.lessons.isEmpty()){
                JwxtSync.record(c,"自动更新跳过：当前课表为空，请手动导课")
                return Result.success()
            }
            when(val res=JwxtApi.fetchSchedule(c,term)){
                is JwxtApi.ApiResult.Ok->{
                    val lessons=res.data
                    if(lessons.isEmpty()){
                        JwxtSync.record(c,"自动更新：教务返回空课表，已跳过")
                        return Result.success()
                    }
                    val hash=lessons.sortedWith(compareBy<Lesson>{it.day}.thenBy{it.first}).joinToString("|"){
                        listOf(it.name,it.day,it.first,it.last,it.weeks,it.room,it.teacher,it.parity).joinToString(",")
                    }.hashCode().toString()
                    if(hash!=JwxtSync.lastHash(c)){
                        val latest=PlanStore.load(c)
                        val merged=JwxtApi.updateSchedule(c,latest,term.title,lessons)
                        PlanStore.save(c,merged)
                        JwxtSync.setManualMigrated(c)
                        JwxtSync.setLastHash(c,hash)
                        JwxtSync.record(c,"自动更新成功：${lessons.size} 门课程")
                    }else{
                        JwxtSync.record(c,"自动更新：教务课表无变化")
                    }
                }
                JwxtApi.ApiResult.Expired->{
                    val msg="教务登录已失效，自动登录未成功；请打开 App 的教务系统重新登录"
                    JwxtSync.record(c,msg)
                    JwxtSync.notify(c,"课表自动更新失败",msg)
                }
                is JwxtApi.ApiResult.Error->{
                    val msg="课表自动更新失败：${res.message}"
                    JwxtSync.record(c,msg)
                    JwxtSync.notify(c,"课表自动更新失败",msg)
                }
            }
            return Result.success()
        }catch(e:Exception){
            JwxtSync.record(c,"课表自动更新异常：${e.message?:e.javaClass.simpleName}")
            return Result.retry()
        }
    }
}
