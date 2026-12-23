package com.palmzzu.app.data.pickup.platform.pdd

import com.palmzzu.app.data.pickup.platform.PlatformAdapter
import com.palmzzu.app.data.pickup.platform.arr
import com.palmzzu.app.data.pickup.platform.obj
import com.palmzzu.app.data.pickup.platform.parseJsonObjectOrNull
import com.palmzzu.app.data.pickup.platform.pickupHttp
import com.palmzzu.app.data.pickup.platform.str
import com.palmzzu.app.domain.pickup.IdentityCode
import com.palmzzu.app.domain.pickup.PickupCodeRules
import com.palmzzu.app.domain.pickup.PickupCredential
import com.palmzzu.app.domain.pickup.PickupDetail
import com.palmzzu.app.domain.pickup.PickupError
import com.palmzzu.app.domain.pickup.PickupLoginMode
import com.palmzzu.app.domain.pickup.PickupPackage
import com.palmzzu.app.domain.pickup.PickupSource
import com.palmzzu.app.domain.pickup.PickupUiStatus
import com.palmzzu.app.domain.pickup.TrackPoint
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 拼多多适配器：快递助手（trackbox list）+ 多多驿站（station/package）双源聚合，短信验证码登录。
 * 接口与字段映射依据 nigong `PddAdapter` 的 smali（19 个缺失方法用 dexdump 还原）+ docs/protocols.md。
 */
class PddAdapter(antiContent: PddAntiContent) : PlatformAdapter {
    override val source: PickupSource = PickupSource.PDD
    override val loginMode: PickupLoginMode = PickupLoginMode.SMS_CODE
    override val supportsDetail: Boolean = true
    override val supportsIdentityCode: Boolean = true
    override val supportsTrackingSearch: Boolean = true
    override val pageSize: Int = 20

    private val anti = antiContent

    private suspend fun postApi(credential: PickupCredential, path: String, body: String): JsonObject {
        var lastError: PickupError? = null
        for (attempt in 0..1) {
            try {
                return postApiOnce(credential, path, body)
            } catch (e: PickupError.RateLimited) {
                lastError = e
                if (attempt == 0) delay(2800L) else throw e
            }
        }
        throw lastError ?: PickupError.RateLimited(PickupSource.PDD)
    }

    private suspend fun postApiOnce(credential: PickupCredential, path: String, body: String): JsonObject {
        val antiContent = anti.generate()
        val token = credential.token
        if (token.isBlank()) throw PickupError.NeedsRelogin(PickupSource.PDD)
        val extra = credential.extra
        val cookie = buildString {
            append("PDDAccessToken=").append(token)
            extra["pdd_user_id"]?.takeIf { it.isNotBlank() }?.let { append("; pdd_user_id=").append(it) }
            (extra["pdd_user_uin"] ?: extra["pdd_uin"])?.takeIf { it.isNotBlank() }?.let { append("; pdd_user_uin=").append(it) }
        }
        val resp = try {
            pickupHttp(
                url = "$PROXY_BASE$path?pdduid=0",
                method = "POST",
                headers = mapOf(
                    "User-Agent" to WX_UA,
                    "Cookie" to cookie,
                    "anti-content" to antiContent,
                    "Referer" to "https://mobile.yangkeduo.com/",
                    "Content-Type" to "application/json;charset=UTF-8",
                ),
                body = body,
            )
        } catch (e: java.io.IOException) {
            throw PickupError.Network(PickupSource.PDD, e)
        }
        if (resp.code == 401) throw PickupError.NeedsRelogin(PickupSource.PDD)
        if (resp.code == 403) throw PickupError.Parse(PickupSource.PDD, "拼多多接口被风控拦截（HTTP 403），请稍后重试")
        if (resp.code !in 200..299) throw PickupError.Network(PickupSource.PDD, java.io.IOException("HTTP ${resp.code}"))
        val json = parseJsonObjectOrNull(resp.body)
            ?: throw PickupError.Parse(PickupSource.PDD, "响应非 JSON：${resp.body.take(120)}")
        val err = json.str("error_code").orEmpty()
        val msg = json.str("error_msg").orEmpty()
        when (err) {
            "", "0" -> Unit
            "40001" -> throw PickupError.NeedsRelogin(PickupSource.PDD)
            "43001", "43002", "46001", "52001" -> throw PickupError.RateLimited(PickupSource.PDD)
            "54001", "54002", "56001" -> throw PickupError.Parse(PickupSource.PDD, "需要完成拼多多验证：$msg ($err)")
            else -> {
                if (json.str("success") == "false" || err.isNotBlank()) {
                    if (isLoginError(err, msg)) throw PickupError.NeedsRelogin(PickupSource.PDD)
                    throw PickupError.Parse(PickupSource.PDD, "$msg ($err)")
                }
            }
        }
        return json
    }

