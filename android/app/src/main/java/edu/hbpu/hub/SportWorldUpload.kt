package edu.hbpu.hub

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt

data class SwBuilt(
    val body:JSONObject,val uuid:String,val startTime:Long,val totalTime:Int,val totalDistance:Double,
    val totalSteps:Int,val localRrid:Long,val fiveInner:String,val wireJson:String,
    val segmentJson:String,val speedJson:String,val stepJson:String,val lapsJson:String
)
data class SwUploadResult(val rrid:Long,val obsUploaded:Int,val obsKeys:Int,val message:String)

/** 把真实 GPS/计步轨迹装配成运动世界官方 save/record + OBS 对象。 */
object SportWorldUpload {
    private fun r2(x:Double,digits:Int):Double=BigDecimal.valueOf(x).setScale(digits,RoundingMode.HALF_EVEN).toDouble()
    private fun officialKcal(weight:Double,totalTime:Double,totalDis:Double):Int{
        val km=totalDis/1000.0
        val pace=(totalTime/60.0)/max(km,1e-9)
        val met=if(km<=0.0)12.0 else if(pace<10.0)33.0/pace+4.1 else if(pace<12.0)102.0/pace-3.7 else 33.6/pace+1.0
        val m=r2(met,1)
        return Math.round(weight*m*(totalTime/3600.0)).toInt()
    }
    private fun avgPower(weight:Double,totalDis:Double,totalTime:Double):Int=if(totalTime<=0)0 else Math.round(1.1*weight*(totalDis/totalTime)).toInt()
    private fun buildFive(points:List<SwPoint>):String{
        if(points.isEmpty())return ""
        val arr=JSONArray()
        for(i in points.indices){val p=points[i];arr.put(JSONObject().put("flag",0).put("glat",r2(p.gcjLat,7)).put("glon",r2(p.gcjLng,7)).put("id",i+1).put("isFixed",i==0).put("isPass",true).put("lat",r2(p.lat,7)).put("lon",r2(p.lng,7)).put("pointName",p.name).put("position",999).put("state",0))}
        return arr.toString()
    }
    private fun wirePoint(gLat:Double,gLng:Double,avgSpeed:Double,speed:Double,radius:Double,type:Int,totalTime:Double,totalDis:Double,steps:Int,stepDistance:Double,bdA:Double,bdD:Double,bdS:Double,count:Int):JSONObject{
        return JSONObject().put("avgSpeed",r2(avgSpeed,4)).put("bdA",r2(bdA,2)).put("bdD",r2(bdD,2)).put("bdG",1).put("bdS",r2(bdS,3))
            .put("coorType","gcj02").put("count",count).put("dtr",0).put("flag",0).put("gLat",r2(gLat,7)).put("gLng",r2(gLng,7))
            .put("gainTime",0).put("id",0).put("lat",-1.0).put("lng",-1.0).put("locType",1).put("locationId",0).put("queueNum",0)
            .put("radius",r2(radius,2)).put("speed",r2(speed,4)).put("state",1).put("stepDistance",r2(stepDistance,3))
            .put("totalDis",r2(totalDis,3)).put("totalTime",r2(totalTime,3)).put("type",type).put("validDis",r2(totalDis,3)).put("validTime",r2(totalTime,3))
    }
    private fun normalize(raw:List<SwTrackPoint>,state:SwRunState):List<SwTrackPoint>{
        if(raw.isEmpty())return emptyList()
        val baseE=raw.first().elapsedMs;val baseS=raw.first().steps
        return raw.map{it.copy(elapsedMs=max(0L,it.elapsedMs-baseE),steps=max(0,it.steps-baseS))}
    }
    private fun buildWindows(points:List<JSONObject>,totalTime:Int,startMs:Long,idBase:Long,body:Boolean):Triple<JSONArray,JSONArray,JSONArray>{
        val speeds=JSONArray();val steps=JSONArray();val segs=JSONArray()
        fun valAt(tt:Int,key:String):Double{var d=0.0;for(o in points){if(o.optDouble("totalTime",0.0)<=tt+1e-9)d=o.optDouble(key,d)};return d}
        fun stepsAt(tt:Int):Int{var s=0;for(o in points){if(o.optDouble("totalTime",0.0)<=tt+1e-9)s=o.optInt("steps",s)};return s}
        val total=max(1,totalTime)
        var idx=0;var w=10
        fun push(lo:Int,hi:Int){
            val dLo=valAt(lo,"totalDis");val dHi=valAt(hi,"totalDis");val sLo=stepsAt(lo);val sHi=stepsAt(hi)
            val dist=max(dHi-dLo,0.0);val st=max(sHi-sLo,0);val dur=max(hi-lo,1)
            val begin=startMs+lo*1000L;val end=startMs+hi*1000L
            val id=if(body)60000L+idx else (idBase%100000L)*1000L+hi
            speeds.put(JSONObject().put("beginTime",begin).put("distance",r2(dist,if(body)4 else 3)).put("endTime",end).put("flag",startMs).put("id",id).put("queueNum",idx).put("state",0))
            steps.put(JSONObject().put("avgDiff",0.0).put("beginTime",begin).put("endTime",end).put("flag",startMs).put("id",id).put("maxDiff",0).put("minDiff",1000).put("queueNum",idx).put("state",0).put("stepsNum",st))
            if(!body){
                val avgStep=Math.round(st.toDouble()/dur*60.0).toInt()
                val pace=if(dist>0.0)(dur/60.0)/(dist/1000.0)else 0.0
                segs.put(JSONObject().put("avgSpeed",r2(pace,6)).put("avgStep",avgStep).put("distance",r2(dist,3)).put("endTime",end).put("flag",startMs).put("id",id).put("intervalStepModel",0).put("originAvgStep",avgStep).put("speedStandard",900).put("startTime",begin).put("state",0))
            }
            idx++
        }
        while(w<=total){push(w-10,minOf(w,total));w+=10}
        if(speeds.length()==0)push(0,total)
        return Triple(speeds,steps,segs)
    }
    private fun buildLaps(points:List<JSONObject>,startMs:Long):JSONArray{
        val laps=JSONArray();var prevD=0.0;var prevT=0.0;var prevSteps=0;var gain=0.0
        val alt0=points.firstOrNull()?.optDouble("bdA",0.0)?:0.0
        for(i in points.indices){
            val p=points[i]
            if(i>0){val dd=p.optDouble("bdA",0.0)-(points[i-1].optDouble("bdA",0.0)?:0.0);if(dd>0.0)gain+=dd}
            val d=p.optDouble("totalDis",0.0);val t=p.optDouble("totalTime",0.0);val st=p.optInt("steps",0)
            val last=i==points.size-1
            if(d-prevD>=1000.0||last){
                val lapD=d-prevD;val lapT=max(t-prevT,1.0);val lapSteps=st-prevSteps
                laps.put(JSONObject().put("avgCadence",r2(lapSteps/(lapT/60.0),2)).put("avgPace",r2((lapT/60.0)/max(lapD/1000.0,0.001),2)).put("avgStride",r2(lapD/max(1,lapSteps)*100.0,2)).put("cumulativeDuration",r2(t,3)).put("distance",r2(lapD,4)).put("duration",r2(lapT,3)).put("elevationGain",r2(gain,2)).put("endAltAbs",r2(p.optDouble("bdA",0.0),2)).put("endAltRel",r2(p.optDouble("bdA",0.0)-alt0,2)).put("flag",startMs).put("id",laps.length()+1).put("isFullLap",lapD>=1000.0).put("lapIndex",laps.length()+1).put("step",lapSteps))
                prevD=d;prevT=t;prevSteps=st;gain=0.0
            }
        }
        return laps
    }

