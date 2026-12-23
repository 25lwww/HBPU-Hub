package edu.hbpu.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Independent order watcher; network errors never imply that water stopped. */
class QizhiWatchService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var lastOrderId:String?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){super.onCreate();ensureChannel();startForeground(NOTIFY_ID,notification("水控状态监控已启动"))}

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        val s=QizhiClient.saved(this)
        val order=s?.let{QizhiStore.activeOrder(this,it)}
        if(s==null||order==null){stopSelf(startId);return START_NOT_STICKY}
        val orderId=QizhiClient.accountOwner(s)+":"+order.optString("sn")+":"+order.optString("order")
        if(orderId==lastOrderId&&scope.isActive)return START_STICKY
        lastOrderId=orderId
        scope.launch{watching(s,order)}
        return START_STICKY
    }

    private suspend fun watching(s:QizhiClient.Session,order:org.json.JSONObject){
        val sn=order.optString("sn")
        while(scope.isActive){
            val startedAt=order.optLong("started",0L)
            val autoEnd=order.optLong("autoEnd",0L)
            val now=System.currentTimeMillis()
            val bleSession=QizhiStore.bleSession(this,s)?.optString("json")?.takeIf{it.isNotBlank()}?.let{runCatching{QizhiBleController.fromJson(it)}.getOrNull()}
            if(bleSession!=null&&bleSession.sn==sn){
                if(autoEnd>0&&now>=autoEnd){
                    when(val res=QizhiBleController.close(this,s,bleSession)){
                        is QizhiBleController.CloseResult.Closed->{
                            QizhiStore.clearOrder(this,s);QizhiStore.clearBleSession(this,s)
                            postFinished("蓝牙倒计时结束，已关阀并结算");stopSelf();return
                        }
                        is QizhiBleController.CloseResult.SettledPending->{
                            QizhiStore.clearOrder(this,s);QizhiStore.clearBleSession(this,s)
                            postFinished("蓝牙倒计时结束，${res.message}");stopSelf();return
                        }
                        is QizhiBleController.CloseResult.Pending->updateNotification("倒计时结束：${res.message}")
                        is QizhiBleController.CloseResult.Failed->updateNotification("倒计时结束：${res.message}")
                    }
                    delay(15_000);continue
                }
                val elapsed=((now-startedAt)/1000).coerceAtLeast(0)
                updateNotification("蓝牙用水 · ${elapsed/60}分${elapsed%60}秒"+if(autoEnd>0)" · 倒计时 ${(autoEnd-now)/1000}秒" else "")
                delay(if(autoEnd>0)(autoEnd-now).coerceIn(1_000L,15_000L) else 15_000L)
                continue
            }
            if(autoEnd>0&&now>=autoEnd){
                val result=runCatching{QizhiClient.queryUsing(s,sn)}.getOrNull()
                if(result?.apiOk==true&&result.isOwner&&result.orderNo==order.optString("order")){
                    val close=runCatching{QizhiClient.stop(s,sn,result.orderNo)}.getOrNull()
                    if(close?.ok==true){
                        val stopped=confirmIdle(s,order)
                        if(stopped){QizhiStore.clearOrder(this,s);postFinished("倒计时结束，已确认关水");stopSelf();return}
                        updateNotification("倒计时结束，正在复核关水状态")
                    }else updateNotification("倒计时结束，关水请求未确认；请立即检查设备")
                }else if(result?.apiOk==true&&result.orderNo.isBlank()){
                    QizhiStore.clearOrder(this,s);postFinished("设备报告空闲");stopSelf();return
                }else updateNotification("无法确认原订单状态，未自动发送关水")
                delay(15_000);continue
            }
            val check=runCatching{QizhiClient.queryUsing(s,sn)}.getOrNull()
            if(check?.apiOk==true){
                if(check.orderNo.isBlank()){QizhiStore.clearOrder(this,s);postFinished("设备已报告空闲");stopSelf();return}
                if(check.orderNo!=order.optString("order")||!check.isOwner){updateNotification("检测到订单变化，请打开应用检查设备");delay(15_000);continue}
                val elapsed=((now-startedAt)/1000).coerceAtLeast(0)
                updateNotification("${order.optString("name","热水设备")} · 用水 ${elapsed/60} 分钟")
            }
            // A timeout or transport exception never finishes the watch or clears the session.
            delay(if(autoEnd>0)(autoEnd-now).coerceIn(1_000L,15_000L) else 15_000L)
        }
    }

    private suspend fun confirmIdle(s:QizhiClient.Session,order:org.json.JSONObject):Boolean{
        repeat(6){
            delay(1500)
            val r=runCatching{QizhiClient.queryUsing(s,order.optString("sn"))}.getOrNull()
            if(r?.apiOk==true&&(r.orderNo.isBlank()||r.orderNo!=order.optString("order")))return true
        }
        return false
    }
    private fun ensureChannel(){
        if(Build.VERSION.SDK_INT>=26){
            val m=getSystemService(NotificationManager::class.java)
            if(m.getNotificationChannel(CHANNEL)==null)m.createNotificationChannel(NotificationChannel(CHANNEL,"趣智用水监控",NotificationManager.IMPORTANCE_LOW))
        }
    }
    private fun notification(text:String):Notification{
        val i=Intent(this,MainActivity::class.java).putExtra("section","趣智校园")
        val pi=PendingIntent.getActivity(this,NOTIFY_ID,i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("湖理校园通 · 趣智校园").setContentText(text).setOngoing(true).setContentIntent(pi).build()
    }
    private fun updateNotification(text:String){getSystemService(NotificationManager::class.java).notify(NOTIFY_ID,notification(text))}
    private fun postFinished(text:String){
        getSystemService(NotificationManager::class.java).notify(NOTIFY_ID+1,NotificationCompat.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock).setContentTitle("趣智校园").setContentText(text).setAutoCancel(true).build())
    }
    override fun onDestroy(){scope.cancel();super.onDestroy()}
    companion object{
        private const val CHANNEL="qizhi_watch";private const val NOTIFY_ID=47021
        fun start(c:Context){c.startForegroundService(Intent(c,QizhiWatchService::class.java))}
        fun stop(c:Context){c.stopService(Intent(c,QizhiWatchService::class.java))}
    }
}
