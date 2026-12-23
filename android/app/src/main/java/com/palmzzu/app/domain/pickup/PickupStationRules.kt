package com.palmzzu.app.domain.pickup

/**
 * 驿站取件码解析规则（纯函数，内部使用，不拼接任何界面提示文案）。
 *
 * 取件码由三段组成：前 3 位货架编号、中间层数、后 4 位货架内序号，例如 `617-4-5403`。
 * 货架编号 <= 500 归松园驿站，其余归柳园驿站。
 */
object PickupStationRules {

    const val SONGYUAN_STATION = "松园驿站"
    const val LIUYUAN_STATION = "柳园驿站"

    private const val SONGYUAN_MAX_SHELF = 500
    private val CODE_REGEX = Regex("""^\s*(\d{3})-(\d+)-(\d{4})\s*$""")

    /** 解析取件码中的货架编号；格式不符返回 null。 */
    fun shelfNo(code: String?): Int? {
        val match = CODE_REGEX.matchEntire(code.orEmpty()) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    /** 由取件码推导驿站显示名；格式不符返回 null。 */
    fun stationForPickupCode(code: String?): String? {
        val shelf = shelfNo(code) ?: return null
        return if (shelf <= SONGYUAN_MAX_SHELF) SONGYUAN_STATION else LIUYUAN_STATION
    }

    /** 有效取件码时以解析结果覆盖驿站名，其余字段保持不变。 */
    fun normalize(pkg: PickupPackage): PickupPackage {
        val station = stationForPickupCode(pkg.code) ?: return pkg
        return if (pkg.station == station) pkg else pkg.copy(station = station)
    }
}