    @Throws(SwApiException::class)
    fun build(state:SwRunState,checkpoints:List<SwPoint>,uid:Long,selectedUnid:Int,weight:Double,gmtOffsetMs:Long,runUuid:String=UUID.randomUUID().toString().uppercase(Locale.US),localRrid:Long=java.util.concurrent.ThreadLocalRandom.current().nextLong(1000000,9999999)):SwBuilt{
        val norm=normalize(state.points,state)
        if(norm.size<3)throw SwApiException("有效 GPS 轨迹点不足，请到空旷处重新跑步")
        val baseElapsed=state.points.first().elapsedMs
        val totalTimeSec=max(0.0,(state.elapsedMs-baseElapsed)/1000.0)
        val totalTimeInt=totalTimeSec.toInt()
        if(totalTimeInt<10)throw SwApiException("跑步时间太短，至少 10 秒")
        val totalSteps=max(0,state.steps-state.points.first().steps)
        val wire=JSONArray();val wireModels=mutableListOf<JSONObject>()
        val firstLat=norm[0].lat;val firstLng=norm[0].lng
        fun gcj(lat:Double,lng:Double)=SportWorldCrypto.wgs84ToGcj02(lat,lng)
        fun addWire(o:JSONObject){wire.put(o);wireModels.add(o)}
        var firstGcj=gcj(firstLat,firstLng)
        addWire(wirePoint(firstGcj.first,firstGcj.second,0.0,0.0,norm[0].accuracy.coerceIn(1f,99f).toDouble(),0,0.0,0.0,0,0.0,norm[0].alt,0.0,0.0,20))
        addWire(wirePoint(firstGcj.first,firstGcj.second,0.0,0.0,2.0,5,0.0,0.0,0,0.0,norm[0].alt,0.0,0.0,20))
        var prev=norm[0];var cumDist=0.0;var prevSteps=0
        for(i in 1 until norm.size){
            val p=norm[i];val d=SportWorldCrypto.haversineMeters(prev.lat,prev.lng,p.lat,p.lng)
            val dt=max((p.elapsedMs-prev.elapsedMs)/1000.0,0.1)
            cumDist+=d
            val segSpeed=d/dt
            val g=gcj(p.lat,p.lng)
            val bearing=if(p.bearing!=0f)p.bearing.toDouble() else Math.toDegrees(atan2((p.lng-prev.lng)*cos(Math.toRadians(p.lat)),p.lat-prev.lat)).let{if(it<0)it+360 else it}
            val stepDelta=p.steps-prevSteps
            val stepDist=if(stepDelta>0)d/stepDelta else 0.7
            val kmh=if(p.speedMps>0)p.speedMps*3.6 else segSpeed*3.6
            val o=wirePoint(g.first,g.second,segSpeed,kmh,p.accuracy.coerceIn(1f,99f).toDouble(),if(i==norm.size-1)6 else 3,p.elapsedMs/1000.0,cumDist,p.steps,stepDist,p.alt,bearing,segSpeed*0.8,20)
            addWire(o);prev=p;prevSteps=p.steps
        }
        val totalDistance=cumDist
        if(totalDistance<=0.0)throw SwApiException("GPS 轨迹距离为 0，请到空旷处重新跑步")
        val startMs=state.startMs+baseElapsed+gmtOffsetMs
        if(wireModels.size>=2){
            val last=wireModels.last()
            val lastTime=last.optDouble("totalTime",0.0)
            if(lastTime<totalTimeInt-0.5){
                val tail=JSONObject(last.toString()).put("id",wireModels.size).put("totalTime",r2(totalTimeSec,3)).put("validTime",r2(totalTimeSec,3)).put("steps",totalSteps).put("speed",0.0).put("avgSpeed",0.0).put("bdS",0.0).put("type",6)
                addWire(tail)
            }
            wireModels.last().put("type",6)
            for(i in 0 until wireModels.size-1){if(wireModels[i].optInt("type",0)==6)wireModels[i].put("type",3)}
            for(i in 1 until wireModels.size-1){if(wireModels[i].optInt("type",0)==3)wireModels[i].put("id",i)}
        }
        // ids and final steps
        for(i in 0 until wireModels.size){val o=wireModels[i];o.put("id",i);if(i==wireModels.size-1)o.put("steps",totalSteps)}
        val speedBody=buildWindows(wireModels,totalTimeInt,startMs,localRrid,true)
        val obsWin=buildWindows(wireModels,totalTimeInt,startMs,localRrid,false)
        val segs=obsWin.third
        val laps=buildLaps(wireModels,startMs)
        val fiveInner=buildFive(checkpoints)
        val fiveWrapper=if(fiveInner.isEmpty())"" else JSONObject().put("useZip",false).put("fivePointJson",fiveInner).put("runAreaId",-1).put("geoFencesJson","[]").put("freedomShowFence",false).toString()
        val stopMs=startMs+totalTimeInt*1000L
        val disCeil=ceil(totalDistance*100.0)/100.0
        val speed=(r2(totalTimeInt.toDouble()/max(disCeil,1e-9)*50.0/3.0,2)*1024.0).toInt()
        val avgStepFreq=max(1,Math.round(totalSteps.toDouble()/totalTimeInt.toDouble()*60.0).toInt())
        val kcal=officialKcal(weight,totalTimeInt.toDouble(),totalDistance)
        val power=avgPower(weight,totalDistance,totalTimeInt.toDouble())
        var ascent=0.0
        for(i in 1 until wireModels.size){val d=wireModels[i].optDouble("bdA",0.0)-wireModels[i-1].optDouble("bdA",0.0);if(d>0)ascent+=d}
        val startBd=SportWorldCrypto.wgs84ToBd09(firstLat,firstLng)
        val body=JSONObject()
        val vals=linkedMapOf<String,Any?>(
            "sportType" to 1,"policy" to 1,"totalTime" to totalTimeInt,"startTime" to startMs,"stopTime" to stopMs,
            "getPrize" to false,"status" to 0,"uuid" to runUuid,"uid" to uid,"selectedUnid" to selectedUnid,"selRunTime" to totalTimeInt,
            "selDistance" to Math.round(totalDistance).toInt(),"totalDis" to Math.round(totalDistance).toInt(),"speed" to speed,
            "validDis" to Math.round(totalDistance).toInt(),"validTime" to totalTimeInt,"complete" to true,"unCompleteReason" to 0,
            "calorie" to kcal,"totalSteps" to totalSteps,"avgStepFreq" to avgStepFreq,"useMobilityTools" to 0,"faceCheck" to 1,
            "totalAscent" to Math.round(ascent).toInt(),"avgPower" to power,"errorCode" to 0,"geeToken" to "","unauthorized" to 0,
            "themeId" to 0,"goalId" to null,"address" to ""
        )
        vals.forEach{(k,v)->body.put(k,v?:JSONObject.NULL)}
        body.put("allLocJson","").put("speedPerTenSec",speedBody.first).put("stepsPerTenSec",speedBody.second).put("isUpload",false).put("more",false)
            .put("latitude",startBd.first).put("longitude",startBd.second).put("maxRunTime",0).put("minSteps",0)
        if(fiveWrapper.isNotEmpty())body.put("fivePointJson",fiveWrapper)
        val sig=SportWorldCrypto.uploadSignature(vals,false)
        val orig=SportWorldCrypto.originalSign(vals,false)
        body.put("signature",sig).put("originalSign",orig)
        val wireJson=wire.toString()
        return SwBuilt(body,runUuid,startMs,totalTimeInt,totalDistance,totalSteps,localRrid,fiveInner,wireJson,segs.toString(),obsWin.first.toString(),obsWin.second.toString(),laps.toString())
    }

