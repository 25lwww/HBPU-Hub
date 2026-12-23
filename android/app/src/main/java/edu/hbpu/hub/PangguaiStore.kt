package edu.hbpu.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PgFavorite(
    val key:String,val value:String,val machineUrl:String,val goodsId:String,val name:String
)

/** 胖乖生活令牌使用 Keystore 加密；验证码不落盘；收藏按手机号隔离。 */
object PangguaiStore {
    private const val PREF="pg_secure"
    private const val ALIAS="edu.hbpu.hub.pg.aes"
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
    fun deviceId(c:Context):String{
        val p=prefs(c);var id=p.getString("device_id",null)
        if(id.isNullOrBlank()){id=UUID.randomUUID().toString().uppercase();p.edit().putString("device_id",id).apply()}
        return id
    }
    fun saveSession(c:Context,s:PgSession):Boolean=runCatching{
        val j=JSONObject().put("token",s.token).put("phone",s.phone)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val packed=cipher.iv+cipher.doFinal(j.toString().toByteArray(Charsets.UTF_8))
        prefs(c).edit().putString(SESSION,Base64.getEncoder().encodeToString(packed)).commit()
    }.getOrDefault(false)
    fun loadSession(c:Context):PgSession?=runCatching{
        val packed=prefs(c).getString(SESSION,null)?:return null
        val bytes=Base64.getDecoder().decode(packed);require(bytes.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        val j=JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        PgSession(j.getString("token"),j.getString("phone"))
    }.getOrNull()
    fun clearSession(c:Context){prefs(c).edit().remove(SESSION).apply()}

    fun favorites(c:Context,phone:String):List<PgFavorite>{
        val raw=prefs(c).getString("fav_$phone",null)?:return emptyList()
        return runCatching{
            val arr=JSONArray(raw);val out=mutableListOf<PgFavorite>()
            for(i in 0 until arr.length()){val o=arr.optJSONObject(i)?:continue;out.add(PgFavorite(o.optString("key"),o.optString("value"),o.optString("machineUrl"),o.optString("goodsId"),o.optString("name")))}
            out
        }.getOrDefault(emptyList())
    }
    fun saveFavorites(c:Context,phone:String,list:List<PgFavorite>){
        val arr=JSONArray();list.take(50).forEach{o->arr.put(JSONObject().put("key",o.key).put("value",o.value).put("machineUrl",o.machineUrl).put("goodsId",o.goodsId).put("name",o.name))}
        prefs(c).edit().putString("fav_$phone",arr.toString()).apply()
    }
    fun addFavorite(c:Context,phone:String,fav:PgFavorite):List<PgFavorite>{
        val current=favorites(c,phone).filterNot{it.goodsId==fav.goodsId||it.value==fav.value}.toMutableList()
        current.add(0,fav);val trimmed=current.take(50);saveFavorites(c,phone,trimmed);return trimmed
    }
    fun removeFavorite(c:Context,phone:String,goodsId:String):List<PgFavorite>{
        val current=favorites(c,phone).filterNot{it.goodsId==goodsId};saveFavorites(c,phone,current);return current
    }
}
