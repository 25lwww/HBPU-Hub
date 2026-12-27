package edu.fjjxu.hub

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

fun openXuexitong(c: Context) { c.startActivity(Intent(c, XuexitongActivity::class.java)) }

/** 学习通本地数据：只保存登录 Cookie 与聚合后的通知缓存（不保存密码）。 */
object XtStore {
    private const val PREF = "xuexitong_local"
    private fun sp(c: Context) = c.getSharedPreferences(PREF, 0)
    fun cookies(c: Context): String = sp(c).getString("cookies", "").orEmpty()
    fun saveCookies(c: Context, v: String) = sp(c).edit().putString("cookies", v).apply()
    fun clearCookies(c: Context) = sp(c).edit().remove("cookies").apply()
    fun clearAll(c: Context) = sp(c).edit().clear().apply()
    fun exportBackup(c: Context): JSONObject {
        val o = JSONObject()
        o.put("notices", sp(c).getString("notices", "[]"))
        o.put("readIds", JSONArray(readIds(c).toList()))
        o.put("archivedIds", JSONArray(archivedIds(c).toList()))
        o.put("lastSync", lastSync(c))
        return o
    }
    fun importBackup(c: Context, o: JSONObject, overwrite: Boolean) {
        // iOS 导出的是 JSON 数组，Android 导出的是 JSON 字符串，两种都接。
        val arr = o.optJSONArray("notices") ?: JSONArray(o.optString("notices", "[]"))
        val incoming = (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
        val merged = if (overwrite) incoming else (notices(c) + incoming).distinctBy { it.id }
        saveNotices(c, merged)
        val rid = mutableSetOf<String>(); val rArr = o.optJSONArray("readIds"); if (rArr != null) for (i in 0 until rArr.length()) rid += rArr.optString(i)
        val aid = mutableSetOf<String>(); val aArr = o.optJSONArray("archivedIds"); if (aArr != null) for (i in 0 until aArr.length()) aid += aArr.optString(i)
        if (overwrite) {
            sp(c).edit().putStringSet("read_ids", rid).putStringSet("archived_ids", aid).putLong("last_sync", o.optLong("lastSync", 0L)).apply()
        } else {
            sp(c).edit().putStringSet("read_ids", readIds(c) + rid).putStringSet("archived_ids", archivedIds(c) + aid).apply()
        }
    }
    fun lastSync(c: Context): Long = sp(c).getLong("last_sync", 0L)
    fun saveLastSync(c: Context) = sp(c).edit().putLong("last_sync", System.currentTimeMillis()).apply()
    fun notices(c: Context): List<XtNotice> = runCatching {
        val arr = JSONArray(sp(c).getString("notices", "[]"))
        (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())
    fun saveNotices(c: Context, list: List<XtNotice>) = sp(c).edit().putString("notices", JSONArray().also { a -> list.forEach { a.put(toJson(it)) } }.toString()).apply()
    fun readIds(c: Context): Set<String> = sp(c).getStringSet("read_ids", emptySet()).orEmpty()
    fun archivedIds(c: Context): Set<String> = sp(c).getStringSet("archived_ids", emptySet()).orEmpty()
    fun markRead(c: Context, id: String) = sp(c).edit().putStringSet("read_ids", readIds(c) + id).apply()
    fun setRead(c: Context, id: String, on: Boolean) { val s = readIds(c); sp(c).edit().putStringSet("read_ids", if (on) s + id else s - id).apply() }
    fun setArchived(c: Context, id: String, on: Boolean) { val s = archivedIds(c); sp(c).edit().putStringSet("archived_ids", if (on) s + id else s - id).apply() }
    fun toggleArchive(c: Context, id: String) { val s = archivedIds(c); sp(c).edit().putStringSet("archived_ids", if (id in s) s - id else s + id).apply() }
    private fun toJson(n: XtNotice) = JSONObject().put("id", n.id).put("title", n.title).put("content", n.content).put("sender", n.sender).put("time", n.time).put("category", n.category).put("url", n.url).put("exam", n.exam)
    private fun fromJson(o: JSONObject) = XtNotice(o.optString("id"), o.optString("title"), o.optString("content"), o.optString("sender"), o.optString("time"), o.optString("category"), o.optString("url"), o.optBoolean("exam"))
}

data class XtNotice(val id: String, val title: String, val content: String, val sender: String, val time: String, val category: String, val url: String, val exam: Boolean)

class XuexitongActivity : HapticActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF2F7BFF), background = Color(0xFFF4FAFF), surface = Color.White)) { HubInteractionFeedback { StudyScreen { finish() } } } }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable fun StudyScreen(onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LoginWeb(ctx, onBack = onBack, onLoggedIn = { onBack() })
}