    fun obsObject(built:SwBuilt,serverRrid:Long,uid:Long):JSONObject{
        val runData=JSONObject().put("allLocJson",built.wireJson).put("useZip",false)
        val fixed=JSONObject().put("fivePointJson",built.fiveInner).put("freedomShowFence",false).put("geoFencesJson","[]").put("runAreaId",-1).put("useZip",false)
        fun gz(s:String)=SportWorldCrypto.gzipBase64(s)
        return JSONObject().put("rrid",gz(serverRrid.toString())).put("uuid",gz(built.uuid)).put("uid",gz(uid.toString()))
            .put("run_data",gz(runData.toString())).put("fixed_point_json",gz(fixed.toString()))
            .put("segment_json",gz(built.segmentJson)).put("speed_json",gz(built.speedJson)).put("step_freq_json",gz(built.stepJson))
            .put("laps_json",gz(built.lapsJson)).put("runFaceCheck",gz("")).put("extension_json",gz(""))
    }
    fun obsKeys(startMs:Long,rrid:Long,uuid:String):List<String>{
        val f=SimpleDateFormat("yyyyMMddHH",Locale.US).apply{timeZone=TimeZone.getTimeZone("Asia/Shanghai")}
        return listOf("run_data/${f.format(Date(startMs))}/${uuid}.json","run_data/${rrid/1000000}/${rrid}.json")
    }
    private fun put(url:String,data:ByteArray):Int{
        val c=URL(url).openConnection() as HttpURLConnection
        c.requestMethod="PUT";c.connectTimeout=20000;c.readTimeout=60000;c.doOutput=true
        c.setRequestProperty("Content-Type","application/json")
        c.outputStream.use{it.write(data)}
        val code=c.responseCode;c.disconnect();return code
    }
    @Throws(SwApiException::class)
    fun upload(client:SwClient,built:SwBuilt,uid:Long):SwUploadResult{
        val runes=built.startTime.toString()+uid.toString()
        val runef=built.uuid+built.startTime.toString()
        val j=client.saveRecord(built.body,runes,runef)
        val d=j.optJSONObject("data")
        val rid=(j.opt("rrid")?:d?.opt("rrid"))?.toString()?.toLongOrNull()?:throw SwApiException("运动世界未返回记录编号")
        val keys=obsKeys(built.startTime,rid,built.uuid)
        val payload=obsObject(built,rid,uid).toString().toByteArray(Charsets.UTF_8)
        var uploaded=0
        for(k in keys){val url=client.obsSignedUrl(k,"Put");val code=runCatching{put(url,payload)}.getOrNull();if(code!=null&&code in 200..299)uploaded++}
        return SwUploadResult(rid,uploaded,keys.size,if(uploaded==keys.size)"记录 $rid 已提交，轨迹已上传" else "记录 $rid 已提交，轨迹上传 $uploaded/${keys.size}")
    }
}
