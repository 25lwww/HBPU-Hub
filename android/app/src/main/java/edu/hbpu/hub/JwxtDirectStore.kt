package edu.hbpu.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 正方教务登录 Cookie 会话；账号密码不在本类保存。 */
object JwxtDirectStore {
    private const val PREF="jwxt_direct_secure"
    private const val ALIAS="edu.hbpu.hub.jwxtdirect.aes"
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
    fun saveSession(c:Context,s:JwxtDirectSession):Boolean=runCatching{
        val cookies=JSONObject();s.cookies.forEach{cookies.put(it.key,it.value)}
        val j=JSONObject().put("username",s.username).put("name",s.name).put("cookies",cookies)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val packed=cipher.iv+cipher.doFinal(j.toString().toByteArray(Charsets.UTF_8))
        prefs(c).edit().putString(SESSION,Base64.getEncoder().encodeToString(packed)).commit()
    }.getOrDefault(false)
    fun loadSession(c:Context):JwxtDirectSession?=runCatching{
        val packed=prefs(c).getString(SESSION,null)?:return null
        val bytes=Base64.getDecoder().decode(packed);require(bytes.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        val j=JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        val map=mutableMapOf<String,String>();val obj=j.optJSONObject("cookies")?:JSONObject()
        obj.keys().forEach{map[it]=obj.optString(it)}
        JwxtDirectSession(j.optString("username"),j.optString("name"),map)
    }.getOrNull()
    fun clear(c:Context){prefs(c).edit().remove(SESSION).apply()}
}
