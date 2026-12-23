package com.palmzzu.app.domain.pickup

/**
 * 快递包裹的纯规则：驿站分组、计数、首页最近条目、合并（本地已取不回退）、保留期清理、新到判定。
 *
 * 时间全部由调用方注入（`now` / `receivedAt`），无 Android 依赖，可纯 JVM 单测。
 */
object PickupGrouping {

    /** 本地提取件（短信/通知）保留天数 */
    const val LOCAL_KEEP_DAYS = 7

    /** 平台件已签收 / 在途：按 `updatedAt` 保留天数 */
    const val PLATFORM_PICKED_KEEP_DAYS = 15

    /** 平台已签收全局最多保留条数（与 15 天先到为准） */
    const val PLATFORM_PICKED_MAX = 50

    /** 手动保存的包裹超过这么多天没更新就清理 */
    const val MANUAL_STALE_DAYS = 15

    private const val DAY_MS = 86_400_000L

    /** 一个驿站分组（[station] 为空时显示「其他驿站」由 UI 决定） */
    data class StationGroup(val station: String, val items: List<PickupPackage>)

    /** 按状态筛选（待取件 / 已签收） */
    fun byStatus(packages: List<PickupPackage>, status: PickupUiStatus): List<PickupPackage> =
        packages.filter { it.status == status }

    fun waitingCount(packages: List<PickupPackage>): Int =
        packages.count { it.status == PickupUiStatus.WAIT_PICKUP }

    fun pickedCount(packages: List<PickupPackage>): Int =
        packages.count { it.status == PickupUiStatus.PICKED }

    fun unshippedCount(packages: List<PickupPackage>): Int =
        packages.count { it.status == PickupUiStatus.UNSHIPPED }

    /**
     * 按驿站分组（待取件列表用）：组内按 `arrivedAt` 倒序（同时间取件码字典序），
     * 组间按「组内最新到达时间」倒序；空驿站统一归到空 key 的组排最后。
     */
    fun groupByStation(packages: List<PickupPackage>): List<StationGroup> {
        val comparator = compareByDescending<PickupPackage> { it.arrivedAt }.thenBy { it.code }
        return packages
            .groupBy { it.station.trim() }
            .map { (station, items) -> StationGroup(station, items.sortedWith(comparator)) }
            .sortedWith(
                compareBy<StationGroup> { it.station.isEmpty() }
                    .thenByDescending { it.items.firstOrNull()?.arrivedAt ?: 0L },
            )
    }

    /**
     * 首页「快递取件」卡片最近 N 条：只看待取件，按 `arrivedAt` 倒序，
     * 同驿站不重复（只留该驿站最新一条）。
     */
    fun recentWaiting(packages: List<PickupPackage>, limit: Int = 2): List<PickupPackage> {
        if (limit <= 0) return emptyList()
        return packages.asSequence()
            .filter { it.status == PickupUiStatus.WAIT_PICKUP }
            .sortedByDescending { it.arrivedAt }
            .distinctBy { it.station.trim() }
            .take(limit)
            .toList()
    }

    /** 列表排序（已签收分段用）：按 `updatedAt` / `arrivedAt` 倒序 */
    fun sortedDesc(packages: List<PickupPackage>): List<PickupPackage> =
        packages.sortedByDescending { maxOf(it.updatedAt, it.arrivedAt) }

    /**
     * 合并同一个 id 的包裹（同步 / 通知监听 / 短信扫描共用）。
     *
     * 关键语义：**本地已标记已取（`PICKED` 且有 `pickedAt`）不被后来的 `WAIT_PICKUP` 回退**，
     * 直到平台同步返回已签收或过期清理；新数据缺的字段（详情、二维码、单号等）沿用旧值。
     */
    fun mergePackage(existing: PickupPackage?, incoming: PickupPackage): PickupPackage {
        if (existing == null) return incoming
        val localPicked = existing.status == PickupUiStatus.PICKED && existing.pickedAt != null
        val keepLocalPicked = localPicked && incoming.status != PickupUiStatus.PICKED
        val resolvedCode = when {
            incoming.code.isNotBlank() && isValidPickupCode(incoming.code) -> incoming.code
            isValidPickupCode(existing.code) -> existing.code
            else -> incoming.code.ifBlank { existing.code }
        }
        val resolvedStation = PickupStationRules.stationForPickupCode(resolvedCode)
            ?: incoming.station.ifBlank { existing.station }
        return incoming.copy(
            status = if (keepLocalPicked) existing.status else incoming.status,
            pickedAt = when {
                keepLocalPicked -> existing.pickedAt
                incoming.pickedAt != null -> incoming.pickedAt
                incoming.status == PickupUiStatus.PICKED -> existing.pickedAt
                else -> null
            },
            detail = incoming.detail ?: existing.detail,
            qrContent = incoming.qrContent ?: existing.qrContent,
            stationAddress = incoming.stationAddress ?: existing.stationAddress,
            trackingNo = incoming.trackingNo ?: existing.trackingNo,
            orderNo = incoming.orderNo?.takeIf { it.isNotBlank() } ?: existing.orderNo,
            courier = incoming.courier ?: existing.courier,
            summary = incoming.summary?.takeIf { it.isNotBlank() } ?: existing.summary,
            station = resolvedStation,
            code = resolvedCode,
            // 已有有效码就不再需要「暂未入库」标记；否则沿用较新的查询时间
            codeCheckedAt = if (isValidPickupCode(resolvedCode)) {
                null
            } else {
                incoming.codeCheckedAt ?: existing.codeCheckedAt
            },
        )
    }

