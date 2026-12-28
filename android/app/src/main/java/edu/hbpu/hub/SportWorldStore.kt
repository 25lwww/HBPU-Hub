package edu.hbpu.hub

import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.TypedValue
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.roundToInt

/** 运动世界会话、设备指纹与点位缓存。会话使用 Android Keystore AES-GCM。 */
object SportWorldStore {
    private const val PREF="sw_secure"
    private const val KEY="session_v1"
    private const val ALIAS="edu.hbpu.hub.sw.aes"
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
    fun saveSession(c:Context,s:SwSession):Boolean=runCatching{
        val j=JSONObject().put("uid",s.uid).put("token",s.token).put("unid",s.unid).put("name",s.name)
            .put("weight",s.weight).put("username",s.username).put("deviceId",s.deviceId)
            .put("installTime",s.installTime).put("platform",s.platform)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val packed=cipher.iv+cipher.doFinal(j.toString().toByteArray(Charsets.UTF_8))
        prefs(c).edit().putString(KEY,Base64.getEncoder().encodeToString(packed)).commit()
    }.getOrDefault(false)
    fun loadSession(c:Context):SwSession?=runCatching{
        val packed=prefs(c).getString(KEY,null)?:return null
        val bytes=Base64.getDecoder().decode(packed);require(bytes.size>12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        val j=JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        SwSession(j.getLong("uid"),j.getString("token"),j.optString("unid","0"),j.optString("name"),j.optDouble("weight",68.0),j.optString("username"),j.optString("deviceId"),j.optLong("installTime"),j.optString("platform","android"))
    }.getOrNull()
    fun clearSession(c:Context){prefs(c).edit().remove(KEY).apply()}

    fun savePoints(c:Context,uid:Long,points:JSONObject){
        prefs(c).edit().putString("points_$uid",points.toString()).putLong("points_ts_$uid",System.currentTimeMillis()).apply()
    }
    fun loadPoints(c:Context,uid:Long,maxAgeMs:Long=300_000):JSONObject?{
        val ts=prefs(c).getLong("points_ts_$uid",0L);if(System.currentTimeMillis()-ts>maxAgeMs)return null
        return runCatching{JSONObject(prefs(c).getString("points_$uid","")?:return null)}.getOrNull()
    }

    fun androidDevice(c:Context):SwDevice{
        val p=prefs(c)
        var did=p.getString("device_id",null)
        if(did.isNullOrBlank()){did=UUID.randomUUID().toString().uppercase(Locale.US);p.edit().putString("device_id",did).apply()}
        var install=p.getLong("install_time",0L)
        if(install<=0L){install=System.currentTimeMillis()-90L*24*3600*1000;p.edit().putLong("install_time",install).apply()}
        val dm=c.resources.displayMetrics
        val physW=dm.widthPixels;val physH=dm.heightPixels
        val wPx=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,1f,dm)
        val logicW=(physW/wPx).roundToInt().coerceAtLeast(1);val logicH=(physH/wPx).roundToInt().coerceAtLeast(1)
        val cpu=Build.SUPPORTED_ABIS.firstOrNull()?:"arm64-v8a"
        return SwDevice("android",did!!,Build.MODEL,Build.VERSION.RELEASE,"${logicW}x${logicH}","${physW}x${physH}",cpu,install)
    }
    fun sessionToClient(c:Context,s:SwSession):SwClient{
        val dev=androidDevice(c).copy(deviceId=s.deviceId,appInstallTime=s.installTime,platform=s.platform)
        return SwClient(dev,s.uid,s.token,s.unid,s.name,s.weight)
    }
}
