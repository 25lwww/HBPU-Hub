package edu.hbpu.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.util.Base64

/** 趣智校园公开 API 的最小客户端。凭据只保存在本机 Android Keystore 加密的数据中。 */
object QizhiClient {
    private const val BASE="https://v3-api.china-qzxy.cn"
    private const val PREF="qizhi_session"
    private const val KEY="session_v1"
    private const val KS_ALIAS="edu.hbpu.hub.qizhi.aes"
    private const val VERSION="6.5.28"

    data class Session(
        val telephone:String,val loginCode:String,val userId:String,val accountId:String,
        val projectId:String,val userName:String="",val altLoginCode:String=""
    )
    data class Device(val name:String,val mac:String,val snCode:String,val id:String="",val online:Boolean=true)
    data class FullDevice(
        val id:String,val name:String,val sn:String,val mac:String,val withhold:String,val online:Int,
        val bigTypeId:Int,val smallTypeId:Int,val projectId:String,val isBle:Boolean?,
        val bigTypeName:String="",val smallTypeName:String="",val realMac:String=""
    )
    data class Order(val orderNo:String,val isOwner:Boolean,val state:Int,val snCode:String="")
    data class ApiResult(val ok:Boolean,val message:String,val data:JSONObject?=null,val code:Int=0)
    data class ProjectDevice(val prjID:String,val name:String,val snCode:String,val mac:String)
    data class Bill(
        val orderId:String,val date:String,val money:String,val description:String,
        val orderNo:String="",val deviceTypeName:String="",val deviceDescription:String=""
    ){
        val isDrinkingWater:Boolean get()=billIsDrinkingWater(description,deviceTypeName,deviceDescription)
    }
    data class BleRate(val downData:String,val consumeDate:String,val orderNo:String)
    data class OrderQuery(val apiOk:Boolean,val orderNo:String,val isOwner:Boolean,val errorCode:Int)

