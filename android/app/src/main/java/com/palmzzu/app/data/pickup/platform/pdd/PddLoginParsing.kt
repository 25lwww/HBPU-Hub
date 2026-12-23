package com.palmzzu.app.data.pickup.platform.pdd

import com.palmzzu.app.data.pickup.platform.bool
import com.palmzzu.app.data.pickup.platform.findBooleanFieldDeep
import com.palmzzu.app.data.pickup.platform.findStringFieldDeep
import com.palmzzu.app.data.pickup.platform.str
import kotlinx.serialization.json.JsonObject

internal data class PddLoginPayload(
    val errorCode: String,
    val errorMessage: String,
    val success: Boolean?,
    val accessToken: String?,
    val uid: String?,
    val uin: String?,
)

/**
 * 解析拼多多 `_stm` 响应：线上返回 `{"server_time":1797670048444}`，
 * 旧实现按纯数字解析失败后总是回退本机时间；这里兼容 JSON 与纯数字两种形态。
 */
internal fun parsePddServerTimeMs(body: String, fallback: Long): Long {
    val text = body.trim().trim('"')
    val raw = text.toLongOrNull()
        ?: Regex("\"server_time\"\\s*:\\s*\"?(\\d+)\"?").find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()
        ?: return fallback
    val ms = if (raw in 1_000_000_000L..9_999_999_999L) raw * 1000 else raw
    return if (ms in 946_684_800_000L..4_102_444_800_000L) ms else fallback
}

internal fun parsePddSetCookies(setCookies: List<String>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (line in setCookies) {
        val first = line.substringBefore(';').trim()
        val idx = first.indexOf('=')
        if (idx <= 0) continue
        val key = first.substring(0, idx).trim()
        val value = first.substring(idx + 1).trim()
        if (key.isNotEmpty() && value.isNotEmpty() && value != "deleted") out[key] = value
    }
    return out
}

internal fun parsePddLoginPayload(json: JsonObject, setCookies: List<String>): PddLoginPayload {
    val cookieMap = parsePddSetCookies(setCookies)
    val errorCode = json.str("error_code") ?: json.findStringFieldDeep("error_code").orEmpty()
    val errorMessage = json.str("error_msg") ?: json.findStringFieldDeep("error_msg").orEmpty()
    val success = json.bool("success") ?: json.findBooleanFieldDeep("success")
    val accessToken = json.str("access_token")
        ?: json.findStringFieldDeep("access_token")
        ?: json.findStringFieldDeep("accessToken")
        ?: cookieMap["PDDAccessToken"]
        ?: cookieMap["pdd_access_token"]
        ?: cookieMap["access_token"]
    val uid = json.str("uid")
        ?: json.findStringFieldDeep("uid")
        ?: cookieMap["pdd_user_id"]
    val uin = json.str("uin")
        ?: json.str("pdd_uin")
        ?: json.findStringFieldDeep("uin")
        ?: json.findStringFieldDeep("pdd_uin")
        ?: cookieMap["pdd_user_uin"]
    return PddLoginPayload(
        errorCode = errorCode,
        errorMessage = errorMessage,
        success = success,
        accessToken = accessToken,
        uid = uid,
        uin = uin,
    )
}