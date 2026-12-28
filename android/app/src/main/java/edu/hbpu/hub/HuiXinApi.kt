package edu.hbpu.hub

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale

data class HxSession(
    val accessToken:String,val tokenType:String="bearer",val refreshToken:String="",
    val sno:String,val name:String,val expiresAt:Long,val username:String
)
data class HxRoom(
    val feeitemid:String="221",val campusId:String,val campusName:String,val buildingId:String,
    val buildingName:String,val roomId:String,val roomName:String,val pricePerKwh:Double=0.55,val sno:String=""
)
data class HxOption(val name:String,val value:String)
data class HxReading(
    val surplusKwh:Double,val totalKwh:Double?,val balanceRmb:Double,val roomLabel:String,
    val campusLabel:String,val buildingLabel:String,val roomLabelRaw:String,val timestamp:Long
)
data class HxQueryResult(val reading:HxReading,val session:HxSession)
data class HxSelectResult(val options:List<HxOption>,val session:HxSession)
class HxException(message:String,val sessionExpired:Boolean=false):Exception(message)

object HuiXinParser {
    data class SceneEntry(val id:String,val label:String)
    fun parseSceneInfo(raw:String):Map<String,SceneEntry>{
        val out=linkedMapOf<String,SceneEntry>()
        raw.split(";").forEach{part->
            val seg=part.trim();if(seg.isEmpty()||!seg.contains(":"))return@forEach
            val k=seg.substringBefore(":").trim();val v=seg.substringAfter(":", "")
            val id=v.substringBefore("#$#").trim();val label=if(v.contains("#$#"))v.substringAfter("#$#").trim() else id
            if(k.isNotEmpty()&&id.isNotEmpty())out[k]=SceneEntry(id,label)
        }
        return out
    }
    fun parsePrice(remark:String,fallback:Double=0.55):Double{
        val m=Regex("([0-9]+(?:\\.[0-9]+)?)\\s*元\\s*/\\s*度").find(remark)?:Regex("([0-9]+(?:\\.[0-9]+)?)\\s*元/度").find(remark)
        return m?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf{it>0}?:fallback
    }
    fun optDouble(v:Any?):Double?=when(v){
        is Number->v.toDouble()
        is String->Regex("-?[0-9]+(?:\\.[0-9]+)?").find(v.replace(",",""))?.value?.toDoubleOrNull()
        else->null
    }
    fun parseOptions(j:JSONObject):List<HxOption>{
        val map=j.optJSONObject("map")
        val data=when(val d=map?.opt("data")?:j.opt("data")){
            is JSONArray->d
            is JSONObject->d.optJSONArray("list")?:d.optJSONArray("data")?:JSONArray()
            else->JSONArray()
        }
        val out=mutableListOf<HxOption>()
        for(i in 0 until data.length()){
            val o=data.optJSONObject(i)?:continue
            val name=o.optString("name").ifBlank{o.optString("label")}
            val value=o.opt("value")?.toString().orEmpty()
            if(name.isNotBlank()&&value.isNotBlank())out.add(HxOption(name,value))
        }
        return out
    }
    fun parseReading(j:JSONObject,room:HxRoom,now:Long=System.currentTimeMillis()):HxReading{
        val map=j.optJSONObject("map")?:throw HxException("电费响应缺少 map")
        val show=map.optJSONObject("showData")?:JSONObject()
        val surplus=optDouble(show.opt("当前剩余电量")?:map.opt("surplusCharge"))?:throw HxException("响应缺少剩余电量")
        val total=optDouble(show.opt("电表总用电量")?:map.opt("totalCharge"))
        val info=map.optJSONObject("data")?:JSONObject()
        val campus=info.optString("campus").ifBlank{room.campusName}
        val building=info.optString("building").ifBlank{room.buildingName}
        val roomRaw=info.optString("room").ifBlank{room.roomName}
        val label=listOf(building,roomRaw).filter{it.isNotBlank()}.joinToString(" ")
        return HxReading(surplus,total,surplus*room.pricePerKwh,label.ifBlank{room.roomName},campus,building,roomRaw,now)
    }
}

