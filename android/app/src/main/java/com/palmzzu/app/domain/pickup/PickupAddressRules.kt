package com.palmzzu.app.domain.pickup

/**
 * 地址本的纯规则：必填校验、手机号 11 位、标签预设、默认地址唯一且置顶、复制整段、增删改。
 *
 * 地址本只在本机用于复制 / 填写，不参与任何平台请求。
 */
object PickupAddressRules {

    /** 标签预设（用户也可填自定义短文本） */
    val PRESET_LABELS = listOf("家", "学校", "公司", "其他")

    const val MAX_LABEL_LEN = 10
    const val MAX_NAME_LEN = 30
    const val MAX_DETAIL_LEN = 120
    const val PHONE_LENGTH = 11

    data class Validation(
        val nameError: String? = null,
        val phoneError: String? = null,
        val detailError: String? = null,
        val labelError: String? = null,
    ) {
        val ok: Boolean
            get() = nameError == null && phoneError == null && detailError == null && labelError == null
    }

    fun validate(name: String, phone: String, detail: String, label: String = ""): Validation {
        val n = name.trim()
        val p = phone.trim()
        val d = detail.trim()
        val l = label.trim()
        return Validation(
            nameError = when {
                n.isEmpty() -> "请填写收件人姓名"
                n.length > MAX_NAME_LEN -> "姓名最多 $MAX_NAME_LEN 个字"
                else -> null
            },
            phoneError = when {
                p.isEmpty() -> "请填写手机号"
                !p.all { it.isDigit() } -> "手机号只能包含数字"
                p.length != PHONE_LENGTH -> "手机号应为 $PHONE_LENGTH 位"
                else -> null
            },
            detailError = when {
                d.isEmpty() -> "请填写详细地址"
                d.length > MAX_DETAIL_LEN -> "地址最多 $MAX_DETAIL_LEN 个字"
                else -> null
            },
            labelError = if (l.length > MAX_LABEL_LEN) "标签最多 $MAX_LABEL_LEN 个字" else null,
        )
    }

    /** 排序：默认地址置顶，其余按更新时间倒序 */
    fun sort(addresses: List<Address>): List<Address> =
        addresses.sortedWith(
            compareByDescending<Address> { it.isDefault }.thenByDescending { it.updatedAt },
        )

    /** 保证有且只有一个默认地址（没有默认时取最近更新的那条） */
    fun normalizeDefaults(addresses: List<Address>): List<Address> {
        if (addresses.isEmpty()) return addresses
        val defaultId = (addresses.firstOrNull { it.isDefault } ?: addresses.maxByOrNull { it.updatedAt } ?: addresses.first()).id
        return addresses.map { it.copy(isDefault = it.id == defaultId) }
    }

    /**
     * 新增或编辑一条地址（[draft.id] 为空 = 新增）。
     * 设默认时取消其它默认；第一条地址自动成为默认；标签留空用「其他」。
     */
    fun upsert(addresses: List<Address>, draft: AddressDraft, now: Long): List<Address> {
        val label = draft.label.trim().ifEmpty { "其他" }.take(MAX_LABEL_LEN)
        val base = Address(
            id = draft.id ?: "addr:$now",
            label = label,
            name = draft.name.trim().take(MAX_NAME_LEN),
            phone = draft.phone.trim(),
            detail = draft.detail.trim().take(MAX_DETAIL_LEN),
            isDefault = draft.isDefault || addresses.isEmpty(),
            updatedAt = now,
        )
        val others = addresses.filter { it.id != base.id }
        val merged = if (base.isDefault) {
            others.map { it.copy(isDefault = false) } + base
        } else {
            others + base
        }
        return sort(normalizeDefaults(merged))
    }

    /** 设为默认（唯一默认） */
    fun setDefault(addresses: List<Address>, id: String): List<Address> {
        if (addresses.none { it.id == id }) return addresses
        return sort(addresses.map { it.copy(isDefault = it.id == id) })
    }

    /** 删除一条；若删掉的是默认地址且还有其它地址，把最近更新的那条顶上来当默认 */
    fun delete(addresses: List<Address>, id: String): List<Address> {
        val rest = addresses.filter { it.id != id }
        if (rest.isEmpty()) return emptyList()
        return sort(normalizeDefaults(rest))
    }

    /** 复制整段的格式：`姓名 电话 地址` */
    fun copyText(a: Address): String =
        listOf(a.name.trim(), a.phone.trim(), a.detail.trim()).filter { it.isNotEmpty() }.joinToString(" ")
}
