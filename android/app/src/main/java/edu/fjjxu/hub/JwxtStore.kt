package edu.fjjxu.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Local-only encrypted storage for JWXT account credentials (Android Keystore AES-GCM). */
object JwxtStore {
    private const val PREF="jwxt_secure"
    private const val KEY="credentials_v1"
    private const val ALIAS="edu.fjjxu.hub.jwxt.aes"

    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }

    fun saveCredentials(context:Context,account:String,password:String):Boolean=runCatching{
        val json=JSONObject().put("account",account).put("password",password).toString()
        // AndroidKeyStore GCM keys require randomized encryption; the keystore supplies the IV.
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val iv=cipher.iv
        val packed=iv+cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit()
            .putString(KEY,Base64.encodeToString(packed,Base64.NO_WRAP)).commit()
    }.getOrDefault(false)

    fun loadCredentials(context:Context):Pair<String,String>?=runCatching{
        val packed=context.getSharedPreferences(PREF,Context.MODE_PRIVATE).getString(KEY,null)?:return null
        val bytes=Base64.decode(packed,Base64.NO_WRAP)
        require(bytes.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        val json=JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        json.getString("account") to json.getString("password")
    }.getOrNull()

    fun clear(context:Context){
        context.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit().clear().apply()
    }
}
