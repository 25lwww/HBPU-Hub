package com.palmzzu.app.data.pickup.platform.sf

import com.palmzzu.app.data.pickup.platform.PickupHttpResponse
import com.palmzzu.app.data.pickup.platform.PickupJson
import com.palmzzu.app.data.pickup.platform.bool
import com.palmzzu.app.data.pickup.platform.collectSetCookies
import com.palmzzu.app.data.pickup.platform.headerString
import com.palmzzu.app.data.pickup.platform.md5Hex
import com.palmzzu.app.data.pickup.platform.obj
import com.palmzzu.app.data.pickup.platform.parseJsonObjectOrNull
import com.palmzzu.app.data.pickup.platform.pickupHttp
import com.palmzzu.app.data.pickup.platform.str
import com.palmzzu.app.domain.pickup.PickupError
import com.palmzzu.app.domain.pickup.PickupSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 顺丰 MIMP H5 登录链路（手机号 + 极验四件套 → 短信 → 会话 Cookie）。 */
internal class SfMimpClient {
    private val base = "https://mcs-mimp-web.sf-express.com"

    private val authExpiredCodes = setOf(
        "401", "10001", "10002", "100111", "NOT_LOGIN", "USER_NOT_LOGIN", "SESSION_EXPIRED", "S0001",
    )
    private val authExpiredKeywords = listOf(
        "未登录", "请登录", "请先登录", "登录失效", "登录已失效", "登录过期", "登录超时",
        "重新登录", "会话失效", "会话已失效", "会话过期", "未认证",
        "not login", "session expired", "session invalid", "login required",
    )

    /** 只有明确的登录/会话失效才判掉线；普通的「超时/失效/token」业务错误不再误判为掉线。 */
    private fun isAuthExpired(code: String, msg: String): Boolean {
        if (code.isNotBlank() && code != "null" && code.uppercase() in authExpiredCodes) return true
        val text = msg.lowercase()
        return authExpiredKeywords.any { text.contains(it) }
    }

    private fun mimpHeaders(timestamp: Long, cookie: String? = null): Map<String, String> {
        val signature = md5Hex("token=wwesldfs29aniversaryvdld29&timestamp=$timestamp&sysCode=MCS-MIMP-CORE")
        return buildMap {
            put("User-Agent", UA)
            put("Accept", "application/json, text/plain, */*")
            put("Content-Type", "application/json;charset=UTF-8")
            put("timestamp", timestamp.toString())
            put("signature", signature)
            put("sysCode", "MCS-MIMP-CORE")
            put("channel", "weixin")
            put("platform", "OTHER")
            put("Origin", base)
            put("Referer", "$base/login")
            if (!cookie.isNullOrBlank()) put("Cookie", cookie)
        }
    }

    private fun checkHttp(resp: PickupHttpResponse): String {
        if (resp.code == 401) throw PickupError.NeedsRelogin(PickupSource.SF)
        if (resp.code in 300..399 && resp.location?.contains("login", ignoreCase = true) == true) {
            throw PickupError.NeedsRelogin(PickupSource.SF)
        }
        if (resp.code !in 200..299) throw PickupError.Network(PickupSource.SF, java.io.IOException("HTTP ${resp.code}"))
        return resp.body
    }

    private fun bizCheck(json: Map<String, Any?>, label: String) {
        val obj = json as? Map<*, *>
        val code = (obj?.get("errorCode") as? String).orEmpty()
        if (code.isNotBlank() && code != "null") {
            val msg = (obj?.get("errorMessage") as? String) ?: (obj?.get("message") as? String) ?: code
            if (isAuthExpired(code, msg)) {
                throw PickupError.NeedsRelogin(PickupSource.SF)
            }
            throw PickupError.Parse(PickupSource.SF, "$label：$msg")
        }
        if ((obj?.get("success") as? Boolean) == false) {
            val msg = (obj?.get("errorMessage") as? String) ?: (obj?.get("message") as? String) ?: "未知错误"
            throw PickupError.Parse(PickupSource.SF, "$label：$msg")
        }
    }

    private fun parseOrThrow(body: String): kotlinx.serialization.json.JsonObject =
        parseJsonObjectOrNull(body) ?: throw PickupError.Parse(PickupSource.SF, "响应非 JSON 对象")

    suspend fun sendValidCode(phone: String, gt: Map<String, String>) {
        val payload = buildJsonObject {
            put("sendMobile", phone)
            put("captcha_args", buildJsonObject {
                put("lot_number", gt["lot_number"].orEmpty())
                put("captcha_output", gt["captcha_output"].orEmpty())
                put("pass_token", gt["pass_token"].orEmpty())
                put("gen_time", gt["gen_time"].orEmpty())
            })
        }.toString()
        val resp = pickupHttp(
            url = "$base/mcs-mimp/sendValidCode",
            method = "POST",
            headers = mimpHeaders(System.currentTimeMillis()),
            body = payload,
        )
        val json = parseOrThrow(checkHttp(resp))
        bizCheck(parseMap(json), "发送验证码失败")
    }

    suspend fun loginByMobile(phone: String, smsCode: String): String {
        val payload = buildJsonObject {
            put("channel", "WEIXIN")
            put("mobile", phone)
            put("validCode", smsCode)
            put("from", "weixin")
        }.toString()
        val resp = pickupHttp(
            url = "$base/mcs-mimp/loginByMobile",
            method = "POST",
            headers = mimpHeaders(System.currentTimeMillis()),
            body = payload,
        )
        val body = checkHttp(resp)
        bizCheck(parseMap(parseOrThrow(body)), "登录失败")
        val cookies = LinkedHashMap<String, String>()
        collectSetCookies(resp.setCookies, cookies)
        val hasSession = cookies.keys.any { it == "sessionId" || it == "JSESSIONID" || it.contains("login_user_id_") }
        if (!hasSession) throw PickupError.Parse(PickupSource.SF, "登录失败：响应未携带 MIMP 会话 Cookie")
        return cookies.headerString()
    }

    suspend fun queryStudentWaittingWaybill(cookieHeader: String): JsonArray {
        val ts = System.currentTimeMillis()
        val resp = pickupHttp(
            url = "$base/mcs-mimp/commonPost/~memberManage~studentService~queryStudentWaittingWaybill",
            method = "POST",
            headers = mimpHeaders(ts, cookieHeader),
            body = "{}",
        )
        val json = parseOrThrow(checkHttp(resp))
        if (json.bool("success") == true) {
            return json["obj"] as? JsonArray ?: JsonArray(emptyList())
        }
        val code = json.str("errorCode").orEmpty()
        val msg = json.str("errorMessage") ?: json.str("message").orEmpty()
        if (isAuthExpired(code, msg)) {
            throw PickupError.NeedsRelogin(PickupSource.SF)
        }
        throw PickupError.Parse(PickupSource.SF, "顺丰查询失败：${msg.ifBlank { code.ifBlank { "未知错误" } }}")
    }

    private fun parseMap(obj: kotlinx.serialization.json.JsonObject): Map<String, Any?> =
        obj.mapValues { (_, v) ->
            when (v) {
                is kotlinx.serialization.json.JsonPrimitive ->
                    if (v.isString) v.content else v.content.toBooleanStrictOrNull() ?: v.content
                else -> v.toString()
            }
        }

    private companion object {
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36"
    }
}
