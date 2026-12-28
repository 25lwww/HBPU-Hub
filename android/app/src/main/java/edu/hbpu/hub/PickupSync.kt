package edu.hbpu.hub

import android.content.Context
import android.util.Base64
import com.palmzzu.app.data.pickup.platform.PlatformAdapter
import com.palmzzu.app.data.pickup.platform.pdd.PddAdapter
import com.palmzzu.app.data.pickup.platform.pdd.PddAntiContent
import com.palmzzu.app.data.pickup.platform.sf.SfAdapter
import com.palmzzu.app.data.pickup.platform.taobao.TaobaoAdapter
import com.palmzzu.app.domain.pickup.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 平台账号登录与取件同步（适配器移植自 PalmZZU；凭证本地 AES-GCM 加密）。 */
object PickupSync {
    val supported = listOf(PickupSource.TAOBAO, PickupSource.PDD, PickupSource.SF)

    private var cachedAdapters: Map<PickupSource, PlatformAdapter>? = null

    @Synchronized
    private fun adapters(c: Context): Map<PickupSource, PlatformAdapter> {
        cachedAdapters?.let { return it }
        val app = c.applicationContext
        val map = linkedMapOf(
            PickupSource.TAOBAO to TaobaoAdapter(),
            PickupSource.PDD to PddAdapter(PddAntiContent(app)),
            PickupSource.SF to SfAdapter()
        )
        cachedAdapters = map
        return map
    }

