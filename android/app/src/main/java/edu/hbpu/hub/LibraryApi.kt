package edu.hbpu.hub

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

data class LibSession(val token:String,val cookie:String,val accNo:String,val name:String,val logonName:String)
data class LibRoom(val id:Long,val name:String,val path:String,val total:Int,val remain:Int)
data class LibTimeRange(val start:String,val end:String)
data class LibOccupied(val start:String,val end:String,val status:Int)
data class LibRule(val minMinutes:Int=30,val maxMinutes:Int=240,val interval:Int=30)
data class LibSeat(
    val devId:Long,val devName:String,val labName:String,val roomName:String,
    val openStart:String,val openEnd:String,val openTimes:List<LibTimeRange>,
    val rule:LibRule,val occupied:List<LibOccupied>,val devProp:Int
)
class LibException(message:String,val code:Int?=null):Exception(message)

object LibTime {
    fun parseClock(value:String):Int?{
        val p=value.trim().split(":");if(p.size<2)return null
        val h=p[0].toIntOrNull()?:return null;val m=p[1].toIntOrNull()?:return null
        if(h !in 0..23||m !in 0..59)return null;return h*60+m
    }
    fun formatClock(minutes:Int):String="%02d:%02d".format(Locale.US,minutes/60,minutes%60)
    fun parseDateTime(value:String):LocalDateTime?{
        val text=value.trim().replace('/','-')
        for(pattern in listOf("yyyy-MM-dd HH:mm:ss","yyyy-MM-dd HH:mm","yyyy-MM-dd'T'HH:mm:ss")){
            runCatching{return LocalDateTime.parse(text,DateTimeFormatter.ofPattern(pattern))}
        }
        return null
    }
    fun overlap(aStart:Int,aEnd:Int,bStart:Int,bEnd:Int)=aStart<bEnd&&aEnd>bStart
}

object LibraryApi {
    private const val BASE="http://zwyd.hbpu.edu.cn/ic-web"
    private const val STATIC_TOKEN="ad338b8180c549099d855002f3a78e16"
    private const val UA="Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    private fun queryString(q:List<Pair<String,String>>)=q.joinToString("&"){enc(it.first)+"="+enc(it.second)}

    private fun request(method:String,path:String,params:List<Pair<String,String>>,body:JSONObject?,session:LibSession?,useStatic:Boolean=false):JSONObject{
        val urlText=BASE+path+(if(params.isEmpty())"" else "?"+queryString(params))
        val c=URL(urlText).openConnection() as HttpURLConnection
        c.requestMethod=method;c.connectTimeout=15000;c.readTimeout=25000;c.instanceFollowRedirects=false
        val token=session?.token.orEmpty().ifBlank{if(useStatic)STATIC_TOKEN else ""}
        c.setRequestProperty("token",token);c.setRequestProperty("lan","1")
        c.setRequestProperty("Accept","application/json, text/plain, */*")
        c.setRequestProperty("Origin","http://zwyd.hbpu.edu.cn")
        c.setRequestProperty("Referer","http://zwyd.hbpu.edu.cn/")
        c.setRequestProperty("User-Agent",UA)
        if(!session?.cookie.isNullOrBlank())c.setRequestProperty("Cookie",session!!.cookie)
        if(body!=null){c.doOutput=true;c.setRequestProperty("Content-Type","application/json;charset=UTF-8")}
        if(body!=null)c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
        val code=c.responseCode;val stream=if(code in 200..299)c.inputStream else c.errorStream
        val text=stream?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}.orEmpty();c.disconnect()
        val json=runCatching{JSONObject(text)}.getOrNull()?:throw LibException("图书馆系统返回异常（HTTP $code）")
        val result=json.optInt("code",-1)
        if(result!=0){val msg=json.optString("message").ifBlank{"图书馆系统请求失败（$result）"};throw LibException(msg,result)}
        return json
    }
    fun seatMenu(session:LibSession?,useStatic:Boolean=false):JSONObject=request("GET","/seatMenu",emptyList(),null,session,useStatic)
    fun area(session:LibSession,roomId:Long,date:LocalDate):JSONObject{
        val d=date.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        return request("GET","/reserve/areaInfo",listOf("roomIds" to roomId.toString(),"resvDates" to d,"sysKind" to "8"),null,session)
    }
    fun seatDetail(session:LibSession,devId:Long,date:LocalDate):JSONObject{
        val d=date.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        return request("GET","/reserve/areaInfo",listOf("devIds" to devId.toString(),"resvDates" to d,"sysKind" to "8"),null,session)
    }
    fun userInfo(cookie:String):JSONObject=request("GET","/auth/userInfo",emptyList(),null,LibSession("",cookie,"","",""))
    fun reserve(session:LibSession,devId:Long,date:LocalDate,start:String,end:String):String{
        val begin="$date $start:00";val finish="$date $end:00"
        val body=JSONObject().put("sysKind",8).put("appAccNo",session.accNo).put("memberKind",1)
            .put("resvMember",JSONArray().put(session.accNo)).put("resvBeginTime",begin).put("resvEndTime",finish)
            .put("testName","").put("captcha","").put("resvProperty",0).put("resvDev",JSONArray().put(devId)).put("memo","")
        return request("POST","/reserve",emptyList(),body,session).optString("message").ifBlank{"预约成功"}
    }
}