    /** 把 [incoming] 合进列表：同 id 走 [mergePackage]，否则追加 */
    fun mergeList(existing: List<PickupPackage>, incoming: List<PickupPackage>): List<PickupPackage> {
        val byId = LinkedHashMap<String, PickupPackage>()
        existing.forEach { byId[it.id] = it }
        incoming.forEach { p -> byId[p.id] = mergePackage(byId[p.id], p) }
        return byId.values.toList()
    }

    /**
     * 过期清理，返回保留的列表（保持原顺序）。
     *
     * - 本地提取件：`arrivedAt` 起 [LOCAL_KEEP_DAYS] 天；
     * - 手动件待取件：`updatedAt` 起 [MANUAL_STALE_DAYS] 天无更新即清理；
     * - 平台件（含手动件）已签收 / 在途 / 未发货：`updatedAt` 起 [PLATFORM_PICKED_KEEP_DAYS] 天；
     * - 已签收全局最多 [PLATFORM_PICKED_MAX] 条（按 `updatedAt` 倒序保留，先到为准）；
     * - 待取件的平台件不设期限。
     */
    fun cleanup(packages: List<PickupPackage>, now: Long): List<PickupPackage> {
        val kept = packages.filter { p ->
            when {
                p.source.isLocalExtract -> now - p.arrivedAt < LOCAL_KEEP_DAYS * DAY_MS
                p.source == PickupSource.MANUAL && p.status == PickupUiStatus.WAIT_PICKUP ->
                    now - p.updatedAt < MANUAL_STALE_DAYS * DAY_MS
                p.status == PickupUiStatus.PICKED || p.status == PickupUiStatus.IN_TRANSIT ||
                    p.status == PickupUiStatus.UNSHIPPED ->
                    now - p.updatedAt < PLATFORM_PICKED_KEEP_DAYS * DAY_MS
                else -> true
            }
        }
        val signed = kept.filter { it.status == PickupUiStatus.PICKED && !it.source.isLocalExtract }
        if (signed.size <= PLATFORM_PICKED_MAX) return kept
        val keepSignedIds = signed.sortedByDescending { it.updatedAt }.take(PLATFORM_PICKED_MAX).map { it.id }.toSet()
        return kept.filter { p ->
            p.status != PickupUiStatus.PICKED || p.source.isLocalExtract || p.id in keepSignedIds
        }
    }

    /**
     * 本次平台同步发现的新到待取件：同步后是平台件 + 待取件 + 同步前列表里没有 + 没通知过。
     * 本地提取件与手动件永远不算（它们不触发新到通知）。
     */
    fun newPlatformArrivals(
        before: List<PickupPackage>,
        after: List<PickupPackage>,
        notifiedIds: Set<String>,
    ): List<PickupPackage> {
        val knownIds = before.map { it.id }.toSet()
        return after.filter { p ->
            p.source.isPlatform &&
                p.status == PickupUiStatus.WAIT_PICKUP &&
                p.id !in knownIds &&
                p.id !in notifiedIds
        }
    }

    /** 清理已提醒集合：只保留仍在列表里的 id（避免集合无限增长） */
    fun pruneIds(ids: Set<String>, packages: List<PickupPackage>): Set<String> {
        val alive = packages.map { it.id }.toSet()
        return ids.filterTo(LinkedHashSet()) { it in alive }
    }

    /** 有效取件码：非空且不含中文（CJK 19968..40958）。 */
    fun isValidPickupCode(code: String?): Boolean {
        if (code.isNullOrBlank()) return false
        return code.none { it.code in 19968..40958 }
    }

    private fun statusRank(status: PickupUiStatus): Int = when (status) {
        PickupUiStatus.PICKED -> 4
        PickupUiStatus.WAIT_PICKUP -> 3
        PickupUiStatus.IN_TRANSIT -> 2
        PickupUiStatus.UNSHIPPED -> 1
    }

