package edu.hbpu.hub

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 志愿汇（com.zzw.october）本地直连接口；账号只保存在本机，不经过第三方服务器。 */
object ZhiyuanhuiApi {
    data class Session(val authorization:String,val userId:String,val platformId:String="3",val username:String="")
    data class Profile(
        val name:String,val nickname:String,val mobile:String,val region:String,
        val hoursTotal:Double,val hoursSystem:Double,val hoursHistory:Double,val training:Double,
        val points:Double,val ranking:String
    )
    data class Activity(
        val id:String,val title:String,val dept:String,val address:String,
        val startMillis:Long?,val endMillis:Long?,val hours:Double,val status:String
    )
    data class Record(val id:String,val title:String,val dept:String,val hours:Double,val dateMillis:Long?)
    data class SignState(val operation:String,val cardActivityId:String,val signTime:String)
    data class Position(val lat:Double,val lng:Double,val radius:Double,val address:String)
    data class SignActivity(
        val id:String,val title:String,val status:Int,val faceRequired:Boolean,
        val positions:List<Position>,val startMillis:Long?,val endMillis:Long?,val address:String
    )
    class ApiException(message:String,val sessionExpired:Boolean=false,val code:String=""):Exception(message)

    private const val MAPI="https://mapi.zyh365.com/ogapi/"
    private const val OGAPI="https://ogmapi.zyh365.com/api/"
    private const val H5="https://appapi.zyh365.com/common/api-public?app_id=h5"
    private const val ACCESS_KEY="92ae62f25d4d4ac8a58d58e2476a4e5b"
    private const val UA="okhttp/3.12.0"
    private data class Resp(val status:Int,val headers:Map<String,String>,val text:String,val json:JSONObject?)

    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    private fun form(fields:Map<String,String>)=fields.entries.joinToString("&"){enc(it.key)+"="+enc(it.value)}
    private fun post(url:String,fields:Map<String,String>,headers:Map<String,String>):Resp{
        val conn=URL(url).openConnection() as HttpURLConnection
        conn.requestMethod="POST";conn.connectTimeout=8000;conn.readTimeout=10000
        conn.doOutput=true;conn.instanceFollowRedirects=false
        conn.useCaches=false
        conn.setRequestProperty("Connection","close")
        headers.forEach{conn.setRequestProperty(it.key,it.value)}
        conn.outputStream.use{it.write(form(fields).toByteArray(Charsets.UTF_8))}
        val code=conn.responseCode
        val stream=if(code in 200..299)conn.inputStream else conn.errorStream
        val text=stream?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}.orEmpty()
        val hdr=linkedMapOf<String,String>()
        conn.headerFields.forEach{(k,v)->if(!k.isNullOrBlank()&&v.isNotEmpty())hdr[k.lowercase(Locale.US)]=v.joinToString(", ")}
        conn.disconnect()
        val json=runCatching{JSONObject(text)}.getOrNull()
        return Resp(code,hdr,text,json)
    }
    private fun authHeaders(s:Session,platformOverride:String?=null,tokenHeader:Boolean=false):Map<String,String>{
        val h=linkedMapOf(
            "User-Agent" to UA,"Accept" to "application/json","Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
            "Authorization" to s.authorization,"User-Id" to s.userId,"Platform-Id" to (platformOverride?:s.platformId)
        )
        if(tokenHeader)h["token"]=s.authorization
        return h
    }
    private fun check(resp:Resp):JSONObject{
        val j=resp.json?:throw ApiException("志愿汇响应无法解析")
        val code=j.optString("errCode",j.optString("code",""))
        val msg=j.optString("message",j.optString("msg",j.optString("errMsg",""))).trim()
        if(resp.status==401||resp.status==403||code=="401"||code=="E5000"||code=="0602")
            throw ApiException(msg.ifBlank{"登录态已失效，请重新登录"},true,code)
        if(code.isNotBlank()&&code!="0000"&&code!="0"&&code!="200")
            throw ApiException(msg.ifBlank{"请求失败（$code）"},false,code)
        if(j.has("success")&&!j.optBoolean("success",true))
            throw ApiException(msg.ifBlank{"请求失败"},false,code)
        return j
    }
    private fun mapi(endpoint:String,fields:Map<String,String>,session:Session?=null,extraHeaders:Map<String,String>?=null):JSONObject{
        val headers=linkedMapOf(
            "User-Agent" to UA,"Accept" to "application/json","Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
            "Origin" to "https://m.zyh365.com","Referer" to "https://m.zyh365.com/","Platform-Id" to "3"
        )
        if(session!=null)headers.putAll(authHeaders(session))
        extraHeaders?.forEach{headers[it.key]=it.value}
        return check(post(MAPI+endpoint,fields,headers))
    }
    private fun ogapi(api:String,fields:Map<String,String>,session:Session,platformOverride:String?=null,tokenHeader:Boolean=false):JSONObject{
        val f=linkedMapOf("api" to api,"apimode" to "vmsapi");f.putAll(fields)
        return check(post(OGAPI+api+".do",f,authHeaders(session,platformOverride,tokenHeader)))
    }
    private fun h5(api:String,fields:Map<String,String>,session:Session):JSONObject{
        // 志愿汇已下线 appapi 的 common/api-public 入口，签到/签退改走 ogmapi 的 api/*.do。
        val f=linkedMapOf("api" to api,"apimode" to "vmsapi");f.putAll(fields)
        return check(post(OGAPI+api+".do",f,authHeaders(session)))
    }
    private fun dataArray(j:JSONObject):JSONArray{
        j.optJSONArray("data")?.let{return it}
        val data=j.optJSONObject("data")
        for(k in listOf("list","rows","records","items","data")){
            data?.optJSONArray(k)?.let{return it}
        }
        for(k in listOf("list","rows","records","items"))j.optJSONArray(k)?.let{return it}
        return JSONArray()
    }
    private fun optDouble(j:JSONObject,vararg keys:String):Double{
        for(k in keys){val v=j.opt(k);if(v!=null&&v!=JSONObject.NULL){val d=when(v){is Number->v.toDouble();is String->v.toDoubleOrNull();else->null};if(d!=null&&d.isFinite())return d}}
        return 0.0
    }
    private fun optLong(j:JSONObject,vararg keys:String):Long?{
        for(k in keys){val v=j.opt(k);if(v!=null&&v!=JSONObject.NULL){val n=when(v){is Number->v.toLong();is String->v.toLongOrNull();else->null};if(n!=null)return n}}
        return null
    }
    private fun first(j:JSONObject,vararg keys:String):String{
        for(k in keys){val v=j.optString(k,"").trim();if(v.isNotBlank()&&v!="null")return v}
        return ""
    }
    private fun parseDate(v:Any?):Long?{
        if(v==null||v==JSONObject.NULL)return null
        if(v is Number){val n=v.toLong();return if(n<10_000_000_000L)n*1000 else n}
        val s=v.toString().trim();if(s.isBlank())return null
        s.toLongOrNull()?.let{n->return if(n<10_000_000_000L)n*1000 else n}
        val patterns=listOf("yyyy-MM-dd HH:mm:ss","yyyy-MM-dd HH:mm","yyyy-MM-dd","yyyy/MM/dd HH:mm:ss","yyyy/MM/dd HH:mm","yyyy/MM/dd","yyyy-MM-dd'T'HH:mm:ss","yyyy-MM-dd'T'HH:mm:ss.SSS")
        for(p in patterns){val parsed=runCatching{SimpleDateFormat(p,Locale.US).apply{isLenient=false}.parse(s)?.time}.getOrNull();if(parsed!=null)return parsed}
        return null
    }
    private fun time(j:JSONObject,vararg keys:String):Long?{
        for(k in keys){j.opt(k)?.let{v->parseDate(v)?.let{return it}}}
        return null
    }
    private fun normalizeActivity(o:JSONObject):Activity{
        val id=first(o,"id","activityid","activityId","recruitid","card_activityid","cardActivityid")
        val title=first(o,"title","activityName","name","activity_name").ifBlank{"未命名活动"}
        val dept=first(o,"deptname","deptName","departmentName","department_name","orgName")
        val address=first(o,"address","actaddress","position_name","location","actaddressname")
        val start=time(o,"actstarttime","start_time","startTime","activity_start_time","beginTime","time","activityTime","date")
        val end=time(o,"finish_time","finishTime","activity_finish_time","endTime","actfinishtime","finish_time_end")
        val hours=optDouble(o,"hours","serviceHours","hour","creditduration")
        val status=first(o,"statusName","status_text","statusText","status","state")
        return Activity(id,title,dept,address,start,end,hours,status)
    }
    private fun normalizeRecord(o:JSONObject):Record{
        val id=first(o,"_id","id","activityid","card_activityid","cardActivityid")
        val title=first(o,"title","activityName","name","activity_name").ifBlank{"未命名活动"}
        val dept=first(o,"deptName","deptname","departmentName")
        val hours=optDouble(o,"hours","serviceHours","hour")
        val date=time(o,"actstarttime","startTime","beginTime","time","activityTime","createTime","create_time","date")
        return Record(id,title,dept,hours,date)
    }

    fun login(account:String,password:String):Session{
        val acc=account.trim();if(acc.isEmpty()||password.isEmpty())throw ApiException("请输入志愿汇账号和密码")
        val resp=post(MAPI+"userCenter/login.do",mapOf("AccessKeyId" to ACCESS_KEY,"username" to acc,"password" to password),mapOf(
            "User-Agent" to UA,"Accept" to "application/json","Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
            "Origin" to "https://m.zyh365.com","Referer" to "https://m.zyh365.com/","Platform-Id" to "3"
        ))
        val at=resp.headers["at"].orEmpty().trim()
        val uid=resp.headers["user-id"].orEmpty().trim().ifBlank{resp.headers["userid"].orEmpty().trim()}
        if(at.isNotBlank()&&uid.isNotBlank())return Session(at,uid,resp.headers["platform-id"]?.trim().takeUnless{it.isNullOrBlank()}?:"3",acc)
        val j=resp.json;val msg=j?.optString("message")?.takeIf{it.isNotBlank()}?:j?.optString("msg")?.takeIf{it.isNotBlank()}?:"账号或密码不正确"
        throw ApiException(msg)
    }
    fun profile(s:Session):Profile{
        val j=ogapi("volunteerinfo/getvolunteerbyId",mapOf("zyzid" to s.userId,"app_zyzid" to s.userId),s)
        val info=j.optJSONObject("info")?:JSONObject()
        val nameCandidates=listOf("real_name","name","username").map{first(info,it)}.filter{it.isNotBlank()}
        val name=(nameCandidates.firstOrNull{it.any{ch->ch!='*'}}?:nameCandidates.firstOrNull()?:s.username)
        val nickname=first(info,"nickname")
        val mobile=first(info,"mobile","telephone","phone")
        val region=listOf(first(info,"province_name"),first(info,"city_name"),first(info,"county_name")).filter{it.isNotBlank()}.joinToString(" ")
        fun navValue(name:String):Double{
            val nav=j.optJSONArray("nav")?:return 0.0
            for(i in 0 until nav.length()){val o=nav.optJSONObject(i)?:continue;if(first(o,"name")==name)return optDouble(o,"value")}
            return 0.0
        }
        val system=optDouble(info,"hours_system","creditduration").let{if(it>0.0)it else optDouble(j,"hours_system","creditduration").let{if(it>0.0)it else navValue("信用时数")}}
        val history=optDouble(info,"hours_history").let{if(it>0.0)it else optDouble(j,"hours_history").let{if(it>0.0)it else navValue("荣誉时数")}}
        val total=optDouble(j,"hours_totalduration","hours_total").let{if(it>0.0)it else optDouble(info,"hours_totalduration","hours_total","creditduration")}
        val training=optDouble(info,"trainTime","train_time").let{if(it>0.0)it else optDouble(j,"trainTime","train_time")}
        val points=optDouble(info,"points","zypoint").let{if(it>0.0)it else optDouble(j,"points","zypoint")}
        val ranking=first(j,"ranking").ifBlank{first(info,"ranking")}
        return Profile(name,nickname,mobile,region,total.let{if(it>0.0)it else system+history},system,history,training,points,ranking)
    }
    fun signState(s:Session):SignState?{
        return try{
            val j=h5("activity/isSignForApp",mapOf("mobile_unique" to s.userId,"zyzid" to s.userId),s)
            val d=j.optJSONObject("data")?:return null
            val status=optDouble(d,"status").toInt()
            if(status==1||status==2){
                val card=first(d,"card_activityid","cardActivityid","activityid")
                if(status==2&&card.isBlank())return null
                SignState(if(status==2)"sign_out" else "sign_in",card,first(d,"sign_time","signTime","time"))
            }else null
        }catch(e:ApiException){if(e.sessionExpired)throw e;null}
    }
    fun signDetail(s:Session,operation:String,cardActivityId:String,code:String,latBd:Double,lngBd:Double):SignActivity{
        val fields=mapOf("zyzid" to s.userId,"mobile_unique" to s.userId,
            "activity_code" to if(operation=="sign_in")code else "",
            "card_activityid" to if(operation=="sign_out")cardActivityId else "",
            "earth_lng" to lngBd.toString(),"earth_lat" to latBd.toString())
        val j=h5("activity/detailRevampedForApp",fields,s)
        val d=j.optJSONObject("data")?:throw ApiException("活动详情响应为空")
        val positions=(d.optJSONArray("position")?:d.optJSONArray("positions"))?.let{arr->
            buildList{for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;val lat=optDouble(o,"earth_lat","lat","latitude");val lng=optDouble(o,"earth_lng","lng","longitude");val range=optDouble(o,"range","radius");if(lat!=0.0&&lng!=0.0&&range>0)add(Position(lat,lng,range,first(o,"address","position_name","name").ifBlank{"活动签到点"}))}}
        }?:emptyList()
        val faces=first(d,"isface","isFace","face").let{it=="1"||it.equals("true",true)}
        val status=optDouble(d,"status").toInt()
        val id=first(d,"card_activityid","cardActivityid","activityid","activityId","id")
        val start=time(d,"start_time","startTime","actstarttime","activity_start_time")
        val end=time(d,"finish_time","finishTime","activity_finish_time")
        val address=first(d,"address","actaddress","position_name").ifBlank{positions.firstOrNull()?.address.orEmpty()}
        if(id.isBlank())throw ApiException("活动详情缺少活动 ID")
        return SignActivity(id,first(d,"title","activityName","name").ifBlank{"志愿活动"},status,faces,positions,start,end,address)
    }
    fun submitSign(s:Session,operation:String,activityId:String,code:String,latBd:Double,lngBd:Double):String{
        val endpoint=if(operation=="sign_in")"activity/signIn" else "activity/sign"
        val fields=mapOf(
            "activityid" to activityId,"activityCode" to code,"zyzid" to s.userId,"mobile_unique" to s.userId,
            "type" to if(operation=="sign_in")"1" else "2","isface" to "0",
            "earth_lng" to lngBd.toString(),"earth_lat" to latBd.toString(),"zyzjAuthorization" to "2"
        )
        val j=h5(endpoint,fields,s)
        return first(j,"message","msg").ifBlank{if(operation=="sign_in")"签到成功" else "签退成功"}
    }
    fun nearbyActivities(s:Session,latBd:Double,lngBd:Double,range:Int=10000):List<Activity>{
        val j=mapi("activity/list.do",mapOf("ordertype" to "2","category" to "","earth_lat" to latBd.toString(),"earth_lng" to lngBd.toString(),"range" to range.toString(),"page" to "1","rows" to "30","isUnNeedTotal" to "true"),s)
        val arr=dataArray(j);return buildList{for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;val a=normalizeActivity(o);if(a.title.isNotBlank())add(a)}}
    }
    fun mySignups(s:Session,latBd:Double?,lngBd:Double?):List<Activity>{
        val j=ogapi("recruit/myList",mapOf("zyzid" to s.userId,"showCount" to "1","earth_lat" to (latBd?.toString()?:"") ,"earth_lng" to (lngBd?.toString()?:"") ,"page" to "1","rows" to "30"),s,platformOverride="11",tokenHeader=true)
        val arr=dataArray(j);return buildList{for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;add(normalizeActivity(o))}}
    }
    fun myRecords(s:Session,maxPages:Int=8):List<Record>{
        val out=mutableListOf<Record>();val pageSize=20
        for(page in 1..maxPages){
            val j=mapi("activity/myList.do",mapOf("page" to page.toString(),"pageSize" to pageSize.toString(),"zyzid" to s.userId),s)
            val arr=dataArray(j);if(arr.length()==0)break
            for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;out.add(normalizeRecord(o))}
            if(arr.length()<pageSize)break
        }
        return out
    }

    /** 高德/志愿汇围栏使用 BD-09；手机系统定位为 WGS-84。 */
    fun wgs84ToBd09(lat:Double,lng:Double):Pair<Double,Double>{
        val xPi=Math.PI*3000.0/180.0
        val z=sqrt(lng*lng+lat*lat)+0.00002*sin(lat*xPi)
        val theta=atan2(lat,lng)+0.000003*cos(lng*xPi)
        return (z*sin(theta)+0.006) to (z*cos(theta)+0.0065)
    }
    fun distanceMeters(lat1:Double,lng1:Double,lat2:Double,lng2:Double):Double{
        val r=6371000.0
        val dLat=Math.toRadians(lat2-lat1);val dLng=Math.toRadians(lng2-lng1)
        val a=sin(dLat/2)*sin(dLat/2)+cos(Math.toRadians(lat1))*cos(Math.toRadians(lat2))*sin(dLng/2)*sin(dLng/2)
        return 2*r*atan2(sqrt(a),sqrt(1-a))
    }
}
