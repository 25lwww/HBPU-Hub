package com.palmzzu.app.data.pickup.platform.sf

import com.palmzzu.app.data.pickup.platform.PickupJson
import com.palmzzu.app.data.pickup.platform.PlatformAdapter
import com.palmzzu.app.data.pickup.platform.arr
import com.palmzzu.app.data.pickup.platform.bool
import com.palmzzu.app.data.pickup.platform.md5Hex
import com.palmzzu.app.data.pickup.platform.obj
import com.palmzzu.app.data.pickup.platform.parseJsonObjectOrNull
import com.palmzzu.app.data.pickup.platform.pickupHttp
import com.palmzzu.app.data.pickup.platform.str
import com.palmzzu.app.domain.pickup.IdentityCode
import com.palmzzu.app.domain.pickup.PickupCredential
import com.palmzzu.app.domain.pickup.PickupDetail
import com.palmzzu.app.domain.pickup.PickupError
import com.palmzzu.app.domain.pickup.PickupLoginMode
import com.palmzzu.app.domain.pickup.PickupPackage
import com.palmzzu.app.domain.pickup.PickupSource
import com.palmzzu.app.domain.pickup.PickupUiStatus
import com.palmzzu.app.domain.pickup.TrackPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.random.Random

/**
 * 顺丰适配器：MIMP H5（短信 + 极验）与 e-mini 小程序两条链路。
 * 协议与字段照 nigong `SfAdapter` / `SfMimpClient` / `SfSigner` / `SfCrypto` 移植。
 */
class SfAdapter : PlatformAdapter {
    override val source: PickupSource = PickupSource.SF
    override val loginMode: PickupLoginMode = PickupLoginMode.SMS_AND_CAPTCHA
    override val supportsDetail: Boolean = true
    override val supportsIdentityCode: Boolean = false
    override val supportsTrackingSearch: Boolean = true
    override val pageSize: Int = 10

    private val mimp = SfMimpClient()
    private val throttleMutex = Mutex()
    private var lastCallAt = 0L

    private suspend fun throttle() {
        throttleMutex.withLock {
            val gap = lastCallAt + MIN_CALL_INTERVAL_MS + Random.nextLong(JITTER_MS + 1) - System.currentTimeMillis()
            if (gap > 0) delay(gap)
            lastCallAt = System.currentTimeMillis()
        }
    }

    private suspend fun call(
        token: String,
        method: String,
        path: String,
        body: String? = null,
        query: Map<String, String> = emptyMap(),
    ): JsonObject {
        throttle()
        val headers = LinkedHashMap<String, String>()
        headers.putAll(SfSigner.signedHeaders(method, token, body, query))
        headers["User-Agent"] = UA
        headers["Accept"] = "application/json, text/plain, */*"
        if (body != null) headers["Content-Type"] = "application/json; charset=utf-8"
        val url = if (query.isEmpty()) BASE_URL + path
        else BASE_URL + path + "?" + query.entries.joinToString("&") { "${it.key}=${it.value}" }
        val resp = pickupHttp(url = url, method = method, headers = headers, body = body)
        if (resp.code == 401) throw PickupError.NeedsRelogin(PickupSource.SF)
        if (resp.code !in 200..299) throw PickupError.Network(PickupSource.SF, java.io.IOException("HTTP ${resp.code}"))
        val root = parseJsonObjectOrNull(resp.body)
            ?: throw PickupError.Parse(PickupSource.SF, "响应不是 JSON 对象")
        return decryptEnvelope(root)
    }

    private fun decryptEnvelope(obj: JsonObject): JsonObject {
        val k = obj.str("k")
        val v = obj.str("v")
        if (k == null || v == null) return obj
        return try {
            parseJsonObjectOrNull(SfCrypto.decryptKv(k, v))
                ?: throw PickupError.Parse(PickupSource.SF, "解密后响应非 JSON 对象")
        } catch (e: PickupError) {
            throw e
        } catch (_: Exception) {
            throw PickupError.Parse(PickupSource.SF, "响应 AES 解密失败")
        }
    }

