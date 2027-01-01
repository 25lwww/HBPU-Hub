package edu.hbpu.hub

import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

data class PgSession(val token:String,val phone:String)
data class PgScan(
    val id:String,val categoryCode:String,val categoryName:String,val type:String,
    val shopId:String,val shopCanReserve:Boolean
)
data class PgGoods(
    val goodsId:String,val name:String,val categoryCode:String,val brandName:String,val orgName:String,
    val shopId:String,val machineId:String,val goodsType:String,val payTypes:List<Int>,val isBluetooth:Int,
    val isReserve:Int,val remainTime:Int,val deviceErrorCode:String,val deviceErrorMsg:String,
    val announcementContent:String,val serviceTelephone:String,val soldState:Int
)
data class PgAttach(val name:String,val price:String,val description:String,val categoryName:String,val tags:String)
data class PgReserve(
    val functionName:String,val functionDescribe:String,val shopName:String,val deviceName:String,
    val price:String,val needMinutes:String
)
data class PgHealth(val healthy:Boolean,val faultDesc:String,val msgId:String)
data class PgLastOrder(val orderNo:String,val goodsId:String,val goodsName:String)
data class PgSku(
    val skuId:String,val name:String,val categoryName:String,val price:String,val originPrice:String,
    val unit:String,val description:String,val canUse:Boolean,val durationMinutes:Int=0
)
data class PgOrder(
    val orderNo:String,val orderId:String,val orderStatus:Int,val amount:Double,
    val goodsId:String,val skuId:String,val name:String,val mode:String
)
data class PgBundle(
    val scan:PgScan,val goods:PgGoods,val health:PgHealth?,val attachments:List<PgAttach>,
    val reserves:List<PgReserve>,val skus:List<PgSku>,val lastOrder:PgLastOrder?,
    val machineUrl:String?,val params:Map<String,String>
)
class PgException(message:String,val code:Int?=null):Exception(message)

object PangguaiCrypto {
    private const val SECRET="nFU9pbG8YQoAe1kFh+E7eyrdlSLglwEJeA0wwHB1j5o="
    const val APP_VERSION="1.153.0"
    const val APP_BUILD="405"
    fun sha256Hex(text:String):String{
        val bytes=MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val chars=CharArray(bytes.size*2);val hex="0123456789abcdef"
        bytes.forEachIndexed{i,b->val v=b.toInt() and 0xFF;chars[i*2]=hex[v ushr 4];chars[i*2+1]=hex[v and 15]}
        return String(chars)
    }
    fun sign(path:String,timestamp:Long,token:String):String=sha256Hex("appSecret=$SECRET&channel=android_app&timestamp=$timestamp&token=$token&version=$APP_VERSION&$path")
}

object PangguaiApi {
    private const val BASE="https://userapi.qiekj.com"
    private const val CHANNEL="android_app"
    private data class Resp(val code:Int,val text:String,val json:JSONObject?)
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    private fun form(fields:List<Pair<String,String>>)=fields.joinToString("&"){enc(it.first)+"="+enc(it.second)}
    private fun str(o:JSONObject,key:String):String{
        val v=o.opt(key)?:return ""
        if(v==JSONObject.NULL)return ""
        val text=v.toString().trim()
        return if(text.equals("null",true)||text.equals("undefined",true))"" else text
    }
    private fun durationMinutes(o:JSONObject):Int{
        val raw=str(o,"useTime").ifBlank{str(o,"duration").ifBlank{str(o,"time")}}
        val n=raw.takeWhile{it.isDigit()}.toIntOrNull()?:0
        return n.coerceAtLeast(0)
    }

