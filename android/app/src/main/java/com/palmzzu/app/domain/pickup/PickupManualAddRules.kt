package com.palmzzu.app.domain.pickup

import java.util.Locale

/**
 * 手动添加「自定义包裹」的纯规则（不依赖 Android，可 JVM 单测）。
 *
 * 参考菜鸟驿站添加包裹流程：先按运单号前缀自动识别快递公司，用户可手动改选；
 * 只要求快递公司 + 订单号/运单号，取件码与驿站位置选填；未填驿站时由取件码推导。
 */
object PickupManualAddRules {

    const val DEFAULT_STATION = "其他驿站"

    /** 主流快递公司（展示顺序即选择顺序；极兔、圆通优先靠前）。 */
    val COURIERS: List<String> = listOf(
        "极兔速递",
        "圆通速递",
        "中通快递",
        "申通快递",
        "韵达快递",
        "顺丰速运",
        "中国邮政",
        "EMS",
        "京东物流",
        "德邦快递",
        "菜鸟驿站",
    )

    private val CLEAN_SPACE_OR_DASH = Regex("[\\s\\-]")
    private val ORDER_VALID = Regex("^[A-Z0-9]{6,32}$")
    private val PHONE = Regex("^1[3-9]\\d{9}$")
    private val INNER_SPACES = Regex("\\s+")

    /** 常见运单号前缀 → 规范快递公司名；长前缀在前避免被短前缀抢先命中。 */
    private val PREFIXES: List<Pair<String, String>> = listOf(
        "JDVA" to "京东物流",
        "JDV" to "京东物流",
        "JDX" to "京东物流",
        "JD" to "京东物流",
        "JT" to "极兔速递",
        "YTO" to "圆通速递",
        "YT" to "圆通速递",
        "ZTO" to "中通快递",
        "STO" to "申通快递",
        "YUNDA" to "韵达快递",
        "YD" to "韵达快递",
        "SF" to "顺丰速运",
        "DPK" to "德邦快递",
        "DP" to "德邦快递",
        "DB" to "德邦快递",
        "EMS" to "EMS",
    )

    /**
     * 归一化订单号 / 运单号：去首尾空白、去空格/连字符、转大写；
     * 必须是 6–32 位字母数字，纯 11 位手机号不算订单号。无效返回 null。
     */
    fun normalizeOrderNo(raw: String): String? {
        val cleaned = raw.trim().uppercase(Locale.ROOT).replace(CLEAN_SPACE_OR_DASH, "")
        if (cleaned.isEmpty() || !ORDER_VALID.matches(cleaned) || PHONE.matches(cleaned)) return null
        return cleaned
    }

    /** 归一化取件码：去掉「取件码」前缀、冒号与空白，转大写；最多 24 位。 */
    fun normalizePickupCode(raw: String): String {
        val text = raw.trim()
            .removePrefix("取件码")
            .trim(':', '：', ' ')
            .replace(INNER_SPACES, "")
            .uppercase(Locale.ROOT)
        return text.take(24)
    }

    /** 根据订单号/运单号前缀识别快递公司；无法识别返回 null。 */
    fun detectCourier(orderNo: String): String? {
        val cleaned = orderNo.trim().uppercase(Locale.ROOT).replace(CLEAN_SPACE_OR_DASH, "")
        if (cleaned.isEmpty()) return null
        return PREFIXES.firstOrNull { cleaned.startsWith(it.first) }?.second
    }

    /** 驿站位置：优先用用户填写；否则按取件码推导松园/柳园驿站；都没有则归「其他驿站」。 */
    fun resolveStation(stationInput: String, pickupCode: String): String {
        val typed = stationInput.trim()
        if (typed.isNotEmpty()) return typed
        return PickupStationRules.stationForPickupCode(pickupCode) ?: DEFAULT_STATION
    }
}