package com.palmzzu.app.domain.pickup

import kotlinx.serialization.Serializable

/**
 * 快递取件的来源。
 *
 * - [SMS] / [NOTIFICATION]：本机短信与通知栏提取（本地兜底，天然覆盖任意快递公司/驿站）；
 * - [MANUAL]：单号查询后手动保存的包裹，以及取件页右下角手动添加的「自定义包裹」；
 * - [PDD] / [TAOBAO] / [SF]：平台账号同步（拼多多、淘宝/菜鸟驿站、顺丰，仅支持短信验证码登录）；
 * - [JD]：历史本地数据兼容保留，不再提供登录或平台同步入口。
 */
@Serializable
enum class PickupSource(val displayName: String) {
    SMS("短信"),
    NOTIFICATION("通知"),
    MANUAL("自定义包裹"),
    PDD("拼多多"),
    TAOBAO("淘宝"),
    JD("京东"),
    SF("顺丰");

    /** 平台账号来源（会走平台同步 / 新到通知） */
    val isPlatform: Boolean
        get() = this == PDD || this == TAOBAO || this == JD || this == SF

    /** 本地提取来源（短信 / 通知；7 天清理，不发新到通知） */
    val isLocalExtract: Boolean
        get() = this == SMS || this == NOTIFICATION
}

/** 界面归并后的四态：未发货 / 待取件 / 在途 / 已签收（超时/未知 → 待取件）。 */
@Serializable
enum class PickupUiStatus { WAIT_PICKUP, IN_TRANSIT, UNSHIPPED, PICKED }

/** 物流详情（平台拉取或单号查询结果）。 */
@Serializable
data class PickupDetail(
    val courier: String? = "",
    val fromTo: String? = "",
    val goodsName: String? = "",
    val sender: String? = "",
    val receiver: String? = "",
    val statusDesc: String? = "",
    val trackingNo: String? = "",
    val tracks: List<TrackPoint> = emptyList(),
    /** 驿站取件码（淘宝/菜鸟单号查询或回查可得；保存/合并时回填到包裹 [PickupPackage.code]） */
    val pickupCode: String? = null,
    /** 驿站名称（查询可得时优先于 statusDesc 作为驿站展示） */
    val station: String? = null,
)

@Serializable
data class TrackPoint(
    val time: String = "",
    val opName: String = "",
    val description: String = "",
)

/**
 * 一个包裹（取件码 + 上下文）。
 *
 * [id]：平台件 = 平台前缀 + 平台 id；本地件 = `code|station|day`；手动件 = `manual:<归一化单号>`。
 */
@Serializable
data class PickupPackage(
    val id: String,
    val source: PickupSource,
    val code: String = "",
    val qrContent: String? = null,
    val station: String = "",
    val stationAddress: String? = null,
    val summary: String? = null,
    val trackingNo: String? = null,
    /** 平台订单号（淘宝 / 拼多多订单同步用，卡片底部展示） */
    val orderNo: String? = null,
    val courier: String? = null,
    val arrivedAt: Long,
    val status: PickupUiStatus = PickupUiStatus.WAIT_PICKUP,
    val pickedAt: Long? = null,
    /** 本地提取摘要（≤120 字） */
    val raw: String? = null,
    /** 最近一次更新（平台同步 / 轨迹刷新 / 本地标记已取）—— 保留期清理按它算 */
    val updatedAt: Long = arrivedAt,
    val detail: PickupDetail? = null,
    /** 上次按单号查驿站取件码的时间；查不到时用于「暂未入库」标记与每日重查节流 */
    val codeCheckedAt: Long? = null,
)

/** 按运单号查驿站的结果（菜鸟等）：取件码 / 驿站 / 是否已取件。 */
data class StationLookup(
    val code: String? = null,
    val station: String? = null,
    val picked: Boolean = false,
)

/** 一次「补取件码」的结果统计（界面据此提示）。 */
data class PickupCodeBackfill(
    /** 本次实际发起查询的条数 */
    val checked: Int = 0,
    /** 查到取件码并回填的条数 */
    val filled: Int = 0,
    /** 查到已取件、已移到「已签收」的条数 */
    val picked: Int = 0,
    /** 查不到（暂未入库 / 非菜鸟件）的条数 */
    val notArrived: Int = 0,
    /** 因每日重查节流被跳过的条数 */
    val throttled: Int = 0,
    /** 淘宝未登录（自动补码时静默跳过，手动触发才提示） */
    val needLogin: Boolean = false,
    /** 淘宝登录失效 / 被风控，已停止本次补码 */
    val relogin: Boolean = false,
    /** 达到单次查询上限，剩余留待下次 */
    val limitReached: Boolean = false,
)

