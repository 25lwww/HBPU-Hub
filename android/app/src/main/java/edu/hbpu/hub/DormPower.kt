package edu.hbpu.hub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 完美校园智能水电 H5 只读接口（SWAEServlet）。学校代码默认福建江夏学院 2515。 */
object WanxiaoPower {
    const val DEFAULT_SCHOOL_CODE="2515"
    const val PAYPRO_ID="807"
    const val BUSINESSTYPE="2"
    const val ELECTRIC_PRICE=0.533
    private const val GATEWAY="https://cloudpaygateway.17wanxiao.com/paygateway/smallpaygateway/trade"
    private const val UA="Mozilla/5.0 (Linux; Android 12; 24031PN0DC Build/V417IR; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/110.0.5481.154 Safari/537.36 Wanxiao/5.8.9 Wmxy/5.8.27"

    data class RoomNode(val id:String,val name:String)
    data class DayUse(val date:String,val use:Double)
    data class Reading(val roomName:String,val roomVerify:String,val odd:Double,val todayUse:Double?,val week:List<DayUse>,val at:Long)
    class PowerException(message:String):Exception(message)

    private val client=OkHttpClient.Builder().connectTimeout(12,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS).build()

    private fun num(o:JSONObject,key:String):Double?{
        val v=o.opt(key)
        if(v==null||v==JSONObject.NULL)return null
        return when(v){is Number->v.toDouble();is String->v.trim().toDoubleOrNull();else->null}
    }

    private fun gateway(method:String,biz:JSONObject):JSONObject{
        val payload=JSONObject().put("method",method).put("bizcontent",biz.toString())
            .put("timestamp",SimpleDateFormat("yy-MM-dd HH:mm:ss",Locale.US).format(Date())).put("sourceId",2)
        val req=Request.Builder().url(GATEWAY)
            .header("Content-Type","application/json")
            .header("Origin","https://cloudpaygateway.17wanxiao.com")
            .header("Referer","https://cloudpaygateway.17wanxiao.com/pay/index.html")
            .header("User-Agent",UA)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        client.newCall(req).execute().use{resp->
            val text=resp.body?.string().orEmpty()
            if(!resp.isSuccessful)throw PowerException("云缴费 HTTP ${resp.code}")
            val top=runCatching{JSONObject(text)}.getOrElse{throw PowerException("云缴费响应无法解析")}
            val code=top.optString("returncode")
            if(code!="SUCCESS")throw PowerException(top.optString("returnmsg").ifBlank{top.optString("subMsg").ifBlank{"云缴费请求失败"}})
            return top
        }
    }

    private fun roomNodes(top:JSONObject):List<RoomNode>{
        val arr=top.optJSONArray("businessData")?:return emptyList()
        val out=mutableListOf<RoomNode>()
        for(i in 0 until arr.length()){
            val o=arr.optJSONObject(i)?:continue
            val id=o.optString("id");val name=o.optString("name")
            if(id.isNotBlank()&&name.isNotBlank())out.add(RoomNode(id,name))
        }
        return out
    }

    private fun roomBiz(optype:Int,areaId:String="0",buildId:String="0",unitId:String="0",levelId:String="0"):JSONObject=
        JSONObject().put("schoolno",DEFAULT_SCHOOL_CODE).put("optype",optype.toString()).put("payproid",PAYPRO_ID)
            .put("areaid",areaId).put("buildid",buildId).put("unitid",unitId).put("levelid",levelId)
            .put("businesstype",BUSINESSTYPE).put("idserial","")

    suspend fun fetchAreas():List<RoomNode> = withContext(Dispatchers.IO){
        roomNodes(gateway("samllProgramGetRoom",roomBiz(1)))
    }
    suspend fun fetchBuildings(areaId:String):List<RoomNode> = withContext(Dispatchers.IO){
        roomNodes(gateway("samllProgramGetRoom",roomBiz(2,areaId=areaId)))
    }
    suspend fun fetchUnits(areaId:String,buildId:String):List<RoomNode> = withContext(Dispatchers.IO){
        roomNodes(gateway("samllProgramGetRoom",roomBiz(3,areaId=areaId,buildId=buildId)))
    }
    suspend fun fetchRooms(areaId:String,buildId:String,unitId:String):List<RoomNode> = withContext(Dispatchers.IO){
        roomNodes(gateway("samllProgramGetRoom",roomBiz(4,areaId=areaId,buildId=buildId,levelId=unitId)))
    }

    /** 慧新易校房间编码：完整保存校区/楼栋/房间，供定时任务无界面查询。 */
    fun encodeRoom(room:HxRoom):String=JSONObject().put("feeitemid",room.feeitemid)
        .put("campusId",room.campusId).put("campusName",room.campusName)
        .put("buildingId",room.buildingId).put("buildingName",room.buildingName)
        .put("roomId",room.roomId).put("roomName",room.roomName)
        .put("pricePerKwh",room.pricePerKwh).put("sno",room.sno).toString()