object HuiXinApi {
    private const val BASE="https://ecard.hbpu.edu.cn"
    private const val LOGIN="/berserker-auth/oauth/token"
    private const val THIRD="/charge/feeitem/getThirdData"
    private const val SINGLE="/charge/feeitem/singleFeeitem"
    private const val LOGIN_BASIC="Basic bW9iaWxlX3NlcnZpY2VfcGxhdGZvcm06bW9iaWxlX3NlcnZpY2VfcGxhdGZvcm1fc2VjcmV0"
    private const val QUERY_BASIC="Basic Y2hhcmdlOmNoYXJnZV9zZWNyZXQ="
    private const val FEEITEM="221"
    private const val UA="Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0 Mobile Safari/537.36"
    private data class Resp(val code:Int,val text:String,val json:JSONObject?)

    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    private fun encodeForm(f:Map<String,String>)=f.entries.joinToString("&"){enc(it.key)+"="+enc(it.value)}
    private fun call(url:String,method:String,form:Map<String,String>?,headers:Map<String,String>):Resp{
        val c=URL(url).openConnection() as HttpURLConnection
        c.requestMethod=method;c.connectTimeout=15000;c.readTimeout=25000;c.instanceFollowRedirects=false
        headers.forEach{c.setRequestProperty(it.key,it.value)}
        if(form!=null){c.doOutput=true;c.outputStream.use{it.write(encodeForm(form).toByteArray(Charsets.UTF_8))}}
        val code=c.responseCode;val s=if(code in 200..299)c.inputStream else c.errorStream
        val text=s?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}.orEmpty();c.disconnect()
        val json=runCatching{JSONObject(text)}.getOrNull()
        return Resp(code,text,json)
    }
    private fun message(r:Resp):String{
        val j=r.json
        val msg=j?.optString("message").orEmpty().ifBlank{j?.optString("msg").orEmpty()}
        return msg.ifBlank{"请求失败（HTTP ${r.code}）"}
    }
    private fun isAuthError(r:Resp):Boolean{
        if(r.code==401||r.code==403)return true
        val j=r.json?:return false
        val code=j.opt("code")?.toString().orEmpty()
        val msg=j.optString("message")+j.optString("msg")
        return code=="401"||msg.contains("登录")||msg.contains("token",true)||msg.contains("令牌")||msg.contains("其他设备")
    }
    private fun loginHeaders()=mapOf("Content-Type" to "application/x-www-form-urlencoded","Authorization" to LOGIN_BASIC,"User-Agent" to UA)
    private fun chargeHeaders(s:HxSession,form:Boolean)=linkedMapOf<String,String>().apply{
        put("Authorization",QUERY_BASIC);put("synjones-auth","${s.tokenType} ${s.accessToken}");put("Origin",BASE);put("Referer","$BASE/charge-app/");put("User-Agent",UA)
        if(form)put("Content-Type","application/x-www-form-urlencoded")
    }

    fun login(username:String,password:String):HxSession{
        val u=username.trim();if(u.isEmpty()||password.isEmpty())throw HxException("请输入学号和慧新易校密码")
        val body=mapOf("username" to u,"password" to password,"grant_type" to "password","scope" to "all","loginFrom" to "app","logintype" to "sno","synAccessSource" to "app")
        val r=call(BASE+LOGIN,"POST",body,loginHeaders());val j=r.json?:throw HxException(message(r))
        val token=j.optString("access_token");if(token.isBlank())throw HxException(message(r))
        val expires=j.opt("expires_in")?.toString()?.toLongOrNull()?:864000L
        return HxSession(token,j.optString("token_type").ifBlank{"bearer"},j.optString("refresh_token"),
            j.optString("sno").ifBlank{u},j.optString("name"),System.currentTimeMillis()+expires*1000L,u)
    }
    fun refresh(s:HxSession):HxSession?{
        if(s.refreshToken.isBlank())return null
        val body=mapOf("refresh_token" to s.refreshToken,"grant_type" to "refresh_token","scope" to "all","loginFrom" to "app","logintype" to "sno","synAccessSource" to "app")
        val r=runCatching{call(BASE+LOGIN,"POST",body,loginHeaders())}.getOrNull()?:return null
        val j=r.json?:return null;val token=j.optString("access_token");if(token.isBlank())return null
        val expires=j.opt("expires_in")?.toString()?.toLongOrNull()?:864000L
        return s.copy(accessToken=token,tokenType=j.optString("token_type").ifBlank{s.tokenType},refreshToken=j.optString("refresh_token").ifBlank{s.refreshToken},expiresAt=System.currentTimeMillis()+expires*1000L)
    }
    private fun authCall(s:HxSession,path:String,form:Map<String,String>,method:String="POST"):Pair<Resp,HxSession>{
        var cur=s
        if(cur.expiresAt-System.currentTimeMillis()<60_000){cur=refresh(cur)?:throw HxException("登录已失效，请重新登录",true)}
        var r=call(BASE+path,method,if(method=="GET")null else form,chargeHeaders(cur,method!="GET"))
        if(isAuthError(r)){val ns=refresh(cur)?:throw HxException("登录已失效，请重新登录",true);cur=ns;r=call(BASE+path,method,if(method=="GET")null else form,chargeHeaders(cur,method!="GET"))}
        if(isAuthError(r))throw HxException("登录已失效，请重新登录",true)
        return r to cur
    }
    private fun codeOk(r:Resp):Boolean=when(r.json?.opt("code")?.toString()){"200","0","0000"->true;null->r.code in 200..299;else->false}
    private fun queryUrl():String= BASE+THIRD

    fun discoverRoom(s:HxSession):Pair<HxRoom?,HxSession>{
        val r0=call(BASE+SINGLE+"?feeitemid=$FEEITEM","GET",null,chargeHeaders(s,false))
        if(isAuthError(r0)){val ns=refresh(s)?:throw HxException("登录已失效，请重新登录",true);return discoverRoom(ns)}
        val j=r0.json?:return null to s
        val scene=j.optString("sceneinfo").ifBlank{j.optJSONObject("data")?.optString("sceneinfo").orEmpty()}
        val entries=HuiXinParser.parseSceneInfo(scene)
        val campus=entries["campus"]?:return null to s
        val building=entries["building"]?:return null to s
        val room=entries["room"]?:return null to s
        val remark=j.optJSONObject("feeitem")?.optString("remark").orEmpty().ifBlank{j.optString("remark")}
        return HxRoom(FEEITEM,campus.id,campus.label,building.id,building.label,room.id,room.label,HuiXinParser.parsePrice(remark),s.sno) to s
    }
    fun select(s:HxSession,level:Int,campus:String?=null,building:String?=null):HxSelectResult{
        fun doSelect(fields:Map<String,String>):Pair<Resp,HxSession>{
            val f=linkedMapOf("feeitemid" to FEEITEM,"type" to "select","level" to level.toString())
            f.putAll(fields)
            return authCall(s,THIRD,f)
        }
        val primary=linkedMapOf<String,String>()
        if(campus!=null)primary["campus"]=campus
        if(building!=null)primary["building"]=building
        var (resp,ns)=doSelect(primary)
        var opts=if(codeOk(resp))HuiXinParser.parseOptions(resp.json?:JSONObject()) else emptyList()
        if(opts.isEmpty()&&(campus!=null||building!=null)){
            val alt=linkedMapOf<String,String>()
            if(campus!=null){alt["xiaoqu_id"]=campus}
            if(building!=null){alt["loudong_id"]=building}
            val second=doSelect(alt);if(codeOk(second.first)){val o=HuiXinParser.parseOptions(second.first.json?:JSONObject());if(o.isNotEmpty()){opts=o;ns=second.second}}
        }
        if(opts.isEmpty()&&!codeOk(resp))throw HxException(message(resp).ifBlank{"读取宿舍列表失败"})
        return HxSelectResult(opts,ns)
    }
    fun query(s:HxSession,room:HxRoom):HxQueryResult{
        val f=mapOf("feeitemid" to room.feeitemid,"type" to "IEC","level" to "3","campus" to room.campusId,"building" to room.buildingId,"room" to room.roomId)
        val (r,ns)=authCall(s,THIRD,f)
        if(!codeOk(r)){val msg=message(r);if(msg.contains("其他设备")||msg.contains("登录"))throw HxException("登录已失效，请重新登录",true);throw HxException(msg)}
        val reading=HuiXinParser.parseReading(r.json?:JSONObject(),room)
        return HxQueryResult(reading,ns)
    }
}
