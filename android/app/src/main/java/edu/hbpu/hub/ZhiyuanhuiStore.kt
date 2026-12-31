package edu.hbpu.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 志愿汇会话只保存在本机，使用 Android Keystore AES-GCM 加密。 */
object ZhiyuanhuiStore {
    private const val PREF="zyh_secure"
    private const val KEY="session_v1"
    private const val ALIAS="edu.hbpu.hub.zyh.aes"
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
    fun save(c:Context,s:ZhiyuanhuiApi.Session):Boolean=runCatching{
        val j=JSONObject().put("authorization",s.authorization).put("userId",s.userId).put("platformId",s.platformId).put("username",s.username)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val iv=cipher.iv
        val packed=iv+cipher.doFinal(j.toString().toByteArray(Charsets.UTF_8))
        prefs(c).edit().putString(KEY,Base64.encodeToString(packed,Base64.NO_WRAP)).commit()
    }.getOrDefault(false)
    fun load(c:Context):ZhiyuanhuiApi.Session?=runCatching{
        val packed=prefs(c).getString(KEY,null)?:return null
        val bytes=Base64.decode(packed,Base64.NO_WRAP);require(bytes.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        val j=JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        ZhiyuanhuiApi.Session(j.getString("authorization"),j.getString("userId"),j.optString("platformId","3"),j.optString("username"))
    }.getOrNull()
    fun clear(c:Context){prefs(c).edit().clear().apply()}
    private const val CODE_PREF="zyh_codes"
    private fun codePrefs(c:Context)=c.getSharedPreferences(CODE_PREF,Context.MODE_PRIVATE)
    private fun codeKey(userId:String)="sign_code_$userId"
    fun signCode(c:Context,userId:String):String=codePrefs(c).getString(codeKey(userId),"")?: ""
    fun saveSignCode(c:Context,userId:String,code:String){if(code.isBlank())codePrefs(c).edit().remove(codeKey(userId)).apply() else codePrefs(c).edit().putString(codeKey(userId),code).apply()}
    fun clearSignCode(c:Context,userId:String){codePrefs(c).edit().remove(codeKey(userId)).apply()}
}