    /** 只有明确的登录/token 失效才判掉线；避免把风控提示、普通业务失败误判为需要重新登录。 */
    private fun isLoginError(code: String, msg: String): Boolean {
        if (code == "40001") return true
        val text = msg.lowercase(Locale.ROOT)
        return PDD_LOGIN_KEYWORDS.any { text.contains(it) }
    }

    private fun parseTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000 else it }
        val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd HH:mm")
        for (p in patterns) {
            runCatching { return SimpleDateFormat(p, Locale.CHINA).parse(raw)?.time }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun extractPickCode(o: JsonObject): String? {
        val raw = o.str("pick_code") ?: o.str("pickup_code") ?: o.str("verify_code") ?: return null
        val cleaned = raw.removePrefix("取件码").trim(':', '：', ' ')
        if (cleaned.isBlank()) return null
        // 平台提示语（如“取件出示单号后五位 00371”）不是真实取件码，交给菜鸟驿站包裹取真实取件码。
        if (cleaned.any { it.code in 19968..40958 }) return null
        return cleaned
    }

    private fun carrierFromDesc(desc: String?): String? {
        if (desc.isNullOrBlank()) return null
        return PickupCodeRules.CARRIERS.entries.firstOrNull { desc.contains(it.key) }?.value
    }

    private fun extractPickupCodeFromDesc(desc: String?): String? {
        if (desc.isNullOrBlank()) return null
        return Regex("(?:取件码|取货码|提货码|取件凭据)[:：\\s]*([A-Za-z0-9-]{3,16})")
            .find(desc)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun extractStation(desc: String?): String? {
        if (desc == null) return null
        Regex("到达\\[([^\\]]+)\\]([^，。\\s]{2,25})").find(desc)?.let { return (it.groupValues[1] + it.groupValues[2]).trim() }
        if (Regex("投递|派送|代收|驿站|放至|存放").containsMatchIn(desc)) {
            Regex("【([^】]+)】").find(desc)?.let { return it.groupValues[1].trim() }
        }
        return null
    }

    private fun resolveStatus(code: Long?, desc: String?, desc2: String?, station: String?): PickupUiStatus {
        val d = desc.orEmpty()
        val d2 = desc2.orEmpty()
        if (code == 500L || code == 50L || d.contains("签收") || d.contains("已取")) return PickupUiStatus.PICKED
        if (!station.isNullOrBlank() || code == 400L || code == 40L || d.contains("待取") || d2.contains("待取") ||
            d2.contains("代收") || d2.contains("驿站") || Regex("到达\\[([^\\]]+)\\]").containsMatchIn(d2)
        ) return PickupUiStatus.WAIT_PICKUP
        return if (code == 200L || code == 20L || code == 300L || code == 30L) PickupUiStatus.IN_TRANSIT else PickupUiStatus.IN_TRANSIT
    }

    private fun mapAssistantItem(o: JsonObject): PickupPackage? {
        val tracking = o.str("tracking_number")?.takeIf { it.isNotBlank() } ?: return null
        val statusCode = o.str("status_type")?.toLongOrNull()
        val statusDesc = o.str("status_type_desc")
        val trackDesc = o.str("track_desc")
        val station = extractStation(trackDesc) ?: extractStation(statusDesc)
        val code = extractPickupCodeFromDesc(trackDesc) ?: extractPickCode(o).orEmpty()
        val arrived = parseTime(o.str("operation_time") ?: o.str("update_time")) ?: System.currentTimeMillis()
        return PickupPackage(
            id = "pdd:$tracking",
            source = PickupSource.PDD,
            code = code,
            station = station.orEmpty(),
            summary = o.str("goods_name") ?: o.str("shipping_name"),
            trackingNo = tracking,
            orderNo = o.str("order_sn")?.takeIf { it.isNotBlank() },
            courier = o.str("shipping_name")?.takeIf { it.isNotBlank() }
                ?: carrierFromDesc(trackDesc)
                ?: "拼多多快递",
            arrivedAt = arrived,
            status = resolveStatus(statusCode, statusDesc, trackDesc, station),
            updatedAt = System.currentTimeMillis(),
            raw = o.toString(),
        )
    }

    private fun mapStationItem(o: JsonObject): PickupPackage? {
        val tracking = o.str("tracking_number")?.takeIf { it.isNotBlank() } ?: return null
        val code = extractPickCode(o) ?: extractPickupCodeFromDesc(o.str("track_desc")).orEmpty()
        val station = o.str("station_name")?.takeIf { it.isNotBlank() }
        val status = resolveStatus(o.str("status_type")?.toLongOrNull(), o.str("status_type_desc"), o.str("track_desc"), station)
        val arrived = parseTime(o.str("operation_time") ?: o.str("in_time") ?: o.str("update_time")) ?: System.currentTimeMillis()
        return PickupPackage(
            id = "pdd:$tracking",
            source = PickupSource.PDD,
            code = code,
            station = station.orEmpty(),
            summary = o.str("goods_name") ?: o.str("company_name") ?: o.str("address"),
            trackingNo = tracking,
            orderNo = o.str("order_sn")?.takeIf { it.isNotBlank() },
            courier = o.str("shipping_name")?.takeIf { it.isNotBlank() }
                ?: o.str("company_name")?.takeIf { it.isNotBlank() }
                ?: carrierFromDesc(o.str("track_desc")),
            arrivedAt = arrived,
            status = status,
            updatedAt = System.currentTimeMillis(),
            raw = o.toString(),
        )
    }

    private fun collectTrackingObjects(el: JsonObject, out: MutableList<JsonObject>) {
        if (el.str("tracking_number") != null) {
            out.add(el)
            return
        }
        el.forEach { (_, v) ->
            when (v) {
                is JsonObject -> collectTrackingObjects(v, out)
                is JsonArray -> v.forEach { item -> (item as? JsonObject)?.let { collectTrackingObjects(it, out) } }
                else -> Unit
            }
        }
    }

    private suspend fun postLogin(path: String, phone: String, code: String?): PddLoginPayload {
        val antiContent = anti.generate()
        val body = JSONObject().apply {
            put("mobile", phone)
            if (!code.isNullOrBlank()) put("code", code)
            put("anti_content", antiContent)
            put("add_cookie", true)
            put("support_enhance_type", 6)
            put("login_app_id", 155)
            put("country_id", 1)
            put("tel_code", 86)
        }
        val resp = try {
            pickupHttp(
                url = "$PROXY_BASE$path?pdduid=0",
                method = "POST",
                headers = mapOf(
                    "User-Agent" to WX_UA,
                    "Accept" to "application/json, text/plain, */*",
                    "anti-content" to antiContent,
                    "Referer" to "https://mobile.yangkeduo.com/login.html",
                    "Origin" to "https://mobile.yangkeduo.com",
                    "Content-Type" to "application/json;charset=UTF-8",
                ),
                body = body.toString(),
            )
        } catch (e: java.io.IOException) {
            throw PickupError.Network(PickupSource.PDD, e)
        }
        val json = parseJsonObjectOrNull(resp.body)
        if (json == null) {
            if (resp.code == 403) {
                throw PickupError.NeedsVerification(PickupSource.PDD, PDD_WEB_LOGIN_URL)
            }
            if (resp.code !in 200..299) {
                throw PickupError.Network(PickupSource.PDD, java.io.IOException("HTTP ${resp.code}"))
            }
            throw PickupError.LoginFailed("拼多多登录响应格式异常，请稍后重试")
        }
        val payload = parsePddLoginPayload(json, resp.setCookies)
        val err = payload.errorCode
        val msg = payload.errorMessage
        if (err.isNotBlank() && err != "0") {
            when (err) {
                "43001", "43002", "46001", "52001" -> throw PickupError.RateLimited(PickupSource.PDD)
                "54001", "54002", "56001" -> throw PickupError.NeedsVerification(PickupSource.PDD, PDD_WEB_LOGIN_URL)
                "40001" -> throw PickupError.LoginFailed("拼多多登录会话已失效，请重新验证")
                else -> throw PickupError.LoginFailed(msg.ifBlank { "拼多多登录失败（$err）" })
            }
        }
        if (payload.success == false) {
            val text = msg.lowercase(Locale.ROOT)
            if (text.contains("验证") && !text.contains("验证码")) {
                throw PickupError.NeedsVerification(PickupSource.PDD, PDD_WEB_LOGIN_URL)
            }
            throw PickupError.LoginFailed(msg.ifBlank { "拼多多登录失败，请重试" })
        }
        if (resp.code == 403) {
            // HTTP 403 但无明确业务错误码：按风控挑战处理，交给官方网页完成安全验证
            throw PickupError.NeedsVerification(PickupSource.PDD, PDD_WEB_LOGIN_URL)
        }
        if (resp.code !in 200..299) {
            throw PickupError.Network(PickupSource.PDD, java.io.IOException("HTTP ${resp.code}"))
        }
        return payload
    }

    override suspend fun sendSmsCode(phone: String, payload: Map<String, String>) {
        if (!Regex("^1\\d{10}$").matches(phone)) throw PickupError.LoginFailed("请输入 11 位手机号")
        postLogin("/api/sigerus/mobile/code/request", phone, null)
    }

    override suspend fun loginWithSmsCode(
        phone: String,
        code: String,
        payload: Map<String, String>,
    ): PickupCredential {
        val result = postLogin("/api/sigerus/login_mobile", phone, code.trim())
        val token = result.accessToken?.takeIf { it.isNotBlank() }
            ?: throw PickupError.LoginFailed("拼多多登录响应缺少登录凭证，请重试")
        val extra = LinkedHashMap<String, String>()
        result.uid?.takeIf { it.isNotBlank() }?.let { extra["pdd_user_id"] = it }
        result.uin?.takeIf { it.isNotBlank() }?.let { extra["pdd_uin"] = it }
        return PickupCredential(PickupSource.PDD, token, extra, System.currentTimeMillis())
    }

    override suspend fun completeVerification(cookies: Map<String, String>): PickupCredential {
        val token = cookies["PDDAccessToken"]
            ?: cookies["pdd_access_token"]
            ?: cookies["access_token"]
        if (token.isNullOrBlank()) throw PickupError.LoginFailed("拼多多安全验证未完成，请重试")
        val extra = LinkedHashMap<String, String>()
        (cookies["pdd_user_id"] ?: cookies["uid"])?.takeIf { it.isNotBlank() }?.let { extra["pdd_user_id"] = it }
        (cookies["pdd_user_uin"] ?: cookies["pdd_uin"] ?: cookies["uin"])?.takeIf { it.isNotBlank() }
            ?.let { extra["pdd_uin"] = it }
        return PickupCredential(PickupSource.PDD, token, extra, System.currentTimeMillis())
    }

    override suspend fun checkAlive(credential: PickupCredential): Boolean = try {
        val json = postApi(credential, API_STATION_PACKAGE, "{}")
        json.str("error_code") != "40001"
    } catch (_: PickupError.NeedsRelogin) {
        false
    } catch (_: Exception) {
        // 网络/风控等非登录错误：无法判定为掉线，返回 true 让 Repository 保留登录态
        true
    }

    override suspend fun fetchExpressList(credential: PickupCredential, page: Int): List<PickupPackage> {
        if (credential.token.isBlank()) throw PickupError.NeedsRelogin(PickupSource.PDD)
        val out = LinkedHashMap<String, PickupPackage>()
        val offset = ((page - 1).coerceAtLeast(0)) * 20
        var firstError: Exception? = null
        try {
            val listJson = postApi(
                credential,
                API_ASSISTANT_LIST,
                "{\"offset\":$offset,\"count\":20,\"channel\":\"express\",\"entry_source\":\"assistant_search\",\"status_type\":0,\"query_type\":0}",
            )
            val result = listJson.obj("result")
            val arr = result?.arr("track_info_list") ?: JsonArray(emptyList())
            arr.mapNotNull { (it as? JsonObject)?.let(::mapAssistantItem) }
                .forEach { out[it.trackingNo ?: it.id] = it }
        } catch (e: PickupError.NeedsRelogin) {
            throw e
        } catch (e: Exception) {
            firstError = e
            // 快递助手失败继续驿站源（与上游一致）
        }
        if (page <= 1 || out.isEmpty()) {
            try {
                val stationJson = postApi(credential, API_STATION_PACKAGE, "{\"entry_source\":\"WX\"}")
                val objs = ArrayList<JsonObject>()
                stationJson.obj("result")?.let { collectTrackingObjects(it, objs) }
                objs.mapNotNull(::mapStationItem).forEach { item ->
                    val key = item.trackingNo ?: item.id
                    val old = out[key]
                    if (old == null) {
                        out[key] = item
                    } else {
                        out[key] = old.copy(
                            code = old.code.ifBlank { item.code },
                            station = old.station.ifBlank { item.station },
                            summary = old.summary ?: item.summary,
                            orderNo = old.orderNo ?: item.orderNo,
                            courier = old.courier ?: item.courier,
                            arrivedAt = minOf(old.arrivedAt, item.arrivedAt),
                            status = if (old.status == PickupUiStatus.PICKED) old.status else item.status,
                        )
                    }
                }
            } catch (e: PickupError.NeedsRelogin) {
                throw e
            } catch (e: Exception) {
                if (firstError == null) firstError = e
                // 驿站失败保留快递助手数据
            }
        }
        if (page <= 1) {
            try {
                fetchUnshippedOrders(credential).forEach { order ->
                    val existing = out.values.firstOrNull { it.orderNo == order.orderNo }
                    if (existing == null) out[order.id] = order
                }
            } catch (e: PickupError.NeedsRelogin) {
                throw e
            } catch (_: Exception) {
                // 订单列表失败不影响已同步的快递轨迹
            }
        }
        if (out.isEmpty() && firstError != null) throw firstError
        return out.values.toList()
    }

    private suspend fun fetchUnshippedOrders(credential: PickupCredential): List<PickupPackage> {
        val body = "{\"type\":2,\"page\":1,\"size\":20,\"origin_host_name\":\"mobile.yangkeduo.com\",\"scene\":\"order_list_h5\"}"
        val json = try {
            postApi(credential, API_ORDER_LIST_V4, body)
        } catch (e: PickupError.NeedsRelogin) {
            throw e
        } catch (_: Exception) {
            postApi(credential, API_ORDER_LIST_V3, body)
        }
        val root = json.obj("result") ?: json
        val orders = ArrayList<JsonObject>()
        (root.arr("orders") ?: json.arr("orders"))?.forEach { (it as? JsonObject)?.let(orders::add) }
        if (orders.isEmpty()) collectOrderObjects(root, orders)
        return orders.mapNotNull(::mapOrderListItem)
    }

    private fun collectOrderObjects(el: JsonObject, out: MutableList<JsonObject>) {
        val sn = el.str("order_sn")
        if (!sn.isNullOrBlank()) {
            out.add(el)
            return
        }
        el.forEach { (_, v) ->
            when (v) {
                is JsonObject -> collectOrderObjects(v, out)
                is JsonArray -> v.forEach { item -> (item as? JsonObject)?.let { collectOrderObjects(it, out) } }
                else -> Unit
            }
        }
    }

    private fun mapOrderListItem(o: JsonObject): PickupPackage? {
        val orderSn = o.str("order_sn")?.takeIf { it.isNotBlank() } ?: return null
        val goods = o.arr("goods")?.firstOrNull() as? JsonObject
        val title = goods?.str("goods_name") ?: goods?.str("goods_title") ?: goods?.str("title")
            ?: o.str("goods_name") ?: o.str("goods_title") ?: o.str("order_title") ?: "拼多多订单"
        val statusText = o.str("order_status_desc") ?: o.str("status_desc") ?: o.str("status_text").orEmpty()
        val status = when {
            statusText.contains("签收") || statusText.contains("完成") -> PickupUiStatus.PICKED
            statusText.contains("待收货") || statusText.contains("运输") ||
                statusText.contains("派送") || statusText.contains("已发货") -> PickupUiStatus.IN_TRANSIT
            else -> PickupUiStatus.UNSHIPPED
        }
        val created = parseTime(
            o.str("order_time") ?: o.str("created_time") ?: o.str("create_time")
                ?: o.str("order_create_time") ?: o.str("pay_time"),
        ) ?: System.currentTimeMillis()
        return PickupPackage(
            id = "pdd:order:$orderSn",
            source = PickupSource.PDD,
            code = "",
            station = "",
            summary = title,
            trackingNo = null,
            orderNo = orderSn,
            courier = null,
            arrivedAt = created,
            status = status,
            updatedAt = System.currentTimeMillis(),
            raw = null,
        )
    }

    override suspend fun fetchPickupCode(credential: PickupCredential, item: PickupPackage): String? {
        if (item.code.isNotBlank()) return item.code
        val tracking = item.trackingNo ?: return null
        return try {
            val json = postApi(credential, API_STATION_PACKAGE, "{\"entry_source\":\"WX\"}")
            val objs = ArrayList<JsonObject>()
            json.obj("result")?.let { collectTrackingObjects(it, objs) }
            objs.mapNotNull(::mapStationItem).firstOrNull { it.trackingNo == tracking }?.code?.takeIf { it.isNotBlank() }
                ?: extractPickupCodeFromDesc(item.raw)
        } catch (_: Exception) {
            extractPickupCodeFromDesc(item.raw)
        }
    }

    override suspend fun fetchDetail(credential: PickupCredential, item: PickupPackage): PickupDetail {
        val orderNo = item.orderNo?.takeIf { it.isNotBlank() }
        val tracking = item.trackingNo?.takeIf { it.isNotBlank() }
        if (tracking == null && item.status == PickupUiStatus.UNSHIPPED) {
            return PickupDetail(
                courier = item.courier,
                goodsName = item.summary,
                statusDesc = "待发货，等待商家发货",
                trackingNo = "",
                tracks = emptyList(),
            )
        }
        var shipping: JsonObject? = null
        if (orderNo != null) {
            shipping = try {
                getApi(
                    credential,
                    "/order/$orderNo/shipping?query_type=2&entry_source=2&ts=${System.currentTimeMillis()}",
                ).obj("shipping")
            } catch (e: PickupError.NeedsRelogin) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val traces = ArrayList<TrackPoint>()
        parseShippingTraces(shipping)?.let(traces::addAll)
        var latestInfo: String? = null
        var latestTime: String? = null
        if (orderNo != null && traces.isEmpty()) {
            val latest = try {
                postApi(
                    credential,
                    "/api/express/track/latest",
                    JSONObject().put("orderSn", orderNo).put("source", "APP").toString(),
                )
            } catch (e: PickupError.NeedsRelogin) {
                throw e
            } catch (_: Exception) {
                null
            }?.obj("result")
            latestInfo = latest?.str("info")?.takeIf { it.isNotBlank() }
            latestTime = latest?.str("time")
            if (latestInfo != null) {
                traces += TrackPoint(time = latestTime.orEmpty(), opName = "", description = latestInfo)
            }
        }
        val resolvedTracking = shipping?.str("tracking_number")?.takeIf { it.isNotBlank() } ?: tracking
        if (resolvedTracking == null) {
            if (item.status == PickupUiStatus.UNSHIPPED) {
                return PickupDetail(
                    courier = item.courier,
                    goodsName = item.summary,
                    statusDesc = "待发货，等待商家发货",
                    trackingNo = "",
                    tracks = emptyList(),
                )
            }
            throw PickupError.Parse(PickupSource.PDD, "缺少运单号")
        }
        val courier = shipping?.str("shipping_name")?.takeIf { it.isNotBlank() } ?: item.courier ?: "拼多多快递"
        val fallbackStatus = when {
            item.status == PickupUiStatus.PICKED -> "已签收"
            latestInfo != null -> latestInfo.substringBefore(" | ").take(24)
            else -> "运输中"
        }
        val statusDesc = traces.firstOrNull()?.opName?.takeIf { it.isNotBlank() } ?: fallbackStatus
        return PickupDetail(
            courier = courier,
            goodsName = item.summary,
            statusDesc = statusDesc,
            trackingNo = resolvedTracking,
            sender = shipping?.str("sender_name") ?: shipping?.str("sender"),
            receiver = shipping?.str("address")?.takeIf { it.isNotBlank() },
            tracks = traces,
        )
    }

    private fun parseShippingTraces(shipping: JsonObject?): List<TrackPoint>? {
        val arr = shipping?.arr("traces") ?: return null
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val info = o.str("info") ?: o.str("desc") ?: o.str("status_type_desc") ?: return@mapNotNull null
            if (info.isBlank()) return@mapNotNull null
            TrackPoint(
                time = o.str("display_time") ?: o.str("time") ?: o.str("displayTime").orEmpty(),
                opName = o.str("statusTag") ?: o.str("status_tag").orEmpty(),
                description = info,
            )
        }
    }

    private suspend fun getApi(credential: PickupCredential, pathWithQuery: String): JsonObject {
        val token = credential.token
        if (token.isBlank()) throw PickupError.NeedsRelogin(PickupSource.PDD)
        val extra = credential.extra
        val cookie = buildString {
            append("PDDAccessToken=").append(token)
            extra["pdd_user_id"]?.takeIf { it.isNotBlank() }?.let { append("; pdd_user_id=").append(it) }
            (extra["pdd_user_uin"] ?: extra["pdd_uin"])?.takeIf { it.isNotBlank() }?.let { append("; pdd_user_uin=").append(it) }
        }
        val sep = if ("?" in pathWithQuery) "&" else "?"
        val resp = try {
            pickupHttp(
                url = "$PROXY_BASE$pathWithQuery${sep}pdduid=0",
                method = "GET",
                headers = mapOf(
                    "User-Agent" to WX_UA,
                    "Cookie" to cookie,
                    "Referer" to "https://mobile.yangkeduo.com/",
                    "Accept" to "application/json",
                ),
            )
        } catch (e: java.io.IOException) {
            throw PickupError.Network(PickupSource.PDD, e)
        }
        if (resp.code == 401) throw PickupError.NeedsRelogin(PickupSource.PDD)
        if (resp.code == 403) throw PickupError.Parse(PickupSource.PDD, "拼多多接口被风控拦截（HTTP 403），请稍后重试")
        if (resp.code !in 200..299) throw PickupError.Network(PickupSource.PDD, java.io.IOException("HTTP ${resp.code}"))
        val json = parseJsonObjectOrNull(resp.body)
            ?: throw PickupError.Parse(PickupSource.PDD, "响应非 JSON：${resp.body.take(120)}")
        val err = json.str("error_code").orEmpty()
        val msg = json.str("error_msg").orEmpty()
        if (err.isNotBlank() && err != "0") {
            if (isLoginError(err, msg)) throw PickupError.NeedsRelogin(PickupSource.PDD)
            throw PickupError.Parse(PickupSource.PDD, "$msg ($err)")
        }
        if (json.str("success") == "false") {
            if (isLoginError(err, msg)) throw PickupError.NeedsRelogin(PickupSource.PDD)
            throw PickupError.Parse(PickupSource.PDD, msg.ifBlank { "请求失败" })
        }
        return json
    }

    override suspend fun fetchIdentityCode(credential: PickupCredential): IdentityCode {
        val json = postApi(credential, API_IDENTIFICATION_CODE, "{\"entry_source\":\"DD\"}")
        val result = json.obj("result") ?: throw PickupError.Parse(PickupSource.PDD, "身份码响应缺 result")
        val code = result.str("identification_code")
            ?: throw PickupError.Parse(PickupSource.PDD, "身份码响应缺 identification_code")
        val expireRaw = result.str("expire_mills")?.toLongOrNull()
        val expireAt = expireRaw?.takeIf { it > 0 }?.let { if (it < 1_000_000_000_000L) System.currentTimeMillis() + it else it }
        return IdentityCode(
            source = PickupSource.PDD,
            type = "BARCODE",
            content = code,
            expireAt = expireAt,
        )
    }

    override suspend fun searchByTrackingNo(
        credential: PickupCredential,
        trackingNo: String,
        phoneTail: String?,
    ): PickupDetail {
        val json = try {
            postApi(
                credential,
                API_TRACKING_SEARCH,
                "{\"tracking_number\":\"${trackingNo.replace("\"", "")}\",\"source_type\":6}",
            )
        } catch (e: PickupError.Parse) {
            throw e
        }
        val result = json.obj("result")
            ?: throw PickupError.Parse(PickupSource.PDD, "未查询到该运单")
        val desc = result.str("track_desc") ?: result.str("status_type_desc") ?: "运输中"
        val orderSn = result.str("order_sn") ?: result.str("orderSn")
        val tracks = if (orderSn != null) {
            try {
                val shipping = getApi(
                    credential,
                    "/order/$orderSn/shipping?query_type=2&entry_source=2&ts=${System.currentTimeMillis()}",
                ).obj("shipping")
                parseShippingTraces(shipping).orEmpty()
            } catch (e: PickupError.NeedsRelogin) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            parseShippingTraces(result).orEmpty()
        }
        return PickupDetail(
            courier = result.str("shipping_name") ?: "拼多多快递",
            statusDesc = desc,
            trackingNo = trackingNo,
            tracks = tracks,
        )
    }

    companion object {
        const val API_ASSISTANT_LIST = "/api/express_trackbox/list"
        const val API_ORDER_LIST_V4 = "/api/aristotle/order_list_v4"
        const val API_ORDER_LIST_V3 = "/api/aristotle/order_list_v3"
        const val API_IDENTIFICATION_CODE = "/api/express_trackbox/generate_identification_code"
                const val API_STATION_PACKAGE = "/api/express_trackbox/station/package"
        const val API_TRACKING_SEARCH = "/api/express_trackbox/express/tracking/search"
        const val APPID = "wx913449bbda3b9f9a"
        const val PICK_CODE_PREFIX = "取件码"
        const val PROXY_BASE = "https://mobile.yangkeduo.com/proxy/api"
        const val PDD_WEB_LOGIN_URL = "https://mobile.yangkeduo.com/login.html"
        const val WX_UA = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/116.0.0.0 Mobile Safari/537.36 MicroMessenger/8.0.49"

        private val PDD_LOGIN_KEYWORDS = listOf(
            "未登录", "请先登录", "请登录", "登录失效", "登录已失效", "登录过期",
            "登录超时", "重新登录", "token失效", "token expired", "invalid token", "access_token",
        )
    }
}
