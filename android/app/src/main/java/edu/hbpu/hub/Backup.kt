package edu.hbpu.hub

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 备份分区：导出时勾选。 */
private data class BackupPart(val key: String, val label: String, val desc: String)

private val BACKUP_PARTS = listOf(
    BackupPart("schedule", "课表与学期", "全部学期、课程、开学日期与当前学期"),
    BackupPart("settings", "设置与首页", "主题、提醒、常用服务、必备指南展示，以及乐校通/胖乖收藏/慧新电量等本地设置"),
    BackupPart("qizhi", "趣智校园", "常用设备收藏"),
    BackupPart("pickup", "快递取件数据", "待取件码、备注、已取记录与保留天数（不含平台登录凭证）"),
    BackupPart("xuexitong", "学习通数据", "学习通通知/作业缓存、已读与归档记录（不含登录 Cookie）"),
    BackupPart("zhiyuanhui", "志愿汇", "志愿汇登录会话与个人资料读取状态"),
    BackupPart("dormpower", "宿舍电量查询", "房间绑定、当前电量、历史曲线、定时查询与低电预警设置"),
    BackupPart("jwxtsync", "课表定期更新", "自动更新开关、间隔与上次更新记录"),
    BackupPart("credentials", "账号与登录信息", "趣智、乐校通、胖乖、慧新、运动世界、图书馆、教务等登录会话，网页 Cookie 与快递平台账号凭证。极敏感，默认不勾选")
)

private val WEB_COOKIE_URLS = listOf(
    "https://cas.hbpu.edu.cn/",
    "https://jwglnew.hbpu.edu.cn/",
    "https://ehall.hbpu.edu.cn/",
    "https://www.hbpu.edu.cn/"
)

/** 收集教务/统一身份认证等内置 WebView 的 Cookie（同名/同域，url+path 足够恢复） */
private fun collectWebCookies(c: Context): JSONArray {
    val out = JSONArray()
    runCatching {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        for (url in WEB_COOKIE_URLS) {
            val raw = runCatching { cm.getCookie(url) }.getOrNull().orEmpty()
            if (raw.isBlank()) continue
            val host = runCatching { Uri.parse(url).host }.getOrNull().orEmpty()
            for (pair in raw.split(';')) {
                val kv = pair.trim().split("=", limit = 2)
                if (kv.size == 2 && kv[0].isNotBlank()) {
                    out.put(JSONObject().put("url", url).put("name", kv[0]).put("value", kv[1])
                        .put("domain", host).put("path", "/"))
                }
            }
        }
    }
    return out
}

private fun restoreWebCookies(c: Context, arr: JSONArray) {
    runCatching {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            val name = o.optString("name")
            val value = o.optString("value")
            if (url.isBlank() || name.isBlank()) continue
            runCatching { cm.setCookie(url, "$name=$value; Path=/") }
        }
        cm.flush()
    }
}

private fun restoreCredentials(c: Context, payload: JSONObject) {
    payload.optJSONObject("qizhiSession")?.let { o ->
        val s = QizhiClient.Session(o.optString("telephone"), o.optString("loginCode"), o.optString("userId"),
            o.optString("accountId"), o.optString("projectId"), o.optString("userName"), o.optString("altLoginCode"))
        if (s.loginCode.isNotBlank() && s.userId.isNotBlank() && s.accountId.isNotBlank()) {
            runCatching { QizhiClient.save(c, s) }
        }
    }
    payload.optJSONArray("webCookies")?.let { restoreWebCookies(c, it) }
    payload.optString("xuexitongCookies").takeIf { it.isNotBlank() }?.let { runCatching { XtStore.saveCookies(c, it) } }
    payload.optString("pickupAccounts").takeIf { it.isNotBlank() }?.let { runCatching { PickupSync.importAccounts(c, it, true) } }
    restoreServiceAccounts(c, payload)
}

private fun restorePickupData(c: Context, payload: JSONObject, overwrite: Boolean) {
    val arr = payload.optJSONArray("pickupItems") ?: return
    val incoming = mutableListOf<PickupStore.Item>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        // iOS 的 time / pickedAt 是秒（TimeInterval），Android 是毫秒；小于 1e10 视为秒。
        fun ms(v: Long) = if (v > 0 && v < 10_000_000_000L) v * 1000 else v
        incoming.add(PickupStore.Item(o.optString("id"), o.optString("platform"), o.optString("station"), o.optString("code"),
            ms(o.optLong("time")), o.optBoolean("picked"), ms(o.optLong("pickedAt"))))
    }
    val base = if (overwrite) mutableListOf() else PickupStore.load(c).toMutableList()
    incoming.forEach { item -> if (base.none { it.code == item.code && it.station == item.station }) base.add(item) }
    PickupStore.save(c, base)
    if (payload.has("pickupRetentionDays")) PickupStore.setRetentionDays(c, payload.optInt("pickupRetentionDays", 7))
}

