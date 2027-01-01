package edu.hbpu.hub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class PgWashState(
    val phone:String,val orderNo:String,val orderId:String,val goodsId:String,val name:String,
    val mode:String,val amount:Double,val durationMinutes:Int,val startAt:Long,val expectedEnd:Long,
    val paid:Boolean,val reminder:Boolean
)

object PangguaiWashStore{
    private const val PREF="pg_wash_state"
    private fun p(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    fun load(c:Context,phone:String?=null):PgWashState?=runCatching{
        val raw=p(c).getString("state",null)?:return null
        val o=JSONObject(raw);val s=PgWashState(o.optString("phone"),o.optString("orderNo"),o.optString("orderId"),o.optString("goodsId"),o.optString("name"),o.optString("mode"),o.optDouble("amount",0.0),o.optInt("durationMinutes",0),o.optLong("startAt",0),o.optLong("expectedEnd",0),o.optBoolean("paid",false),o.optBoolean("reminder",false))
        if(phone!=null&&s.phone!=phone)return null
        s
    }.getOrNull()
    fun save(c:Context,s:PgWashState){
        val o=JSONObject().put("phone",s.phone).put("orderNo",s.orderNo).put("orderId",s.orderId).put("goodsId",s.goodsId)
            .put("name",s.name).put("mode",s.mode).put("amount",s.amount).put("durationMinutes",s.durationMinutes)
            .put("startAt",s.startAt).put("expectedEnd",s.expectedEnd).put("paid",s.paid).put("reminder",s.reminder)
        p(c).edit().putString("state",o.toString()).apply()
    }
    fun clear(c:Context){p(c).edit().remove("state").apply();cancelReminder(c)}
    fun cancelReminder(c:Context){runCatching{WorkManager.getInstance(c).cancelUniqueWork("pg_wash_reminder")}}
    fun scheduleReminder(c:Context,expectedEnd:Long){
        val delay=(expectedEnd-System.currentTimeMillis()).coerceAtLeast(1000L)
        val req=OneTimeWorkRequestBuilder<PgWashReminderWorker>().setInitialDelay(delay,TimeUnit.MILLISECONDS).build()
        WorkManager.getInstance(c).enqueueUniqueWork("pg_wash_reminder",ExistingWorkPolicy.REPLACE,req)
    }
}

class PgWashReminderWorker(c:Context,p:WorkerParameters):Worker(c,p){
    override fun doWork():Result{
        val state=PangguaiWashStore.load(applicationContext)?:return Result.success()
        if(!state.reminder||state.expectedEnd<=0L)return Result.success()
        val nm=applicationContext.getSystemService(NotificationManager::class.java)
        if(nm.getNotificationChannel("pg_wash_done")==null)nm.createNotificationChannel(NotificationChannel("pg_wash_done","洗衣完成提醒",NotificationManager.IMPORTANCE_HIGH).apply{description="洗衣预计完成时提醒"})
        val intent=Intent(applicationContext,PangguaiActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi=PendingIntent.getActivity(applicationContext,0x5047,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text="预计已洗涤完成，请及时取衣"
        val n=NotificationCompat.Builder(applicationContext,"pg_wash_done")
            .setSmallIcon(R.mipmap.ic_launcher).setContentTitle("${state.name} 洗衣完成")
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText("${state.name} · ${state.mode} · $text"))
            .setAutoCancel(true).setContentIntent(pi).setPriority(NotificationCompat.PRIORITY_HIGH).build()
        runCatching{NotificationManagerCompat.from(applicationContext).notify(0x5047,n)}
        return Result.success()
    }
}