    fun decodeRoom(raw:String):HxRoom?=runCatching{
        val o=JSONObject(raw)
        val campusId=o.optString("campusId");val buildingId=o.optString("buildingId");val roomId=o.optString("roomId")
        if(campusId.isBlank()||buildingId.isBlank()||roomId.isBlank())return null
        HxRoom(o.optString("feeitemid","221"),campusId,o.optString("campusName"),
            buildingId,o.optString("buildingName"),roomId,o.optString("roomName"),
            o.optDouble("pricePerKwh",0.55),o.optString("sno"))
    }.getOrNull()

    /** 宿舍电量查询统一走慧新易校：读取会话、查电费，并回写可能刷新过的令牌。 */
    suspend fun fetchReading(c:Context, roomName:String, roomVerify:String):Reading=withContext(Dispatchers.IO){
        if(roomVerify.isBlank())throw PowerException("请先登录慧新易校并选择宿舍房间")
        val room=decodeRoom(roomVerify)?:throw PowerException("宿舍房间信息已失效，请重新选择")
        val session=HuiXinStore.loadSession(c)?:throw PowerException("请先登录慧新易校")
        val q=HuiXinApi.query(session,room)
        HuiXinStore.saveSession(c,q.session)
        val r=q.reading
        Reading(roomName.ifBlank{r.roomLabel},roomVerify,r.surplusKwh,null,emptyList(),r.timestamp)
    }
}

object DormPowerStore {
    private const val PREF="dorm_power"
    private const val K_ACCOUNT="account"
    private const val K_SCHOOL="school"
    private const val K_ROOM_NAME="room_name"
    private const val K_ROOM_VERIFY="room_verify"
    private const val K_ENABLED="enabled"
    private const val K_INTERVAL="interval_hours"
    private const val K_THRESHOLD="threshold"
    private const val K_READING="reading"
    private const val K_HISTORY="history"
    private const val K_LAST_ALERT="last_alert_at"
    private fun p(c:Context)=c.getSharedPreferences(PREF,0)
    fun account(c:Context)=p(c).getString(K_ACCOUNT,"")?: ""
    fun schoolCode(c:Context)=p(c).getString(K_SCHOOL,WanxiaoPower.DEFAULT_SCHOOL_CODE)?: WanxiaoPower.DEFAULT_SCHOOL_CODE
    fun roomName(c:Context)=p(c).getString(K_ROOM_NAME,"")?: ""
    fun roomVerify(c:Context)=p(c).getString(K_ROOM_VERIFY,"")?: ""
    fun enabled(c:Context)=p(c).getBoolean(K_ENABLED,false)
    fun intervalHours(c:Context)=p(c).getInt(K_INTERVAL,4).coerceIn(1,24)
    fun threshold(c:Context)=p(c).getFloat(K_THRESHOLD,10f).toDouble()
    fun lastAlertAt(c:Context)=p(c).getLong(K_LAST_ALERT,0L)
    fun setLastAlertAt(c:Context,t:Long){p(c).edit().putLong(K_LAST_ALERT,t).apply()}
    fun saveBinding(c:Context,account:String,school:String,roomName:String,roomVerify:String){
        val old=p(c).getString(K_ROOM_VERIFY,"")
        val ed=p(c).edit().putString(K_ACCOUNT,account).putString(K_SCHOOL,school).putString(K_ROOM_NAME,roomName).putString(K_ROOM_VERIFY,roomVerify)
        if(old!=roomVerify){ed.remove(K_READING).remove(K_HISTORY).remove(K_LAST_ALERT)}
        ed.apply()
    }
    fun clearRoom(c:Context){p(c).edit().remove(K_ROOM_NAME).remove(K_ROOM_VERIFY).remove(K_READING).remove(K_HISTORY).remove(K_LAST_ALERT).apply()}
    fun setEnabled(c:Context,on:Boolean){p(c).edit().putBoolean(K_ENABLED,on).apply()}
    fun setSchedule(c:Context,hours:Int,threshold:Double){p(c).edit().putInt(K_INTERVAL,hours.coerceIn(1,24)).putFloat(K_THRESHOLD,threshold.toFloat()).apply()}