object LibParser {
    private fun text(o:JSONObject,key:String):String=if(o.has(key)&&!o.isNull(key))o.optString(key).trim() else ""
    fun parseUserInfo(raw:String,cookie:String):LibSession?{
        val obj=runCatching{JSONObject(raw)}.getOrNull()?:return null
        val d=obj.optJSONObject("data")?:obj
        val token=d.optString("token")
        return LibSession(token,cookie,d.optString("accNo").ifBlank{d.optString("accno")},d.optString("trueName").ifBlank{d.optString("name")},d.optString("logonName").ifBlank{d.optString("loginName")})
    }
    fun parseUserInfoResponse(session:LibSession,envelope:JSONObject):LibSession{
        val d=envelope.optJSONObject("data")?:return session
        val token=d.optString("token").ifBlank{session.token}
        return session.copy(token=token,accNo=d.optString("accNo").ifBlank{session.accNo},name=d.optString("trueName").ifBlank{session.name},logonName=d.optString("logonName").ifBlank{session.logonName})
    }
    private fun walkRooms(node:JSONObject,parents:List<String>,out:MutableList<LibRoom>){
        val name=text(node,"name").ifBlank{"未命名"}
        val children=node.optJSONArray("children");val total=node.optInt("totalCount",0)
        if(children!=null&&children.length()>0){
            for(i in 0 until children.length())children.optJSONObject(i)?.let{walkRooms(it,parents+name,out)}
        }else if(total>0){
            val id=node.optLong("id",0L).let{if(it!=0L)it else node.optLong("kindId",0L)}
            if(id!=0L)out.add(LibRoom(id,name,(parents+name).joinToString(" / "),total,node.optInt("remainCount",0)))
        }
    }
    fun parseRooms(envelope:JSONObject):List<LibRoom>{
        val out=mutableListOf<LibRoom>();val data=envelope.opt("data")
        val arr=when(data){is JSONArray->data;is JSONObject->JSONArray().put(data);else->JSONArray()}
        for(i in 0 until arr.length())arr.optJSONObject(i)?.let{walkRooms(it,emptyList(),out)}
        return out
    }
    private fun parseRange(o:JSONObject):LibTimeRange?{
        val s=text(o,"openStartTime").ifBlank{text(o,"startTime")}
        val e=text(o,"openEndTime").ifBlank{text(o,"endTime")}
        return if(s.isNotBlank()&&e.isNotBlank())LibTimeRange(s,e) else null
    }
    private fun parseRule(o:JSONObject?):LibRule{
        if(o==null)return LibRule()
        val min=o.optInt("minResvTime",30).let{if(it>0)it else 30}
        val max=o.optInt("maxResvTime",240).let{if(it>0)it else 240}
        val iv=o.optInt("timeInterval",30).let{if(it>0)it else 30}
        return LibRule(min,max,iv)
    }
    private fun parseSeat(o:JSONObject):LibSeat?{
        val id=o.optLong("devId",0L).let{if(it!=0L)it else o.optLong("id",0L)}
        if(id==0L)return null
        val times=mutableListOf<LibTimeRange>();o.optJSONArray("openTimes")?.let{a->for(i in 0 until a.length())a.optJSONObject(i)?.let{parseRange(it)?.let{times.add(it)}}}
        val occ=mutableListOf<LibOccupied>();o.optJSONArray("resvInfo")?.let{a->for(i in 0 until a.length()){val x=a.optJSONObject(i)?:continue;val s=text(x,"startTime");val e=text(x,"endTime");if(s.isNotBlank()&&e.isNotBlank())occ.add(LibOccupied(s,e,x.optInt("resvStatus",0)))}}
        val openStart=text(o,"openStart").ifBlank{times.firstOrNull()?.start.orEmpty()}.ifBlank{"07:00"}
        val openEnd=text(o,"openEnd").ifBlank{times.lastOrNull()?.end.orEmpty()}.ifBlank{"22:00"}
        return LibSeat(id,text(o,"devName").ifBlank{"座位 $id"},text(o,"labName").ifBlank{text(o,"lab")},text(o,"roomName").ifBlank{text(o,"room")},openStart,openEnd,times,parseRule(o.optJSONObject("resvRule")),occ,o.optInt("devProp",0))
    }
    fun parseSeats(envelope:JSONObject):List<LibSeat>{
        val out=mutableListOf<LibSeat>();val data=envelope.opt("data")
        val arr=when(data){is JSONArray->data;is JSONObject->data.optJSONArray("items")?:data.optJSONArray("data")?:JSONArray();else->JSONArray()}
        for(i in 0 until arr.length())arr.optJSONObject(i)?.let{parseSeat(it)?.let{out.add(it)}}
        return out
    }
    fun parseSeatDetail(envelope:JSONObject):LibSeat?=parseSeats(envelope).firstOrNull()
}