private fun restoreXuexitongData(c: Context, payload: JSONObject, overwrite: Boolean) {
    payload.optJSONObject("xuexitongData")?.let { XtStore.importBackup(c, it, overwrite) }
}

private fun restoreZhiyuanhuiData(c: Context, payload: JSONObject) {
    payload.optJSONObject("zhiyuanhuiSession")?.let { o ->
        val s = ZhiyuanhuiApi.Session(o.optString("authorization"), o.optString("userId"), o.optString("platformId", "3"), o.optString("username"))
        if (s.authorization.isNotBlank() && s.userId.isNotBlank()) runCatching { ZhiyuanhuiStore.save(c, s) }
    }
}

private fun restoreDormPowerData(c: Context, payload: JSONObject, overwrite: Boolean) {
    payload.optJSONObject("dormpowerData")?.let { DormPowerStore.importBackup(c, it, overwrite) }
}

private fun restoreJwxtSyncData(c: Context, payload: JSONObject) {
    payload.optJSONObject("jwxtSyncData")?.let { JwxtSync.importBackup(c, it) }
}

private val SETTING_KEYS = listOf(
    "enabled", "strong", "start", "end", "minutes", "endMinutes", "sound", "weekend", "theme",
    "haptic", "full", "showOtherWeeks", "commonServices", "homeGuides", "summary", "summaryTime"
)