    private fun readingToJson(r:WanxiaoPower.Reading):JSONObject{
        val arr=JSONArray();for(d in r.week)arr.put(JSONObject().put("date",d.date).put("use",d.use))
        return JSONObject().put("roomName",r.roomName).put("roomVerify",r.roomVerify).put("odd",r.odd)
            .put("todayUse",r.todayUse?:JSONObject.NULL).put("week",arr).put("at",r.at)
    }
    private fun readingFromJson(o:JSONObject):WanxiaoPower.Reading?{
        val odd=o.optDouble("odd",Double.NaN);if(odd.isNaN())return null
        val arr=o.optJSONArray("week")?:JSONArray();val week=mutableListOf<WanxiaoPower.DayUse>()
        for(i in 0 until arr.length()){val d=arr.optJSONObject(i)?:continue;week.add(WanxiaoPower.DayUse(d.optString("date"),d.optDouble("use",0.0)))}
        return WanxiaoPower.Reading(o.optString("roomName"),o.optString("roomVerify"),odd,o.optDouble("todayUse").takeIf{!it.isNaN()},week,o.optLong("at",System.currentTimeMillis()))
    }
    fun record(c:Context,r:WanxiaoPower.Reading){
        p(c).edit().putString(K_READING,readingToJson(r).toString()).apply()
        val hist=history(c).toMutableList();hist.add(r.at to r.odd);while(hist.size>60)hist.removeAt(0)
        val arr=JSONArray();for((t,o) in hist)arr.put(JSONObject().put("at",t).put("odd",o))
        p(c).edit().putString(K_HISTORY,arr.toString()).apply()
    }
    fun cachedReading(c:Context):WanxiaoPower.Reading?=p(c).getString(K_READING,null)?.let{runCatching{readingFromJson(JSONObject(it))}.getOrNull()}
    fun history(c:Context):List<Pair<Long,Double>>{
        val raw=p(c).getString(K_HISTORY,null)?:return emptyList()
        val arr=runCatching{JSONArray(raw)}.getOrNull()?:return emptyList()
        val out=mutableListOf<Pair<Long,Double>>()
        for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;out.add(o.optLong("at") to o.optDouble("odd"))}
        return out
    }
    fun exportBackup(c:Context):JSONObject{
        val o=JSONObject().put("account",account(c)).put("schoolCode",schoolCode(c)).put("roomName",roomName(c))
            .put("roomVerify",roomVerify(c)).put("enabled",enabled(c)).put("intervalHours",intervalHours(c))
            .put("threshold",threshold(c)).put("lastAlert",lastAlertAt(c))
        cachedReading(c)?.let{o.put("reading",readingToJson(it))}
        val arr=JSONArray();for((t,v) in history(c))arr.put(JSONObject().put("at",t).put("odd",v));o.put("history",arr)
        return o
    }
    fun importBackup(c:Context,o:JSONObject,overwrite:Boolean){
        val ed=p(c).edit()
        if(overwrite)ed.clear()
        ed.putString(K_ACCOUNT,o.optString("account",account(c)))
        ed.putString(K_SCHOOL,o.optString("schoolCode",schoolCode(c)))
        ed.putString(K_ROOM_NAME,o.optString("roomName",if(overwrite)"" else roomName(c)))
        ed.putString(K_ROOM_VERIFY,o.optString("roomVerify",if(overwrite)"" else roomVerify(c)))
        ed.putBoolean(K_ENABLED,o.optBoolean("enabled",enabled(c)))
        ed.putInt(K_INTERVAL,o.optInt("intervalHours",intervalHours(c)).coerceIn(1,24))
        ed.putFloat(K_THRESHOLD,o.optDouble("threshold",threshold(c)).toFloat())
        ed.putLong(K_LAST_ALERT,o.optLong("lastAlert",lastAlertAt(c)))
        o.optJSONObject("reading")?.let{ed.putString(K_READING,it.toString())}
        o.optJSONArray("history")?.let{arr->
            val out=JSONArray();for(i in 0 until arr.length()){val x=arr.optJSONObject(i)?:continue;out.put(JSONObject().put("at",x.optLong("at")).put("odd",x.optDouble("odd")))}
            ed.putString(K_HISTORY,out.toString())
        }
        ed.apply()
    }
}

