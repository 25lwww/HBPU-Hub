package com.palmzzu.app.domain.pickup

/**
 * 运单号归一化与平台提示（纯规则，可 JVM 单测）。
 *
 * 规则来自《PALMZZU-PICKUP-PORTING-REPORT-v3》§5.1：
 * - 去掉空白/连字符并转大写；优先抽「快递前缀 + 字母数字段」；
 * - 否则取 10–20 位字母数字串；
 * - 纯 11 位手机号不算运单号。
 */
object PickupTrackingRules {

    /** 常见快递前缀（含顺丰 SF、圆通 YT 等；长前缀放前面避免被短前缀截断）。 */
    private const val PREFIXES =
        "SF|YT|JT|JD|ZTO|STO|YD|EMS|DB|KK|DPK|TT|YUNDA|JDVA|JDV|JDX|77|78"

    private val prefixedRegex = Regex("($PREFIXES)[A-Z0-9]{8,18}")
    private val genericRegex = Regex("[A-Z0-9]{10,20}")
    private val phoneRegex = Regex("^1[3-9]\\d{9}$")
    private val phoneTailRegex = Regex("^\\d{4}$")

    fun normalizeTrackingNo(raw: String): String {
        val cleaned = raw.trim().uppercase()
            .replace(Regex("[\\s\\-]"), "")
        if (cleaned.isEmpty()) return ""
        val prefixed = prefixedRegex.find(cleaned)?.value
        val candidate = prefixed ?: genericRegex.find(cleaned)?.value ?: return ""
        if (phoneRegex.matches(candidate)) return ""
        return candidate
    }

    fun isPhoneTail(s: String): Boolean = phoneTailRegex.matches(s)

    /** 单号平台提示：SF→SF；YT→TAOBAO；其它 null（按默认顺序尝试）。 */
    fun hintSource(normalized: String): PickupSource? = when {
        normalized.startsWith("SF") -> PickupSource.SF
        normalized.startsWith("YT") -> PickupSource.TAOBAO
        else -> null
    }
}