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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/** Independent watcher for both 淋浴 and 饮水 orders; network errors never imply water stopped. */
class QizhiWatchService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var watchJob:Job?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){super.onCreate();ensureChannel();startForeground(FG_ID,notification("淋浴", "水控状态监控已启动",FG_ID))}

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        val base=QizhiClient.saved(this)
        if(base==null||!QizhiStore.hasAnyActiveOrder(this,base)){stopSelf(startId);return START_NOT_STICKY}
        watchJob?.cancel()
        watchJob=scope.launch{
            coroutineScope{
                val jobs=listOf(QizhiSection.SHOWER.storageKey,QizhiSection.DRINKING.storageKey).map{section->launch{watchSection(base,section)}}
                jobs.joinAll()
            }
            stopSelf()
        }
        return START_STICKY
    }

    private fun requestSession(base:QizhiClient.Session,projectId:String,accountId:String):QizhiClient.Session?{
        if(projectId.isBlank()||projectId==base.projectId)return base
        if(accountId.isBlank())return null
        return base.copy(projectId=projectId,accountId=accountId)
    }
    private fun labelFor(section:String)=if(section==QizhiSection.DRINKING.storageKey)"饮水" else "淋浴"
    private fun idxFor(section:String)=if(section==QizhiSection.DRINKING.storageKey)1 else 0

    private suspend fun watchSection(base:QizhiClient.Session,section:String){
        while(scope.isActive){
            val order=QizhiStore.activeOrder(this,base,section)?:return
            val sn=order.optString("sn")
            val startedAt=order.optLong("started",0L)
            val autoEnd=order.optLong("autoEnd",0L)
            val now=System.currentTimeMillis()
            val projectId=order.optString("projectId")
            val accountId=order.optString("accountId")
            val request=requestSession(base,projectId,accountId)
            if(request==null){
                updateNotification(section,"设备所属项目账户缺失，请重新登录或刷新设备")
                delay(15_000);continue
            }
            val bleJson=QizhiStore.bleSession(this,base,section)?.optString("json")?.takeIf{it.isNotBlank()}
            val ble=bleJson?.let{runCatching{QizhiBleController.fromJson(it)}.getOrNull()}
            if(ble!=null&&ble.sn==sn){
                val bleRequest=requestSession(base,ble.projectId,ble.accountId) ?: request
                if(autoEnd>0&&now>=autoEnd){
                    when(val res=QizhiBleController.close(this,base,bleRequest,ble,section)){
                        is QizhiBleController.CloseResult.Closed->{
                            QizhiStore.clearOrder(this,base,section);QizhiStore.clearBleSession(this,base,section)
                            postFinished(section,"${labelFor(section)}倒计时结束，已关阀并结算");return
                        }
                        is QizhiBleController.CloseResult.SettledPending->{
                            QizhiStore.clearOrder(this,base,section);QizhiStore.clearBleSession(this,base,section)
                            postFinished(section,"${labelFor(section)}倒计时结束，${res.message}");return
                        }
                        is QizhiBleController.CloseResult.Pending->updateNotification(section,"${labelFor(section)}倒计时结束：${res.message}")
                        is QizhiBleController.CloseResult.Failed->updateNotification(section,"${labelFor(section)}倒计时结束：${res.message}")
                    }
                    delay(15_000);continue
                }
                val elapsed=((now-startedAt)/1000).coerceAtLeast(0)
                updateNotification(section,"蓝牙${labelFor(section)} · ${elapsed/60}分${elapsed%60}秒"+if(autoEnd>0)" · 倒计时 ${(autoEnd-now)/1000}秒" else "")
                delay(if(autoEnd>0)(autoEnd-now).coerceIn(1_000L,15_000L) else 15_000L)
                continue
            }
            if(autoEnd>0&&now>=autoEnd){
                val result=runCatching{QizhiClient.queryUsing(request,sn)}.getOrNull()
                if(result?.apiOk==true&&result.isOwner&&result.orderNo==order.optString("order")){
                    val close=runCatching{QizhiClient.stop(request,sn,result.orderNo)}.getOrNull()
                    if(close?.ok==true){
                        val stopped=confirmIdle(request,order)
                        if(stopped){QizhiStore.clearOrder(this,base,section);postFinished(section,"${labelFor(section)}倒计时结束，已确认关水");return}
                        updateNotification(section,"${labelFor(section)}倒计时结束，正在复核关水状态")
                    }else updateNotification(section,"${labelFor(section)}倒计时结束，关水请求未确认；请立即检查设备")
                }else if(result?.apiOk==true&&result.orderNo.isBlank()){
                    QizhiStore.clearOrder(this,base,section);postFinished(section,"设备报告空闲");return
                }else updateNotification(section,"无法确认原订单状态，未自动发送关水")
                delay(15_000);continue
            }
            val check=runCatching{QizhiClient.queryUsing(request,sn)}.getOrNull()
            if(check?.apiOk==true){
                if(check.orderNo.isBlank()){
                    val savedOrder=order.optString("order")
                    val keep=savedOrder.isNotBlank()&&QizhiClient.unsettledPreDeduct(request,sn,savedOrder)!=false
                    if(!keep){QizhiStore.clearOrder(this,base,section);postFinished(section,"设备已报告空闲");return}
                }
                if(check.orderNo!=order.optString("order")||!check.isOwner){updateNotification(section,"检测到订单变化，请打开应用检查设备");delay(15_000);continue}
                val elapsed=((now-startedAt)/1000).coerceAtLeast(0)
                updateNotification(section,"${order.optString("deviceName",order.optString("name","热水设备"))} · ${elapsed/60} 分钟")
            }
            // A timeout or transport exception never finishes the watch or clears the session.
            delay(if(autoEnd>0)(autoEnd-now).coerceIn(1_000L,15_000L) else 15_000L)
        }
    }

    private suspend fun confirmIdle(request:QizhiClient.Session,order:org.json.JSONObject):Boolean{
        repeat(6){
            delay(1500)
            val r=runCatching{QizhiClient.queryUsing(request,order.optString("sn"))}.getOrNull()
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
    private fun notification(section:String,text:String,id:Int):Notification{
        val i=Intent(this,MainActivity::class.java).putExtra("section","趣智校园")
        val pi=PendingIntent.getActivity(this,id,i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("湖理校园通 · 趣智${labelFor(section)}").setContentText(text).setOngoing(true).setContentIntent(pi).build()
    }
    private fun updateNotification(section:String,text:String){getSystemService(NotificationManager::class.java).notify(STATUS_BASE+idxFor(section),notification(section,text,STATUS_BASE+idxFor(section)))}
    private fun postFinished(section:String,text:String){
        val id=FINISH_BASE+idxFor(section)
        getSystemService(NotificationManager::class.java).notify(id,NotificationCompat.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock).setContentTitle("趣智${labelFor(section)}").setContentText(text).setAutoCancel(true).build())
    }
    override fun onDestroy(){watchJob?.cancel();scope.cancel();super.onDestroy()}
    companion object{
        private const val CHANNEL="qizhi_watch";private const val FG_ID=47021
        private const val STATUS_BASE=47022;private const val FINISH_BASE=47024
        fun start(c:Context){c.startForegroundService(Intent(c,QizhiWatchService::class.java))}
        fun stop(c:Context){c.stopService(Intent(c,QizhiWatchService::class.java))}
        fun sync(c:Context,base:QizhiClient.Session){if(QizhiStore.hasAnyActiveOrder(c,base))start(c) else stop(c)}
    }
}