    private fun requireData(obj: JsonObject): JsonElement? {
        val success = obj.bool("success")
        val code = obj.str("code")
        val ok = success == true || (success == null && (code ?: "200") == "200")
        if (!ok) {
            val code = obj.str("code").orEmpty()
            if (code == "e-mini_200_B_101") throw PickupError.NeedsRelogin(PickupSource.SF)
            val msg = obj.str("msg").orEmpty()
            throw PickupError.Parse(
                PickupSource.SF,
                if (msg.isBlank()) "业务失败 $code" else "业务失败 $code $msg",
            )
        }
        return obj["data"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }
    }

    private fun searchWaybillBody(page: Int, billCode: String? = null, mobileSuffix: String? = null): String =
        buildJsonObject {
            put("pageNum", page)
            put("pageSize", 10)
            put("scanFlag", 0)
            if (!billCode.isNullOrBlank()) put("billCode", billCode)
            if (!mobileSuffix.isNullOrBlank()) put("mobileSuffix", mobileSuffix)
        }.toString()

    private fun parseTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000 else it }
        val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss")
        for (p in patterns) {
            runCatching { return SimpleDateFormat(p, Locale.CHINA).parse(raw)?.time }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun mapCampusExpress(obj: JsonObject): PickupPackage? {
        val station = obj.str("storeName").orEmpty()
        val code = obj.str("pickUpCode").orEmpty()
        val waitType = obj.str("waitingPickType").orEmpty()
        val trackingNo = obj.str("billCode") ?: obj.str("waybillNo") ?: obj.str("trackingNo")
        val idBase = listOf(station, code, trackingNo.orEmpty()).firstOrNull { it.isNotBlank() }
            ?: return null
        val id = stableId(trackingNo, idBase)
        val label = if (waitType == "1") "$station（丰巢柜）" else station
        val contacts = listOfNotNull(
            obj.str("originateContacts")?.let { "寄 $it" },
            obj.str("destinationContacts")?.let { "收 $it" },
        ).joinToString(" · ")
        val arrive = parseTime(obj.str("inTime") ?: obj.str("acceptTime") ?: obj.str("opTime")) ?: System.currentTimeMillis()
        val picked = obj.str("state") == "already_out_warehouse" || obj.str("outTime") != null
        return PickupPackage(
            id = id,
            source = PickupSource.SF,
            code = code,
            station = label,
            summary = contacts.takeIf { it.isNotBlank() },
            trackingNo = trackingNo,
            courier = "顺丰速运",
            arrivedAt = arrive,
            status = if (picked) PickupUiStatus.PICKED else PickupUiStatus.WAIT_PICKUP,
            updatedAt = System.currentTimeMillis(),
            raw = obj.toString(),
        )
    }

    private fun mapExpress(obj: JsonObject): PickupPackage? {
        val billCode = obj.str("billCode") ?: obj.str("waybillNo") ?: return null
        val state = obj.str("state")
        val outTime = obj.str("outTime")
        val status = when {
            state == "wait_out_warehouse" -> PickupUiStatus.WAIT_PICKUP
            state == "already_out_warehouse" || outTime != null -> PickupUiStatus.PICKED
            else -> PickupUiStatus.IN_TRANSIT
        }
        val arrive = parseTime(obj.str("inTime") ?: obj.str("acceptTime")) ?: System.currentTimeMillis()
        return PickupPackage(
            id = stableId(billCode, billCode),
            source = PickupSource.SF,
            code = obj.str("pickupCode").orEmpty(),
            station = obj.str("stationName").orEmpty(),
            summary = obj.str("stationAddress"),
            trackingNo = billCode,
            courier = "顺丰速运",
            arrivedAt = arrive,
            status = status,
            updatedAt = System.currentTimeMillis(),
            raw = obj.toString(),
        )
    }

    private fun stableId(trackingNo: String?, fallback: String): String {
        val tail = trackingNo?.takeIf { it.isNotBlank() } ?: fallback
        return "sf:$tail"
    }

    override suspend fun sendSmsCode(phone: String, payload: Map<String, String>) {
        val gt = payload.filterValues { it.isNotBlank() }
        if (gt.isEmpty()) throw PickupError.Parse(PickupSource.SF, "缺少极验四件套，请先完成滑块验证")
        mimp.sendValidCode(phone, gt)
    }

    override suspend fun loginWithSmsCode(
        phone: String,
        code: String,
        payload: Map<String, String>,
    ): PickupCredential {
        val cookie = mimp.loginByMobile(phone, code)
        return PickupCredential(
            source = PickupSource.SF,
            token = cookie,
            extra = mapOf("mobile" to phone, "mimp" to "1"),
            capturedAt = System.currentTimeMillis(),
        )
    }

    override suspend fun checkAlive(credential: PickupCredential): Boolean = try {
        if (credential.extra["mimp"] == "1") {
            mimp.queryStudentWaittingWaybill(credential.token)
        } else {
            call(credential.token, "GET", PATH_LOGIN_USER_INFO)
        }
        true
    } catch (_: PickupError.NeedsRelogin) {
        false
    } catch (_: Exception) {
        true
    }

    override suspend fun fetchExpressList(credential: PickupCredential, page: Int): List<PickupPackage> {
        if (credential.extra["mimp"] == "1") {
            if (page > 1) return emptyList()
            val rows = mimp.queryStudentWaittingWaybill(credential.token)
            return rows.mapNotNull { (it as? JsonObject)?.let(::mapCampusExpress) }
        }
        if (page > 1) return emptyList()
        val resp = call(credential.token, "POST", PATH_SEARCH_WAYBILL, searchWaybillBody(page))
        val data = requireData(resp)
        val records = (data as? JsonObject)?.arr("records") ?: JsonArray(emptyList())
        return records.mapNotNull { (it as? JsonObject)?.let(::mapExpress) }
    }

    override suspend fun fetchPickupCode(credential: PickupCredential, item: PickupPackage): String? {
        if (item.code.isNotBlank()) return item.code
        val trackingNo = item.trackingNo?.takeIf { it.isNotBlank() } ?: return null
        val resp = call(
            credential.token,
            "POST",
            PATH_GET_WAYBILL_PICKUP_CODE_V2,
            buildJsonObject {
                put("billCode", trackingNo)
                put("expressBrandCode", "SF")
            }.toString(),
        )
        val data = requireData(resp) as? JsonObject ?: return null
        return data.str("pickupCode") ?: data.str("code") ?: data.str("pickUpCode")
    }

    override suspend fun fetchDetail(credential: PickupCredential, item: PickupPackage): PickupDetail {
        val trackingNo = item.trackingNo?.takeIf { it.isNotBlank() }
            ?: throw PickupError.Parse(PickupSource.SF, "缺少运单号")
        val resp = call(
            credential.token,
            "GET",
            PATH_ROUTE_DETAIL,
            query = mapOf("billCode" to trackingNo, "expressBrandCode" to "SF"),
        )
        val data = requireData(resp)
        val tracks = findTracks(data)
        return PickupDetail(
            courier = "顺丰速运",
            statusDesc = tracks.firstOrNull()?.description,
            trackingNo = trackingNo,
            tracks = tracks,
        )
    }

    private fun findTracks(element: JsonElement?): List<TrackPoint> {
        val obj = element as? JsonObject
        if (obj != null) {
            val timeKeys = listOf("acceptTime", "opTime", "time", "scanTime", "operTime")
            val descKeys = listOf("remark", "opDesc", "description", "content", "desc", "opName")
            val hasTime = timeKeys.any { obj.str(it) != null }
            val hasDesc = descKeys.any { obj.str(it) != null }
            if (hasTime && hasDesc) return listOf(toTrackPoint(obj))
            for ((_, v) in obj) {
                val nested = findTracks(v)
                if (nested.isNotEmpty()) return nested
            }
            return emptyList()
        }
        val arr = element as? JsonArray ?: return emptyList()
        val direct = arr.mapNotNull { it as? JsonObject }
            .filter { o ->
                listOf("acceptTime", "opTime", "time", "scanTime", "operTime").any { o.str(it) != null } &&
                    listOf("remark", "opDesc", "description", "content", "desc", "opName").any { o.str(it) != null }
            }
        if (direct.isNotEmpty()) return direct.map(::toTrackPoint)
        for (v in arr) {
            val nested = findTracks(v)
            if (nested.isNotEmpty()) return nested
        }
        return emptyList()
    }

    private fun toTrackPoint(o: JsonObject): TrackPoint = TrackPoint(
        time = o.str("acceptTime") ?: o.str("opTime") ?: o.str("time") ?: o.str("scanTime") ?: o.str("operTime").orEmpty(),
        opName = o.str("opName") ?: o.str("status").orEmpty(),
        description = o.str("remark") ?: o.str("opDesc") ?: o.str("description") ?: o.str("content") ?: o.str("desc").orEmpty(),
    )

    override suspend fun fetchIdentityCode(credential: PickupCredential): IdentityCode =
        throw PickupError.Unsupported(PickupSource.SF)

    override suspend fun searchByTrackingNo(
        credential: PickupCredential,
        trackingNo: String,
        phoneTail: String?,
    ): PickupDetail {
        if (credential.extra["mimp"] == "1") {
            throw PickupError.Parse(PickupSource.SF, "MIMP 会话暂不支持单号查询，请使用顺丰令牌登录")
        }
        if (phoneTail.isNullOrBlank() || !Regex("^\\d{4}$").matches(phoneTail)) {
            throw PickupError.PhoneTailRequired(PickupSource.SF)
        }
        val resp = call(
            credential.token,
            "POST",
            PATH_SEARCH_WAYBILL,
            searchWaybillBody(1, billCode = trackingNo, mobileSuffix = phoneTail),
        )
        val data = requireData(resp)
        val records = (data as? JsonObject)?.arr("records")?.mapNotNull { it as? JsonObject }.orEmpty()
        val match = records.firstOrNull {
            (it.str("billCode") ?: it.str("waybillNo")).equals(trackingNo, ignoreCase = true)
        } ?: records.firstOrNull() ?: throw PickupError.Parse(PickupSource.SF, "未查询到该运单")
        val state = match.str("state")
        val statusText = when (state) {
            "wait_out_warehouse" -> "待取件"
            "already_out_warehouse" -> "已取件"
            else -> match.str("statusDesc") ?: "运输中"
        }
        val detail = runCatching { fetchDetail(credential, match.toPackage()) }.getOrNull()
        return PickupDetail(
            courier = "顺丰速运",
            statusDesc = statusText,
            trackingNo = trackingNo,
            sender = match.str("originateContacts"),
            receiver = match.str("destinationContacts"),
            tracks = detail?.tracks.orEmpty(),
        )
    }

    private fun JsonObject.toPackage(): PickupPackage {
        val bill = str("billCode") ?: str("waybillNo").orEmpty()
        return PickupPackage(
            id = stableId(bill, bill),
            source = PickupSource.SF,
            code = str("pickupCode").orEmpty(),
            station = str("stationName").orEmpty(),
            trackingNo = bill,
            arrivedAt = parseTime(str("inTime")) ?: System.currentTimeMillis(),
            status = PickupUiStatus.WAIT_PICKUP,
            raw = toString(),
        )
    }

    private companion object {
        const val BASE_URL = "https://ant.yshoufa.com"
        const val PATH_ROUTE_DETAIL = "/e-order/order/mini/route/detail"
        const val PATH_SEARCH_WAYBILL = "/e-mini/mini/searchWaybill"
        const val PATH_GET_WAYBILL_PICKUP_CODE_V2 = "/e-mini/warehouse/v2/getWaybillPickupCode"
        const val PATH_LOGIN_USER_INFO = "/e-uc/user/v2/loginUserInfo"
        const val MIN_CALL_INTERVAL_MS = 3000L
        const val JITTER_MS = 1000L
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36"
    }
}