    fun load(c: Context): MutableMap<PickupSource, PickupCredential> {
        val out = mutableMapOf<PickupSource, PickupCredential>()
        runCatching {
            val raw = PickupStore.loadAccounts(c); if (raw.isBlank()) return out
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val src = runCatching { PickupSource.valueOf(o.optString("source")) }.getOrNull() ?: continue
                val extra = mutableMapOf<String, String>()
                val ex = o.optJSONObject("extra") ?: JSONObject()
                ex.keys().forEach { k -> extra[k] = ex.optString(k) }
                out[src] = PickupCredential(src, o.optString("token"), extra, o.optLong("capturedAt"))
            }
        }
        return out
    }

    fun save(c: Context, map: Map<PickupSource, PickupCredential>) {
        val arr = JSONArray()
        map.forEach { (src, cred) ->
            val ex = JSONObject(); cred.extra.forEach { (k, v) -> ex.put(k, v) }
            arr.put(JSONObject().put("source", src.name).put("token", cred.token).put("extra", ex).put("capturedAt", cred.capturedAt))
        }
        PickupStore.saveAccounts(c, arr.toString())
    }

    fun exportAccounts(c: Context): String {
        val arr = JSONArray()
        load(c).forEach { (src, cred) ->
            val ex = JSONObject(); cred.extra.forEach { (k, v) -> ex.put(k, v) }
            arr.put(JSONObject().put("source", src.name).put("token", cred.token).put("extra", ex).put("capturedAt", cred.capturedAt))
        }
        return arr.toString()
    }
    fun importAccounts(c: Context, json: String, overwrite: Boolean) {
        if (json.isBlank()) return
        runCatching {
            val arr = parseAccounts(json) ?: return
            val map = if (overwrite) mutableMapOf() else load(c)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val src = runCatching { PickupSource.valueOf(o.optString("source")) }.getOrNull() ?: continue
                val extra = mutableMapOf<String, String>(); val e = o.optJSONObject("extra") ?: JSONObject()
                e.keys().forEach { k -> extra[k] = e.optString(k) }
                map[src] = PickupCredential(src, o.optString("token"), extra, o.optLong("capturedAt"))
            }
            save(c, map)
        }
    }

    /** 双端统一格式是 [{source,token,extra,capturedAt}]；顺带兼容 iOS 旧版备份的 {"taobao":"<base64>",...}。 */
    private fun parseAccounts(json: String): JSONArray? {
        val raw = json.trim()
        if (raw.startsWith("[")) return JSONArray(raw)
        // 旧版 iOS：顶层是对象，每个值是 base64 编码的凭证 JSON
        val obj = JSONObject(raw)
        val out = JSONArray()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val src = when (k.lowercase()) { "taobao" -> "TAOBAO"; "pdd" -> "PDD"; "sf" -> "SF"; else -> k.uppercase() }
            val b64 = obj.optString(k)
            if (b64.isBlank()) continue
            val inner = runCatching {
                JSONObject(String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
            }.getOrNull() ?: continue
            val extra = JSONObject()
            inner.optJSONObject("extra")?.let { e -> e.keys().forEach { ek -> extra.put(ek, e.optString(ek)) } }
            out.put(JSONObject()
                .put("source", src)
                .put("token", inner.optString("token"))
                .put("extra", extra)
                .put("capturedAt", inner.optLong("capturedAt")))
        }
        return out
    }

    suspend fun sendCode(c: Context, source: PickupSource, phone: String, payload: Map<String, String> = emptyMap()): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { adapters(c)[source]?.sendSmsCode(phone.trim(), payload) ?: throw IllegalStateException("平台不支持") }.map { }
    }

    suspend fun login(c: Context, source: PickupSource, phone: String, code: String): Result<PickupCredential> = withContext(Dispatchers.IO) {
        runCatching {
            val cred = adapters(c)[source]?.loginWithSmsCode(phone.trim(), code.trim()) ?: throw IllegalStateException("平台不支持")
            val m = load(c); m[source] = cred; save(c, m); cred
        }
    }

    suspend fun syncAll(c: Context): String = withContext(Dispatchers.IO) {
        val creds = load(c)
        if (creds.isEmpty()) return@withContext "还没有登录任何平台账号"
        val adapters = adapters(c); var added = 0; val msgs = mutableListOf<String>()
        for ((src, cred) in creds) {
            val ad = adapters[src] ?: continue
            try {
                if (!ad.checkAlive(cred)) { msgs += "${src.displayName} 登录失效，请重新登录"; continue }
                val all = mutableListOf<PickupPackage>()
                var page = 1
                while (page <= 10) {
                    val list = ad.fetchExpressList(cred, page)
                    if (list.isEmpty()) break
                    all += list
                    if (list.size < ad.pageSize) break
                    page++
                }
                var count = 0
                all.forEach { p ->
                    var code = p.code
                    if (code.isBlank()) code = runCatching { ad.fetchPickupCode(cred, p) }.getOrNull().orEmpty()
                    if (code.isNotBlank()) {
                        PickupStore.addExternal(c, src.displayName, p.station.ifBlank { "快递" }, code, p.arrivedAt, p.status == PickupUiStatus.PICKED)
                        count++
                    }
                }
                added += count
                runCatching { val ic = ad.fetchIdentityCode(cred); PickupStore.saveIdentity(c, src.name, ic.type, ic.content) }
                msgs += "${src.displayName}: ${all.size} 件"
            } catch (e: PickupError) { msgs += "${src.displayName}: ${e.message}" }
            catch (e: Exception) { msgs += "${src.displayName}: ${e.message ?: e.javaClass.simpleName}" }
        }
        "同步完成，抓到 $added 条取件码；" + msgs.joinToString("；")
    }

    suspend fun identity(c: Context, source: PickupSource): Result<IdentityCode> = withContext(Dispatchers.IO) {
        runCatching {
            val cred = load(c)[source] ?: throw IllegalStateException("请先登录 ${source.displayName}")
            adapters(c)[source]?.fetchIdentityCode(cred) ?: throw IllegalStateException("该平台不支持身份码")
        }
    }

    /** WebView 完成平台安全验证后，把网页 Cookie 交回适配器换取凭证。 */
    suspend fun completeVerification(c: Context, source: PickupSource, cookies: Map<String, String>): Result<PickupCredential> = withContext(Dispatchers.IO) {
        runCatching {
            val cred = adapters(c)[source]?.completeVerification(cookies) ?: throw IllegalStateException("平台不支持")
            val m = load(c); m[source] = cred; save(c, m); cred
        }
    }

    /** 按运单号查询物流（需要已登录且支持单号查询的平台，顺丰可能需要手机后4位）。 */
    suspend fun track(c: Context, trackingNo: String, phoneTail: String = ""): Result<PickupDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val creds = load(c); if (creds.isEmpty()) throw IllegalStateException("请先登录平台账号")
            val ads = adapters(c); var last = ""
            for ((src, cred) in creds) {
                val ad = ads[src] ?: continue
                if (!ad.supportsTrackingSearch) continue
                try {
                    return@runCatching ad.searchByTrackingNo(cred, trackingNo.trim(), phoneTail.trim().ifBlank { null })
                } catch (e: PickupError.PhoneTailRequired) { last = "顺丰查询需要收件手机后 4 位" }
                catch (e: PickupError.NeedsRelogin) { last = "${src.displayName} 登录失效" }
                catch (e: Exception) { last = e.message ?: e.javaClass.simpleName }
            }
            throw IllegalStateException(last.ifBlank { "没有已登录且支持单号查询的平台" })
        }
    }
}
