package edu.fjjxu.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 快递取件数据本地加密存储：Android Keystore AES-GCM，不落明文。 */
object PickupStore {
    data class Item(
        val id: String, val platform: String, val station: String, val code: String,
        val time: Long, val picked: Boolean, val pickedAt: Long = 0L
    )
    private const val PREF = "pickup_secure"
    private const val ALIAS = "jiangxia_pickup_key"
    private const val KEY_RETENTION = "pickup_picked_retention_days"

    fun retentionDays(c: Context): Int = c.getSharedPreferences(PREF, 0).getInt(KEY_RETENTION, 7).coerceIn(1, 365)
    fun setRetentionDays(c: Context, days: Int) {
        c.getSharedPreferences(PREF, 0).edit().putInt(KEY_RETENTION, days.coerceIn(1, 365)).apply()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return kg.generateKey()
    }
    private fun enc(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }
    private fun dec(s: String): String {
        val raw = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        return String(c.doFinal(raw.copyOfRange(12, raw.size)))
    }
    private fun read(c: Context): List<Item> = runCatching {
        val s = c.getSharedPreferences(PREF, 0).getString("data", "") ?: return emptyList()
        if (s.isBlank()) return emptyList()
        val arr = JSONArray(dec(s))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Item(o.optString("id"), o.optString("platform"), o.optString("station"), o.optString("code"), o.optLong("time"), o.optBoolean("picked"), o.optLong("pickedAt"))
        }
    }.getOrDefault(emptyList())

    private fun write(c: Context, list: List<Item>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("platform", it.platform).put("station", it.station).put("code", it.code)
                .put("time", it.time).put("picked", it.picked).put("pickedAt", it.pickedAt))
        }
        c.getSharedPreferences(PREF, 0).edit().putString("data", enc(arr.toString())).apply()
    }

    /** 读取并自动清除已取件超过保留天数的条目（默认 7 天）。 */
    fun load(c: Context): List<Item> {
        val all = read(c)
        val cutoff = System.currentTimeMillis() - retentionDays(c) * 24L * 3600_000L
        val kept = all.filterNot { it.picked && (if (it.pickedAt > 0) it.pickedAt else it.time) < cutoff }
        if (kept.size != all.size) write(c, kept)
        return kept
    }
    fun save(c: Context, list: List<Item>) = write(c, list)
    fun add(c: Context, platform: String, station: String, code: String) {
        val list = load(c).toMutableList()
        if (list.any { it.code == code && it.station == station }) return
        list.add(0, Item(UUID.randomUUID().toString(), platform, station, code, System.currentTimeMillis(), false)); write(c, list)
    }
    fun restore(c: Context, item: Item) {
        val list = load(c).filterNot { it.id == item.id }.toMutableList()
        list.add(0, item); write(c, list)
    }
    fun update(c: Context, id: String, station: String, code: String) =
        write(c, load(c).map { if (it.id == id) it.copy(station = station, code = code) else it })
    fun remove(c: Context, id: String) = write(c, load(c).filterNot { it.id == id })
    fun togglePicked(c: Context, id: String) = write(c, load(c).map {
        if (it.id == id) it.copy(picked = !it.picked, pickedAt = if (it.picked) 0L else System.currentTimeMillis()) else it
    })
    fun addExternal(c: Context, platform: String, station: String, code: String, time: Long, picked: Boolean) {
        if (code.isBlank()) return
        val list = load(c).toMutableList()
        if (list.any { it.code == code && it.station == station }) return
        list.add(0, Item(UUID.randomUUID().toString(), platform, station, code, time, picked, if (picked) time else 0L)); write(c, list)
    }
    fun saveAccounts(c: Context, json: String) { c.getSharedPreferences(PREF, 0).edit().putString("accounts", enc(json)).apply() }
    fun loadAccounts(c: Context): String = runCatching {
        val s = c.getSharedPreferences(PREF, 0).getString("accounts", "").orEmpty(); if (s.isBlank()) "" else dec(s)
    }.getOrDefault("")
    fun saveIdentity(c: Context, source: String, type: String, content: String) { c.getSharedPreferences(PREF, 0).edit().putString("identity_$source", enc("$type|$content")).apply() }
    fun loadIdentity(c: Context, source: String): Pair<String, String>? = runCatching {
        val s = c.getSharedPreferences(PREF, 0).getString("identity_$source", "").orEmpty(); if (s.isBlank()) return null
        val v = dec(s); v.substringBefore('|') to v.substringAfter('|')
    }.getOrNull()
}