/** 取件身份码（只做淘宝渠道的菜鸟驿站身份码）；[type] = QR / BARCODE / IMAGE_URL。 */
@Serializable
data class IdentityCode(
    val source: PickupSource,
    val type: String,
    val content: String,
    val expireAt: Long? = null,
)

/** 手动地址本里的一条地址（纯本地，不参与任何平台请求，只用于复制/填写）。 */
@Serializable
data class Address(
    val id: String,
    val label: String,
    val name: String,
    val phone: String,
    val detail: String,
    val isDefault: Boolean = false,
    val updatedAt: Long = 0L,
)

/** 地址新增 / 编辑表单草稿。 */
data class AddressDraft(
    val id: String? = null,
    val label: String = "",
    val name: String = "",
    val phone: String = "",
    val detail: String = "",
    val isDefault: Boolean = false,
)

/** 平台会话凭证（只存令牌；不存密码）。extra 放平台自带的辅料：cookie/refreshToken/mobile/exp 等。 */
@Serializable
data class PickupCredential(
    val source: PickupSource,
    val token: String,
    val extra: Map<String, String> = emptyMap(),
    val capturedAt: Long = 0L,
)

/** 平台登录状态（UI 账号页 StatusPill / 取件页登录状态卡用）。 */
data class PlatformLoginState(
    val source: PickupSource,
    val loggedIn: Boolean,
    val needRelogin: Boolean,
    val lastCheckAt: Long? = null,
)

/**
 * 一次平台同步的结果（只统计「已登录且未被判定失效」的平台）：
 * 未登录平台不参与同步，也不参与成功判定。
 */
data class PickupSyncReport(
    val loggedIn: List<PickupSource> = emptyList(),
    val succeeded: List<PickupSource> = emptyList(),
    val failed: Map<PickupSource, String> = emptyMap(),
    val relogin: List<PickupSource> = emptyList(),
) {
    val allSucceeded: Boolean
        get() = loggedIn.isNotEmpty() && failed.isEmpty() && relogin.isEmpty() &&
            succeeded.size == loggedIn.size
}

enum class PickupLoginMode { SMS_CODE, SMS_AND_CAPTCHA }

/** 适配器统一抛这些（Repository 按平台降级）。 */
sealed class PickupError(message: String) : Exception(message) {
    class NeedsRelogin(val source: PickupSource) : PickupError("登录已失效")
    class NeedActivate(val source: PickupSource, val detail: String) : PickupError(detail)
    class RateLimited(val source: PickupSource) : PickupError("请求过于频繁")
    class Network(val source: PickupSource, cause: Throwable) : PickupError("网络错误：${cause.javaClass.simpleName}")
    class Parse(val source: PickupSource, val detail: String) : PickupError("解析失败：$detail")
    class Unsupported(val source: PickupSource) : PickupError("不支持")
    class LoginFailed(val reason: String) : PickupError(reason)
    /** 短信验证已通过，但平台要求继续在官方页面完成一次安全校验（淘宝 login_check / 拼多多风控）。 */
    class NeedsVerification(
        val source: PickupSource,
        val verificationUrl: String,
        val cookies: Map<String, String> = emptyMap(),
    ) : PickupError("需要完成安全验证")
    /** 顺丰单号查询需要收件手机后 4 位（Repository 转成 PickupSearchOutcome.NeedPhoneTail）。 */
    class PhoneTailRequired(val source: PickupSource) : PickupError("需要验证收件手机后 4 位")
}

/** 单号查询结果（UI 据此展示/提示）。 */
sealed interface PickupSearchOutcome {
    data class Found(val detail: PickupDetail, val suggestedStatus: PickupUiStatus, val source: PickupSource) : PickupSearchOutcome
    data class NeedPhoneTail(val source: PickupSource) : PickupSearchOutcome // 顺丰：需要收件手机后 4 位
    data class Failed(val message: String) : PickupSearchOutcome
    data object NoPlatform : PickupSearchOutcome // 没有任何已登录且支持单号查询的平台
}