@SuppressLint("SetJavaScriptEnabled")
@Composable private fun LoginWeb(ctx: Context, onBack: () -> Unit, onLoggedIn: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    BackHandler { val w = web; if (w != null && w.canGoBack()) w.goBack() else onBack() }
    Column(Modifier.fillMaxSize().background(Color(0xFFF4FAFF)).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { val w = web; if (w != null && w.canGoBack()) w.goBack() else onBack() }) { Text("返回") }
            Text("登录学习通", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = { web?.reload() }) { Text("刷新") }
        }
        Text("登录仅用于获取学习通会话，登录成功后进入学习聚合界面（作业 / 收件箱）", Modifier.padding(horizontal = 14.dp), fontSize = 12.sp, color = Color(0xFF5D7690))
        AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                var wasOnLogin = false
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        val host = runCatching { Uri.parse(url.orEmpty()).host }.getOrNull().orEmpty()
                        if (host.contains("passport2.chaoxing.com")) { wasOnLogin = true; loading = true }
                        if (wasOnLogin && host.endsWith("chaoxing.com") && !host.contains("passport2")) {
                            wasOnLogin = false
                            CookieManager.getInstance().flush()
                            val cookies = collectChaoxingCookies()
                            if (cookies.isNotBlank()) {
                                XtStore.saveCookies(c, cookies)
                                view?.post {
                                    // 登录成功：不做网页浏览，直接进入聚合界面
                                    onLoggedIn()
                                }
                            }
                        }
                    }
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url); CookieManager.getInstance().flush()
                        val cookies = collectChaoxingCookies()
                        if (cookies.isNotBlank()) XtStore.saveCookies(c, cookies)
                        loading = false
                    }
                    override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                        val u = request?.url?.toString().orEmpty()
                        return !(u.startsWith("http://") || u.startsWith("https://") || u.startsWith("about:"))
                    }
                }
                loadUrl("https://i.chaoxing.com/")
                web = this
            }
        })
    }
}

private fun collectChaoxingCookies(): String {
    val cm = CookieManager.getInstance()
    val out = LinkedHashSet<String>()
    listOf("https://chaoxing.com", "https://i.chaoxing.com", "https://notice.chaoxing.com", "https://mooc1.chaoxing.com", "https://mooc1-api.chaoxing.com", "https://mobilelearn.chaoxing.com").forEach { d ->
        cm.getCookie(d)?.split(";")?.forEach { s -> s.trim().let { if (it.contains("=")) out += it } }
    }
    return out.joinToString("; ")
}

