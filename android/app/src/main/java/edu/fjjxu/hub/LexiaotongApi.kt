package edu.fjjxu.hub

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/** 乐校通 v3 API，协议参考 MYHealer/lexiaotong-api-research。 */
object LexiaotongClient {
    private const val BASE="https://v3-prod-beta-app.lxt6.cn"
    private const val SIGN_KEY="1FF75E512"
    class ApiException(message:String):Exception(message)
    data class LoginCode(val imageBase64:String)
    data class Session(val token:String,val phone:String,val schoolId:String,val investorId:String)

    private fun md5(s:String):String=MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString(""){String.format("%02x",it)}
    private fun sign(s:String)=md5(SIGN_KEY+s)
    private fun pad(s:String,len:Int)=if(s.length>=len)s else "0".repeat(len-s.length)+s
    private fun sumCheck(s:String):String{
        if(s.length%2!=0)return "00"
        var total=0;var i=0
        while(i<s.length){total+=s.substring(i,i+2).toInt(16);i+=2}
        return String.format(Locale.US,"%02X",total%256)
    }
    private fun xor(s:String):String{
        var v=0
        for(i in 0 until s.length/2)v=v xor s.substring(i*2,i*2+2).toInt(16)
        return String.format(Locale.US,"%02X",v)
    }
    private fun ghost():String{
        val ts=java.lang.Long.toHexString(System.currentTimeMillis())
        val ls=pad(ts,12)
        return (sumCheck(ls)+ls+xor(ls)).lowercase()
    }
    private fun enc(s:String):String=URLEncoder.encode(s,"UTF-8")
    private fun request(method:String,path:String,params:String="",body:String?=null,token:String?=null):JSONObject{
        val url=if(params.isBlank())BASE+path else BASE+path+"?"+params
        val conn=URL(url).openConnection() as HttpURLConnection
        conn.requestMethod=method
        conn.connectTimeout=10000;conn.readTimeout=15000
        conn.setRequestProperty("X-Sid","2021011300001")
        conn.setRequestProperty("X-Product-Ver","4.3.9")
        conn.setRequestProperty("X-clientType","1")
        conn.setRequestProperty("X-Ghost",ghost())
        conn.setRequestProperty("User-Agent","okhttp/3.12.1")
        if(!token.isNullOrBlank())conn.setRequestProperty("Cookie",token)
        val signed=body?:params
        conn.setRequestProperty("X-Sign",sign(signed))
        if(body!=null){
            conn.doOutput=true
            conn.setRequestProperty("Content-Type","application/json")
            conn.outputStream.use{it.write(body.toByteArray(Charsets.UTF_8))}
        }else{
            if(method=="POST"){conn.doOutput=true;conn.setRequestProperty("Content-Type","application/x-www-form-urlencoded");conn.outputStream.use{it.write(ByteArray(0))}}
        }
        val text=conn.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()}
        return try{JSONObject(text)}catch(e:Exception){throw ApiException("乐校通返回格式异常")}
    }
    private fun check(j:JSONObject):JSONObject{
        val code=j.optInt("Code",0)
        if(code!=0)throw ApiException(j.optString("Message").ifBlank{"请求失败（$code）"})
        return j
    }

    fun getLoginCode(phone:String):String{
        val params="account=${enc(phone)}"
        val j=check(request("GET","/user/authentication/getCode",params=params))
        return j.optString("Data")
    }

    fun login(phone:String,password:String,code:String):String{
        val inner=JSONObject().put("studentMobile",phone).put("loginPassword",password).put("code",code).toString()
        val enc=android.util.Base64.encodeToString(inner.toByteArray(Charsets.UTF_8),android.util.Base64.NO_WRAP)
        val payload=JSONObject().put("data",enc).toString()
        val url=URL(BASE+"/user/login/userLoginV2WithEncrypt")
        val conn=url.openConnection() as HttpURLConnection
        conn.requestMethod="POST";conn.connectTimeout=10000;conn.readTimeout=15000
        conn.setRequestProperty("X-Sid","2021011300001");conn.setRequestProperty("X-Product-Ver","4.3.9");conn.setRequestProperty("X-clientType","1");conn.setRequestProperty("X-Ghost",ghost());conn.setRequestProperty("User-Agent","okhttp/3.12.1")
        conn.setRequestProperty("Content-Type","application/json");conn.setRequestProperty("X-Sign",sign(payload))
        conn.doOutput=true;conn.outputStream.use{it.write(payload.toByteArray(Charsets.UTF_8))}
        val token=conn.getHeaderField("TokenInfo")?:conn.getHeaderField("tokenInfo")
        val cookie=conn.headerFields.entries.firstOrNull{it.key.equals("Set-Cookie",true)}?.value?.firstOrNull{it.contains("tokenInfo=")}?.substringAfter("tokenInfo=")?.substringBefore(";")
        val t=token?:cookie
        if(t.isNullOrBlank())throw ApiException("登录失败，请检查账号、密码或验证码")
        return if(t.startsWith("tokenInfo="))t else "tokenInfo=$t"
    }

    fun findDevices(token:String,schoolId:String,building:String,room:String):List<JSONObject>{
        fun lower(area:String)=check(request("GET","/baseDict/site/getLowerAreas",params="areaId=${enc(area)}",token=token)).optJSONArray("Data")
        fun rooms(area:String)=check(request("GET","/baseDict/site/getDormitoryOrPublicRoom",params="areaId=${enc(area)}",token=token)).optJSONArray("Data")
        val out=mutableListOf<JSONObject>()
        val a0=lower(schoolId)?:return out
        for(i0 in 0 until a0.length()){val l0=a0.optJSONObject(i0)?:continue
            val a1=lower(l0.optString("id"))?:continue
            for(i1 in 0 until a1.length()){val l1=a1.optJSONObject(i1)?:continue
                if(building.isNotBlank()&&!l1.optString("name").contains(building))continue
                val a2=lower(l1.optString("id"))?:continue
                for(i2 in 0 until a2.length()){val l2=a2.optJSONObject(i2)?:continue
                    val a3=rooms(l2.optString("id"))?:continue
                    for(i3 in 0 until a3.length()){val l3=a3.optJSONObject(i3)?:continue
                        if(room.isNotBlank()&&!l3.optString("name").contains(room))continue
                        val body=JSONObject().put("siteId",l3.optString("id")).put("siteFlag",l3.optInt("siteFlag",0)).put("typeId",1).toString()
                        val r=check(request("POST","/mgapp/machine/getMachineByLocation",body=body,token=token)).optJSONArray("Data")
                        if(r!=null)for(k in 0 until r.length()){val d=r.optJSONObject(k)?:continue;d.put("_area","${l0.optString("name")}/${l1.optString("name")}/${l2.optString("name")}/${l3.optString("name")}");out.add(d)}
                    }
                }
            }
        }
        return out
    }

    fun queryBalance(token:String,schoolId:String,investorId:String,walletKey:String):JSONObject{
        val params="walletKey=${enc(walletKey)}&schoolId=${enc(schoolId)}&investorId=${enc(investorId)}"
        return check(request("GET","/paymentV1/app/wallet/find",params=params,token=token))
    }

    fun openValve(token:String,machineId:String,typeId:Int=1,deviceVer:String="01,A4"):JSONObject{
        val info=JSONObject().put("handleType",0).put("lastPosMoney","0000").put("lastPosSerial","0000").put("machineData","").put("machinePwdVer","").put("machineRandom",JSONObject.NULL).put("netFlag","0000").put("orderId","").put("type",0)
        val body=JSONObject().put("channelWay",4).put("typeId",typeId).put("deviceVer",deviceVer).put("machineId",machineId).put("firmwareVer","").put("machineInfoJson",info).toString()
        return check(request("POST","/bath/valve/open",body=body,token=token))
    }

    fun closeValve(token:String,machineId:String,typeId:Int=1,deviceVer:String="01,A4"):JSONObject{
        val info=JSONObject().put("handleType",0).put("lastPosMoney","0000").put("lastPosSerial","0000").put("machineData","").put("machinePwdVer","").put("machineRandom",JSONObject.NULL).put("netFlag","0000").put("orderId","").put("type",0)
        val body=JSONObject().put("channelWay",4).put("typeId",typeId).put("deviceVer",deviceVer).put("machineId",machineId).put("firmwareVer","").put("machineInfoJson",info).toString()
        return check(request("POST","/bath/valve/close",body=body,token=token))
    }
}
