package edu.hbpu.hub

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class SwDevice(
    val platform:String,val deviceId:String,val deviceName:String,val osVersion:String,
    val logicPixel:String,val physicPixel:String,val cpuModel:String,val appInstallTime:Long
)
data class SwEnvelope(val json:String,val container:ByteArray,val reqKey:String,val tsMs:Long,val keyData:List<String>)

/** 运动世界（NetSecKit）信封、签名、坐标与 OBS 编码。只做本地运算，不联网。 */
object SportWorldCrypto {
    const val KEYDATA_ONE="nhang.school"
    const val KEYDATA_TWO="5K0E8400-E29"
    const val KEYDATA_THREE="597DEA1AFB49"
    const val SALT_ALPHABET="+kot8A*B45jF6CD@a!UVWubcdKLZ{efgMpNOxyz01PQ}Rn)Tvw23XYh(iG7rsEqJHI9+Slm/"
    const val TOKEN_SIGN_SUFFIX="2slhe02lsfiwowlcixisla_sls-_slaor"
    const val SALT=TOKEN_SIGN_SUFFIX
    const val IOS_APP_VERSION="7.3.40"
    const val ANDROID_APP_VERSION="7.3.92"
    const val UA_IOS="SWCampus/7.3.40 (iPhone; iOS 18.1; Scale/3.00)"
    const val UA_ANDROID="okhttp/4.12.0"
    private const val RSA_PUBLIC_B64="MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQC5pqlTzsGNZk1RxhH4O4x3JNTDV7FbVH66mPfW5v1tnIy4ty7xv8DGMG4Zn/TvstwlJWeYOADHdi8uF21lJaBvzvPtVEhifHXZq825fI9hGYtDoaVQmCN/Nfs2dKmt89XDrhtl3SZxO6TumOCTQt+5oqjF2Jo3o1YtkAyGzjaJnwIDAQAB"
    private val random=SecureRandom()
    private val rsaPublicKey:RSAPublicKey by lazy{
        KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(RSA_PUBLIC_B64))) as RSAPublicKey
    }
    private val uploadOrder=listOf("sportType","totalTime","totalDis","speed","startTime","stopTime","complete","selDistance","unCompleteReason","getPrize","status","uuid","uid","avgStepFreq","totalSteps","selectedUnid","calorie","policy","selRunTime","validDis","validTime","useMobilityTools","errorCode","geeToken","unauthorized","themeId","faceCheck","goalId","address","avgPower","totalAscent")

    fun md5Hex(data:ByteArray):String=MessageDigest.getInstance("MD5").digest(data).joinToString(""){"%02x".format(it.toInt() and 0xFF)}
    fun md5Hex(s:String):String=md5Hex(s.toByteArray(Charsets.UTF_8))
    fun b64(data:ByteArray):String=Base64.getEncoder().encodeToString(data)
    fun unb64(s:String):ByteArray=Base64.getDecoder().decode(s)
    fun nowMs():Long=System.currentTimeMillis()
    private fun randomFragment(n:Int)=buildString{repeat(n){append(SALT_ALPHABET[random.nextInt(SALT_ALPHABET.length)])}}
    fun reqKey():String=randomFragment(16)
    fun normalizeRawKeyData(value:String):String{
        val bytes=value.toByteArray(Charsets.UTF_8)
        return when{
            bytes.size<=7->value+randomFragment(12-bytes.size)
            bytes.size>=13->String(bytes.copyOfRange(bytes.size-12,bytes.size),Charsets.UTF_8)
            else->value
        }
    }
    fun keyDataFourFromMs(ms:Double):String=normalizeRawKeyData(String.format(Locale.US,"%.6f",ms))

    fun aesEncrypt(key:ByteArray,data:ByteArray):ByteArray{
        require(key.size==16)
        val c=Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"),IvParameterSpec(ByteArray(16)))
        return c.doFinal(data)
    }
    fun aesDecrypt(key:ByteArray,data:ByteArray):ByteArray{
        require(key.size==16)
        val c=Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),IvParameterSpec(ByteArray(16)))
        return c.doFinal(data)
    }
    fun rsaEncrypt(data:ByteArray):ByteArray{
        val c=Cipher.getInstance("RSA/ECB/PKCS1Padding")
        c.init(Cipher.ENCRYPT_MODE,rsaPublicKey)
        return c.doFinal(data)
    }
    private fun fixedBigEndian(v:BigInteger,size:Int):ByteArray{
        val raw=v.toByteArray()
        val out=ByteArray(size)
        val src=if(raw.size>size)raw.copyOfRange(raw.size-size,raw.size) else raw
        System.arraycopy(src,0,out,size-src.size,src.size)
        return out
    }
    fun rsaRecoveredDigest(responseS:String):String{
        val sig=unb64(responseS)
        val n=rsaPublicKey.modulus;val e=rsaPublicKey.publicExponent
        val em=fixedBigEndian(BigInteger(1,sig).modPow(e,n),128)
        if(em.size<2||em[0].toInt()!=0||em[1].toInt()!=1)throw IllegalArgumentException("s 不是 RSA PKCS#1 type-1 块")
        var idx=-1
        for(i in 2 until em.size){if(em[i].toInt()==0){idx=i;break}}
        if(idx<0)throw IllegalArgumentException("s 缺少 RSA PKCS#1 分隔符")
        if(idx<10)throw IllegalArgumentException("s 的 RSA PKCS#1 填充不合法")
        for(i in 2 until idx){if(em[i].toInt() and 0xFF!=0xFF)throw IllegalArgumentException("s 的 RSA PKCS#1 填充不合法")}
        val digest=em.copyOfRange(idx+1,em.size)
        if(digest.size!=32||digest.any{val c=it.toInt() and 0xFF;c !in 48..57&&c !in 97..102})throw IllegalArgumentException("RSA(s) 尾部不是 32 字节小写 hex")
        return String(digest,Charsets.US_ASCII)
    }

    class EnvelopeSession(private var four:String?=null){
        fun keyData():List<String>{
            if(four==null)four=keyDataFourFromMs(nowMs().toDouble())
            return listOf(KEYDATA_ONE,KEYDATA_TWO,KEYDATA_THREE,four!!)
        }
    }
    private fun container(dataB64:String,ts:Long,kd:List<String>):ByteArray{
        val s="{\"data\":\"$dataB64\",\"timeStamp\":$ts,\"platform\":1,\"keyDataOne\":\"${kd[0]}\",\"keyDataTwo\":\"${kd[1]}\",\"keyDataThree\":\"${kd[2]}\",\"keyDataFour\":\"${kd[3]}\"}"
        return s.toByteArray(Charsets.UTF_8)
    }
    fun buildEnvelope(session:EnvelopeSession,plain:String,order:String="insert",tsMs:Long?=null):SwEnvelope{
        val ts=tsMs?:nowMs()
        val kd=session.keyData()
        val dataB64=b64(plain.toByteArray(Charsets.UTF_8))
        val container=container(dataB64,ts,kd)
        val rk=reqKey()
        val d=b64(aesEncrypt(rk.toByteArray(Charsets.US_ASCII),container))
        val h=md5Hex(container)
        val k=b64(rsaEncrypt(rk.toByteArray(Charsets.US_ASCII)))
        val json=if(order=="observed")"{\"k\":\"$k\",\"p\":101,\"d\":\"$d\",\"h\":\"$h\",\"t\":0}" else "{\"d\":\"$d\",\"h\":\"$h\",\"k\":\"$k\",\"p\":101,\"t\":0}"
        return SwEnvelope(json,container,rk,ts,kd)
    }
    fun nativeTokenSign(uid:Long,token:String,tsMs:Long):String=md5Hex("timeStamp=$tsMs&token=$token&uid=$uid$TOKEN_SIGN_SUFFIX")

    fun buildHeader(device:SwDevice,uid:Long,token:String,tsMs:Long?=null):String{
        val ts=tsMs?:nowMs()
        val nonce=java.util.UUID.randomUUID().toString().uppercase(Locale.US)
        val sign=nativeTokenSign(uid,token,ts)
        val m=linkedMapOf<String,Any>()
        if(device.platform=="android"){
            m["Accept"]="application/json";m["Content-Type"]="application/json";m["appVersion"]=ANDROID_APP_VERSION
            m["osType"]="0";m["DeviceId"]=device.deviceId;m["osVersion"]=device.osVersion;m["deviceName"]=device.deviceName
            m["IMEI"]="";m["logicPixel"]=device.logicPixel;m["physicPixel"]=device.physicPixel;m["androidId"]="";m["blMac"]="";m["wifiMac"]=""
            m["cpuModel"]=device.cpuModel;m["isRoot"]=false;m["appUpdateTime"]=device.appInstallTime;m["appInstallTime"]=device.appInstallTime
            m["nonce"]=nonce;m["timeStamp"]=ts;m["CustomDeviceId"]="${device.deviceId}_android_sportsWorld_campus"
            m["uid"]=uid;m["token"]=token;m["studentId"]=uid;m["tokenSign"]=sign
        }else{
            m["osType"]="1";m["DeviceId"]=device.deviceId;m["deviceName"]=device.deviceName
            m["CustomDeviceId"]="${device.deviceId}_iOS_sportsWorld_campus";m["osVersion"]=device.osVersion
            m["logicPixel"]=device.logicPixel;m["physicPixel"]=device.physicPixel;m["cpuModel"]=device.cpuModel
            m["appVersion"]=IOS_APP_VERSION;m["isRoot"]=false;m["appInstallTime"]=device.appInstallTime;m["nonce"]=nonce
            if(uid>=1){m["uid"]=uid;if(token.isNotEmpty())m["token"]=token}
            m["timeStamp"]=ts;m["studentId"]=if(uid>=1)uid else 0
            if(uid>=1&&token.isNotEmpty())m["tokenSign"]=sign
        }
        return JSONObject(m.toMap()).toString().replace("\\/","/")
    }
    private fun cStringBytes(s:String):ByteArray{val b=s.toByteArray(Charsets.UTF_8);val i=b.indexOf(0);return if(i<0)b else b.copyOfRange(0,i)}
    fun fold32(value:String):Long{
        var h=0L
        for(byte in cStringBytes(value)){h=((((h and 0x00FFFFFFL) shl 8) or (byte.toLong() and 0xFF)) xor (h shr 24)) and 0xFFFFFFFFL}
        return h
    }
    private fun ror32(v:Long,bits:Int):Long=((v shr bits) or (v shl (32-bits))) and 0xFFFFFFFFL
    fun derivePaesKey(one:String,two:String,three:String,four:String):ByteArray{
        val vals=listOf(one,two,three,four)
        for(v in vals){val n=cStringBytes(v).size;if(n !in 8..12)throw IllegalArgumentException("keyData 长度必须为 8..12B")}
        val a=fold32(one);val b=fold32(two);val c=fold32(three);val d=fold32(four)
        var w9=c xor a
        var w10=w9 xor ror32(w9,24)
        w9=w10 xor ror32(w9,8);w10=w9 xor b;w9=w9 xor d
        var w8=d xor b;var w11=w8 xor ror32(w8,24);w8=w11 xor ror32(w8,8);w11=w8 xor a;w8=w8 xor c
        var w12=w8 and w10;w11=w11 xor w12;w12=w8 or w9;w8=w8 xor w9;w10=w10 xor w12
        w8=w10 xor (w8.inv() and 0xFFFFFFFFL);w12=w8 xor w11;w8=w8 or w11;w8=w8 xor w10;w10=w12 and (w10.inv() and 0xFFFFFFFFL);w9=w9 xor w10
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(w9.toInt()).putInt(w8.toInt()).putInt(w12.toInt()).putInt(w11.toInt()).array()
    }
    fun decryptResponse(raw:String,key:ByteArray,publicKey:RSAPublicKey=rsaPublicKey):JSONObject{
        var obj=JSONObject(raw.trim())
        if(obj.has("resp")){
            val r=obj.opt("resp")
            obj=when(r){is String->JSONObject(r);is JSONObject->r;else->obj}
        }
        if(!obj.has("r")||!obj.has("s")||!obj.has("v"))return obj
        val version=obj.opt("v")?.toString()?.toIntOrNull()?:throw IllegalArgumentException("响应版本错误")
        if(version!=101)throw IllegalArgumentException("响应版本错误: $version")
        val expected=rsaRecoveredDigest(obj.getString("s"))
        val layer1=aesDecrypt(key,unb64(obj.getString("r")))
        val actual=md5Hex(layer1)
        if(actual!=expected)throw IllegalArgumentException("响应验签失败")
        val env=JSONObject(String(layer1,Charsets.UTF_8))
        val outer=if(env.opt("d") is String)JSONObject(String(aesDecrypt(key,unb64(env.getString("d"))),Charsets.UTF_8))else env
        val data=outer.opt("data")
        return if(data is String)JSONObject(String(unb64(data),Charsets.UTF_8))else outer
    }
    fun md5UrlSign(url:String):String=md5Hex(url.replaceFirst("https://","http://")+SALT)
    private fun valueString(v:Any?):String=when(v){
        null->"null";is Boolean->v.toString();is String->v;is Float->if(v.isFinite()&&v==v.toLong().toFloat())v.toLong().toString()else v.toString();is Double->if(v.isFinite()&&v==v.toLong().toDouble())v.toLong().toString()else v.toString();is Number->v.toString();else->v.toString()
    }
    private fun signMap(values:Map<String,Any?>,hasRoomId:Boolean=false):List<Pair<String,String>>{
        val m=mutableListOf<Pair<String,String>>()
        for(k in uploadOrder)if(values.containsKey(k))m.add(k to valueString(values[k]))
        if(hasRoomId&&values.containsKey("roomId"))m.add("roomId" to valueString(values["roomId"]))
        return m.filter{(k,_)->k.lowercase(Locale.US)!="signature"}
    }
    fun originalSign(values:Map<String,Any?>,hasRoomId:Boolean=false):String=signMap(values,hasRoomId).sortedBy{it.first}.joinToString("&"){"${it.first}=${it.second}"}
    fun uploadSignature(values:Map<String,Any?>,hasRoomId:Boolean=false):String{
        val q=signMap(values,hasRoomId).sortedBy{it.first.lowercase(Locale.US)}.joinToString("&"){"${it.first}=${it.second}"}
        return md5Hex(q+SALT)
    }
    fun gzip(data:ByteArray):ByteArray{
        val baos=ByteArrayOutputStream();GZIPOutputStream(baos).use{it.write(data)};return baos.toByteArray()
    }
    fun gzipBase64(s:String):String=b64(gzip(s.toByteArray(Charsets.UTF_8)))
    fun gzipBase64(data:ByteArray):String=b64(gzip(data))

    // ---- 坐标系转换 ----
    private const val A=6378245.0;private const val EE=0.00669342162296594323
    private fun outOfChina(lat:Double,lng:Double)=lng<72.004||lng>137.8347||lat<0.8293||lat>55.8271
    private fun transformLat(x:Double,y:Double):Double{
        var r=-100.0+2.0*x+3.0*y+0.2*y*y+0.1*x*y+0.2*sqrt(abs(x))
        r+=(20.0*sin(6.0*x*Math.PI)+20.0*sin(2.0*x*Math.PI))*2.0/3.0
        r+=(20.0*sin(y*Math.PI)+40.0*sin(y/3.0*Math.PI))*2.0/3.0
        r+=(160.0*sin(y/12.0*Math.PI)+320*sin(y*Math.PI/30.0))*2.0/3.0
        return r
    }
    private fun transformLng(x:Double,y:Double):Double{
        var r=300.0+x+2.0*y+0.1*x*x+0.1*x*y+0.1*sqrt(abs(x))
        r+=(20.0*sin(6.0*x*Math.PI)+20.0*sin(2.0*x*Math.PI))*2.0/3.0
        r+=(20.0*sin(x*Math.PI)+40.0*sin(x/3.0*Math.PI))*2.0/3.0
        r+=(150.0*sin(x/12.0*Math.PI)+300.0*sin(x/30.0*Math.PI))*2.0/3.0
        return r
    }
    fun wgs84ToGcj02(lat:Double,lng:Double):Pair<Double,Double>{
        if(outOfChina(lat,lng))return lat to lng
        var dLat=transformLat(lng-105.0,lat-35.0);var dLng=transformLng(lng-105.0,lat-35.0)
        val radLat=lat/180.0*Math.PI;var magic=sin(radLat);magic=1-EE*magic*magic;val sqrtMagic=sqrt(magic)
        dLat=(dLat*180.0)/((A*(1-EE))/(magic*sqrtMagic)*Math.PI)
        dLng=(dLng*180.0)/(A/sqrtMagic*cos(radLat)*Math.PI)
        return (lat+dLat) to (lng+dLng)
    }
    fun gcj02ToBd09(lat:Double,lng:Double):Pair<Double,Double>{
        val z=sqrt(lng*lng+lat*lat)+0.00002*sin(lat*Math.PI*3000.0/180.0)
        val theta=atan2(lat,lng)+0.000003*cos(lng*Math.PI*3000.0/180.0)
        return (z*sin(theta)+0.006) to (z*cos(theta)+0.0065)
    }
    fun bd09ToGcj02(lat:Double,lng:Double):Pair<Double,Double>{
        val x=lng-0.0065;val y=lat-0.006
        val z=sqrt(x*x+y*y)-0.00002*sin(y*Math.PI*3000.0/180.0)
        val theta=atan2(y,x)-0.000003*cos(x*Math.PI*3000.0/180.0)
        return (z*sin(theta)) to (z*cos(theta))
    }
    fun wgs84ToBd09(lat:Double,lng:Double):Pair<Double,Double>{val g=wgs84ToGcj02(lat,lng);return gcj02ToBd09(g.first,g.second)}
    fun gcj02ToWgs84(lat:Double,lng:Double):Pair<Double,Double>{
        if(outOfChina(lat,lng))return lat to lng
        var wLat=lat;var wLng=lng
        repeat(6){val g=wgs84ToGcj02(wLat,wLng);wLat+=lat-g.first;wLng+=lng-g.second}
        return wLat to wLng
    }
    fun bd09ToWgs84(lat:Double,lng:Double):Pair<Double,Double>{val g=bd09ToGcj02(lat,lng);return gcj02ToWgs84(g.first,g.second)}
    fun haversineMeters(lat1:Double,lng1:Double,lat2:Double,lng2:Double):Double{
        val r=6371000.0;val dLat=Math.toRadians(lat2-lat1);val dLng=Math.toRadians(lng2-lng1)
        val a=sin(dLat/2)*sin(dLat/2)+cos(Math.toRadians(lat1))*cos(Math.toRadians(lat2))*sin(dLng/2)*sin(dLng/2)
        return 2*r*atan2(sqrt(a),sqrt(1-a))
    }
}
