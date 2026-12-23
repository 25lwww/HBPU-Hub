package com.palmzzu.app.data.pickup.platform.taobao

import com.palmzzu.app.data.pickup.platform.PlatformAdapter
import com.palmzzu.app.data.pickup.platform.arr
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
import com.palmzzu.app.domain.pickup.PickupStationRules
import com.palmzzu.app.domain.pickup.PickupUiStatus
import com.palmzzu.app.domain.pickup.StationLookup
import com.palmzzu.app.domain.pickup.TrackPoint
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

/**
 * 淘宝 / 菜鸟驿站适配器：MTOP H5 签名 + 手机号短信登录（4 位验证码）。
 * 同步来源：淘宝订单列表（含待发货/在途/已签收）+ 菜鸟驿站包裹（待取件、取件码）+ 订单物流轨迹。
 */
class TaobaoAdapter : PlatformAdapter {
    override val source: PickupSource = PickupSource.TAOBAO
    override val loginMode: PickupLoginMode = PickupLoginMode.SMS_CODE
    override val supportsDetail: Boolean = true
    override val supportsIdentityCode: Boolean = true
    override val supportsTrackingSearch: Boolean = true
    override val pageSize: Int = 20

    private val mtop = TaobaoMtopClient()
    private val loginClient = TaobaoLoginClient()

    private val stationTypes = listOf("XY", "YZ", "XN")

    private data class TransitInfo(
        val expressName: String?,
        val expressId: String?,
        val tracks: List<TrackPoint>,
    )

    override suspend fun sendSmsCode(phone: String, payload: Map<String, String>) {
        if (!Regex("^1\\d{10}$").matches(phone.trim())) throw PickupError.LoginFailed("请输入 11 位手机号")
        loginClient.sendSms(phone.trim())
    }

    override suspend fun loginWithSmsCode(
        phone: String,
        code: String,
        payload: Map<String, String>,
    ): PickupCredential = loginClient.login(phone.trim(), code.trim())

    override suspend fun completeVerification(cookies: Map<String, String>): PickupCredential =
        loginClient.completeVerification(cookies)

    override suspend fun checkAlive(credential: PickupCredential): Boolean = try {
        if (credential.extra["unb"].isNullOrBlank()) throw PickupError.NeedsRelogin(PickupSource.TAOBAO)
        val data = mtop.request(credential, API_ALIVE_PROBE, "1.0", "{}")
        data.isNotEmpty()
    } catch (_: PickupError.NeedsRelogin) {
        false
    } catch (_: PickupError.Parse) {
        true
    }

    override fun updatedCredential(credential: PickupCredential): PickupCredential =
        mtop.updatedCredential(credential)

