package com.palmzzu.app.data.pickup.platform.pdd

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.palmzzu.app.domain.pickup.PickupError
import com.palmzzu.app.domain.pickup.PickupSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

/**
 * 拼多多 anti-content 生成器：用 WebView 执行 assets/pdd 下的两个脱敏模块（与 nigong PddAntiContent 同方案）。
 * 仅在本机 WebView 内计算，不收集/上传任何用户信息。
 */
class PddAntiContent(private val context: Context) {
    @Volatile
    private var webView: WebView? = null
    private val initMutex = Mutex()
    private var pageReady: CompletableDeferred<Unit>? = null

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWebView() = withContext(Dispatchers.Main) {
        initMutex.withLock {
            if (webView != null) return@withContext
            try {
            val app = context.applicationContext
            val js1 = app.assets.open("pdd/module_8oxB.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val js2Raw = app.assets.open("pdd/module_fbeZ.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
                .trim()
                .removePrefix("fbeZ:")
                .trim()
            // 资产文件首部带有 "fbeZ:" 标注，loader 里需要的是纯模块函数体
            val js2 = js2Raw.removePrefix("fbeZ:").trim()
            val html = "<html><body><script>\n" +
                "var registry={};\n" +
                "function req(key){\n" +
                "  if(registry[key]) return registry[key].exports;\n" +
                "  var mod=registry[key]={i:key,l:false,exports:{}};\n" +
                "  if(key==='8oxB'){ new Function('e','t',${JSONObject.quote(js1)})(mod.exports,mod); }\n" +
                "  else { var make=new Function('return ('+${JSONObject.quote(js2)}+');'); make()(mod,mod.exports,req); }\n" +
                "  mod.l=true; return mod.exports;\n" +
                "}\n" +
                "window.__ac=null; window.__acErr=null;\n" +
                "window.startAnti = function(serverTime){\n" +
                "  window.__ac=null; window.__acErr=null;\n" +
                "  try{ var C=req('fbeZ'); new C({serverTime:String(serverTime)}).messagePackSync()\n" +
                "    .then(function(v){window.__ac=String(v)},\n" +
                "          function(e){window.__acErr=String(e)}); }catch(e){window.__acErr=String(e)}\n" +
                "};\n" +
                "</script></body></html>"
            val ready = CompletableDeferred<Unit>()
            pageReady = ready
            val wv = WebView(app)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.settings.allowFileAccess = false
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    ready.complete(Unit)
                }
            }
            wv.loadDataWithBaseURL("https://mdkd.pinduoduo.com/weixin/package", html, "text/html", "utf-8", null)
            webView = wv
            } catch (e: Exception) {
                pageReady = null
                throw PickupError.Parse(PickupSource.PDD, "anti-content 初始化失败：${e.message}")
            }
        }
    }

    private suspend fun fetchServerTime(): Long {
        return withContext(Dispatchers.IO) {
            val fallback = System.currentTimeMillis()
            try {
                val conn = (URL("https://api.pinduoduo.com/api/server/_stm").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    requestMethod = "GET"
                }
                val text = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                parsePddServerTimeMs(text, fallback)
            } catch (_: Exception) {
                fallback
            }
        }
    }

    private suspend fun evaluate(js: String): String? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val wv = webView ?: return@suspendCancellableCoroutine cont.resume(null)
            wv.evaluateJavascript(js) { value ->
                // evaluateJavascript 回调是 JSON 字符串字面量；用 JSONTokener 正确还原，避免手工替换转义符破坏内容
                val decoded = value?.let { raw ->
                    runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: raw.trim('"')
                }
                if (cont.isActive) cont.resume(decoded)
            }
        }
    }

    suspend fun generate(): String {
        val result = withTimeoutOrNull(20_000L) {
            ensureWebView()
            pageReady?.await()
            val time = fetchServerTime()
            withContext(Dispatchers.Main) {
                webView?.evaluateJavascript("window.startAnti('$time')", null)
            }
            var lastErr = ""
            repeat(100) {
                delay(100)
                val raw = evaluate("window.__ac+'|'+(window.__acErr||'')") ?: ""
                val sep = raw.lastIndexOf('|')
                val ac = if (sep >= 0) raw.substring(0, sep) else raw
                val err = if (sep >= 0) raw.substring(sep + 1) else ""
                if (ac.isNotBlank() && ac != "null") return@withTimeoutOrNull ac
                if (err.isNotBlank() && err != "null") lastErr = err
            }
            if (lastErr.isNotBlank()) throw PickupError.Parse(PickupSource.PDD, "anti-content 生成失败：$lastErr")
            throw PickupError.Parse(PickupSource.PDD, "anti-content 生成超时")
        }
        return result ?: throw PickupError.Parse(PickupSource.PDD, "anti-content 生成超时（20s）")
    }
}