    private fun device():Pair<String,String>{
        val brand=if(Build.BRAND.isNullOrBlank())"Android" else Build.BRAND
        return brand to (Build.VERSION.RELEASE.ifBlank{"14"})
    }
    private fun userAgent():String{
        val (_,release)=device()
        return "QEUser/${PangguaiCrypto.APP_VERSION} (com.qiekj.user; build:${PangguaiCrypto.APP_BUILD}; Android $release; userChannel:android_app; version:${PangguaiCrypto.APP_VERSION}) OkHttp/4.12.0"
    }
    private fun request(path:String,fields:List<Pair<String,String>>,token:String,context:android.content.Context):Any?{
        val ts=System.currentTimeMillis();val brand=device().first;val deviceId=PangguaiStore.deviceId(context)
        val sign=PangguaiCrypto.sign(path,ts,token)
        val bodyFields=fields.toMutableList();if(token.isNotBlank())bodyFields.add("token" to token)
        val c=URL(BASE+path).openConnection() as HttpURLConnection
        c.requestMethod="POST";c.connectTimeout=15000;c.readTimeout=25000;c.doOutput=true;c.instanceFollowRedirects=false
        c.setRequestProperty("Authorization",token);c.setRequestProperty("Version",PangguaiCrypto.APP_VERSION)
        c.setRequestProperty("channel",CHANNEL);c.setRequestProperty("phoneBrand",brand);c.setRequestProperty("deviceId",deviceId)
        c.setRequestProperty("timestamp",ts.toString());c.setRequestProperty("sign",sign)
        c.setRequestProperty("User-Agent",userAgent());c.setRequestProperty("Content-Type","application/x-www-form-urlencoded;charset=UTF-8")
        c.outputStream.use{it.write(form(bodyFields).toByteArray(Charsets.UTF_8))}
        val code=c.responseCode;val stream=if(code in 200..299)c.inputStream else c.errorStream
        val text=stream?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}.orEmpty();c.disconnect()
        val json=runCatching{JSONObject(text)}.getOrNull()
        if(json==null){if(text.contains("令牌")||text.contains("登录"))throw PgException("登录已失效，请重新登录",2);throw PgException("胖乖后台返回异常（HTTP $code）")}
        val result=json.opt("code")?.toString()?.toIntOrNull()?:-1
        if(result!=0){val msg=json.optString("msg").ifBlank{json.optString("message")}.ifBlank{"胖乖后台请求失败（$result）"};throw PgException(msg,result)}
        return json.opt("data")
    }
    private fun call(path:String,fields:List<Pair<String,String>>,token:String,context:android.content.Context)=request(path,fields,token,context).also{if(it is JSONObject&&it.optInt("code",0)==2)throw PgException("登录已失效，请重新登录",2)}
    private fun loginParams(phone:String)=listOf("phone" to phone,"businessType" to "ACCOUNT_AUTHORIZATION","authorizationClientType" to "401")

    fun needCaptcha(phone:String,context:android.content.Context):Boolean{
        val d=request("/captcha/isNeedCaptcha",loginParams(phone),"",context) as? JSONObject ?: return false
        return d.optBoolean("needCaptcha",false)
    }
    fun checkCaptcha(phone:String,verifyParam:String,context:android.content.Context):Boolean{
        val d=request("/captcha/checkCaptchaValid",loginParams(phone)+("captchaVerifyParam" to verifyParam),"",context)
        return when(d){is JSONObject->d.optBoolean("result",false);is Boolean->d;else->false}
    }
    fun sendSmsCode(phone:String,context:android.content.Context){request("/common/sms/sendCode/captcha",loginParams(phone),"",context)}
    fun login(phone:String,code:String,context:android.content.Context):Pair<PgSession,Boolean>{
        val d=request("/user/reg",listOf("channel" to CHANNEL,"phone" to phone,"verify" to code),"",context) as? JSONObject ?: throw PgException("登录响应缺少数据")
        val token=d.optString("token");if(token.isBlank())throw PgException("登录未返回有效凭据")
        return PgSession(token,phone) to d.optBoolean("forcedBind",false)
    }
    fun scan(key:String,value:String,token:String,context:android.content.Context):PgScan{
        val d=call("/goods/scan/v2",listOf(key to value),token,context) as? JSONObject ?: throw PgException("设备二维码解析失败")
        val id=str(d,"id");if(id.isBlank())throw PgException("未找到设备")
        return PgScan(id,str(d,"categoryCode"),str(d,"categoryName"),str(d,"type"),str(d,"shopId"),d.optBoolean("shopCanReserve",false))
    }
    fun details(goodsId:String,token:String,context:android.content.Context):PgGoods{
        val d=call("/goods/normal/details",listOf("goodsId" to goodsId),token,context) as? JSONObject ?: throw PgException("设备详情为空")
        val pays=mutableListOf<Int>();d.optJSONArray("payTypes")?.let{a->for(i in 0 until a.length())a.optString(i).toIntOrNull()?.let{pays.add(it)}}
        val errRaw=str(d,"deviceErrorCode");val err=if(errRaw=="0"||errRaw.equals("false",true))"" else errRaw
        val errMsg=str(d,"deviceErrorMsg")
        return PgGoods(str(d,"goodsId").ifBlank{goodsId},str(d,"name").ifBlank{"未命名设备"},str(d,"categoryCode"),str(d,"brandName"),str(d,"orgName"),str(d,"shopId"),str(d,"machineId"),str(d,"goodsType"),pays,d.optInt("isBluetooth",0),d.optInt("isReserve",0),d.optInt("remainTime",0),err,errMsg,str(d,"announcementContent"),str(d,"serviceTelephone"),d.optInt("soldState",0))
    }
    fun attachments(goodsId:String,token:String,context:android.content.Context):List<PgAttach>{
        val d=call("/goods/attachList/v3",listOf("goodsId" to goodsId),token,context);val arr=d as? JSONArray ?: return emptyList();val out=mutableListOf<PgAttach>()
        for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;val n=str(o,"name");if(n.isNotBlank())out.add(PgAttach(n,str(o,"price"),str(o,"description"),str(o,"categoryName"),str(o,"tags")))}
        return out
    }
    fun reserves(goodsId:String,token:String,context:android.content.Context):List<PgReserve>{
        val d=call("/appointNew/canUseList",listOf("goodsId" to goodsId),token,context) as? JSONObject ?: return emptyList();val arr=d.optJSONArray("items")?:return emptyList();val out=mutableListOf<PgReserve>()
        for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;val n=str(o,"functionName");if(n.isNotBlank())out.add(PgReserve(n,str(o,"functionDescribe"),str(o,"shopName"),str(o,"deviceName"),str(o,"price"),str(o,"needMinutes")))}
        return out
    }
    fun health(goodsId:String,token:String,context:android.content.Context):PgHealth?{
        val d=call("/trade/check_device_status",listOf("goodsId" to goodsId),token,context) as? JSONObject ?: return null
        return PgHealth(if(d.has("health"))d.optBoolean("health",true) else true,str(d,"faultDesc"),str(d,"msgId"))
    }
    fun lastOrder(goodsId:String,token:String,context:android.content.Context):PgLastOrder?{
        val d=call("/shower/goods/lastOrder",listOf("goodsId" to goodsId),token,context) as? JSONObject ?: return null
        return PgLastOrder(str(d,"lastOrderNo"),str(d,"lastGoodsId"),str(d,"lastGoodsName"))
    }
    fun skus(goodsId:String,token:String,context:android.content.Context):List<PgSku>{
        val d=call("/goods/normal/skus",listOf("goodsId" to goodsId),token,context);val arr=when(d){is JSONArray->d;is JSONObject->d.optJSONArray("skus")?:d.optJSONArray("items")?:d.optJSONArray("list")?:d.optJSONArray("records")?:d.optJSONArray("data")?:JSONArray();else->JSONArray()};val out=mutableListOf<PgSku>()
        for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;val id=str(o,"skuId").ifBlank{str(o,"id")};if(id.isBlank())continue;out.add(PgSku(id,str(o,"name").ifBlank{str(o,"skuName")},str(o,"categoryName"),str(o,"price").ifBlank{str(o,"salePrice")},str(o,"originPrice"),str(o,"unit"),str(o,"description"),if(o.has("canUse"))o.optBoolean("canUse",true) else true,durationMinutes(o)))}
        return out
    }
    private fun itemsJson(goodsId:String,skuId:String):String{
        val o=JSONObject().put("goodsId",goodsId).put("skuId",skuId).put("soldType",1).put("amount",1).put("num",1)
        return JSONArray().put(o).toString()
    }
    private fun num(v:Any?):Double=when(v){is Number->v.toDouble();is String->v.trim().toDoubleOrNull()?:Double.NaN;else->Double.NaN}
    fun preview(goodsId:String,skuId:String,token:String,context:android.content.Context):Double{
        val d=call("/trade/preview/v2",listOf("items" to itemsJson(goodsId,skuId),"promotions" to "","isAutoSelectPromotion" to "0"),token,context) as? JSONObject ?: throw PgException("结算信息为空")
        val amount=num(d.opt("realPrice"))
        if(amount.isNaN()||amount<0)throw PgException("后台未返回有效结算金额")
        return amount
    }
    fun createOrder(goodsId:String,skuId:String,token:String,context:android.content.Context):PgOrder{
        val d=call("/trade/create",listOf("items" to itemsJson(goodsId,skuId),"promotions" to ""),token,context) as? JSONObject ?: throw PgException("下单响应为空")
        val orderNo=str(d,"tradeNo").ifBlank{str(d,"orderNo")}.ifBlank{str(d,"orderId")}
        if(orderNo.isBlank())throw PgException("后台未返回订单号，请先刷新订单确认，勿重复下单")
        return PgOrder(orderNo,str(d,"orderId"),0,Double.NaN,goodsId,skuId,"","")
    }
    fun orderDetail(orderNo:String,orderId:String,token:String,context:android.content.Context):PgOrder{
        val fields=mutableListOf("orderNo" to orderNo);if(orderId.isNotBlank())fields.add("orderId" to orderId)
        val d=call("/order/detail",fields,token,context) as? JSONObject ?: throw PgException("订单详情为空")
        return PgOrder(str(d,"orderNo").ifBlank{orderNo},str(d,"orderId").ifBlank{orderId},d.optInt("orderStatus",-1),num(d.opt("realPrice")),str(d,"goodsId"),str(d,"skuId"),str(d,"goodsName"),str(d,"skuName"))
    }
    fun payStatus(orderNo:String,payType:Int,token:String,context:android.content.Context):Boolean{
        val v=request("/order/pay_status",listOf("orderNo" to orderNo,"payType" to payType.toString()),token,context)
        return when(v){is Boolean->v;is String->v.equals("true",true)||v=="1";is JSONObject->v.optBoolean("paid",v.optBoolean("success",false));else->false}
    }
    fun prePay(orderNo:String,payType:Int,token:String,context:android.content.Context):String{
        val v=call("/pay/unify/prePay",listOf("orderNo" to orderNo,"payType" to payType.toString(),"againFlag" to "1"),token,context)
        var text=when(v){is String->v;is JSONObject->str(v,"prepayParam").ifBlank{str(v,"orderStr")};else->""}
        if(text.trim().startsWith("{")){
            val j=runCatching{JSONObject(text)}.getOrNull()
            text=j?.let{str(it,"orderStr").ifBlank{str(it,"tradeNO")}.ifBlank{str(it,"tradeNo")}.ifBlank{str(it,"prepayParam")}}.orEmpty()
        }
        return text
    }
    fun payZero(orderNo:String,token:String,context:android.content.Context){
        call("/pay/unify/prePay",listOf("orderNo" to orderNo,"payType" to "2","againFlag" to "1"),token,context)
        call("/pay/unify/pay",listOf("orderNo" to orderNo,"payType" to "2"),token,context)
    }
    fun machineSync(msgId:String,token:String,context:android.content.Context):Boolean{
        val v=request("/machine/sync",listOf("msgId" to msgId),token,context)
        return when(v){is Boolean->v;is String->v.equals("true",true)||v=="1";is JSONObject->v.optBoolean("success",true);else->false}
    }
    fun queryDevice(key:String,value:String,token:String,context:android.content.Context,machineUrl:String?,params:Map<String,String>):PgBundle{
        val scan=if(key=="goodsId")PgScan(value,"","","","",false) else scan(key,value,token,context)
        val goods=details(scan.id,token,context)
        val health=runCatching{health(scan.id,token,context)}.getOrNull()
        val attachments=runCatching{attachments(scan.id,token,context)}.getOrDefault(emptyList())
        val reserves=runCatching{reserves(scan.id,token,context)}.getOrDefault(emptyList())
        val skus=runCatching{skus(scan.id,token,context)}.getOrDefault(emptyList())
        val last=runCatching{lastOrder(scan.id,token,context)}.getOrNull()
        return PgBundle(scan,goods,health,attachments,reserves,skus,last,machineUrl,params)
    }
}

