package edu.fjjxu.hub

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.security.SecureRandom
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Encrypted per-account device favourites and in-progress order journal. */
object QizhiStore {
    private const val PREF="qizhi_secure"
    private const val ALIAS="edu.fjjxu.hub.qizhi.data"
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    private fun seal(text:String):String {val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());val iv=c.iv;return Base64.encodeToString(iv+c.doFinal(text.toByteArray()),Base64.NO_WRAP)}
    private fun open(value:String?):String?=runCatching{val b=Base64.decode(value,Base64.NO_WRAP);val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b,0,12));String(c.doFinal(b.copyOfRange(12,b.size)))}.getOrNull()
    private fun owner(s:QizhiClient.Session)="${s.userId}:${s.projectId}:${s.accountId}"
    private fun prefs(c:Context)=c.getSharedPreferences(PREF,0)
    fun favorites(c:Context,s:QizhiClient.Session):List<JSONObject> = runCatching{val raw=open(prefs(c).getString("fav:${owner(s)}",null))?:return emptyList();val a=JSONArray(raw);(0 until a.length()).mapNotNull{a.optJSONObject(it)}}.getOrDefault(emptyList())
    fun saveFavorites(c:Context,s:QizhiClient.Session,items:List<JSONObject>){val a=JSONArray();items.forEach{a.put(it)};prefs(c).edit().putString("fav:${owner(s)}",seal(a.toString())).apply()}
    fun saveOrder(c:Context,s:QizhiClient.Session,deviceId:String,sn:String,order:String,startedAt:Long,autoEndAt:Long){prefs(c).edit().putString("order:${owner(s)}",seal(JSONObject().put("deviceId",deviceId).put("sn",sn).put("order",order).put("started",startedAt).put("autoEnd",autoEndAt).toString())).apply()}
    fun activeOrder(c:Context,s:QizhiClient.Session):JSONObject?=open(prefs(c).getString("order:${owner(s)}",null))?.let{runCatching{JSONObject(it)}.getOrNull()}
    fun clearOrder(c:Context,s:QizhiClient.Session){prefs(c).edit().remove("order:${owner(s)}").apply()}
    fun saveBleSession(c:Context,s:QizhiClient.Session,json:String,startedAt:Long){prefs(c).edit().putString("ble:${owner(s)}",seal(JSONObject().put("json",json).put("started",startedAt).toString())).apply()}
    fun bleSession(c:Context,s:QizhiClient.Session):JSONObject?=open(prefs(c).getString("ble:${owner(s)}",null))?.let{runCatching{JSONObject(it)}.getOrNull()}
    fun clearBleSession(c:Context,s:QizhiClient.Session){prefs(c).edit().remove("ble:${owner(s)}").apply()}
    fun autoEndAt(c:Context,s:QizhiClient.Session):Long=prefs(c).getLong("autoe:${owner(s)}",0L)
    fun setAutoEndAt(c:Context,s:QizhiClient.Session,value:Long){prefs(c).edit().putLong("autoe:${owner(s)}",value).apply()}
    // 待对账结算：关阀后金额可能延迟到账（短时用水、服务端结算滞后），先记下来事后核对
    fun pendingSettlements(c:Context,s:QizhiClient.Session):List<PendingSettlement> = runCatching{
        val raw=open(prefs(c).getString("pending:${owner(s)}",null))?:return emptyList()
        val a=JSONArray(raw)
        (0 until a.length()).mapNotNull{a.optJSONObject(it)}.map{PendingSettlement(it.optString("orderNo"),it.optString("sn"),it.optString("deviceName"),it.optLong("startedAt"),it.optLong("createdAt"),it.optInt("elapsedSec"))}
    }.getOrDefault(emptyList())
    private fun savePendingSettlements(c:Context,s:QizhiClient.Session,items:List<PendingSettlement>){
        val a=JSONArray(); items.forEach{i->a.put(JSONObject().put("orderNo",i.orderNo).put("sn",i.sn).put("deviceName",i.deviceName).put("startedAt",i.startedAt).put("createdAt",i.createdAt).put("elapsedSec",i.elapsedSec))}
        prefs(c).edit().putString("pending:${owner(s)}",seal(a.toString())).apply()
    }
    fun addPendingSettlement(c:Context,s:QizhiClient.Session,item:PendingSettlement){
        val list=pendingSettlements(c,s).filter{it.orderNo!=item.orderNo}
        savePendingSettlements(c,s,list+item)
    }
    fun removePendingSettlement(c:Context,s:QizhiClient.Session,orderNo:String){
        savePendingSettlements(c,s,pendingSettlements(c,s).filter{it.orderNo!=orderNo})
    }
    fun toggleFavorite(c:Context,s:QizhiClient.Session,device:QizhiClient.FullDevice):Boolean{
        val list=favorites(c,s).toMutableList();val key=if(device.projectId.isNotBlank())"${device.projectId}:${device.sn}" else "${device.sn}:${device.mac}"
        val index=list.indexOfFirst{val k=if(it.optString("projectId").isNotBlank())"${it.optString("projectId")}:${it.optString("snCode")}" else "${it.optString("snCode")}:${it.optString("macAddress")}";k==key}
        if(index>=0){list.removeAt(index);saveFavorites(c,s,list);return false}
        list.add(JSONObject().put("projectId",device.projectId).put("deviceId",device.id).put("deviceName",device.name).put("snCode",device.sn).put("macAddress",device.mac).put("withholdMoney",device.withhold).put("onlineStatusId",device.online).put("bigTypeId",device.bigTypeId).put("smallTypeId",device.smallTypeId).put("isBle",device.isBle));saveFavorites(c,s,list);return true
    }
}

data class PendingSettlement(val orderNo:String,val sn:String,val deviceName:String,val startedAt:Long,val createdAt:Long,val elapsedSec:Int)
