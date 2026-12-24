package edu.hbpu.hub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** 教务课表自动同步设置与 WorkManager 排程。 */
object JwxtSync {
    private const val PREF="jwxt_sync"
    private const val KEY_ENABLED="auto_enabled"
    private const val KEY_DAYS="auto_days"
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
    fun manualMigrated(c:Context):Boolean=sp(c).getBoolean(KEY_MANUAL_MIGRATED,false)
    fun setManualMigrated(c:Context){sp(c).edit().putBoolean(KEY_MANUAL_MIGRATED,true).apply()}
    fun record(c:Context,msg:String){sp(c).edit().putString(KEY_LAST_RESULT,msg).putLong(KEY_LAST_TIME,System.currentTimeMillis()).apply()}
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
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pi).setAutoCancel(true).build())
        }
    }
}

sealed class JwxtFetchResult {
    data class Ok(val lessons:List<Lesson>):JwxtFetchResult()
    object Expired:JwxtFetchResult()
    data class Error(val message:String):JwxtFetchResult()
}

/** 用当前直接教务会话抓取课表；失效时用保存的账密尝试静默登录（遇到验证码则放弃）。 */
object JwxtOnline {
    private val api=JwxtDirectApi()
    private fun termParams(term:Term):JwxtTerm{
        val m=Regex("(\\d{4})-(\\d{4})\\s*第?([12])").find(term.title)
        if(m!=null){
            val xnm=m.groupValues[1]
            val xqm=if(m.groupValues[3]=="1")"3" else "12"
            return JwxtTerm(xnm,xqm,term.title)
        }
        return JwxtDirectParser.currentTerm()
    }
    private fun autoLogin(c:Context):JwxtDirectSession?{
        val cred=JwxtStore.loadCredentials(c)?:return null
        return runCatching{
            val flow=api.LoginFlow()
            if(flow.prepare()!=null)return@runCatching null
            val out=flow.submit(cred.first,cred.second,null)
            if(out is JwxtLoginOutcome.Success){
                JwxtDirectStore.saveSession(c,out.session)
                out.session
            }else null
        }.getOrNull()
    }
    private fun fetch(c:Context,term:Term,retry:Boolean):JwxtFetchResult{
        var session=JwxtDirectStore.loadSession(c)
        if(session==null){
            session=autoLogin(c)?:return JwxtFetchResult.Expired
        }
        return try{
            val courses=api.schedule(session,termParams(term))
            JwxtFetchResult.Ok(JwxtImport.parse(JwxtDirectParser.scheduleRaw(courses)))
        }catch(e:JwxtAuthException){
            if(retry){
                val next=autoLogin(c)
                if(next!=null){
                    return try{
                        val courses=api.schedule(next,termParams(term))
                        JwxtFetchResult.Ok(JwxtImport.parse(JwxtDirectParser.scheduleRaw(courses)))
                    }catch(e:JwxtAuthException){JwxtFetchResult.Expired}catch(e:Exception){JwxtFetchResult.Error(e.message?: "教务返回异常")}
                }
            }
            JwxtFetchResult.Expired
        }catch(e:Exception){JwxtFetchResult.Error(e.message?: "教务返回异常")}
    }
    fun fetchSchedule(c:Context,term:Term):JwxtFetchResult=fetch(c,term,true)

    private fun key(l:Lesson):String=listOf(courseTitleKey(l.name),l.day,l.first,l.last).joinToString("|")
    /** 用在线课表刷新学期：覆盖以前识别的课程，保留手动添加课程，首次迁移旧数据。 */
    fun mergeSchedule(plan:Plan,termTitle:String,incoming:List<Lesson>,alreadyMigrated:Boolean):Plan{
        if(incoming.isEmpty())return plan
        val idx=plan.terms.indexOfFirst{it.title==termTitle}
        if(idx<0)return plan
        val term=plan.terms[idx]
        val onlineKeys=incoming.map{key(it)}.toSet()
        val manual=term.lessons.filter{it.manual}.toMutableList()
        if(!alreadyMigrated){
            term.lessons.filter{!it.manual&&key(it) !in onlineKeys}.forEach{manual.add(it.copy(manual=true))}
        }
        val manualKeys=manual.map{key(it)}.toSet()
        val online=incoming.map{if(it.manual)it.copy(manual=false) else it}.filter{key(it) !in manualKeys}
        val updated=term.copy(lessons=manual+online)
        return plan.copy(terms=plan.terms.mapIndexed{i,t->if(i==idx)updated else t})
    }
}

/** 后台定时刷新当前学期课表：优先复用会话，失效时用本地账密静默登录，失败则通知用户。 */
class JwxtRefreshWorker(appContext:Context,params:WorkerParameters):CoroutineWorker(appContext,params){
    override suspend fun doWork():Result{
        val c=applicationContext
        try{
            val plan=PlanStore.load(c)
            val term=plan.currentTerm(LocalDate.now())
            if(term.lessons.isEmpty()){
                JwxtSync.record(c,"自动更新跳过：当前课表为空，请手动导课")
                return Result.success()
            }
            when(val r=JwxtOnline.fetchSchedule(c,term)){
                is JwxtFetchResult.Ok->{
                    if(r.lessons.isEmpty()){
                        JwxtSync.record(c,"自动更新：教务返回空课表，已跳过")
                    }else{
                        val latest=PlanStore.load(c)
                        val merged=JwxtOnline.mergeSchedule(latest,term.title,r.lessons,JwxtSync.manualMigrated(c))
                        PlanStore.save(c,merged)
                        JwxtSync.setManualMigrated(c)
                        JwxtSync.record(c,"自动更新成功：${r.lessons.size} 门课程")
                    }
                }
                JwxtFetchResult.Expired->{
                    val msg="自动更新失败：教务登录已失效，自动登录未成功"
                    JwxtSync.record(c,msg);JwxtSync.notify(c,"课表自动更新失败",msg)
                }
                is JwxtFetchResult.Error->{
                    val msg="自动更新失败：${r.message}"
                    JwxtSync.record(c,msg);JwxtSync.notify(c,"课表自动更新失败",msg)
                }
            }
            return Result.success()
        }catch(e:Exception){
            JwxtSync.record(c,"课表自动更新异常：${e.message?:e.javaClass.simpleName}")
            return Result.success()
        }
    }
}