    private fun parseTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000 else it }
        val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd HH:mm")
        for (p in patterns) {
            runCatching { return SimpleDateFormat(p, Locale.CHINA).parse(raw)?.time }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun codeOf(raw: String?): String? {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty() || v == "***" || v == "******" || v.contains("*")) return null
        return v
    }

    private fun mapStation(
        item: JsonObject,
        titleByTracking: Map<String, String>,
        orderByTracking: Map<String, String>,
    ): List<PickupPackage> {
        val dto = item.obj("stationMessageDTO") ?: item.obj("stationMessage") ?: JsonObject(emptyMap())
        val rawStationName = dto.str("stationName") ?: dto.str("name") ?: item.str("stationName") ?: item.str("name") ?: "菜鸟驿站"
        val stationAddress = dto.str("stationAddress") ?: dto.str("address") ?: item.str("stationAddress") ?: item.str("address")
        val stationType = item.str("stationType") ?: dto.str("stationType")
        val packages = findPackages(item)
        return packages.mapNotNull { pkg ->
            val waybill = pkg.str("waybillNo") ?: pkg.str("mailNo") ?: return@mapNotNull null
            val pickedFlag = pkg.str("pickedWaybill").equals("true", ignoreCase = true) ||
                pkg.str("signTime")?.takeIf { it.isNotBlank() } != null ||
                pkg.str("pickedTime")?.takeIf { it.isNotBlank() } != null
            val arrived = parseTime(pkg.str("collectionTime") ?: pkg.str("inStoreTime") ?: pkg.str("arriveTime"))
                ?: System.currentTimeMillis()
            val cp = pkg.str("upCpCode")
            val extraSummary = buildString {
                if (!cp.isNullOrBlank()) append("承运：$cp")
                val pic = pkg.str("inStorePicUrl") ?: pkg.str("picUrl")
                if (!pic.isNullOrBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append("有入库照片")
                }
                if (stationType != null) {
                    if (isNotEmpty()) append(" · ")
                    append("站点类型 $stationType")
                }
            }.takeIf { it.isNotBlank() }
            val pickupCode = codeOf(pkg.str("pickupCode")).orEmpty()
            PickupPackage(
                id = "taobao:$waybill",
                source = PickupSource.TAOBAO,
                code = pickupCode,
                station = PickupStationRules.stationForPickupCode(pickupCode) ?: rawStationName,
                summary = titleByTracking[waybill] ?: extraSummary ?: stationAddress,
                trackingNo = waybill,
                orderNo = orderByTracking[waybill],
                courier = cp?.takeIf { it.isNotBlank() },
                arrivedAt = arrived,
                status = if (pickedFlag) PickupUiStatus.PICKED else PickupUiStatus.WAIT_PICKUP,
                updatedAt = System.currentTimeMillis(),
                raw = pkg.toString(),
            )
        }
    }

    private fun findPackages(item: JsonObject): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        fun visit(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    if (el.str("waybillNo") != null) {
                        out.add(el)
                        return
                    }
                    el.values.forEach(::visit)
                }
                is JsonArray -> el.forEach(::visit)
                else -> Unit
            }
        }
        val keys = listOf(
            "packageList", "packageListDTO", "stationPackageList", "stationPackageDTOList",
            "packageInfoList", "packages", "waybillList", "waybillDTOList",
        )
        for (k in keys) item[k]?.let(::visit)
        if (out.isEmpty()) {
            // 兜底：扫描除 stationMessageDTO 外的所有字段
            item.forEach { (k, v) -> if (k != "stationMessageDTO") visit(v) }
        }
        return out.distinctBy { it.str("waybillNo") }
    }

    override suspend fun fetchExpressList(credential: PickupCredential, page: Int): List<PickupPackage> {
        if (credential.extra["unb"].isNullOrBlank()) throw PickupError.NeedsRelogin(PickupSource.TAOBAO)
        val orderRows = ArrayList<PickupPackage>()
        val titleByTracking = HashMap<String, String>()
        val orderByTracking = HashMap<String, String>()
        var firstError: Exception? = null

        if (page == 1) {
            try {
                val orderData = mtop.request(
                    credential,
                    API_ORDER_LIST,
                    "1.0",
                    buildJsonObject {
                        put("tabCode", "all")
                        put("page", 1)
                        put("OrderType", "OrderList")
                        put("templateConfigVersion", "0")
                        put("appName", "tborder")
                        put("appVersion", "3.0")
                        put("condition", "{\"appChannel\":\"\",\"version\":\"1.0.0\"}")
                    }.toString(),
                )
                val resultObj: JsonObject? = when (val r = orderData["result"]) {
                    is JsonObject -> r
                    is JsonPrimitive -> parseJsonObjectOrNull(r.content)
                    is String -> parseJsonObjectOrNull(r)
                    else -> null
                }
                val mainOrders = resultObj?.arr("mainOrders")
                    ?: (orderData["mainOrders"] as? JsonArray)
                    ?: JsonArray(emptyList())
                val now = System.currentTimeMillis()
                val orders = mainOrders.mapNotNull { it as? JsonObject }.mapNotNull { mapOrder(it, now) }
                var transitBudget = MAX_TRANSIT_PER_SYNC
                for (order in orders) {
                    var row = order
                    if (row.status == PickupUiStatus.IN_TRANSIT && transitBudget > 0 && !row.orderNo.isNullOrBlank()) {
                        transitBudget--
                        val transit = runCatching { fetchTransit(credential, row.orderNo!!) }.getOrNull()
                        if (transit != null) {
                            row = row.copy(
                                trackingNo = transit.expressId?.takeIf { it.isNotBlank() } ?: row.trackingNo,
                                courier = transit.expressName?.takeIf { it.isNotBlank() } ?: row.courier,
                                detail = PickupDetail(
                                    courier = transit.expressName ?: row.courier,
                                    goodsName = row.summary,
                                    statusDesc = transit.tracks.firstOrNull()?.description ?: when (row.status) {
                                        PickupUiStatus.PICKED -> "已签收"
                                        PickupUiStatus.WAIT_PICKUP -> "待取件"
                                        else -> "运输中"
                                    },
                                    trackingNo = transit.expressId ?: row.trackingNo,
                                    tracks = transit.tracks,
                                ),
                            )
                            val waybill = transit.expressId?.takeIf { it.isNotBlank() }
                            val orderNo = row.orderNo?.takeIf { it.isNotBlank() }
                            if (waybill != null && orderNo != null) {
                                row.summary?.takeIf { it.isNotBlank() }?.let { titleByTracking[waybill] = it }
                                orderByTracking[waybill] = orderNo
                            }
                        }
                    }
                    orderRows += row
                }
            } catch (e: PickupError.NeedsRelogin) {
                throw e
            } catch (e: Exception) {
                firstError = e
            }
        }

        val stationRows = ArrayList<PickupPackage>()
        val stationErrors = ArrayList<Exception>()
        for (type in stationTypes) {
            try {
                val data = mtop.request(
                    credential,
                    API_QUERY_MULTI_STATION_PACKAGES,
                    "1.0",
                    buildJsonObject {
                        put("stationType", type)
                        put("pageNo", page)
                        put("pageSize", 20)
                    }.toString(),
                )
                val list = findStationAssembles(data)
                list.forEach { assemble ->
                    val obj = assemble as? JsonObject ?: return@forEach
                    stationRows += mapStation(obj, titleByTracking, orderByTracking)
                }
            } catch (e: PickupError.NeedsRelogin) {
                throw e
            } catch (e: Exception) {
                stationErrors += e
            }
        }

        val out = (orderRows + stationRows).distinctBy { it.id }
        if (out.isEmpty()) {
            if (firstError != null) throw firstError
            if (stationErrors.size == stationTypes.size) throw stationErrors.first()
        }
        return out
    }

    private fun mapOrder(order: JsonObject, now: Long): PickupPackage? {
        val orderInfo = order.obj("orderInfo")
        val orderId = orderInfo?.str("id") ?: order.str("id") ?: order.obj("extra")?.str("id")
            ?: return null
        val statusInfo = order.obj("statusInfo") ?: return null
        val statusText = statusInfo.str("text").orEmpty()
        val status = mapOrderStatus(statusText) ?: return null
        val created = parseTime(orderInfo?.str("createTime") ?: order.str("createTime"))
            ?: parseTime(orderInfo?.str("createDay") ?: order.str("createDay"))
            ?: now
        // 已签收只保留近 30 天的订单，避免把历史交易全部带进已签收列表
        if (status == PickupUiStatus.PICKED && now - created > PICKED_ORDER_KEEP_MS) return null
        val titles = order.arr("subOrders")?.mapNotNull { el ->
            (el as? JsonObject)?.obj("itemInfo")?.str("title")?.takeIf { it.isNotBlank() }
        }.orEmpty()
        val title = when {
            titles.isEmpty() -> "淘宝订单"
            titles.size == 1 -> titles[0]
            else -> "${titles[0]} 等${titles.size}件"
        }
        return PickupPackage(
            id = "taobao:order:$orderId",
            source = PickupSource.TAOBAO,
            code = "",
            station = "",
            summary = title,
            trackingNo = null,
            orderNo = orderId,
            courier = null,
            arrivedAt = created,
            status = status,
            updatedAt = now,
            raw = null,
        )
    }

    private fun mapOrderStatus(text: String): PickupUiStatus? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (t.contains("交易关闭") || t.contains("等待买家付款") || t.contains("未付款") ||
            t.contains("已取消") || t.contains("待付款")
        ) {
            return null
        }
        return when {
            t.contains("交易成功") || t.contains("已签收") || t.contains("已完成") -> PickupUiStatus.PICKED
            t.contains("待发货") || t.contains("等待卖家发货") || t.contains("买家已付款") -> PickupUiStatus.UNSHIPPED
            t.contains("已发货") || t.contains("待收货") || t.contains("运输中") ||
                t.contains("派送中") || t.contains("已揽收") || t.contains("已出库") -> PickupUiStatus.IN_TRANSIT
            else -> PickupUiStatus.IN_TRANSIT
        }
    }

    private suspend fun fetchTransit(credential: PickupCredential, orderId: String): TransitInfo? {
        val store = mtop.storeOf(credential)
        val resp = pickupHttp(
            url = "https://buyertrade.taobao.com/trade/json/transit_step.do?bizOrderId=$orderId",
            headers = mapOf(
                "User-Agent" to TaobaoLoginClient.TB_UA,
                "Cookie" to store.header(),
                "Referer" to "https://buyertrade.taobao.com/trade/detail/trade_item_detail.htm?bizOrderId=$orderId",
                "Accept" to "application/json, text/javascript, */*; q=0.01",
                "X-Requested-With" to "XMLHttpRequest",
            ),
        )
        if (resp.code != 200) return null
        val json = parseJsonObjectOrNull(resp.body) ?: return null
        if (json.str("isSuccess") != "true") return null
        val tracks = json.arr("address")?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val place = o.str("place") ?: o.str("desc") ?: return@mapNotNull null
            TrackPoint(
                time = o.str("time").orEmpty(),
                opName = "",
                description = place,
            )
        }.orEmpty()
        return TransitInfo(
            expressName = json.str("expressName"),
            expressId = json.str("expressId"),
            tracks = tracks,
        )
    }

    private fun findStationAssembles(data: Map<String, Any?>): List<JsonElement> {
        val keys = listOf("stationPackageAssembleList", "stationPackageList", "stationList")
        fun find(el: Any?): JsonArray? {
            when (el) {
                is JsonObject -> {
                    for (k in keys) (el[k] as? JsonArray)?.let { return it }
                    el.values.forEach { v -> find(v)?.let { return it } }
                }
                is JsonArray -> el.forEach { v -> find(v)?.let { return it } }
                is Map<*, *> -> el.values.forEach { v -> find(v)?.let { return it } }
                is List<*> -> el.forEach { v -> find(v)?.let { return it } }
                is JsonPrimitive -> {
                    if (el.isString && el.content.startsWith("{")) {
                        parseJsonObjectOrNull(el.content)?.let { find(it) }?.let { return it }
                    }
                }
                is String -> if (el.startsWith("{")) parseJsonObjectOrNull(el)?.let { find(it) }?.let { return it }
                else -> Unit
            }
            return null
        }
        return find(data)?.toList() ?: emptyList()
    }

    override suspend fun fetchPickupCode(credential: PickupCredential, item: PickupPackage): String? {
        // 已有有效码直接用；否则按运单号回查菜鸟驿站取件码（脱敏/缺失时补码）
        codeOf(item.code)?.let { return it }
        val waybill = item.trackingNo?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { lookupStation(credential, waybill)?.code }.getOrNull()
    }

    /**
     * 菜鸟「单号搜索」：按运单号取取件码 / 驿站 / 是否已取件。
     * 与 App 内「单号查询」同一接口；未登录抛 [PickupError.NeedsRelogin]，查不到返回 null。
     */
    override suspend fun lookupStation(credential: PickupCredential, trackingNo: String): StationLookup? {
        val waybill = trackingNo.trim()
        if (waybill.isEmpty()) return null
        if (credential.extra["unb"].isNullOrBlank()) throw PickupError.NeedsRelogin(PickupSource.TAOBAO)
        val body = buildJsonObject {
            put("searchValue", waybill)
            put("stationType", "XN")
            put("source", "DEFAULT")
            put("traceId", UUID.randomUUID().toString())
            put("stationCode", "POINT_0")
            put("searchKey", "ST_${waybill}_POINT_0_")
        }.toString()
        val data = mtop.request(credential, API_MULTI_ONE_SEARCH, "1.0", body)
        val found = findWaybill(data, waybill) ?: return null
        val picked = found.str("status") == "3" ||
            found.str("pickedWaybill").equals("true", ignoreCase = true) ||
            found.str("signTime")?.isNotBlank() == true
        return StationLookup(
            code = codeOf(found.str("pickupCode")),
            station = found.str("stationName"),
            picked = picked,
        )
    }

    override suspend fun fetchIdentityCode(credential: PickupCredential): IdentityCode {
        if (credential.extra["unb"].isNullOrBlank()) throw PickupError.NeedsRelogin(PickupSource.TAOBAO)
        val data = mtop.request(credential, API_IDENTITY_MESSAGE, "1.0", "{}")
        // 上游响应有两层：顶层 data.data.identityCode（data.data 也可能是 JSON 字符串）
        val inner: JsonObject? = when (val nested = data["data"]) {
            is JsonObject -> nested
            is JsonPrimitive -> parseJsonObjectOrNull(nested.content)
            is String -> parseJsonObjectOrNull(nested)
            else -> null
        }
        val raw = data["identityCode"] ?: inner?.get("identityCode")
        val content = when (raw) {
            is String -> raw
            is JsonPrimitive -> raw.content
            else -> null
        }?.takeIf { it.isNotBlank() }
            ?: throw PickupError.Parse(PickupSource.TAOBAO, "身份码响应缺 identityCode 字段")
        val expireRaw = data["expireTime"] ?: data["expiredTime"] ?: data["expireAt"]
            ?: inner?.get("expireTime") ?: inner?.get("expiredTime") ?: inner?.get("expireAt")
        val expireAt = when (expireRaw) {
            is String -> parseTime(expireRaw)
            is JsonPrimitive -> expireRaw.content.toLongOrNull()?.let { parseTime(it.toString()) } ?: parseTime(expireRaw.content)
            is Number -> expireRaw.toLong().let { if (it < 10_000_000_000L) it * 1000 else it }
            else -> null
        } ?: (System.currentTimeMillis() + 5 * 60 * 1000L)
        // 淘宝真实身份码是 Code128 条码 + XNST… 明文，不再伪装成二维码
        return IdentityCode(source = PickupSource.TAOBAO, type = "BARCODE", content = content, expireAt = expireAt)
    }

    override suspend fun fetchDetail(credential: PickupCredential, item: PickupPackage): PickupDetail {
        val orderNo = item.orderNo?.takeIf { it.isNotBlank() }
        if (orderNo != null) {
            val transit = runCatching { fetchTransit(credential, orderNo) }.getOrNull()
            if (transit != null) {
                return PickupDetail(
                    courier = transit.expressName?.takeIf { it.isNotBlank() } ?: item.courier,
                    goodsName = item.summary,
                    statusDesc = transit.tracks.firstOrNull()?.description ?: when (item.status) {
                        PickupUiStatus.PICKED -> "已签收"
                        PickupUiStatus.WAIT_PICKUP -> "待取件"
                        PickupUiStatus.UNSHIPPED -> "待发货"
                        else -> "运输中"
                    },
                    trackingNo = transit.expressId ?: item.trackingNo.orEmpty(),
                    tracks = transit.tracks,
                )
            }
        }
        val trackingNo = item.trackingNo?.takeIf { it.isNotBlank() }
        if (trackingNo == null) {
            val statusDesc = when (item.status) {
                PickupUiStatus.UNSHIPPED -> "待发货，等待商家发货"
                PickupUiStatus.PICKED -> "已签收"
                PickupUiStatus.WAIT_PICKUP -> "待取件"
                PickupUiStatus.IN_TRANSIT -> "暂无物流轨迹"
            }
            return PickupDetail(
                courier = item.courier,
                goodsName = item.summary,
                statusDesc = statusDesc,
                trackingNo = "",
                tracks = emptyList(),
            )
        }
        val data = mtop.request(
            credential,
            API_LOGIC_DETAIL,
            "1.0",
            buildJsonObject {
                put("waybillNo", trackingNo)
                put("cpCode", item.courier.orEmpty())
            }.toString(),
        )
        val tracks = findTracks(data)
        return PickupDetail(
            courier = item.courier,
            goodsName = item.summary,
            statusDesc = tracks.firstOrNull()?.description ?: if (item.status == PickupUiStatus.PICKED) "已签收" else "运输中",
            trackingNo = trackingNo,
            tracks = tracks,
        )
    }

    private fun findTracks(data: Map<String, Any?>): List<TrackPoint> {
        val out = ArrayList<TrackPoint>()
        fun visit(el: Any?) {
            when (el) {
                is JsonObject -> {
                    val desc = el.str("desc") ?: el.str("description") ?: el.str("remark") ?: el.str("statusDesc")
                    val time = el.str("time") ?: el.str("operTime") ?: el.str("acceptTime") ?: el.str("gmtCreate")
                    if (!time.isNullOrBlank() && !desc.isNullOrBlank()) {
                        out.add(TrackPoint(time = time, opName = el.str("status").orEmpty(), description = desc))
                    }
                    el.values.forEach(::visit)
                }
                is JsonArray -> el.forEach(::visit)
                is List<*> -> el.forEach(::visit)
                is Map<*, *> -> el.forEach { (_, v) -> visit(v) }
                else -> Unit
            }
        }
        visit(data)
        return out.distinct()
    }

    override suspend fun searchByTrackingNo(
        credential: PickupCredential,
        trackingNo: String,
        phoneTail: String?,
    ): PickupDetail {
        if (credential.extra["unb"].isNullOrBlank()) throw PickupError.NeedsRelogin(PickupSource.TAOBAO)
        val body = buildJsonObject {
            put("searchValue", trackingNo)
            put("stationType", "XN")
            put("source", "DEFAULT")
            put("traceId", UUID.randomUUID().toString())
            put("stationCode", "POINT_0")
            put("searchKey", "ST_${trackingNo}_POINT_0_")
        }.toString()
        val data = mtop.request(credential, API_MULTI_ONE_SEARCH, "1.0", body)
        val found = findWaybill(data, trackingNo)
            ?: throw PickupError.Parse(PickupSource.TAOBAO, "未查询到该运单")
        val status = when {
            found.str("status") == "3" || found.str("pickedWaybill") == "true" -> "已签收"
            found.str("signTime")?.isNotBlank() == true -> "已签收"
            else -> found.str("statusDesc") ?: "运输中"
        }
        val desc = found.str("stationName") ?: found.str("stationAddress")
        return PickupDetail(
            courier = found.str("upCpCode") ?: found.str("cpCode"),
            statusDesc = status,
            trackingNo = trackingNo,
            receiver = found.str("receiverName") ?: desc,
            tracks = findTracks(found),
            // 菜鸟单号查询自带取件码/驿站：带回供保存与合并时自动展示，避免只显单号
            pickupCode = codeOf(found.str("pickupCode")),
            station = found.str("stationName"),
        )
    }

    private fun findWaybill(data: Map<String, Any?>, trackingNo: String): JsonObject? {
        var exact: JsonObject? = null
        var first: JsonObject? = null
        fun visit(el: Any?) {
            when (el) {
                is JsonObject -> {
                    val no = el.str("waybillNo") ?: el.str("mailNo")
                    if (no != null) {
                        if (first == null) first = el
                        if (no.equals(trackingNo, ignoreCase = true)) exact = el
                    }
                    el.values.forEach(::visit)
                }
                is JsonArray -> el.forEach(::visit)
                is List<*> -> el.forEach(::visit)
                is Map<*, *> -> el.values.forEach(::visit)
                else -> Unit
            }
        }
        visit(data)
        return exact ?: first
    }

    private companion object {
        const val API_ALIVE_PROBE = "mtop.cainiao.pickup.search.getTimeStamp"
        const val API_IDENTITY_MESSAGE = "mtop.cainiao.pickup.identity.getIdentityMessage"
        const val API_LOGIC_DETAIL = "mtop.cainiao.pickup.query.logicdetail"
        const val API_MULTI_ONE_SEARCH = "mtop.cainiao.pickup.search.multiOneSearch"
        const val API_QUERY_MULTI_STATION_PACKAGES = "mtop.cainiao.pickup.search.queryMultiStationPackages"
        const val API_ORDER_LIST = "mtop.taobao.order.queryboughtlistV2"
        const val MAX_TRANSIT_PER_SYNC = 8
        const val PICKED_ORDER_KEEP_MS = 30L * 24 * 60 * 60 * 1000
    }
}