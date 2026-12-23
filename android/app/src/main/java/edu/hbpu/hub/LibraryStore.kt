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

/** 图书馆登录态（token/cookie/个人编号）使用 Keystore 加密保存。 */
object LibraryStore {
    private const val PREF="lib_secure"
    private const val ALIAS="edu.hbpu.hub.lib.aes"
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
    fun saveSession(c:Context,s:LibSession):Boolean=runCatching{
        val j=JSONObject().put("token",s.token).put("cookie",s.cookie).put("accNo",s.accNo).put("name",s.name).put("logonName",s.logonName)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val packed=cipher.iv+cipher.doFinal(j.toString().toByteArray(Charsets.UTF_8))
        prefs(c).edit().putString(SESSION,Base64.getEncoder().encodeToString(packed)).commit()
    }.getOrDefault(false)
    fun loadSession(c:Context):LibSession?=runCatching{
        val packed=prefs(c).getString(SESSION,null)?:return null
        val bytes=Base64.getDecoder().decode(packed);require(bytes.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        val j=JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        LibSession(j.optString("token"),j.optString("cookie"),j.optString("accNo"),j.optString("name"),j.optString("logonName"))
    }.getOrNull()
    fun clearSession(c:Context){prefs(c).edit().remove(SESSION).apply()}
}