@Composable private fun AggregatedScreen(ctx: Context, loggedIn: Boolean, onBack: () -> Unit, onLogin: () -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) } // 0 作业 1 收件箱
    var notices by remember { mutableStateOf(XtStore.notices(ctx)) }
    var readIds by remember { mutableStateOf(XtStore.readIds(ctx)) }
    var archived by remember { mutableStateOf(XtStore.archivedIds(ctx)) }
    var filter by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<XtNotice?>(null) }
    var showManage by remember { mutableStateOf(false) }

    suspend fun refresh() {
        loading = true
        val (list, err) = fetchXuexitongNotices(XtStore.cookies(ctx))
        if (list != null) {
            val old = notices.map { it.id }.toSet()
            val fresh = list.filter { it.id !in old }
            notices = list; XtStore.saveNotices(ctx, list); XtStore.saveLastSync(ctx)
            if (old.isNotEmpty() && fresh.isNotEmpty()) notifyNewNotices(ctx, fresh)
            status = "已同步 ${list.size} 条"
        } else status = err
        loading = false
    }
    LaunchedEffect(Unit) { refresh() }
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().background(Color(0xFFF4FAFF)).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text("学习通知", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            TextButton(enabled = !loading, onClick = { scope.launch { refresh() } }) { Text(if (loading) "同步中…" else "刷新") }
        }
        TabRow(selectedTabIndex = tab, containerColor = Color.White) {
            Tab(selected = tab == 0, onClick = { tab = 0 }) { Text("作业") }
            Tab(selected = tab == 1, onClick = { tab = 1 }) { Text("收件箱") }
            Tab(selected = false, onClick = { if (loggedIn) showManage = true else onLogin() }) { Text(if (loggedIn) "管理" else "登录") }
        }
        if (status.isNotBlank()) Text(status, Modifier.padding(horizontal = 14.dp, vertical = 4.dp), fontSize = 11.sp, color = Color(0xFF5D7690))
        if (tab == 1) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(filter == 0, { filter = 0 }, label = { Text("未读") })
                Spacer(Modifier.width(6.dp)); FilterChip(filter == 1, { filter = 1 }, label = { Text("全部") })
                Spacer(Modifier.width(6.dp)); FilterChip(filter == 2, { filter = 2 }, label = { Text("归档") })
            }
        }
        val shown = notices.filter { n ->
            if (tab == 0) (n.category == "作业" || n.category == "考试") && n.id !in archived
            else when (filter) {
                0 -> n.id !in readIds && n.id !in archived
                1 -> n.id !in archived
                else -> n.id in archived
            }
        }
        if (shown.isEmpty()) Text(if (tab == 0) "暂无作业" else "暂无通知", Modifier.padding(20.dp), fontSize = 13.sp, color = Color(0xFF5D7690))
        LazyRow(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(shown, key = { i, n -> "$i-${n.id}" }) { _, n ->
                Surface(shape = RoundedCornerShape(16.dp), color = Color.White, tonalElevation = 1.dp, modifier = Modifier.width(250.dp).clickable {
                    readIds = readIds + n.id; XtStore.markRead(ctx, n.id); detail = n
                }) {
                    Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(n.category, fontSize = 11.sp, color = Color(0xFF2F7BFF), modifier = Modifier.background(Color(0xFFEAF0FF), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                            Spacer(Modifier.width(6.dp)); Text(listOf(n.sender, n.time).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 10.sp, color = Color(0xFF9AA3B2), maxLines = 1)
                        }
                        Text(n.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                        if (n.content.isNotBlank()) Text(n.content.take(90), fontSize = 12.sp, color = Color(0xFF5D7690), maxLines = 4)
                        Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (n.id in readIds) "已读" else "未读", fontSize = 10.sp, color = Color(0xFF9AA3B2), modifier = Modifier.weight(1f))
                            if (tab == 1) TextButton(onClick = { archived = if (n.id in archived) archived - n.id else archived + n.id; XtStore.toggleArchive(ctx, n.id) }) {
                                Text(if (n.id in archived) "取消归档" else "归档", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showManage) {
        val uid = runCatching { java.net.URLDecoder.decode(XtStore.cookies(ctx).split(';').map { it.trim() }.firstOrNull { it.startsWith("_uid=") || it.startsWith("UID=") }?.substringAfter('=').orEmpty(), "UTF-8") }.getOrDefault("")
        HubAlertDialog(onDismissRequest = { showManage = false }, title = { Text("学习通账号管理") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("个人学习通信息", fontWeight = FontWeight.SemiBold)
                    Text("登录状态：已登录", fontSize = 13.sp)
                    Text("UID：${uid.ifBlank { "（未获取到）" }}", fontSize = 13.sp)
                    Text("已缓存通知：${notices.size} 条（未读 ${notices.count { it.id !in readIds && it.id !in archived }} / 归档 ${archived.size}）", fontSize = 13.sp)
                    val last = XtStore.lastSync(ctx)
                    Text("上次同步：${if (last > 0) java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(last)) else "尚未同步"}", fontSize = 12.sp, color = Color(0xFF5D7690))
                    Text("退出登录会清空本机保存的学习通 Cookie、通知缓存、已读与归档记录等全部敏感信息。", fontSize = 11.sp, color = Color(0xFF5D7690))
                }
            },
            confirmButton = { TextButton(onClick = { showManage = false }) { Text("关闭") } },
            dismissButton = { TextButton(onClick = { showManage = false; onLogout() }) { Text("退出", color = MaterialTheme.colorScheme.error) } }
        )
    }
    detail?.let { n ->
        HubAlertDialog(onDismissRequest = { detail = null }, title = { Text(n.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${n.category} · ${listOf(n.sender, n.time).filter { it.isNotBlank() }.joinToString(" · ")}", fontSize = 12.sp, color = Color(0xFF5D7690))
                    if (n.content.isNotBlank()) Text(n.content, fontSize = 13.sp, color = Color(0xFF17324D))
                    if (n.url.isNotBlank()) Text("附件链接（未跳转，仅展示）：${n.url}", fontSize = 11.sp, color = Color(0xFF9AA3B2))
                }
            },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } }
        )
    }
}

private fun stripHtml(s: String): String = s.replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " ").replace("&amp;", "&").trim()