    /**
     * 平台/手动件按归一化 trackingNo 去重合并（本地提取件不参与，原样保留）。
     *
     * - 同 trackingNo 多条：状态优先级 本地已标记已取 > 待取件（任一方 WAIT 或任一方带有效码）> 平台已签收 > 在途；
     * - 有效取件码优先；驿站/地址/摘要/快递公司/trackingNo 空字段互相回填；
     *   arrivedAt/updatedAt 取较大；detail 非空优先；
     *   source 取「提供有效取件码的一方」，否则取状态优先方；
     * - 第一项（已有列表里的条目）的 id 保留，保证高亮/已通知 id 稳定。
     */
    fun mergeByTrackingNo(packages: List<PickupPackage>): List<PickupPackage> {
        val result = ArrayList<PickupPackage>(packages.size)
        val groups = LinkedHashMap<String, MutableList<PickupPackage>>()
        val passthrough = ArrayList<PickupPackage>()
        packages.forEach { p ->
            if (p.source.isLocalExtract) {
                passthrough += p
                return@forEach
            }
            val no = PickupTrackingRules.normalizeTrackingNo(p.trackingNo.orEmpty())
            if (no.isEmpty()) {
                passthrough += p
            } else {
                groups.getOrPut(no) { ArrayList() } += p
            }
        }
        result += passthrough
        groups.values.forEach { list -> result += mergeGroup(list) }
        return result
    }

    private fun mergeGroup(list: List<PickupPackage>): PickupPackage {
        if (list.size == 1) return PickupStationRules.normalize(list[0])
        val existing = list[0]
        val validCodeItem = list.firstOrNull { isValidPickupCode(it.code) }
        val localPicked = list.any { it.status == PickupUiStatus.PICKED && it.pickedAt != null }
        val anyPicked = list.any { it.status == PickupUiStatus.PICKED }
        val anyWait = list.any { it.status == PickupUiStatus.WAIT_PICKUP } || validCodeItem != null
        val anyTransit = list.any { it.status == PickupUiStatus.IN_TRANSIT }
        val status = when {
            localPicked -> PickupUiStatus.PICKED
            anyWait -> PickupUiStatus.WAIT_PICKUP
            anyPicked -> PickupUiStatus.PICKED
            anyTransit -> PickupUiStatus.IN_TRANSIT
            else -> PickupUiStatus.UNSHIPPED
        }
        val statusOwner = list.firstOrNull { it.status == status } ?: list.maxByOrNull { statusRank(it.status) } ?: existing
        val sourceOwner = validCodeItem ?: statusOwner
        val pickedAt = if (status == PickupUiStatus.PICKED) {
            list.firstNotNullOfOrNull { it.pickedAt }
        } else {
            null
        }
        val orderTitle = list.firstOrNull { !it.orderNo.isNullOrBlank() }?.summary?.takeIf { it.isNotBlank() }
        val resolvedCode = validCodeItem?.code ?: list.firstOrNull { it.code.isNotBlank() }?.code ?: existing.code
        val resolvedStation = PickupStationRules.stationForPickupCode(resolvedCode)
            ?: list.firstOrNull { it.station.isNotBlank() }?.station
            ?: existing.station
        return existing.copy(
            source = sourceOwner.source,
            code = resolvedCode,
            qrContent = list.firstNotNullOfOrNull { it.qrContent?.takeIf { q -> q.isNotBlank() } },
            station = resolvedStation,
            stationAddress = list.firstNotNullOfOrNull { it.stationAddress?.takeIf { a -> a.isNotBlank() } },
            summary = orderTitle ?: list.firstNotNullOfOrNull { it.summary?.takeIf { s -> s.isNotBlank() } },
            trackingNo = list.firstOrNull { !it.trackingNo.isNullOrBlank() }?.trackingNo,
            orderNo = list.firstNotNullOfOrNull { it.orderNo?.takeIf { o -> o.isNotBlank() } } ?: existing.orderNo,
            courier = list.firstNotNullOfOrNull { it.courier?.takeIf { c -> c.isNotBlank() } },
            arrivedAt = list.maxOf { it.arrivedAt },
            status = status,
            pickedAt = pickedAt,
            detail = list.firstNotNullOfOrNull { it.detail } ?: existing.detail,
            updatedAt = list.maxOf { it.updatedAt },
            codeCheckedAt = if (isValidPickupCode(resolvedCode)) {
                null
            } else {
                list.mapNotNull { it.codeCheckedAt }.maxOrNull()
            },
        )
    }
}