    fun saved(context:Context):Session?=runCatching {
        val packed=context.getSharedPreferences(PREF,Context.MODE_PRIVATE).getString(KEY,null)?:return null
        val parts=Base64.decode(packed,Base64.NO_WRAP);require(parts.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,parts,0,12))
        val j=JSONObject(String(cipher.doFinal(parts.copyOfRange(12,parts.size)),Charsets.UTF_8))
        Session(j.getString("telephone"),j.getString("loginCode"),j.getString("userId"),j.getString("accountId"),j.getString("projectId"),j.optString("userName"),j.optString("altLoginCode"))
    }.getOrNull()

    fun save(context:Context,s:Session):Boolean=runCatching{
        val j=JSONObject().put("telephone",s.telephone).put("loginCode",s.loginCode).put("userId",s.userId).put("accountId",s.accountId).put("projectId",s.projectId).put("userName",s.userName).put("altLoginCode",s.altLoginCode)
        // AndroidKeyStore GCM keys require randomized encryption; let the keystore create the IV.
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val iv=cipher.iv
        val all=iv+cipher.doFinal(j.toString().toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit().putString(KEY,Base64.encodeToString(all,Base64.NO_WRAP)).commit()
    }.getOrDefault(false)
    fun clear(context:Context){context.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit().clear().apply()}

    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(KS_ALIAS,null) as? SecretKey)?.let{return it}
        val gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(KS_ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
        return gen.generateKey()
    }
    private fun md5(s:String)=MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString(""){"%02x".format(it)}
    internal fun smsSecretForPhone(phone:String):String {
        require(phone.matches(Regex("1[3-9]\\d{9}"))) { "请输入有效的手机号" }
        return md5(phone.take(3)+phone.takeLast(4)+"klcx")
    }
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    internal fun authFields(s:Session)=linkedMapOf("loginCode" to s.loginCode,"userId" to s.userId,"accountId" to s.accountId,"projectId" to s.projectId,"telephone" to s.telephone,"telPhone" to s.telephone,"phoneSystem" to "android","version" to VERSION)
    private fun auth(s:Session)=authFields(s)
    // 服务端 2026-12 起对旧蓝牙接口拦截 Android 旧客户端标识（phoneSystem=android / 旧 version），
    // 改用 iOS 高版本标识（不参与蓝牙签名）。对齐 LinYu v3.2.2 的 bleCompatAuth。
    private const val BLE_PHONE_SYSTEM="ios"
    private const val BLE_COMPAT_VERSION="6.5.34"
    private fun bleAuth(s:Session):Map<String,String>{
        val m=LinkedHashMap(auth(s))
        m["phoneSystem"]=BLE_PHONE_SYSTEM
        m["version"]=BLE_COMPAT_VERSION
        return m
    }

    private const val BASE_WFW="https://wfwapi.china-qzxy.cn"
    private fun request(path:String,method:String,fields:Map<String,String>,base:String=BASE,projectHeader:Boolean=true):JSONObject{
        val query=if(method=="GET"&&fields.isNotEmpty())fields.entries.joinToString("&"){enc(it.key)+"="+enc(it.value)} else ""
        val conn=(URL(base+path+(if(query.isNotEmpty())"?$query" else "")).openConnection() as HttpURLConnection).apply{requestMethod=method;connectTimeout=12000;readTimeout=15000;setRequestProperty("Accept","application/json");setRequestProperty("User-Agent","JiangxiaHub/0.2 Android");fields["projectId"]?.takeIf{projectHeader&&it!="0"}?.let{setRequestProperty("Config-Project",it);setRequestProperty("Config-Keys","module_list,advertise_type,question_list,service_phone_list,banner_list_app,activity_list_app,aliCard_popup_config")}}
        try{
            if(method=="POST"){
                conn.doOutput=true;conn.setRequestProperty("Content-Type","application/x-www-form-urlencoded; charset=UTF-8")
                conn.outputStream.use{out->out.write(fields.entries.joinToString("&"){enc(it.key)+"="+enc(it.value)}.toByteArray(Charsets.UTF_8))}
            }
            val stream=if(conn.responseCode in 200..299)conn.inputStream else conn.errorStream
            val body=stream?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}?:"{}"
            return try{JSONObject(body).put("_httpStatus",conn.responseCode)}
            catch(_:Exception){JSONObject().put("_httpStatus",conn.responseCode).put("errorMessage","服务端返回非 JSON（HTTP ${conn.responseCode}）："+body.take(120))}
        }finally{conn.disconnect()}
    }
    private fun result(j:JSONObject):ApiResult{
        val ok=j.optBoolean("success",false)&&j.optInt("errorCode",0)==0
        return ApiResult(ok,j.optString("errorMessage",if(ok)"成功" else "接口请求失败"),j.optJSONObject("data"),j.optInt("errorCode",0))
    }
    fun sendSms(phone:String):ApiResult{
        require(phone.matches(Regex("1[3-9]\\d{9}"))) { "请输入有效的手机号" }
        return result(request("/user/verification/code/get","GET",mapOf("telephone" to phone,"typeId" to "3","platform" to "1","secret" to smsSecretForPhone(phone))))
    }
    private fun cleanStr(o:JSONObject,key:String):String{
        val v=o.opt(key);if(v==null||v==JSONObject.NULL)return ""
        val t=v.toString().trim();return if(t.equals("null",true))"" else t
    }
    fun loginSms(phone:String,code:String):Pair<Session?,String>{
        require(phone.matches(Regex("1[3-9]\\d{9}"))) { "请输入有效的手机号" };require(code.matches(Regex("\\d{6}"))) { "请输入6位短信验证码" }
        val j=request("/user/registerAndLogin","POST",linkedMapOf("telephone" to phone,"smsCode" to code,"type" to "5","phoneSystem" to "android","version" to VERSION))
        val data=j.optJSONObject("data")?:return null to j.optString("errorMessage","登录失败")
        val account=data.optJSONObject("userAccount")?:JSONObject()
        val rawName=account.optString("name"); val userName=if(rawName=="null") "" else rawName
        val rootLogin=cleanStr(data,"loginCode")
        val alt=listOf(cleanStr(data,"v3LoginCode"),cleanStr(account,"loginCode"),cleanStr(account,"v3LoginCode"))
            .firstOrNull{it.isNotBlank()&&it!=rootLogin}.orEmpty()
        val session=Session(phone,rootLogin,data.optString("userId"),account.optString("accountId"),account.optString("projectId"),userName,alt)
        if(!j.optBoolean("success")||session.loginCode.isBlank()||session.userId.isBlank()||session.accountId.isBlank()||session.projectId.isBlank())return null to j.optString("errorMessage","登录响应缺少账户或项目字段，请稍后重试")
        return session to "登录成功"
    }
    /** 旧会话补令牌：用当前 v3 会话读取用户信息，找出与当前令牌不同的备用登录码。 */
    fun refreshAltLoginCode(s:Session):Session?{
        val j=request("/user/info","GET",auth(s));val api=result(j);val d=api.data?:return null
        val acct=d.optJSONObject("userAccount")
        val root=cleanStr(d,"loginCode");val v3=cleanStr(d,"v3LoginCode")
        val alt=listOf(v3,root,acct?.let{cleanStr(it,"loginCode")}.orEmpty(),acct?.let{cleanStr(it,"v3LoginCode")}.orEmpty())
            .firstOrNull{it.isNotBlank()&&it!=s.loginCode}?:return null
        val aid=cleanStr(d,"accountId").ifBlank{acct?.let{cleanStr(it,"accountId")}.orEmpty()}.ifBlank{s.accountId}
        val pid=cleanStr(d,"projectId").ifBlank{acct?.let{cleanStr(it,"projectId")}.orEmpty()}.ifBlank{s.projectId}
        return s.copy(accountId=aid,projectId=pid,altLoginCode=alt)
    }
    fun wallet(s:Session):ApiResult=result(request("/account/wallet","GET",auth(s)))
    fun deviceByMac(s:Session,mac:String):ApiResult=result(request("/device/info/mac","GET",auth(s)+mapOf("macAddress" to mac)))
    fun fullDeviceByMac(s:Session,mac:String):Pair<ApiResult,FullDevice?>{
        val j=request("/device/info/mac","GET",auth(s)+mapOf("macAddress" to mac));val api=result(j);val d=api.data?:return api to null
        val bleRaw=d.opt("isBle")
        val bleFlag=when(bleRaw){is Boolean->bleRaw;is Number->bleRaw.toInt()!=0;is String->bleRaw=="1"||bleRaw.equals("true",true);else->null}
        return api to FullDevice(
            d.optString("deviceId"),d.optString("deviceName","热水设备"),d.optString("snCode"),
            d.optString("macAddress",mac),d.optString("withholdMoney"),d.optInt("onlineStatusId"),
            d.optInt("bigTypeId"),d.optInt("smallTypeId"),d.optString("projectId",s.projectId),bleFlag,
            d.optString("bigTypeName"),d.optString("smallTypeName"),d.optString("realMac")
        )
    }
    private fun parseFullDevice(d:JSONObject,fallbackMac:String,fallbackProject:String):FullDevice?{
        if(d.optString("deviceId").isBlank())return null
        val prj=d.optString("prjID").ifBlank{d.optString("projectId")}.ifBlank{fallbackProject}
        val bleRaw=d.opt("isBle")
        val bleFlag=when(bleRaw){is Boolean->bleRaw;is Number->bleRaw.toInt()!=0;is String->bleRaw=="1"||bleRaw.equals("true",true);else->null}
        return FullDevice(d.optString("deviceId"),d.optString("deviceName","热水设备"),d.optString("snCode"),
            d.optString("macAddress",fallbackMac),d.optString("withholdMoney"),d.optInt("onlineStatusId"),
            d.optInt("bigTypeId"),d.optInt("smallTypeId"),prj,bleFlag,d.optString("bigTypeName"),d.optString("smallTypeName"),d.optString("realMac"))
    }
    /** 扫码新接口的跨项目发现：不带 projectId 时返回设备所属项目，不依赖当前账号项目。 */
    fun discoverProject(mac:String):ProjectDevice?{
        val j=request("/device/mac/list/new","GET",mapOf("macList" to mac,"isNew" to "1","isHaier" to "0"),BASE_WFW)
        val arr=j.optJSONArray("data")?:return null
        for(i in 0 until arr.length()){
            val o=arr.optJSONObject(i)?:continue
            val prj=o.optString("PrjID").ifBlank{o.optString("prjID")}
            if(prj.isNotBlank())return ProjectDevice(prj,o.optString("DevName").ifBlank{o.optString("devName")},o.optString("snCode"),o.optString("devMac").ifBlank{mac})
        }
        return null
    }
    /** 官方扫码新接口：可查询尚未绑定到当前项目的设备，返回设备所属 prjID。 */
    fun newDeviceByMac(s:Session,mac:String):Pair<ApiResult,FullDevice?>{
        var last=ApiResult(false,"未请求",null,0)
        val tokens=listOf(s.loginCode,s.altLoginCode).filter{it.isNotBlank()}.distinct()
        for(code in tokens){
            val ss=s.copy(loginCode=code)
            val j=request("/device/mac/list/new","GET",auth(ss)+mapOf("projectId" to ss.projectId,"isHaier" to "0","isNew" to "1","macList" to mac),BASE_WFW)
            val api=result(j);val raw=j.opt("data")
            val d=when(raw){is JSONObject->raw;is JSONArray->raw.optJSONObject(0);else->null}
            val full=d?.let{parseFullDevice(it,mac,ss.projectId)}
            if(api.ok&&full!=null)return api to full
            last=api
        }
        return last to null
    }
    /** 把当前账号绑定到设备所属项目，返回成功会话或失败原因。 */
    fun bindProjectResult(s:Session,projectId:String):Pair<Session?,String>{
        if(projectId.isBlank())return null to "项目编号为空"
        var last="未请求"
        val tokens=listOf(s.loginCode,s.altLoginCode).filter{it.isNotBlank()}.distinct()
        for(code in tokens){
            val fields=linkedMapOf(
                "projectId" to projectId,"loginCode" to code,"phoneSystem" to "android","version" to VERSION,
                "userId" to s.userId,"accountId" to s.accountId,"telephone" to s.telephone,"telPhone" to s.telephone
            )
            val j=request("/user/project/bind","POST",fields,BASE_WFW,projectHeader=false)
            val err=j.optInt("errorCode",0);val msg=j.optString("errorMessage",j.optString("message","")).ifBlank{"绑定失败"}
            if(err!=0||!j.optBoolean("success",true)){last="$msg(errorCode=$err)";continue}
            val d=j.optJSONObject("data");val nested=d?.optJSONObject("userAccount")
            val aid=d?.optString("accountId").orEmpty().ifBlank{nested?.optString("accountId").orEmpty()}.ifBlank{s.accountId}
            val session=s.copy(projectId=projectId,accountId=aid)
            return session to "项目绑定成功(accountId=$aid)"
        }
        return null to "项目绑定失败：$last"
    }
    fun bindProject(s:Session,projectId:String):Session?=bindProjectResult(s,projectId).first
    fun currentOrder(s:Session,sn:String):ApiResult=result(request("/order/tcpDevice/query/rateOrder/using","POST",auth(s)+mapOf("xfModel" to "0","snCode" to sn)))
    fun start(s:Session,sn:String):ApiResult=result(request("/order/tcpDevice/downRate/rateOrder","POST",auth(s)+mapOf("xfModel" to "0","snCode" to sn)))
    fun startResult(s:Session,sn:String):ApiResult=result(request("/order/tcpDevice/query/downRateResult","POST",auth(s)+mapOf("snCode" to sn)))
    fun stop(s:Session,sn:String,order:String):ApiResult=result(request("/order/tcpDevice/closeOrder","POST",auth(s)+mapOf("snCode" to sn,"orderNo" to order)))
    fun consumeResult(s:Session,sn:String,order:String):ApiResult=result(request("/order/consumeOrder/result/query","POST",auth(s)+mapOf("snCode" to sn,"orderNo" to order)))
    fun queryUsing(s:Session,sn:String):OrderQuery{
        val j=request("/order/tcpDevice/query/rateOrder/using","POST",auth(s)+mapOf("xfModel" to "0","snCode" to sn))
        val d=j.optJSONObject("data")
        val code=j.optInt("errorCode")
        val order=d?.optString("orderNo","").orEmpty()
        // 307 without an order number is not proof the device is idle.
        val ok=(j.optBoolean("success",false)||code==307)&&!(code==307&&order.isBlank())
        return OrderQuery(ok,order,d?.optBoolean("isOwner",false)?:false,code)
    }
    /** 查询订单结算结果；true=仍未结算预扣，false=已结算/其他，null=网络或接口异常。 */
    fun unsettledPreDeduct(s:Session,sn:String,order:String):Boolean?{
        if(order.isBlank())return false
        val r=runCatching{consumeResult(s,sn,order)}.getOrNull()?:return null
        if(!r.ok)return null
        val d=r.data?:return false
        val consume=d.optDouble("consumeMoney",Double.NaN)
        val pre=d.optDouble("preDeductMoney",Double.NaN)
        val preAfter=d.optDouble("preDeductMoneyAfter",Double.NaN)
        if(consume.isNaN()||pre.isNaN()||preAfter.isNaN())return false
        return consume==0.0&&pre>0.0&&preAfter==pre
    }
    /** 同一登录用户在各关联项目下的账户；不猜其他用户、无效 ID 或同项目多账户。 */
    /** 返回每个项目下所有可用账户，用于扫码/附近设备逐账户尝试。 */
    fun projectAccountGroups(s:Session):Map<String,List<String>>{
        val out=linkedMapOf<String,MutableSet<String>>()
        out.getOrPut(s.projectId){linkedSetOf()}.add(s.accountId)
        val j=request("/user/project/list","GET",auth(s))
        val a=j.optJSONArray("data")?:return out.mapValues{it.value.toList()}
        for(i in 0 until a.length()){
            val o=a.optJSONObject(i)?:continue
            val uid=o.optString("userId");if(uid.isNotBlank()&&uid!=s.userId)continue
            val p=o.optString("projectId");val id=o.optString("accountId")
            if(p.toLongOrNull()?.let{it>0}!=true||id.toLongOrNull()?.let{it>0}!=true)continue
            out.getOrPut(p){linkedSetOf()}.add(id)
        }
        return out.mapValues{it.value.toList()}
    }
    fun projectAccountMap(s:Session):Map<String,String>{
        val j=request("/user/project/list","GET",auth(s))
        val a=j.optJSONArray("data")?:return mapOf(s.projectId to s.accountId)
        val grouped=linkedMapOf<String,MutableSet<String>>()
        for(i in 0 until a.length()){
            val o=a.optJSONObject(i)?:continue
            val uid=o.optString("userId");if(uid.isNotBlank()&&uid!=s.userId)continue
            val p=o.optString("projectId");val id=o.optString("accountId")
            if(p.toLongOrNull()?.let{it>0}!=true||id.toLongOrNull()?.let{it>0}!=true)continue
            grouped.getOrPut(p){linkedSetOf()}.add(id)
        }
        val out=linkedMapOf<String,String>()
        for((p,ids) in grouped)if(ids.size==1)out[p]=ids.first()
        out[s.projectId]=s.accountId
        return out
    }
    private fun signedPost(path:String,fields:Map<String,String>):JSONObject{
        return request(path,"POST",fields)
    }
    fun bleRate(s:Session,deviceId:String,mac:String,macType:String,bigTypeId:String,smallTypeId:String,protocol:String,random:String,xfModel:String,signature:String):Pair<ApiResult,BleRate?>{
        val f=bleAuth(s)+mapOf("deviceId" to deviceId,"macAddress" to mac,"macType" to macType,"bigTypeId" to bigTypeId,"smallTypeId" to smallTypeId,"protocolType" to protocol,"randomNumber" to random.lowercase(),"xfModel" to xfModel,"signature" to signature)
        val j=signedPost("/order/downRate/bluetooth/rateOrder",f);val d=j.optJSONObject("data");return result(j) to d?.let{BleRate(it.optString("downData"),it.optString("consumeDate"),it.optString("orderNo"))}
    }
    fun bleUpload(s:Session,protocol:String,random:String,xfData:String,signature:String):ApiResult=result(signedPost("/order/upload/bluetooth/data",bleAuth(s)+mapOf("protocolType" to protocol,"randomNumber" to random.lowercase(),"xfData" to xfData.lowercase(),"signature" to signature)))
    fun bleFail(s:Session,consumeDate:String,signature:String):ApiResult=result(signedPost("/order/upload/bluetooth/fail",bleAuth(s)+mapOf("consumeDate" to consumeDate,"signature" to signature)))
    fun authenticateProjectRequest(projectId:String,requestProjectId:String=projectId):Map<String,String>{
        require(projectId.isNotBlank()&&projectId==requestProjectId){"项目账户必须与本次登录上下文一致"}
        return mapOf("Config-Project" to projectId,"Config-Keys" to "module_list,advertise_type,question_list,service_phone_list,banner_list_app,activity_list_app,aliCard_popup_config")
    }
    fun accountOwner(s:Session)="${s.userId}:${s.projectId}:${s.accountId}"
    fun monthBills(s:Session,month:String,billRequestType:Int=2):Pair<ApiResult,List<Bill>>{
        val j=request("/order/query/account/bill/list","GET",auth(s)+mapOf("month" to month,"billRequestType" to billRequestType.toString()))
        val api=result(j);val raw=j.optJSONArray("data")?:return api to emptyList()
        val rows=buildList{for(i in 0 until raw.length()){val item=raw.optJSONObject(i)?:continue;val b=item.optJSONObject("consumeBillDTO")?:item;add(Bill(
            b.optString("orderId"),b.optString("consumeDate"),b.optString("consumeMoney"),b.optString("description"),
            b.optString("orderNo"),b.optString("deviceTypeName"),b.optString("deviceDescription")
        ))} }
        return api to rows
    }
}