object DormPowerMath {
    private fun fmt(v:Double,digits:Int=1)=String.format(Locale.US,"%.${digits}f",v)
    fun averageDailyUse(r:WanxiaoPower.Reading,history:List<Pair<Long,Double>>):Double?{
        val positives=r.week.map{it.use}.filter{it>0.0}
        if(positives.isNotEmpty())return positives.average()
        r.todayUse?.takeIf{it>0.0}?.let{return it}
        val sorted=history.sortedBy{it.first}
        if(sorted.size>=2){
            val a=sorted.first();val b=sorted.last();val hours=(b.first-a.first)/3600000.0
            val used=a.second-b.second
            if(hours>=1.0&&used>0.0)return used/(hours/24.0)
        }
        return null
    }
    fun remainingHours(odd:Double,avg:Double?):Double?=if(avg!=null&&avg>0.0)odd/(avg/24.0)else null
    fun nextMorning(now:Long):Long{
        val z=ZoneId.systemDefault();val zdt=Instant.ofEpochMilli(now).atZone(z)
        var target=zdt.toLocalDate().atTime(8,0).atZone(z).toInstant().toEpochMilli()
        if(target<=now)target+=86400000L
        return target
    }
    fun forecastTime(now:Long,odd:Double,avg:Double?):Long?=remainingHours(odd,avg)?.let{now+(it*3600000).toLong()}
    fun formatTime(ms:Long?)=if(ms==null)"数据不足" else SimpleDateFormat("MM月dd日 HH:mm",Locale.CHINA).format(Date(ms))
    fun durationText(hours:Double?):String{
        if(hours==null)return "数据不足"
        val h=hours.coerceAtLeast(0.0)
        if(h>=24)return "${(h/24).toInt()}天${(h%24).toInt()}小时"
        return "${h.toInt()}小时${((h-h.toInt())*60).toInt()}分钟"
    }
    fun alertMessage(r:WanxiaoPower.Reading,avg:Double?,threshold:Double,now:Long):String?{
        val target=nextMorning(now);val hours=(target-now)/3600000.0
        val safeDaily=maxOf(avg?:0.0,r.todayUse?:0.0)
        val need=if(safeDaily>0.0)safeDaily*(hours/24.0)*1.2 else 0.0
        val low=r.odd<=maxOf(threshold,need)
        if(!low)return null
        val hr=remainingHours(r.odd,avg)
        val forecast=formatTime(forecastTime(now,r.odd,avg))
        val price=r.odd*WanxiaoPower.ELECTRIC_PRICE
        val needText=if(need>0.0)String.format(Locale.US,"撑到次日08:00约需 %.1f 度",need)else "请留意夜间用电"
        return "剩余 ${String.format(Locale.US,"%.1f",r.odd)} 度（约 ¥${String.format(Locale.US,"%.2f",price)}），预计 $forecast 用完；$needText。学校每日 00:00–00:30 为结算时段，请尽快充值，避免夜间断电。"
    }
}

object DormPowerScheduler {
    private const val WORK="dorm_power_periodic"
    fun schedule(c:Context){
        val wm=WorkManager.getInstance(c)
        if(!DormPowerStore.enabled(c)||DormPowerStore.roomVerify(c).isBlank()){
            wm.cancelUniqueWork(WORK);return
        }
        val hours=DormPowerStore.intervalHours(c).coerceIn(1,24)
        val req=PeriodicWorkRequestBuilder<DormPowerWorker>(hours.toLong(),TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        wm.enqueueUniquePeriodicWork(WORK,ExistingPeriodicWorkPolicy.UPDATE,req)
    }
    fun runNow(c:Context){
        if(!DormPowerStore.enabled(c)||DormPowerStore.roomVerify(c).isBlank())return
        val req=OneTimeWorkRequestBuilder<DormPowerWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(c).enqueueUniqueWork("dorm_power_now",ExistingWorkPolicy.REPLACE,req)
    }
}

class DormPowerWorker(ctx:Context,params:WorkerParameters):CoroutineWorker(ctx,params){
    override suspend fun doWork():Result{
        val c=applicationContext
        if(!DormPowerStore.enabled(c))return Result.success()
        val verify=DormPowerStore.roomVerify(c)
        if(verify.isBlank())return Result.success()
        return try{
            val reading=WanxiaoPower.fetchReading(c,DormPowerStore.roomName(c),verify)
            DormPowerStore.record(c,reading)
            val avg=DormPowerMath.averageDailyUse(reading,DormPowerStore.history(c))
            val now=System.currentTimeMillis()
            val msg=DormPowerMath.alertMessage(reading,avg,DormPowerStore.threshold(c),now)
            if(msg!=null&&now-DormPowerStore.lastAlertAt(c)>6*3600_000L){
                notify(c,msg);DormPowerStore.setLastAlertAt(c,now)
            }
            Result.success()
        }catch(t:Throwable){
            Result.retry()
        }
    }

    private fun notify(c:Context,msg:String){
        if(Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(c,android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return
        val nm=c.getSystemService(NotificationManager::class.java)
        if(Build.VERSION.SDK_INT>=26&&nm.getNotificationChannel("dorm_power_alert")==null){
            nm.createNotificationChannel(NotificationChannel("dorm_power_alert","宿舍低电预警",NotificationManager.IMPORTANCE_DEFAULT).apply{description="宿舍电量不足提醒"})
        }
        val pi=PendingIntent.getActivity(c,0xBEEF,Intent(c,DormPowerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n=NotificationCompat.Builder(c,"dorm_power_alert")
            .setSmallIcon(R.drawable.ic_stat_hub)
            .setContentTitle("宿舍电量不足")
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching{NotificationManagerCompat.from(c).notify(8812,n)}
    }
}
