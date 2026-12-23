package com.palmzzu.app.data.pickup.platform.sf

import com.palmzzu.app.data.pickup.platform.md5Hex
import java.util.Locale
import java.util.TreeMap
import java.util.UUID

/** 顺丰 e-mini 请求签名（移植自 nigong SfSigner.java）。 */
internal object SfSigner {
    private const val SECRET_KEY = "VMnINXNTHW9ij3Il"

    fun signedHeaders(
        method: String,
        token: String,
        body: String?,
        query: Map<String, String> = emptyMap(),
        now: Long = System.currentTimeMillis(),
        nonce: String = UUID.randomUUID().toString(),
    ): Map<String, String> {
        val tree = TreeMap<String, String>()
        tree["METHOD"] = method.uppercase(Locale.ROOT)
        tree["X-Ca-Sign-Type"] = "MD5"
        tree["X-Ca-Nonce"] = nonce
        tree["X-Ca-Timestamp"] = now.toString()
        tree["YJY-Auth"] = token
        query.forEach { (k, v) -> tree[k] = v }
        if (!body.isNullOrEmpty()) tree["BODY"] = md5Hex(body)
        val sb = StringBuilder()
        for ((k, v) in tree) {
            if (v.isNotEmpty()) sb.append(k).append('=').append(v).append('&')
        }
        sb.append("key=").append(SECRET_KEY)
        return linkedMapOf(
            "X-Ca-Sign-Type" to "MD5",
            "X-Ca-Nonce" to nonce,
            "X-Ca-Timestamp" to now.toString(),
            "X-Ca-Signature" to md5Hex(sb.toString()),
            "YJY-Auth" to token,
        )
    }

    /** e-mini 时间片参数（smali 匿名类里 `(now - 1640010000) + "ACS" + str`）。 */
    fun timeSlice(nowMs: Long, str: String): String =
        "${nowMs - 1640010000L}ACS$str"
}