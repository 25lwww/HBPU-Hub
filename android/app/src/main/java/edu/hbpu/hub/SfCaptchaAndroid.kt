package edu.hbpu.hub

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

private const val SF_PAGE_URL = "https://appassets.androidplatform.net/assets/sf_geetest.html"
private const val SF_UA =
    "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

private fun isGeetestHost(host: String): Boolean =
    host == "geetest.com" || host.endsWith(".geetest.com") ||
        host.endsWith(".geevisit.com") || host.endsWith(".gsensebot.com")

/** 极验 JSONP 走脚本加载；部分 WebView 会用 ORB 拦下跨域脚本响应，这里用原生代发再喂回。 */
private fun proxyGeetest(url: String): WebResourceResponse? {
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", SF_UA)
        conn.setRequestProperty("Accept", "*/*")
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.use { it.readBytes() } ?: ByteArray(0)
        val ct = conn.contentType?.substringBefore(';')?.ifBlank { "text/javascript" } ?: "text/javascript"
        android.util.Log.d("SfCaptcha", "proxy $code $ct ${url.take(90)}")
        WebResourceResponse(
            ct, "utf-8", code, conn.responseMessage ?: "OK",
            mapOf("Cache-Control" to "no-store", "Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(body)
        )
    } catch (e: Exception) {
        android.util.Log.w("SfCaptcha", "proxy failed: $e")
        null
    }
}

/** 顺丰极验滑块（PalmZZU sf_geetest.html），完成后返回极验四件套。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable fun SfCaptchaDialog(onDismiss: () -> Unit, onPayload: (Map<String, String>) -> Unit) {
    var status by remember { mutableStateOf("正在加载验证，请稍候…") }
    HubDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(0.9f).padding(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("顺丰安全验证", style = MaterialTheme.typography.titleMedium)
                Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AndroidView(modifier = Modifier.fillMaxWidth().height(440.dp), factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        settings.userAgentString = SF_UA
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                val uri = request.url
                                // 把本地 assets 页面挂到一个 https origin 下，极验才会按 https 发接口请求
                                if (uri.host == "appassets.androidplatform.net" && uri.path == "/assets/sf_geetest.html") {
                                    return try {
                                        val bytes = ctx.assets.open("sf_geetest.html").use { it.readBytes() }
                                        WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(bytes)).apply {
                                            responseHeaders = mapOf("Cache-Control" to "no-store")
                                        }
                                    } catch (e: Exception) {
                                        status = "验证页面读取失败：${e.message}"
                                        null
                                    }
                                }
                                val host = uri.host ?: return null
                                if (request.method == "GET" && isGeetestHost(host)) {
                                    proxyGeetest(uri.toString())?.let { return it }
                                }
                                return null
                            }
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) status = "页面加载失败：${error.description}"
                            }
                        }
                        addJavascriptInterface(object {
                            @JavascriptInterface fun onStatus(msg: String) {
                                Handler(Looper.getMainLooper()).post { status = msg }
                            }
                            @JavascriptInterface fun onCaptcha(raw: String) {
                                Handler(Looper.getMainLooper()).post {
                                    runCatching {
                                        val o = JSONObject(raw)
                                        if (o.has("error")) { status = "验证失败：${o.optString("error")}"; return@runCatching }
                                        val payload = mapOf(
                                            "lot_number" to o.optString("lot_number"),
                                            "captcha_output" to o.optString("captcha_output"),
                                            "pass_token" to o.optString("pass_token"),
                                            "gen_time" to o.optString("gen_time")
                                        )
                                        if (payload.values.all { it.isNotBlank() }) { onPayload(payload); onDismiss() }
                                        else status = "验证结果缺失，请重试"
                                    }.onFailure { status = "验证失败：${it.message}" }
                                }
                            }
                        }, "AndroidCaptcha")
                        val html = runCatching { ctx.assets.open("sf_geetest.html").bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
                        if (html != null) loadDataWithBaseURL("https://appassets.androidplatform.net/", html, "text/html", "utf-8", null)
                        else status = "验证页面读取失败"
                    }
                })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { onDismiss() }) { Text("取消") }
                }
            }
        }
    }
}
