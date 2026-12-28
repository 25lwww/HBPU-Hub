package edu.hbpu.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 慧新易校令牌使用 Keystore 加密；房间、低电量阈值与历史按学号保存。 */
object HuiXinStore {
    private const val PREF="hx_secure"
    private const val ALIAS="edu.hbpu.hub.hx.aes"
    private const val SESSION="session_v1"
    private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    fun saveSession(c:Context,s:HxSession):Boolean=runCatching{
        val j=JSONObject().put("accessToken",s.accessToken).put("tokenType",s.tokenType).put("refreshToken",s.refreshToken)
            .put("sno",s.sno).put("name",s.name).put("expiresAt",s.expiresAt).put("username",s.username)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val packed=cipher.iv+cipher.doFinal(j.toString().toByteArray(Charsets.UTF_8))
        prefs(c).edit().putString(SESSION,Base64.getEncoder().encodeToString(packed)).commit()
    }.getOrDefault(false)
    fun loadSession(c:Context):HxSession?=runCatching{
        val packed=prefs(c).getString(SESSION,null)?:return null
        val bytes=Base64.getDecoder().decode(packed);require(bytes.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        val j=JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        HxSession(j.getString("accessToken"),j.optString("tokenType","bearer"),j.optString("refreshToken"),j.optString("sno"),j.optString("name"),j.optLong("expiresAt"),j.optString("username"))
    }.getOrNull()
    fun clearSession(c:Context){prefs(c).edit().remove(SESSION).apply()}

    fun saveRoom(c:Context,room:HxRoom){
        val j=JSONObject().put("feeitemid",room.feeitemid).put("campusId",room.campusId).put("campusName",room.campusName)
            .put("buildingId",room.buildingId).put("buildingName",room.buildingName).put("roomId",room.roomId)
            .put("roomName",room.roomName).put("pricePerKwh",room.pricePerKwh).put("sno",room.sno)
        prefs(c).edit().putString("room",j.toString()).apply()
    }
    fun loadRoom(c:Context,sno:String):HxRoom?=runCatching{
        val raw=prefs(c).getString("room",null)?:return null
        val j=JSONObject(raw);if(j.optString("sno")!=sno)return null
        HxRoom(j.optString("feeitemid","221"),j.getString("campusId"),j.optString("campusName"),j.getString("buildingId"),
            j.optString("buildingName"),j.getString("roomId"),j.optString("roomName"),j.optDouble("pricePerKwh",0.55),j.optString("sno"))
    }.getOrNull()
    fun roomSno(c:Context):String=prefs(c).getString("room",null)?.let{runCatching{JSONObject(it).optString("sno")}.getOrNull()}.orEmpty()

    fun alertEnabled(c:Context,sno:String)=prefs(c).getBoolean("alert_enabled_$sno",false)
    fun alertThreshold(c:Context,sno:String)=prefs(c).getFloat("alert_threshold_$sno",10f).toDouble()
    fun saveAlert(c:Context,sno:String,enabled:Boolean,threshold:Double){
        prefs(c).edit().putBoolean("alert_enabled_$sno",enabled).putFloat("alert_threshold_$sno",threshold.toFloat()).apply()
    }
    fun lastAlertAt(c:Context,sno:String):Long=prefs(c).getLong("alert_at_$sno",0L)
    fun markAlert(c:Context,sno:String){prefs(c).edit().putLong("alert_at_$sno",System.currentTimeMillis()).apply()}

    fun history(c:Context,sno:String):List<HxReading>{
        val raw=prefs(c).getString("history_$sno",null)?:return emptyList()
        return runCatching{
            val arr=JSONArray(raw);val out=mutableListOf<HxReading>()
            for(i in 0 until arr.length()){
                val o=arr.optJSONObject(i)?:continue
                out.add(HxReading(o.optDouble("surplus",0.0),if(o.has("total"))o.optDouble("total") else null,o.optDouble("balance",0.0),
                    o.optString("roomLabel"),o.optString("campus"),o.optString("building"),o.optString("roomRaw"),o.optLong("ts")))
            }
            out.sortedByDescending{it.timestamp}
        }.getOrDefault(emptyList())
    }
    fun appendHistory(c:Context,sno:String,r:HxReading,max:Int=30):List<HxReading>{
        val current=history(c,sno).toMutableList()
        current.add(0,r)
        val trimmed=current.take(max)
        val arr=JSONArray();trimmed.forEach{o->
            arr.put(JSONObject().put("surplus",o.surplusKwh).put("total",o.totalKwh).put("balance",o.balanceRmb)
                .put("roomLabel",o.roomLabel).put("campus",o.campusLabel).put("building",o.buildingLabel)
                .put("roomRaw",o.roomLabelRaw).put("ts",o.timestamp))
        }
        prefs(c).edit().putString("history_$sno",arr.toString()).apply()
        return trimmed
    }
    fun saveHistory(c:Context,sno:String,list:List<HxReading>,max:Int=30){
        val arr=JSONArray();list.take(max).forEach{o->
            arr.put(JSONObject().put("surplus",o.surplusKwh).put("total",o.totalKwh).put("balance",o.balanceRmb)
                .put("roomLabel",o.roomLabel).put("campus",o.campusLabel).put("building",o.buildingLabel)
                .put("roomRaw",o.roomLabelRaw).put("ts",o.timestamp))
        }
        prefs(c).edit().putString("history_$sno",arr.toString()).apply()
    }
}
