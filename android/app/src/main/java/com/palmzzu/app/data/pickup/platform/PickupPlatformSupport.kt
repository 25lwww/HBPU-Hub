package com.palmzzu.app.data.pickup.platform

import com.palmzzu.app.core.net.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.util.Locale

/** 平台适配器共用的极简 HTTP 与 JSON 工具（只读查询/登录用，不记录令牌与正文）。 */
internal data class PickupHttpResponse(
    val code: Int,
    val body: String,
    val headers: Headers,
) {
    val location: String? get() = headers["Location"]
    val setCookies: List<String> get() = headers.values("Set-Cookie")
}

internal val PickupJsonMedia = "application/json; charset=utf-8".toMediaType()
internal val PickupFormMedia = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()

internal val PickupJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

internal suspend fun pickupHttp(
    url: String,
    method: String = "GET",
    headers: Map<String, String> = emptyMap(),
    body: String? = null,
    mediaType: okhttp3.MediaType = PickupJsonMedia,
    client: OkHttpClient = HttpClients.pickup,
): PickupHttpResponse = withContext(Dispatchers.IO) {
    val builder = Request.Builder().url(url)
    headers.forEach { (k, v) -> builder.header(k, v) }
    val methodUpper = method.uppercase(Locale.ROOT)
    if (methodUpper == "GET") {
        builder.get()
    } else {
        builder.method(methodUpper, (body ?: "").toRequestBody(mediaType))
    }
    client.newCall(builder.build()).execute().use { resp ->
        PickupHttpResponse(resp.code, resp.body?.string().orEmpty(), resp.headers)
    }
}

internal fun JsonElement?.objOrNull(): JsonObject? = this as? JsonObject
internal fun JsonObject.obj(key: String): JsonObject? = this[key].objOrNull()
internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonObject.str(key: String): String? {
    val v = this[key] ?: return null
    if (v is JsonNull) return null
    return (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
}
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

/** 在嵌套 JSON 中广度优先查找第一个非空字符串字段（平台登录响应常把数据放在 content/data/result 里）。 */
internal fun JsonElement?.findStringFieldDeep(name: String): String? {
    val queue = ArrayDeque<JsonElement>()
    if (this != null) queue.add(this)
    while (queue.isNotEmpty()) {
        when (val node = queue.removeFirst()) {
            is JsonObject -> {
                val direct = (node[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                if (!direct.isNullOrEmpty()) return direct
                node.values.forEach { queue.add(it) }
            }
            is JsonArray -> node.forEach { queue.add(it) }
            else -> Unit
        }
    }
    return null
}

/** 在嵌套 JSON 中广度优先查找第一个布尔字段（或 "true"/"false" 字符串）。 */
internal fun JsonElement?.findBooleanFieldDeep(name: String): Boolean? {
    val queue = ArrayDeque<JsonElement>()
    if (this != null) queue.add(this)
    while (queue.isNotEmpty()) {
        when (val node = queue.removeFirst()) {
            is JsonObject -> {
                val direct = node[name] as? JsonPrimitive
                if (direct != null && direct !is JsonNull) {
                    direct.booleanOrNull?.let { return it }
                    if (direct.isString) {
                        when (direct.contentOrNull) {
                            "true", "1" -> return true
                            "false", "0" -> return false
                        }
                    }
                }
                node.values.forEach { queue.add(it) }
            }
            is JsonArray -> node.forEach { queue.add(it) }
            else -> Unit
        }
    }
    return null
}

internal fun parseJsonObjectOrNull(text: String): JsonObject? = runCatching {
    PickupJson.parseToJsonElement(text) as? JsonObject
}.getOrNull()

internal fun md5Hex(text: String): String = hex(MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8)))

internal fun sha1Bytes(text: String): ByteArray = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))

internal fun hex(bytes: ByteArray): String {
    val sb = StringBuilder(bytes.size * 2)
    val digits = "0123456789abcdef"
    for (b in bytes) {
        val i = b.toInt() and 0xFF
        sb.append(digits[i ushr 4]).append(digits[i and 0x0F])
    }
    return sb.toString()
}

/** 解析 `a=b; c=d` 形式的 Cookie 头（同名后者覆盖）。 */
internal fun parseCookieHeader(header: String?): LinkedHashMap<String, String> {
    val out = LinkedHashMap<String, String>()
    header.orEmpty().split(';').forEach { part ->
        val idx = part.indexOf('=')
        if (idx > 0) {
            val k = part.substring(0, idx).trim()
            val v = part.substring(idx + 1).trim()
            if (k.isNotEmpty()) out[k] = v
        }
    }
    return out
}

internal fun cookieHeaderOf(map: Map<String, String>): String =
    map.entries.joinToString("; ") { "${it.key}=${it.value}" }

internal fun Map<String, String>.headerString(): String =
    entries.joinToString("; ") { "${it.key}=${it.value}" }

/** 从多行 Set-Cookie 里收集 name→value（只保留非空值）。 */
internal fun collectSetCookies(setCookies: List<String>, into: MutableMap<String, String>) {
    for (line in setCookies) {
        val first = line.substringBefore(';').trim()
        val idx = first.indexOf('=')
        if (idx > 0) {
            val k = first.substring(0, idx).trim()
            val v = first.substring(idx + 1).trim()
            if (k.isNotEmpty()) into[k] = v
        }
    }
}

internal fun String.urlEncode(): String = java.net.URLEncoder.encode(this, "UTF-8")

internal fun stablePlatformId(source: com.palmzzu.app.domain.pickup.PickupSource, trackingNo: String?, fallback: String): String {
    val tail = trackingNo?.takeIf { it.isNotBlank() } ?: fallback
    return "${source.name.lowercase(Locale.ROOT)}:$tail"
}