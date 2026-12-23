package edu.hbpu.hub

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.Locale
import java.util.UUID

data class SwSession(
    val uid:Long,val token:String,val unid:String,val name:String,val weight:Double,
    val username:String,val deviceId:String,val installTime:Long,val platform:String
)
data class SwPoint(val name:String,val lat:Double,val lng:Double,val gcjLat:Double,val gcjLng:Double,val radius:Double,val fixed:Boolean)
data class SwPolicy(
    val open:Boolean,val dayGoal:Double,val minM:Int,val maxM:Int,val speedTop:Double,val speedBottom:Double,
    val stepTop:Int,val stepBottom:Int,val validTime:List<String>,val face:Boolean,val closeMsg:String,
    val runMode:Int,val runAreas:List<String>
)
class SwApiException(message:String,val sessionExpired:Boolean=false,val code:String=""):Exception(message)

class SwClient(val device:SwDevice,var uid:Long=-1,var token:String="",var unid:String="0",var name:String="",var weight:Double=68.0){
    private val env=SportWorldCrypto.EnvelopeSession()
    private val host="https://run.gxapp.iydsj.com"
    private data class Resp(val status:Int,val text:String)

    private fun request(path:String,body:JSONObject?,extraHeaders:Map<String,String> = emptyMap(),allowGet:String?=null):JSONObject{
        val ts=SportWorldCrypto.nowMs()
        val headerPlain=SportWorldCrypto.buildHeader(device,uid,token,ts)
        val headerEnv=SportWorldCrypto.buildEnvelope(env,headerPlain,"observed",ts)
        val bodyPlain=if(body==null)"{}" else body.toString()
        val bodyEnv=SportWorldCrypto.buildEnvelope(env,bodyPlain,"insert",headerEnv.tsMs+1)
        val conn=(URL(host+path).openConnection() as HttpURLConnection)
        conn.requestMethod="POST";conn.connectTimeout=20000;conn.readTimeout=30000;conn.doOutput=true;conn.instanceFollowRedirects=false
        conn.setRequestProperty("Content-Type","application/json; charset=utf-8")
        conn.setRequestProperty("User-Agent",if(device.platform=="android")SportWorldCrypto.UA_ANDROID else SportWorldCrypto.UA_IOS)
        conn.setRequestProperty("appVersion",if(device.platform=="android")SportWorldCrypto.ANDROID_APP_VERSION else SportWorldCrypto.IOS_APP_VERSION)
        conn.setRequestProperty("headerSign",headerEnv.json)
        extraHeaders.forEach{conn.setRequestProperty(it.key,it.value)}
        conn.outputStream.use{it.write(bodyEnv.json.toByteArray(Charsets.UTF_8))}
        val code=conn.responseCode
        val stream=if(code in 200..299)conn.inputStream else conn.errorStream
        val text=stream?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}.orEmpty()
        conn.disconnect()
        val key=SportWorldCrypto.derivePaesKey(bodyEnv.keyData[0],bodyEnv.keyData[1],bodyEnv.keyData[2],bodyEnv.keyData[3])
        val json=try{SportWorldCrypto.decryptResponse(text,key)}catch(e:Exception){
            if(code==401||code==403)throw SwApiException("登录已失效，请重新登录",true,"$code")
            throw SwApiException("运动世界响应解析失败：${e.message?:"未知错误"}（HTTP $code）")
        }
        if(code==401||code==403)throw SwApiException("登录已失效，请重新登录",true,"$code")
        return json
    }
    private fun rawError(json:JSONObject):Pair<String,String?>{
        val msg=(json.optString("message").ifBlank{json.optString("msg")})
        val err=json.opt("error")
        val errStr=err?.toString()?.trim().orEmpty()
        val errNum=errStr.toIntOrNull()
        val bad=when{
            errNum!=null->errNum!=0&&errNum!=10000
            errStr.isNotEmpty()->true
            else->false
        }
        return msg to (if(bad)errStr else null)
    }
    private fun check(json:JSONObject):JSONObject{
        val (msg,err)=rawError(json)
        if(err!=null){
            val expired=err=="401"||err=="403"||msg.contains("Unauthorized",true)||msg.contains("登录失效",true)
            throw SwApiException(msg.ifBlank{"运动世界返回错误（$err）"},expired,err)
        }
        return json
    }
    private fun call(path:String,body:JSONObject?,extra:Map<String,String> = emptyMap()):JSONObject=check(request(path,body,extra))
    private fun callRaw(path:String,body:JSONObject?,extra:Map<String,String> = emptyMap()):JSONObject=request(path,body,extra)

    fun checkGeeUse(username:String,uuid:String):Boolean{
        val j=callRaw("/api/v65/security/checkGeeUse",JSONObject().put("username",username.trim()).put("uuid",uuid).put("unid",0).put("type",2))
        val d=j.opt("data")
        return d==true||d=="true"
    }
    fun geeValidate(username:String,uuid:String,p:Map<String,String>){
        val user=username.trim()
        val body=JSONObject().put("lotNumber",p["lot_number"].orEmpty()).put("captchaOutput",p["captcha_output"].orEmpty())
            .put("passToken",p["pass_token"].orEmpty()).put("genTime",p["gen_time"].orEmpty())
            .put("isOffline",false).put("osType",0).put("businessType",0).put("uuid",uuid).put("username",user)
        val j=call("/api/v70270/security/geevalidate",body)
        val err=j.opt("error")?.toString()?.toIntOrNull()
        if(err!=null&&err!=10000)throw SwApiException("人机验证未通过")
    }
    fun login(username:String,password:String,uuid:String,loginType:Int=1):SwSession{
        val user=username.trim()
        val auth=Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8))
        val body=JSONObject().put("loginType",loginType).put("device_model",device.deviceName)
            .put("os_version",device.osVersion).put("username",user).put("uuid",uuid)
        val j=call("/api/v70100/login",body,mapOf("Authorization" to "Basic $auth"))
        val data=j.optJSONObject("data")
        fun pick(k:String):Any?=j.opt(k)?.takeIf{it!=JSONObject.NULL}?:data?.opt(k)
        uid=pick("uid")?.toString()?.toLongOrNull()?:throw SwApiException("登录响应缺少 uid")
        token=pick("token")?.toString().orEmpty()
        unid=pick("unid")?.toString().orEmpty().ifBlank{"0"}
        name=pick("name")?.toString().orEmpty()
        weight=pick("weight")?.toString()?.toDoubleOrNull()?:68.0
        if(uid<1||token.isBlank())throw SwApiException("登录响应缺少 uid/token")
        return SwSession(uid,token,unid,name,weight,user,device.deviceId,device.appInstallTime,device.platform)
    }
    fun logout():Boolean{
        for(path in listOf("/api/v6/user/logout","/api/v61300/user/userLogout")){
            try{
                val j=callRaw(path,JSONObject())
                val err=j.opt("error")?.toString()?.toIntOrNull()
                if(err==10000)return true
            }catch(_:Exception){}
        }
        return false
    }
    fun gmtOffsetMs():Long{
        return try{
            val j=call("/api/v3/getserver/gmttime",JSONObject())
            var d=j.opt("data")
            if(d is String){d=runCatching{JSONObject(d)}.getOrNull() ?: d}
            val server:Long?=when(d){
                is Number->d.toLong()
                is String->d.toLongOrNull()
                is JSONObject->listOf("gmttime","gmtTime","time","timestamp","serverTime").firstNotNullOfOrNull{d.opt(it)?.toString()?.toLongOrNull()}
                else->null
            }
            if(server==null)0L else (if(server<1_000_000_000_000L)server*1000 else server)-SportWorldCrypto.nowMs()
        }catch(_:Exception){0L}
    }
    fun runModePolicy(runMode:Int=1):JSONObject=call("/api/v70103/runModePolicy",JSONObject().put("runMode",runMode).put("ruleUpdateTime",0).put("geoFenceUpdateTime",0).put("selectUnid",unid.toIntOrNull()?:0).put("operateType",0))
    fun points(latGcj:Double,lngGcj:Double):JSONObject{
        val url=host+"/api/v560/get/1/distance/1"
        val runecIn=String.format(Locale.US,"%d%.6f%.6f%d",uid,lngGcj,latGcj,(SportWorldCrypto.nowMs()/1000)*1000)
        val runec=SportWorldCrypto.buildEnvelope(env,runecIn,"observed").json
        val body=JSONObject().put("sportType",4).put("longitude",lngGcj).put("latitude",latGcj)
            .put("sign",SportWorldCrypto.md5UrlSign(url)).put("uuid",UUID.randomUUID().toString())
            .put("selectedUnid",unid).put("runec",runec)
        return call("/api/v560/get/1/distance/1",body)
    }
    fun saveRecord(body:JSONObject,runes:String,runef:String):JSONObject=call("/api/v70260/runnings/save/record",body,mapOf("appVersion" to if(device.platform=="android")SportWorldCrypto.ANDROID_APP_VERSION else SportWorldCrypto.IOS_APP_VERSION,"runes" to runes,"runef" to runef))
    fun obsSignedUrl(key:String,method:String="Put"):String{
        val j=call("/api/obs/temporary/url",JSONObject().put("bucketName","iydsj-hbase-hot").put("objectKey",key).put("method",method).put("contentType","application/json"))
        var d=j.opt("data")
        if(d is String){
            val ds=d
            d=runCatching{JSONObject(ds)}.getOrNull()?:ds
        }
        if(d is JSONObject){
            var u=d.optString("signedUrl");if(u.isBlank()){val inner=d.opt("data");if(inner is JSONObject)u=inner.optString("signedUrl")}
            if(u.isNotBlank())return u
        }
        throw SwApiException("OBS 签名响应缺少 signedUrl")
    }
    fun records(page:Int=1,size:Int=20):JSONObject{
        val j=call("/api/v70230/runnings/records",JSONObject().put("pageNum",page).put("pageSize",size))
        val d=j.opt("data")
        if(d is JSONArray)return JSONObject().put("data",d)
        return j
    }

    companion object{
        fun parsePolicy(j:JSONObject):SwPolicy{
            val d=j.optJSONObject("data")?:JSONObject()
            val rr=d.optJSONObject("runRuleModel")?:JSONObject()
            val fc=d.optJSONObject("runFaceCheckConfigDTO")?:JSONObject()
            val valid=rr.optJSONArray("validTime")?.let{arr->buildList{for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;val s=o.optString("start");val e=o.optString("end");if(s.isNotBlank()||e.isNotBlank())add("$s~$e")}}}?:emptyList()
            val areas=d.optJSONArray("runAreaModels")?.let{arr->buildList{for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;val n=o.optString("name");if(n.isNotBlank())add(n)}}}?:emptyList()
            val policyOpen=when(val p=d.opt("policy")){is Number->p.toInt()==1;is String->p=="1";else->d.optBoolean("open",false)}
            return SwPolicy(policyOpen,d.optDouble("dayGoal",0.0),rr.optInt("minDistance",0),rr.optInt("maxDistance",0),rr.optDouble("speedTop",0.0),rr.optDouble("speedBottom",0.0),rr.optInt("stepTop",0),rr.optInt("stepBottom",0),valid,fc.optBoolean("enable",false),d.optString("closeMsg").ifBlank{d.optString("message")},d.optInt("runMode",0),areas)
        }
        fun parsePoints(j:JSONObject):List<SwPoint>{
            val d=j.opt("data")
            val arr=when(d){
                is JSONArray->d
                is JSONObject->d.optJSONArray("pointsResModels")?:d.optJSONArray("points")?:d.optJSONArray("mustPoints")?:JSONArray()
                else->JSONArray()
            }
            val out=mutableListOf<SwPoint>()
            for(i in 0 until arr.length()){
                val o=arr.optJSONObject(i)?:continue
                val name=o.optString("pointName").ifBlank{o.optString("name")}
                var glat=o.optDouble("glat",0.0);var glon=o.optDouble("glon",0.0)
                val bdLat=o.optDouble("lat",o.optDouble("latitude",0.0));val bdLng=o.optDouble("lon",o.optDouble("lng",o.optDouble("longitude",0.0)))
                if(glat==0.0||glon==0.0){
                    if(bdLat==0.0&&bdLng==0.0)continue
                    val g=SportWorldCrypto.bd09ToGcj02(bdLat,bdLng);glat=g.first;glon=g.second
                }
                val w=SportWorldCrypto.gcj02ToWgs84(glat,glon)
                val range=o.optDouble("range",o.optDouble("radius",50.0)).let{if(it>0.0)it else 50.0}
                out.add(SwPoint(name,w.first,w.second,glat,glon,range,o.optBoolean("isFixed",false)))
            }
            return out
        }
    }
}
