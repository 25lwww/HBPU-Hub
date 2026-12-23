package edu.hbpu.hub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.roundToInt

data class SwTrackPoint(
    val elapsedMs:Long,val tsMs:Long,val lat:Double,val lng:Double,val alt:Double,
    val speedMps:Double,val accuracy:Float,val bearing:Float,val steps:Int
)
data class SwRunState(
    val active:Boolean,val paused:Boolean,val startMs:Long,val elapsedMs:Long,val distance:Double,
    val steps:Int,val points:List<SwTrackPoint>,val lastLat:Double?,val lastLng:Double?,
    val stepAvailable:Boolean,val lastUpdateMs:Long
)
object SportWorldRunTracker{ @Volatile var state:SwRunState?=null }

/** 运动世界真实跑步：前台定位服务 + 硬件计步；不生成、不伪造轨迹。 */
class SportWorldRunService:Service(),SensorEventListener,LocationListener{
    companion object{
        const val ACTION_START="edu.hbpu.hub.SW_START"
        const val ACTION_PAUSE="edu.hbpu.hub.SW_PAUSE"
        const val ACTION_RESUME="edu.hbpu.hub.SW_RESUME"
        const val ACTION_FINISH="edu.hbpu.hub.SW_FINISH"
        private const val CHANNEL="sw_run"
        private const val NOTIFY_ID=3901
        fun start(c:Context){ContextCompat.startForegroundService(c,Intent(c,SportWorldRunService::class.java).setAction(ACTION_START))}
        fun pause(c:Context){c.startService(Intent(c,SportWorldRunService::class.java).setAction(ACTION_PAUSE))}
        fun resume(c:Context){c.startService(Intent(c,SportWorldRunService::class.java).setAction(ACTION_RESUME))}
        fun finish(c:Context){c.startService(Intent(c,SportWorldRunService::class.java).setAction(ACTION_FINISH))}
    }
    private val handler=Handler(Looper.getMainLooper())
    private var locationManager:LocationManager?=null
    private var sensorManager:SensorManager?=null
    private var stepSensor:Sensor?=null
    private var active=false
    private var paused=false
    private var startMs=0L
    private var activeStartMs=0L
    private var accumActiveMs=0L
    private var distance=0.0
    private var steps=0
    private var lastLoc:Location?=null
    private var lastPointAt=0L
    private val points=mutableListOf<SwTrackPoint>()
    private var stepBase=-1L
    private var lastRaw=0L
    private var lastNotifyAt=0L
    private val ticker=object:Runnable{override fun run(){if(active){publish();handler.postDelayed(this,1000)}}}

    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){
        super.onCreate()
        val nm=getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if(Build.VERSION.SDK_INT>=26){
            val ch=NotificationChannel(CHANNEL,"运动世界跑步",NotificationManager.IMPORTANCE_LOW)
            ch.description="记录真实 GPS 轨迹与计步"
            nm.createNotificationChannel(ch)
        }
        locationManager=getSystemService(Context.LOCATION_SERVICE) as LocationManager
        sensorManager=getSystemService(Context.SENSOR_SERVICE) as SensorManager
        stepSensor=sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){
            ACTION_START->startRun()
            ACTION_PAUSE->pauseRun()
            ACTION_RESUME->resumeRun()
            ACTION_FINISH->finishRun()
        }
        return START_NOT_STICKY
    }
    private fun startRun(){
        unregisterAll()
        active=true;paused=false;startMs=System.currentTimeMillis();activeStartMs=startMs;accumActiveMs=0L
        distance=0.0;steps=0;lastLoc=null;lastPointAt=0L;points.clear();stepBase=-1L;lastRaw=0L
        SportWorldRunTracker.state=null
        startForegroundCompat()
        registerLocation()
        stepSensor?.let{sensorManager?.registerListener(this,it,SensorManager.SENSOR_DELAY_NORMAL)}
        handler.post(ticker)
        publish()
    }
    private fun pauseRun(){
        if(!active||paused)return
        accumActiveMs+=max(0L,System.currentTimeMillis()-activeStartMs)
        paused=true;unregisterLocation();publish()
    }
    private fun resumeRun(){
        if(!active||!paused)return
        paused=false;activeStartMs=System.currentTimeMillis()
        if(stepBase>=0&&lastRaw>0)stepBase=lastRaw-steps
        registerLocation();publish()
    }
    private fun finishRun(){
        if(!active)return
        val now=System.currentTimeMillis()
        val elapsed=if(paused)accumActiveMs else accumActiveMs+max(0L,now-activeStartMs)
        lastLoc?.let{loc->
            val last=points.lastOrNull()
            if(last==null||elapsed-last.elapsedMs>=1000L){
                points.add(SwTrackPoint(elapsed,now,loc.latitude,loc.longitude,loc.altitude,loc.speed.toDouble(),loc.accuracy,loc.bearing,steps))
            }
        }
        active=false;unregisterAll();handler.removeCallbacks(ticker)
        publish(elapsed)
        stopForegroundCompat();stopSelf()
    }
    private fun elapsedMs():Long=if(!active)accumActiveMs else accumActiveMs+(if(paused)0L else max(0L,System.currentTimeMillis()-activeStartMs))
    private fun publish(elapsedOverride:Long?=null){
        val elapsed=elapsedOverride?:elapsedMs()
        val st=SwRunState(active,paused,startMs,elapsed,distance,steps,points.toList(),lastLoc?.latitude,lastLoc?.longitude,stepSensor!=null,System.currentTimeMillis())
        SportWorldRunTracker.state=st
        if(active&&System.currentTimeMillis()-lastNotifyAt>=1000L){lastNotifyAt=System.currentTimeMillis();notifyState(st)}
    }
    private fun startForegroundCompat(){
        val n=buildNotification(SportWorldRunTracker.state)
        if(Build.VERSION.SDK_INT>=29)ServiceCompat.startForeground(this,NOTIFY_ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTIFY_ID,n)
    }
    private fun stopForegroundCompat(){if(Build.VERSION.SDK_INT>=24)stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION")stopForeground(true)}
    private fun buildNotification(st:SwRunState?):android.app.Notification{
        val km=(st?.distance?:0.0)/1000.0
        val sec=((st?.elapsedMs?:0L)/1000)
        val text=String.format(java.util.Locale.US,"%.2f km · %02d:%02d · %d 步",km,sec/60,sec%60,st?.steps?:0)
        val pi=PendingIntent.getActivity(this,0,Intent(this,SportWorldActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(R.mipmap.ic_launcher).setContentTitle("运动世界跑步中").setContentText(text)
            .setContentIntent(pi).setOngoing(true).setOnlyAlertOnce(true).build()
    }
    private fun notifyState(st:SwRunState){
        val nm=getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFY_ID,buildNotification(st))
    }
    private fun registerLocation(){
        val lm=locationManager?:return
        val providers=listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER)
        for(p in providers){
            runCatching{if(lm.isProviderEnabled(p))lm.requestLocationUpdates(p,1000L,0f,this,Looper.getMainLooper())}
        }
    }
    private fun unregisterLocation(){runCatching{locationManager?.removeUpdates(this)}}
    private fun unregisterAll(){unregisterLocation();runCatching{sensorManager?.unregisterListener(this)};handler.removeCallbacks(ticker)}
    override fun onDestroy(){active=false;unregisterAll();super.onDestroy()}
    override fun onLocationChanged(location:Location){
        if(!active||paused)return
        val prev=lastLoc
        if(prev!=null&&location.accuracy>100f)return
        val now=System.currentTimeMillis()
        val d=if(prev==null)0.0 else SportWorldCrypto.haversineMeters(prev.latitude,prev.longitude,location.latitude,location.longitude)
        val dt=if(prev==null)0L else now-lastPointAt
        if(prev!=null&&d>200.0&&dt<15000L)return
        if(prev!=null&&d<0.3&&(now-lastPointAt)<10000L)return
        if(!location.hasAccuracy()||location.accuracy>250f)return
        distance+=d
        val elapsed=elapsedMs()
        points.add(SwTrackPoint(elapsed,now,location.latitude,location.longitude,if(location.hasAltitude())location.altitude else 0.0,if(location.hasSpeed())location.speed.toDouble() else 0.0,location.accuracy,if(location.hasBearing())location.bearing else 0f,steps))
        lastLoc=location;lastPointAt=now
        publish()
    }
    override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
    override fun onProviderEnabled(provider:String){}
    override fun onProviderDisabled(provider:String){}
    override fun onSensorChanged(event:SensorEvent){
        if(event.sensor.type!=Sensor.TYPE_STEP_COUNTER||!active)return
        val raw=event.values[0].toLong();lastRaw=raw
        if(stepBase<0)stepBase=raw
        if(!paused)steps=max(steps,(raw-stepBase).toInt())
        publish()
    }
    override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int){}
}