private fun parseNotices(body: String): List<XtNotice> {
    val root = JSONObject(body)
    val listArr: JSONArray = when {
        root.optJSONObject("notices")?.optJSONArray("list") != null -> root.optJSONObject("notices")!!.optJSONArray("list")!!
        root.optJSONArray("notices") != null -> root.optJSONArray("notices")!!
        root.optJSONArray("list") != null -> root.optJSONArray("list")!!
        else -> JSONArray()
    }
    val out = mutableListOf<XtNotice>()
    for (i in 0 until listArr.length()) {
        val o = listArr.optJSONObject(i) ?: continue
        val title = stripHtml(o.optString("title").ifBlank { o.optString("noticeTitle") })
        val content = stripHtml(o.optString("content").ifBlank { o.optString("text") }).take(5000)
        val id = o.optString("id").ifBlank { o.optString("noticeId").ifBlank { o.optString("notice_id").ifBlank { title.hashCode().toString() } } }
        val sender = o.optString("sender").ifBlank { o.optString("senderName").ifBlank { o.optString("sender_name") } }
        val time = o.optString("time").ifBlank { o.optString("noticeTime").ifBlank { o.optString("createTime") } }
        var url = ""; var exam = false
        val attRaw = o.optString("attachment")
        if (attRaw.isNotBlank()) runCatching {
            val arr = JSONArray(attRaw)
            if (arr.length() > 0) {
                val a = arr.getJSONObject(0); val aw = a.optJSONObject("att_web")
                url = aw?.optString("url").orEmpty(); exam = aw?.optString("examOrWork") == "exam"
            }
        }
        val cat = when {
            title.contains("签到") || content.contains("签到") -> "签到"
            title.contains("作业") || content.contains("作业") || url.contains("work") -> "作业"
            exam || title.contains("考试") -> "考试"
            else -> "通知"
        }
        out += XtNotice(id, title.ifBlank { "（无标题通知）" }, content, sender, time, cat, url, exam)
    }
    return out.distinctBy { it.id }
}

internal suspend fun fetchXuexitongNotices(cookies: String): Pair<List<XtNotice>?, String> {
    if (cookies.isBlank()) return null to "未登录"
    return withContext(Dispatchers.IO) {
        runCatching {
            val form = listOf("type" to "2", "notice_type" to "", "lastValue" to "", "sort" to "", "folderUUID" to "", "kw" to "", "startTime" to "", "endTime" to "", "gKw" to "", "gName" to "", "year" to "", "tag" to "", "fidsCode" to "", "queryFolderNoticePrevYear" to "0", "filterSenderPuids" to "", "filterTags" to "")
                .joinToString("&") { URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8") }
            val conn = (URL("https://notice.chaoxing.com/pc/notice/getNoticeList").openConnection() as HttpURLConnection)
            conn.connectTimeout = 15000; conn.readTimeout = 20000; conn.requestMethod = "POST"; conn.instanceFollowRedirects = false
            conn.setRequestProperty("Cookie", cookies)
            conn.setRequestProperty("Accept", "application/json, text/javascript, */*; q=0.01")
            conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            conn.setRequestProperty("Referer", "https://notice.chaoxing.com/pc/notice/myNotice")
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            conn.doOutput = true; conn.outputStream.use { it.write(form.toByteArray()) }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location").orEmpty()
                return@runCatching if (loc.contains("passport") || loc.contains("login")) null to "登录已失效，请重新登录学习通" else null to "请求重定向（$code）"
            }
            if (code !in 200..299) return@runCatching null to "网络错误 HTTP $code"
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parseNotices(body) to ""
        }.getOrElse { null to ("网络错误：" + (it.message ?: it.javaClass.simpleName)) }
    }
}

internal fun notifyNewNotices(ctx: Context, fresh: List<XtNotice>) {
    runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("xt_notice") == null) nm.createNotificationChannel(NotificationChannel("xt_notice", "学习通通知", NotificationManager.IMPORTANCE_HIGH))
        val n = fresh.first()
        val pi = android.app.PendingIntent.getActivity(ctx, 9001, Intent(ctx, XuexitongActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val notif = androidx.core.app.NotificationCompat.Builder(ctx, "xt_notice").setSmallIcon(R.drawable.ic_stat_hub).setContentTitle("学习通新通知").setContentText(if (fresh.size == 1) n.title else "${fresh.size} 条新通知：${n.title}").setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(fresh.joinToString("\n") { it.title })).setContentIntent(pi).setAutoCancel(true).setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH).build()
        nm.notify(9001, notif)
    }
}
