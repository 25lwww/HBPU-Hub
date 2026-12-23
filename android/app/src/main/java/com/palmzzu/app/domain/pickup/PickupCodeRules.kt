package com.palmzzu.app.domain.pickup

/**
 * 取件码提取规则（纯函数，移植自泥工 `SmsCodeExtractor`）。
 *
 * 短信与通知栏共用 [extract]；通知额外带包名兜底（`extractFromNotification`）。
 * 规则只认「明确的取件码句式」：验证码类短信、超长文本、不含 `-` 又没匹配取件码句式的码一律丢弃。
 */
object PickupCodeRules {

    /** 超过这个长度的文本直接丢弃（营销长文/拼接账单） */
    const val MAX_LEN = 500
    const val SMS_WINDOW_DAYS = 3
    const val KEEP_DAYS = 7
    const val MAX_CONTENT_LEN = 120
    private const val DAY_MS = 86_400_000L

    /** 命任一词即视为验证码短信，丢弃 */
    val VERIFY_WORDS = listOf("验证码", "校验码", "验证如下", "动态码")

    /** 快递品牌 → 规范名；**保持插入顺序 = 匹配优先级**（首个命中的品牌生效） */
    val CARRIERS: Map<String, String> = linkedMapOf(
        "顺丰" to "顺丰速运",
        "圆通" to "圆通速递",
        "中通" to "中通快递",
        "申通" to "申通快递",
        "韵达" to "韵达快递",
        "百世" to "百世快递",
        "极兔" to "极兔速递",
        "邮政" to "中国邮政",
        "EMS" to "EMS",
        "京东" to "京东物流",
        "菜鸟" to "菜鸟驿站",
        "丰巢" to "丰巢",
        "德邦" to "德邦快递",
        "宅急送" to "宅急送",
    )

    /** 通知监听白名单（6 个包裹） */
    val NOTIFICATION_PACKAGES: Set<String> = setOf(
        "com.cainiao.wireless",
        "com.taobao.taobao",
        "com.xunmeng.pinduoduo",
        "com.jingdong.app.mall",
        "com.sf.activity",
        "com.fcbox.hivebox",
    )

    /** 通知里没写驿站名时按包名兜底（pdd→多多驿站、fcbox→丰巢、cainiao/taobao→菜鸟驿站） */
    val PACKAGE_FALLBACK_NAME: Map<String, String> = mapOf(
        "com.xunmeng.pinduoduo" to "多多驿站",
        "com.fcbox.hivebox" to "丰巢",
        "com.cainiao.wireless" to "菜鸟驿站",
        "com.taobao.taobao" to "菜鸟驿站",
    )

    private val CODE_PATTERNS = listOf(
        Regex("(?:取件码|提货码|凭码|出货码)[^0-9A-Za-z]{0,6}([0-9A-Za-z][0-9A-Za-z\\-]{1,11})"),
        Regex("凭\\s*([0-9A-Za-z][0-9A-Za-z\\-]{1,11})\\s*(?:取件|提货)"),
        Regex("\\b(\\d{1,2}-\\d{1,3}-\\d{2,6})\\b"),
        Regex("\\b([A-Z]-?\\d{2,3}-?\\d{2,6})\\b"),
    )

    private val STATION_REGEX = Regex(
        "((?:菜鸟驿站|快递驿站|妈妈驿站|丰巢智能柜|[\\u4e00-\\u9fa5]{2,12}(?:驿站|快递点|代收点|便利店|智能柜)))",
    )

    /** 本地提取结果（短信 / 通知共用的中间值） */
    data class ExtractedPickup(
        val id: String,
        val code: String,
        val carrier: String,
        val station: String,
        val content: String,
        val receivedAt: Long,
    ) {
        fun toPackage(source: PickupSource): PickupPackage = PickupPackage(
            id = id,
            source = source,
            code = code,
            station = station,
            courier = carrier.ifBlank { null },
            summary = listOf(carrier, station)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { null },
            arrivedAt = receivedAt,
            status = PickupUiStatus.WAIT_PICKUP,
            raw = content,
            updatedAt = receivedAt,
        )
    }

    /**
     * 从一段文本里提取取件码（纯函数）。
     *
     * 顺序：长度/验证码过滤 → 换行折叠为空格 → 依次尝试 4 条正则取第一个命中 →
     * 只接受「命中第 1 条取件码句式」或「码里含 `-`」的结果（避免把普通数字/编号当取件码）→
     * 品牌（首个命中）→ 驿站（首个命中）→ id = `code|station|day`（同日同码同驿站去重）。
     */
    fun extract(text: String, receivedAt: Long): ExtractedPickup? {
        if (text.length > MAX_LEN) return null
        if (VERIFY_WORDS.any { text.contains(it) }) return null
        val normalized = text.replace('\n', ' ')
        var code: String? = null
        for (pattern in CODE_PATTERNS) {
            val match = pattern.find(normalized) ?: continue
            val candidate = match.groupValues.getOrNull(1).orEmpty()
            if (candidate.isNotEmpty()) {
                code = candidate
                break
            }
        }
        val found = code ?: return null
        val matchedPickupPattern = CODE_PATTERNS[0].containsMatchIn(normalized)
        if (!matchedPickupPattern && !found.contains('-')) return null

        val carrier = CARRIERS.entries.firstOrNull { normalized.contains(it.key) }?.value.orEmpty()
        val station = STATION_REGEX.find(normalized)?.groupValues?.getOrNull(1).orEmpty()
        return ExtractedPickup(
            id = "$found|$station|${receivedAt / DAY_MS}",
            code = found,
            carrier = carrier,
            station = station,
            content = normalized.take(MAX_CONTENT_LEN),
            receivedAt = receivedAt,
        )
    }

    /**
     * 通知栏文本提取：标题 + 正文（空串略过）拼成一段走 [extract]；
     * 驿站/品牌为空时按包名兜底（包名不在兜底表里则保持空）。
     * 注意 `id` 沿用提取时的原值（不含包名兜底后的驿站名），与泥工行为一致。
     */
    fun extractFromNotification(
        packageName: String,
        title: String,
        body: String,
        receivedAt: Long,
    ): ExtractedPickup? {
        val text = listOf(title, body).filter { it.isNotBlank() }.joinToString(" ")
        if (text.isBlank()) return null
        val base = extract(text, receivedAt) ?: return null
        val fallback = fallbackNameFor(packageName)
        return base.copy(
            station = base.station.ifBlank { fallback },
            carrier = base.carrier.ifBlank { fallback },
        )
    }

    fun fallbackNameFor(packageName: String): String = PACKAGE_FALLBACK_NAME[packageName].orEmpty()
}