data class PgQr(
    val provider:String,val key:String,val value:String,val params:Map<String,String>,val machineUrl:String
)
object PangguaiQr {
    private val hosts=setOf("h5.qiekj.com","h5user.qiekj.com")
    private fun dec(s:String)=runCatching{java.net.URLDecoder.decode(s,"UTF-8")}.getOrDefault(s)
    fun parse(raw:String):PgQr?{
        val text=raw.trim();if(text.isEmpty())return null
        val url=runCatching{java.net.URL(text)}.getOrNull()?:return null
        if(!url.protocol.equals("https",true)||url.host.isNullOrBlank()||url.port!=-1)return null
        val host=url.host.lowercase(Locale.US)
        if(host=="bcw.haier.net")return PgQr("haier","","",emptyMap(),"")
        if(host !in hosts)return null
        val params=linkedMapOf<String,String>();val rawQuery=url.query.orEmpty()
        if(rawQuery.isNotBlank()){
            for(pair in rawQuery.split("&")){
                val i=pair.indexOf('=');if(i<=0)continue
                val k=dec(pair.substring(0,i));val v=dec(pair.substring(i+1)).trim()
                if(k in setOf("NQT","IMEI","SN","goodsId")&&v.isNotEmpty()){if(params.containsKey(k))return null;params[k]=v}
            }
        }
        val key=listOf("NQT","IMEI","SN","goodsId").firstOrNull{params[it]!=null}?:return null
        return PgQr("qiekj",key,params[key]!!,params,miniLink(params))
    }
    fun miniLink(params:Map<String,String>):String{
        val q=linkedMapOf<String,String>("masterSwitch" to "0","keepUsing" to "1")
        q.putAll(params);q["isShowAd"]="false"
        val query=q.entries.joinToString("&"){java.net.URLEncoder.encode(it.key,"UTF-8")+"="+java.net.URLEncoder.encode(it.value,"UTF-8")}
        val page=java.net.URLEncoder.encode("pages/skipNew/skipNew?isShowAd=false","UTF-8")
        val scheme="alipays://platformapi/startapp?appId=2018072460764274&page=$page&query="+java.net.URLEncoder.encode(query,"UTF-8")+"&isShowAd=false"
        return "https://ds.alipay.com/?scheme="+java.net.URLEncoder.encode(scheme,"UTF-8")
    }
}