private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
private fun unb64(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

private fun deriveKey(pass: CharArray, salt: ByteArray): ByteArray {
    val spec = PBEKeySpec(pass, salt, 240_000, 256)
    val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    spec.clearPassword()
    return raw
}

private const val BACKUP_FORMAT="hbpu-hub-backup"
private val BACKUP_AAD="HBPU-Hub-Backup-v1".toByteArray(Charsets.UTF_8)

private fun backupCipher(pass: CharArray, salt: ByteArray, nonce: ByteArray, mode: Int): Cipher {
    val raw = deriveKey(pass, salt)
    val c = Cipher.getInstance("AES/GCM/NoPadding")
    c.init(mode, SecretKeySpec(raw, "AES"), GCMParameterSpec(128, nonce))
    c.updateAAD(BACKUP_AAD)
    raw.fill(0)
    return c
}

// ---------- 旧格式（JXH1 二进制）读取兼容 ----------

private fun decryptLegacy(bytes: ByteArray, pass: String): String {
    require(bytes.size > 32 && String(bytes, 0, 4, Charsets.US_ASCII) == "JXH1") { "不是湖理校园通备份文件" }
    val salt = bytes.copyOfRange(4, 20)
    val nonce = bytes.copyOfRange(20, 32)
    return backupCipher(pass.toCharArray(), salt, nonce, Cipher.DECRYPT_MODE)
        .doFinal(bytes.copyOfRange(32, bytes.size)).toString(Charsets.UTF_8)
}

// ---------- 新格式：兼容 iOS 的加密 JSON 文件 ----------

private fun encryptBackup(payload: JSONObject, pass: String, sections: List<String>): String {
    require(pass.length >= 8) { "备份密码至少8位" }
    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
    val encrypted = backupCipher(pass.toCharArray(), salt, nonce, Cipher.ENCRYPT_MODE)
        .doFinal(payload.toString().toByteArray(Charsets.UTF_8))
    val out = JSONObject()
    out.put("app", "hbpu-hub")
    out.put("format", BACKUP_FORMAT)
    out.put("version", 1)
    out.put("exportedAt", System.currentTimeMillis())
    out.put("sections", JSONArray(sections))
    out.put("encryption", "pbkdf2-sha256-240000+aes-256-gcm+hbpu-aad")
    out.put("salt", b64(salt))
    out.put("nonce", b64(nonce))
    out.put("ciphertext", b64(encrypted))
    return out.toString(2)
}

private fun decryptBackup(bytes: ByteArray, pass: String): JSONObject {
    if (bytes.size > 32 && String(bytes, 0, 4, Charsets.US_ASCII) == "JXH1") {
        throw IllegalArgumentException("这是江夏校园通或旧版加密备份，湖理版不能导入")
    }
    val text = String(bytes, Charsets.UTF_8).trim()
    val root = runCatching { JSONObject(text) }.getOrElse { throw IllegalArgumentException("不是湖理校园通备份文件") }
    val format = root.optString("format")
    if (format == "jxhub-backup") throw IllegalArgumentException("这是江夏校园通备份，湖理版不能导入")
    if (format == BACKUP_FORMAT) {
        require(root.optInt("version", 1) <= 1) { "备份文件版本过新，请更新应用" }
        val salt = unb64(root.getString("salt"))
        val nonce = unb64(root.getString("nonce"))
        val ct = unb64(root.getString("ciphertext"))
        val plain = backupCipher(pass.toCharArray(), salt, nonce, Cipher.DECRYPT_MODE).doFinal(ct)
        return JSONObject(String(plain, Charsets.UTF_8))
    }
    // 兼容明文 Plan JSON；加密备份必须是湖理格式。
    return root
}

private fun hxRoomJson(r: HxRoom)=JSONObject(WanxiaoPower.encodeRoom(r))
private fun hxRoomFromJson(o: JSONObject?): HxRoom? {
    if (o == null) return null
    val c=o.optString("campusId");val b=o.optString("buildingId");val r=o.optString("roomId")
    if(c.isBlank()||b.isBlank()||r.isBlank())return null
    return HxRoom(o.optString("feeitemid","221"),c,o.optString("campusName"),b,o.optString("buildingName"),
        r,o.optString("roomName"),o.optDouble("pricePerKwh",0.55),o.optString("sno"))
}
private fun serviceSettingsJson(c:Context): JSONObject {
    val out=JSONObject()
    out.put("lexiaotong",JSONObject().put("channel",LexiaotongPrefs.channel(c))
        .put("hint",LexiaotongPrefs.hintEnabled(c)).put("mode",LexiaotongPrefs.mode(c)))
    PangguaiStore.loadSession(c)?.let{s->
        val favs=JSONArray()
        PangguaiStore.favorites(c,s.phone).forEach{f->favs.put(JSONObject().put("key",f.key).put("value",f.value)
            .put("machineUrl",f.machineUrl).put("goodsId",f.goodsId).put("name",f.name))}
        out.put("pangguai",JSONObject().put("phone",s.phone).put("favorites",favs))
    }
    HuiXinStore.loadSession(c)?.let{s->
        val h=JSONObject().put("sno",s.sno).put("alertEnabled",HuiXinStore.alertEnabled(c,s.sno))
            .put("alertThreshold",HuiXinStore.alertThreshold(c,s.sno))
        HuiXinStore.loadRoom(c,s.sno)?.let{h.put("room",hxRoomJson(it))}
        val hist=JSONArray()
        HuiXinStore.history(c,s.sno).forEach{r->hist.put(JSONObject().put("surplus",r.surplusKwh)
            .put("total",r.totalKwh ?: JSONObject.NULL).put("balance",r.balanceRmb)
            .put("roomLabel",r.roomLabel).put("campus",r.campusLabel).put("building",r.buildingLabel)
            .put("roomRaw",r.roomLabelRaw).put("ts",r.timestamp))}
        h.put("history",hist);out.put("huixin",h)
    }
    return out
}
private fun serviceAccountsJson(c:Context): JSONObject {
    val out=JSONObject()
    val lex=JSONObject().put("token",LexiaotongStore.token(c)).put("phone",LexiaotongStore.phone(c))
        .put("schoolId",LexiaotongStore.schoolId(c)).put("investorId",LexiaotongStore.investorId(c))
        .put("walletKey",LexiaotongStore.walletKey(c))
    if(lex.optString("token").isNotBlank()||lex.optString("phone").isNotBlank())out.put("lexiaotong",lex)
    PangguaiStore.loadSession(c)?.let{s->out.put("pangguai",JSONObject().put("token",s.token).put("phone",s.phone))}
    HuiXinStore.loadSession(c)?.let{s->out.put("huixin",JSONObject().put("accessToken",s.accessToken)
        .put("tokenType",s.tokenType).put("refreshToken",s.refreshToken).put("sno",s.sno)
        .put("name",s.name).put("expiresAt",s.expiresAt).put("username",s.username))}
    SportWorldStore.loadSession(c)?.let{s->out.put("sportWorld",JSONObject().put("uid",s.uid)
        .put("token",s.token).put("unid",s.unid).put("name",s.name).put("weight",s.weight)
        .put("username",s.username).put("deviceId",s.deviceId).put("installTime",s.installTime)
        .put("platform",s.platform))}
    LibraryStore.loadSession(c)?.let{s->out.put("library",JSONObject().put("token",s.token)
        .put("cookie",s.cookie).put("accNo",s.accNo).put("name",s.name).put("logonName",s.logonName))}
    return out
}
private fun restoreServiceSettings(c:Context,payload:JSONObject){
    val o=payload.optJSONObject("serviceSettings")?:return
    o.optJSONObject("lexiaotong")?.let{LexiaotongPrefs.save(c,it.optString("channel","wechat"),
        it.optBoolean("hint",true),it.optString("mode","builtin"))}
    o.optJSONObject("pangguai")?.let{pg->
        val phone=pg.optString("phone")
        val arr=pg.optJSONArray("favorites")
        if(phone.isNotBlank()&&arr!=null){
            val list=mutableListOf<PgFavorite>()
            for(i in 0 until arr.length())arr.optJSONObject(i)?.let{f->list.add(PgFavorite(f.optString("key"),
                f.optString("value"),f.optString("machineUrl"),f.optString("goodsId"),f.optString("name")))}
            PangguaiStore.saveFavorites(c,phone,list)
        }
    }
    o.optJSONObject("huixin")?.let{hx->
        val sno=hx.optString("sno");if(sno.isBlank())return@let
        hxRoomFromJson(hx.optJSONObject("room"))?.let{HuiXinStore.saveRoom(c,it)}
        HuiXinStore.saveAlert(c,sno,hx.optBoolean("alertEnabled",false),hx.optDouble("alertThreshold",10.0))
        val arr=hx.optJSONArray("history")?:JSONArray()
        val list=mutableListOf<HxReading>()
        for(i in 0 until arr.length())arr.optJSONObject(i)?.let{r->
            val total=if(r.isNull("total"))null else r.optDouble("total")
            list.add(HxReading(r.optDouble("surplus",0.0),total,r.optDouble("balance",0.0),
                r.optString("roomLabel"),r.optString("campus"),r.optString("building"),
                r.optString("roomRaw"),r.optLong("ts")))
        }
        HuiXinStore.saveHistory(c,sno,list)
    }
}
private fun restoreServiceAccounts(c:Context,payload:JSONObject){
    val o=payload.optJSONObject("serviceAccounts")?:return
    o.optJSONObject("lexiaotong")?.let{lex->
        val token=lex.optString("token")
        if(token.isNotBlank()){
            LexiaotongStore.saveLogin(c,token,lex.optString("phone"))
            LexiaotongStore.saveConfig(c,lex.optString("schoolId"),lex.optString("investorId"),lex.optString("walletKey"))
        }
    }
    o.optJSONObject("pangguai")?.let{pg->
        val token=pg.optString("token");val phone=pg.optString("phone")
        if(token.isNotBlank()&&phone.isNotBlank())PangguaiStore.saveSession(c,PgSession(token,phone))
    }
    o.optJSONObject("huixin")?.let{hx->
        val token=hx.optString("accessToken");val sno=hx.optString("sno")
        if(token.isNotBlank()&&sno.isNotBlank())HuiXinStore.saveSession(c,HxSession(token,
            hx.optString("tokenType","bearer"),hx.optString("refreshToken"),sno,hx.optString("name"),
            hx.optLong("expiresAt"),hx.optString("username")))
    }
    o.optJSONObject("sportWorld")?.let{sw->
        val token=sw.optString("token")
        if(token.isNotBlank())SportWorldStore.saveSession(c,SwSession(sw.optLong("uid"),token,
            sw.optString("unid","0"),sw.optString("name"),sw.optDouble("weight",68.0),
            sw.optString("username"),sw.optString("deviceId"),sw.optLong("installTime"),sw.optString("platform","android")))
    }
    o.optJSONObject("library")?.let{lib->
        if(lib.optString("token").isNotBlank())LibraryStore.saveSession(c,LibSession(lib.optString("token"),
            lib.optString("cookie"),lib.optString("accNo"),lib.optString("name"),lib.optString("logonName")))
    }
}

private fun buildPayload(c: Context, p: Plan, parts: Set<String>): JSONObject {
    val planJson = JSONObject(PlanStore.export(p))
    val payload = JSONObject()
    if ("schedule" in parts) {
        payload.put("terms", planJson.optJSONArray("terms") ?: JSONArray())
        payload.put("activeTerm", planJson.optString("activeTerm"))
    }
    if ("settings" in parts) {
        val settings = JSONObject()
        for (k in SETTING_KEYS) if (planJson.has(k)) settings.put(k, planJson.get(k))
        payload.put("settings", settings)
        payload.put("serviceSettings", serviceSettingsJson(c))
    }
    if ("qizhi" in parts) {
        val s = QizhiClient.saved(c)
        val favs = s?.let { QizhiStore.favorites(c, it) } ?: emptyList()
        payload.put("qizhiFavorites", JSONArray(favs))
    }
    if ("pickup" in parts) {
        val arr = JSONArray()
        PickupStore.load(c).forEach { it ->
            arr.put(JSONObject().put("id", it.id).put("platform", it.platform).put("station", it.station)
                .put("code", it.code).put("time", it.time).put("picked", it.picked).put("pickedAt", it.pickedAt))
        }
        payload.put("pickupItems", arr)
        payload.put("pickupRetentionDays", PickupStore.retentionDays(c))
    }
    if ("xuexitong" in parts) {
        payload.put("xuexitongData", XtStore.exportBackup(c))
    }
    if ("zhiyuanhui" in parts) {
        ZhiyuanhuiStore.load(c)?.let { z ->
            payload.put("zhiyuanhuiSession", JSONObject().put("authorization", z.authorization)
                .put("userId", z.userId).put("platformId", z.platformId).put("username", z.username))
        }
    }
    if ("dormpower" in parts) {
        payload.put("dormpowerData", DormPowerStore.exportBackup(c))
    }
    if ("jwxtsync" in parts) {
        payload.put("jwxtSyncData", JwxtSync.exportBackup(c))
    }
    if ("credentials" in parts) {
        QizhiClient.saved(c)?.let { s ->
            payload.put("qizhiSession", JSONObject()
                .put("telephone", s.telephone).put("loginCode", s.loginCode)
                .put("userId", s.userId).put("accountId", s.accountId)
                .put("projectId", s.projectId).put("userName", s.userName).put("altLoginCode", s.altLoginCode))
        }
        payload.put("webCookies", collectWebCookies(c))
        payload.put("pickupAccounts", PickupSync.exportAccounts(c))
        payload.put("xuexitongCookies", XtStore.cookies(c))
        payload.put("serviceAccounts", serviceAccountsJson(c))
    }
    return payload
}

private fun payloadSummary(payload: JSONObject): Pair<Int, Int> {
    val arr = payload.optJSONArray("terms") ?: return 0 to 0
    var lessons = 0
    for (i in 0 until arr.length()) {
        lessons += arr.optJSONObject(i)?.optJSONArray("lessons")?.length() ?: 0
    }
    return arr.length() to lessons
}

/** 覆盖：用备份里的课表/设置替换本地（备份未含的部分保留本地）。 */
private fun applyOverwrite(local: Plan, payload: JSONObject): Plan {
    val planJson = JSONObject(PlanStore.export(local))
    if (payload.has("terms")) planJson.put("terms", payload.getJSONArray("terms"))
    if (payload.has("activeTerm")) planJson.put("activeTerm", payload.optString("activeTerm"))
    if (payload.has("settings")) {
        val s = payload.getJSONObject("settings")
        for (k in SETTING_KEYS) if (s.has(k)) planJson.put(k, s.get(k))
    } else {
        for (k in SETTING_KEYS) if (payload.has(k)) planJson.put(k, payload.get(k))
    }
    val parsed = PlanStore.parse(planJson.toString())
    return if (parsed.terms.isEmpty()) local else parsed
}

/** 合并：课表按学期标题合并（同名采用备份，其余保留本地）；设置保留本地。 */
private fun applyMerge(local: Plan, payload: JSONObject): Plan {
    val planJson = JSONObject(PlanStore.export(local))
    if (payload.has("terms")) {
        val backupArr = payload.getJSONArray("terms")
        val backupTitles = (0 until backupArr.length()).mapNotNull { backupArr.optJSONObject(it)?.optString("title") }.toSet()
        val localArr = planJson.optJSONArray("terms") ?: JSONArray()
        val merged = JSONArray()
        for (i in 0 until localArr.length()) {
            val o = localArr.optJSONObject(i) ?: continue
            if (o.optString("title") !in backupTitles) merged.put(o)
        }
        for (i in 0 until backupArr.length()) backupArr.optJSONObject(i)?.let { merged.put(it) }
        planJson.put("terms", merged)
        val titles = (0 until merged.length()).mapNotNull { merged.optJSONObject(it)?.optString("title") }
        val localActive = planJson.optString("activeTerm")
        val backupActive = payload.optString("activeTerm")
        planJson.put("activeTerm", if (localActive in titles) localActive else if (backupActive in titles) backupActive else titles.firstOrNull() ?: "")
    }
    val parsed = PlanStore.parse(planJson.toString())
    return if (parsed.terms.isEmpty()) local else parsed
}

private fun restoreQizhiFavorites(c: Context, payload: JSONObject, overwrite: Boolean) {
    val arr = payload.optJSONArray("qizhiFavorites") ?: return
    val s = QizhiClient.saved(c) ?: return
    val incoming = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    if (overwrite) {
        QizhiStore.saveFavorites(c, s, incoming)
        return
    }
    val existing = QizhiStore.favorites(c, s).toMutableList()
    for (o in incoming) {
        val sn = o.optString("snCode")
        if (existing.none { it.optString("snCode") == sn }) existing.add(o)
    }
    QizhiStore.saveFavorites(c, s, existing)
}

private fun partsSummary(parts: Collection<String>): String =
    BACKUP_PARTS.filter { parts.contains(it.key) }.joinToString("、") { it.label }

@Composable
fun BackupPanel(p: Plan, fg: androidx.compose.ui.graphics.Color, secondary: androidx.compose.ui.graphics.Color, surface: androidx.compose.ui.graphics.Color, apply: (Plan) -> Unit) {
    val c = LocalContext.current
    var showParts by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(BACKUP_PARTS.map { it.key }.filter { it != "credentials" }.toSet()) }
    var exportPass by remember { mutableStateOf<String?>(null) }
    var importBytes by remember { mutableStateOf<ByteArray?>(null) }
    var importPass by remember { mutableStateOf<String?>(null) }
    var pendingPayload by remember { mutableStateOf<JSONObject?>(null) }
    var message by remember { mutableStateOf("") }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val pass = exportPass
        if (uri == null || pass == null) { message = "已取消导出"; exportPass = null; return@rememberLauncherForActivityResult }
        val parts = selected.toList()
        runCatching {
            val text = encryptBackup(buildPayload(c, p, selected), pass, parts)
            c.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            message = "导出成功：${partsSummary(parts)}"
        }.onFailure { message = it.message ?: "导出失败" }
        exportPass = null
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            importBytes = c.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            importPass = ""
        }.onFailure { message = it.message ?: "读取文件失败" }
    }

    Surface(shape = RoundedCornerShape(21.dp), color = surface) {
        Column(Modifier.fillMaxWidth().padding(15.dp)) {
            Text("备份与恢复", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = fg)
            Text("备份为加密 JSON 文件，与 iOS 版兼容；导入时需要输入导出时的密码。\n更新新版本前请做好备份，警防数据丢失。", fontSize = 12.sp, color = secondary)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showParts = true }, modifier = Modifier.weight(1f)) { Text("导出") }
                OutlinedButton(onClick = { open.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) { Text("导入") }
            }
            if (message.isNotBlank()) Text(message, Modifier.padding(top = 6.dp), fontSize = 12.sp, color = secondary)
        }
    }

    if (showParts) {
        HubAlertDialog(
            onDismissRequest = { showParts = false },
            title = { Text("选择要导出的数据") },
            text = {
                Column {
                    BACKUP_PARTS.forEach { part ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                selected = if (part.key in selected) selected - part.key else selected + part.key
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(part.key in selected, { checked ->
                                selected = if (checked) selected + part.key else selected - part.key
                            })
                            Column {
                                Text(part.label, fontSize = 14.sp)
                                Text(part.desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (part.key == "credentials") {
                                    Text("⚠ 此操作较危险，涉及敏感内容（登录凭证与 Cookie），泄露可能导致账号被他人使用或隐私外泄。请确认风险后再勾选。", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    if (selected.isEmpty()) Text("至少选择一项", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (selected.isEmpty()) message = "至少选择一项" else { showParts = false; exportPass = "" }
                }) { Text("下一步") }
            },
            dismissButton = { TextButton(onClick = { showParts = false }) { Text("取消") } }
        )
    }

    val exportPwd = exportPass
    if (exportPwd != null) {
        var pwd by remember(exportPwd) { mutableStateOf("") }
        HubAlertDialog(
            onDismissRequest = { exportPass = null },
            title = { Text("设置加密密码") },
            text = {
                Column {
                    Text("密码至少 8 位，导入时需要输入同一个密码。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(pwd, { pwd = it }, label = { Text("备份密码") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pwd.length < 8) { message = "备份密码至少8位" }
                    else {
                        exportPass = pwd
                        val name = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                        save.launch("hbpu-hub-backup-$name.json")
                    }
                }) { Text("加密并导出") }
            },
            dismissButton = { TextButton(onClick = { exportPass = null }) { Text("取消") } }
        )
    }

    val importPwd = importPass
    if (importPwd != null) {
        var pwd by remember(importPwd) { mutableStateOf("") }
        HubAlertDialog(
            onDismissRequest = { importPass = null; importBytes = null },
            title = { Text("输入备份密码") },
            text = {
                Column {
                    Text("密码正确才能解密并进入导入确认；输错不会影响本地数据。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(pwd, { pwd = it }, label = { Text("备份密码") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val bytes = importBytes
                    if (bytes == null) { importPass = null; return@TextButton }
                    if (pwd.isEmpty()) { message = "请输入备份密码"; return@TextButton }
                    runCatching {
                        pendingPayload = decryptBackup(bytes, pwd)
                        importPass = null
                        importBytes = null
                    }.onFailure {
                        message = if (it is javax.crypto.AEADBadTagException) "密码错误或文件损坏" else (it.message ?: "导入失败")
                    }
                }) { Text("下一步") }
            },
            dismissButton = { TextButton(onClick = { importPass = null; importBytes = null }) { Text("取消") } }
        )
    }

    val payload = pendingPayload
    if (payload != null) {
        val localTerms = p.terms.size
        val localLessons = p.terms.sumOf { it.lessons.size }
        val (backupTerms, backupLessons) = payloadSummary(payload)
        HubAlertDialog(
            onDismissRequest = { pendingPayload = null },
            title = { Text("导入预览") },
            text = {
                Column {
                    Text("本地：$localTerms 个学期 / $localLessons 门课程\n备份：$backupTerms 个学期 / $backupLessons 门课程", fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("覆盖：用备份替换本地课表与设置。\n合并：保留本地其他学期，同名学期采用备份；设置保留本地；常用设备收藏取并集。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (payload.has("qizhiSession") || payload.has("webCookies") || payload.has("pickupAccounts") || payload.has("xuexitongCookies") || payload.has("serviceAccounts")) {
                        Text("⚠ 此备份包含账号与登录信息（敏感内容）：导入后将恢复趣智/乐校通/胖乖/慧新/运动世界/图书馆登录会话、写入网页 Cookie、恢复快递平台账号凭证与学习通登录态，覆盖本机对应登录状态。", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        apply(applyOverwrite(p, payload))
                        restoreCredentials(c, payload)
                        restoreServiceSettings(c, payload)
                        restorePickupData(c, payload, true)
                        restoreXuexitongData(c, payload, true)
                        restoreZhiyuanhuiData(c, payload)
                        restoreDormPowerData(c, payload, true)
                        restoreJwxtSyncData(c, payload)
                        restoreQizhiFavorites(c, payload, true)
                        pendingPayload = null
                        message = "导入完成（覆盖）"
                    }) { Text("覆盖") }
                    TextButton(onClick = {
                        apply(applyMerge(p, payload))
                        restoreCredentials(c, payload)
                        restorePickupData(c, payload, false)
                        restoreXuexitongData(c, payload, false)
                        restoreZhiyuanhuiData(c, payload)
                        restoreDormPowerData(c, payload, false)
                        restoreJwxtSyncData(c, payload)
                        restoreQizhiFavorites(c, payload, false)
                        pendingPayload = null
                        message = "导入完成（合并）"
                    }) { Text("合并") }
                }
            },
            dismissButton = { TextButton(onClick = { pendingPayload = null }) { Text("取消") } }
        )
    }
}
