package edu.fjjxu.hub

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.math.BigInteger
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import java.security.spec.RSAPublicKeySpec
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 正方 v9 教务接口（课表 / 成绩 / 考试），复用教务 Cookie，会话过期时用本地保存的账密尝试静默重登。
 * 课表接口与 ZFCheckScores/zfn_api 同源：POST xskbcx_cxXsKb.html，返回 kbList JSON。
 */
object JwxtApi {
    private const val UA="Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    private const val JWXT_ROOT="https://jwxt.fjjxu.edu.cn/jwglxt/"
    private const val AUTH_ROOT="https://authserver.fjjxu.edu.cn/authserver/"
    private val trustAll=object:X509TrustManager{
        override fun checkClientTrusted(chain:Array<out X509Certificate>?,authType:String?){}
        override fun checkServerTrusted(chain:Array<out X509Certificate>?,authType:String?){}
        override fun getAcceptedIssuers():Array<X509Certificate> = emptyArray()
    }
    private val schoolSsl=SSLContext.getInstance("TLS").apply{init(null,arrayOf(trustAll),SecureRandom())}
    const val AUTH_LOGIN_URL="https://authserver.fjjxu.edu.cn/authserver/login?service=https%3A%2F%2Fjwxt.fjjxu.edu.cn%2Fsso%2Fjznewsixlogin"

    sealed class ApiResult<out T> {
        data class Ok<T>(val data:T):ApiResult<T>()
        data object Expired:ApiResult<Nothing>()
        data class Error(val message:String):ApiResult<Nothing>()
    }
    data class Grade(
        val title:String,val teacher:String,val credit:String,val score:String,val gpa:String,val time:String,
        val submitter:String="",val percentage:String="",val classId:String="",val xfjd:String="",
        val courseGroup:String="",val courseCode:String="",val courseNature:String=""
    )
    data class CreditCourse(val title:String,val code:String,val group:String,val credit:String,val nature:String,val term:String)
    data class SelectedCourse(val title:String,val teacher:String,val className:String,val classId:String)
    data class Exam(val title:String,val time:String,val location:String,val seat:String,val examName:String,val teacher:String,val note:String)

    /** 每个请求独立的 OkHttp CookieJar，初始值来自 JwxtSession 加密快照，请求后写回。 */
    internal class SessionJar(initial:List<JwxtSession.SavedCookie>):CookieJar{
        private val cookies=mutableListOf<Cookie>()
        init{
            for(s in initial){
                val u=s.url.toHttpUrlOrNull()?:continue
                runCatching{
                    cookies.add(Cookie.Builder().name(s.name).value(s.value).domain(u.host).path(s.path.ifBlank{"/"}).secure().build())
                }
            }
        }
        override fun saveFromResponse(url:HttpUrl,cookies:List<Cookie>){
            for(c in cookies){
                this.cookies.removeAll{it.name==c.name&&it.domain==c.domain&&it.path==c.path}
                this.cookies.add(c)
            }
        }
        override fun loadForRequest(url:HttpUrl):List<Cookie> =
            cookies.filter{it.matches(url)}
        fun export():List<JwxtSession.SavedCookie> = cookies.mapNotNull{ c->
            val host=c.domain.removePrefix(".")
            val target=when{
                host.endsWith("authserver.fjjxu.edu.cn")->"https://authserver.fjjxu.edu.cn/authserver/"
                host.endsWith("jwxt.fjjxu.edu.cn")->"https://jwxt.fjjxu.edu.cn/jwglxt/"
                else->return@mapNotNull null
            }
            JwxtSession.SavedCookie(target,c.path,c.name,c.value)
        }
        fun rawCookies():List<Cookie> = cookies.toList()
    }

    private fun client(jar:SessionJar):OkHttpClient=OkHttpClient.Builder()
        .cookieJar(jar)
        .followRedirects(true)
        .followSslRedirects(true)
        .sslSocketFactory(schoolSsl.socketFactory,trustAll)
        .hostnameVerifier{ _, _ -> true }
        .connectTimeout(10,TimeUnit.SECONDS)
        .readTimeout(25,TimeUnit.SECONDS)
        .build()

    private fun jarFor(c:Context)=SessionJar(JwxtSession.load(c))
    private fun persist(c:Context,jar:SessionJar){
        val list=jar.export()
        if(list.isNotEmpty()){
            JwxtSession.save(c,list)
            // 原生登录/接口刷新可能轮换了 JSESSIONID，同步到 WebView，避免之后回到 WebView 用旧 Cookie。
            android.os.Handler(android.os.Looper.getMainLooper()).post{runCatching{JwxtSession.applySaved(c,list)}}
        }
    }

    private fun clean(s:String):String=s.replace(Regex("<[^>]+>"),"").replace("\u00a0"," ").replace(Regex("\\s+")," ").trim()

    private fun isLoginPage(finalUrl:String,body:String):Boolean=
        finalUrl.contains("login_slogin",true)||finalUrl.contains("authserver.fjjxu.edu.cn",true)||
            body.contains("id=\"yhm\"")||body.contains("id=\"casLoginForm\"")||body.contains("用户登录")

    private fun isJwxtHome(finalUrl:String):Boolean=
        finalUrl.contains("jwxt.fjjxu.edu.cn",true)&&!finalUrl.contains("login_slogin",true)&&
            !finalUrl.contains("authserver.fjjxu.edu.cn",true)

    private fun postJson(ctx:Context,url:String,form:Map<String,String>,parse:(JSONObject)->Any):ApiResult<Any>{
        val jar=jarFor(ctx);val client=client(jar)
        var resp:Response?=null
        return try{
            val fb=FormBody.Builder()
            for((k,v) in form)fb.add(k,v)
            val req=Request.Builder().url(url)
                .header("User-Agent",UA)
                .header("Accept","application/json, text/javascript, */*; q=0.01")
                .header("X-Requested-With","XMLHttpRequest")
                .header("Referer",JWXT_ROOT+"xtgl/index_initMenu.html?jsdm=xs")
                .post(fb.build()).build()
            resp=client.newCall(req).execute()
            val body=resp.body?.string().orEmpty()
            val finalUrl=resp.request.url.toString()
            // 正方会话过期时接口会返回 HTTP 901（部分节点 401/403）或登录 HTML；必须先判定为过期，
            // 否则 authed() 永远看不到 Expired，也就不会触发后台静默重登。
            if(resp.code==901||resp.code==401||resp.code==403||isLoginPage(finalUrl,body))return ApiResult.Expired
            if(!resp.isSuccessful)return ApiResult.Error("HTTP ${resp.code}")
            val json=runCatching{JSONObject(body)}.getOrNull()
                ?:return if(body.contains("用户登录"))ApiResult.Expired else ApiResult.Error("教务接口返回格式异常")
            val data=parse(json)
            persist(ctx,jar)
            ApiResult.Ok(data)
        }catch(e:Exception){
            ApiResult.Error(e.message?:e.javaClass.simpleName)
        }finally{resp?.close()}
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> authed(c:Context,call:()->ApiResult<T>):ApiResult<T>{
        var r=call()
        if(r is ApiResult.Expired){
            val creds=JwxtStore.loadCredentials(c)
            if(creds!=null&&(loginNative(c,creds.first,creds.second)||directLogin(c,creds.first,creds.second)))r=call()
        }
        return r
    }

    /** 将课表 JSON 的查询学期转换为正方 xnm/xqm 参数（第1学期=3，第2学期=12）。 */
    fun termParams(term:Term):Pair<String,String>{
        val title=term.title
        val y=Regex("(\\d{4})\\s*-\\s*(\\d{4})").find(title)?.groupValues?.get(1)
        val s=Regex("第?\\s*([12])\\s*学期").find(title)?.groupValues?.get(1)?.toIntOrNull()
        if(y!=null&&s!=null)return y to if(s==1)"3" else "12"
        val d=runCatching{LocalDate.parse(term.start)}.getOrDefault(LocalDate.now())
        return if(d.monthValue>=8)d.year.toString() to "3" else (d.year-1).toString() to "12"
    }

    private fun parsePeriods(jc:String):Pair<Int,Int>{
        val m=Regex("(\\d+)\\s*[-~—至到]\\s*(\\d+)").find(jc)
        if(m!=null){
            val a=m.groupValues[1].toIntOrNull()?.coerceIn(1,13)?:1
            val b=(m.groupValues[2].toIntOrNull()?:a).coerceIn(a,13)
            return a to b
        }
        val a=Regex("\\d+").find(jc)?.value?.toIntOrNull()?.coerceIn(1,13)?:1
        return a to a
    }

    suspend fun fetchSchedule(c:Context,term:Term):ApiResult<List<Lesson>> = withContext(Dispatchers.IO){
        authed(c){
            val (xnm,xqm)=termParams(term)
            @Suppress("UNCHECKED_CAST")
            postJson(c,JWXT_ROOT+"kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151",mapOf("xnm" to xnm,"xqm" to xqm)){json->
                val arr=json.optJSONArray("kbList")?:JSONArray()
                val out=mutableListOf<Lesson>()
                for(i in 0 until arr.length()){
                    val o=arr.optJSONObject(i)?:continue
                    val title=clean(o.optString("kcmc"))
                    if(title.isBlank())continue
                    val day=o.optString("xqj").toIntOrNull()?.takeIf{it in 1..7}?:continue
                    val (first,last)=parsePeriods(o.optString("jc"))
                    val (weeks,parity)=JwxtImport.parseWeeks(clean(o.optString("zcd")),"1-21")
                    out.add(Lesson(name=title.take(80),room=clean(o.optString("cdmc")).take(60),
                        teacher=clean(o.optString("xm")).take(40),weeks=weeks,first=first,last=last,day=day,
                        color=stableColor(title),parity=parity))
                }
                out.distinctBy{listOf(it.name,it.day,it.first,it.last,it.weeks,it.room,it.teacher,it.parity)}
            } as ApiResult<List<Lesson>>
        }
    }

    suspend fun fetchGrades(c:Context,term:Term,allTerms:Boolean=false):ApiResult<List<Grade>> = withContext(Dispatchers.IO){
        authed(c){
            val (xnm,xqm)=if(allTerms) "" to "" else termParams(term)
            val form=mapOf(
                "xnm" to xnm,"xqm" to xqm,"_search" to "false","nd" to System.currentTimeMillis().toString(),
                "queryModel.showCount" to "100","queryModel.currentPage" to "1",
                "queryModel.sortName" to "","queryModel.sortOrder" to "asc","time" to "0"
            )
            @Suppress("UNCHECKED_CAST")
            postJson(c,JWXT_ROOT+"cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005",form){json->
                val items=json.optJSONArray("items")?:JSONArray()
                val out=mutableListOf<Grade>()
                for(i in 0 until items.length()){
                    val o=items.optJSONObject(i)?:continue
                    val title=clean(o.optString("kcmc"))
                    if(title.isBlank())continue
                    out.add(Grade(title=title,teacher=clean(o.optString("jsxm")),credit=clean(o.optString("xf")),
                        score=clean(o.optString("cj")),gpa=clean(o.optString("jd")),time=clean(o.optString("tjsj")),
                        submitter=clean(o.optString("tjrxm")),percentage=clean(o.optString("bfzcj")),
                        classId=clean(o.optString("jxb_id")),xfjd=clean(o.optString("xfjd")),
                        courseGroup=clean(o.optString("kcgsmc")).ifBlank{clean(o.optString("kcgsdm"))},
                        courseCode=clean(o.optString("kch")).ifBlank{clean(o.optString("kch_id"))},
                        courseNature=clean(o.optString("kcxzmc"))))
                }
                out
            } as ApiResult<List<Grade>>
        }
    }

    /** 选课名单查询（N255010）中的任选课课程库，用于取得“课程归属”和学分。 */
    suspend fun fetchCreditCourses(c:Context):ApiResult<List<CreditCourse>> = withContext(Dispatchers.IO){
        authed(c){
            val form=mapOf(
                "xnm" to "","xqm" to "","xb_id" to "","kkxy_id" to "","kclbdm" to "","kcxzmc" to "任选课",
                "kch" to "","kklxdm" to "","kkzt" to "","jxbmc" to "","jsxx" to "","kcgsdm" to "",
                "xdbj" to "","fxbj" to "","cxbj" to "","zxbj" to "","fxlx" to "","kcfl_cx" to "",
                "sfzbh_kcflsj" to "","cxlx" to "","zyfx_id" to "","xklc" to "","xkly" to "",
                "_search" to "false","nd" to System.currentTimeMillis().toString(),
                "queryModel.showCount" to "5000","queryModel.currentPage" to "1",
                "queryModel.sortName" to "","queryModel.sortOrder" to "asc","time" to "0"
            )
            @Suppress("UNCHECKED_CAST")
            postJson(c,JWXT_ROOT+"xkcx/xkmdcx_cxXkmdcxIndex.html?doType=query&gnmkdm=N255010",form){json->
                val items=json.optJSONArray("items")?:JSONArray()
                val out=mutableListOf<CreditCourse>()
                for(i in 0 until items.length()){
                    val o=items.optJSONObject(i)?:continue
                    val title=clean(o.optString("kcmc"))
                    if(title.isBlank())continue
                    val nature=clean(o.optString("kcxzmc"))
                    if(nature.isNotBlank()&&!nature.contains("任选")&&!nature.contains("公选"))continue
                    val group=clean(o.optString("kcgsmc")).ifBlank{clean(o.optString("kcgsdm"))}.ifBlank{clean(o.optString("kcgs"))}
                    out.add(CreditCourse(title=title,code=clean(o.optString("kch")),group=group,
                        credit=clean(o.optString("xf")),nature=nature,term=listOf(clean(o.optString("xnmc")),clean(o.optString("xqmc"))).filter{it.isNotBlank()}.joinToString(" ")))
                }
                out
            } as ApiResult<List<CreditCourse>>
        }
    }

    /** 已选课程（用于显示“已选课但尚未出成绩”的课程）。 */
    suspend fun fetchSelectedCourses(c:Context,term:Term):ApiResult<List<SelectedCourse>> = withContext(Dispatchers.IO){
        authed(c){
            val (xnm,xqm)=termParams(term)
            val form=mapOf(
                "xnm" to xnm,"xqm" to xqm,"_search" to "false","nd" to System.currentTimeMillis().toString(),
                "queryModel.showCount" to "5000","queryModel.currentPage" to "1",
                "queryModel.sortName" to "","queryModel.sortOrder" to "asc","time" to "1"
            )
            @Suppress("UNCHECKED_CAST")
            postJson(c,JWXT_ROOT+"xsxxxggl/xsxxwh_cxXsxkxx.html?gnmkdm=N100801",form){json->
                val items=json.optJSONArray("items")?:JSONArray()
                val out=mutableListOf<SelectedCourse>()
                for(i in 0 until items.length()){
                    val o=items.optJSONObject(i)?:continue
                    val title=clean(o.optString("kcmc"))
                    if(title.isBlank())continue
                    out.add(SelectedCourse(title=title,teacher=clean(o.optString("jsxm")),
                        className=clean(o.optString("jxbmc")),classId=clean(o.optString("jxb_id"))))
                }
                out
            } as ApiResult<List<SelectedCourse>>
        }
    }

    suspend fun fetchExams(c:Context,term:Term):ApiResult<List<Exam>> = withContext(Dispatchers.IO){
        authed(c){
            val (xnm,xqm)=termParams(term)
            val form=mapOf(
                "xnm" to xnm,"xqm" to xqm,"_search" to "false","nd" to System.currentTimeMillis().toString(),
                "queryModel.showCount" to "100","queryModel.currentPage" to "1",
                "queryModel.sortName" to "","queryModel.sortOrder" to "asc","time" to "0"
            )
            @Suppress("UNCHECKED_CAST")
            postJson(c,JWXT_ROOT+"kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105",form){json->
                val items=json.optJSONArray("items")?:JSONArray()
                val out=mutableListOf<Exam>()
                for(i in 0 until items.length()){
                    val o=items.optJSONObject(i)?:continue
                    val title=clean(o.optString("kcmc"))
                    if(title.isBlank())continue
                    val examName=clean(o.optString("exam_name")).ifBlank{clean(o.optString("ksmc"))}
                    val teacher=clean(o.optString("jsxm")).ifBlank{clean(o.optString("teacher"))}
                    out.add(Exam(title=title,time=clean(o.optString("kssj")),location=clean(o.optString("cdmc")),
                        seat=clean(o.optString("zwh")),examName=examName,teacher=teacher,note=clean(o.optString("bz"))))
                }
                out
            } as ApiResult<List<Exam>>
        }
    }

    private fun lessonKey(l:Lesson):String=listOf(courseTitleKey(l.name),l.day.toString(),l.first.toString(),l.last.toString()).joinToString("|")

    /**
     * 用在线课表刷新学期：
     * - 覆盖以前识别导入的课程（包括带【调】前缀的同一门课，按 courseTitleKey 归一化匹配）；
     * - 用户手动添加的课程（manual=true）保留，且若手动课程与在线课程同 key，以手动为准不再加在线条目；
     * - 旧版数据没有 manual 标记：首次刷新时，未匹配到在线的旧课程保守视为手动课程并打标，避免升级后首次刷新误删。
     */
    fun updateSchedule(c:Context,plan:Plan,termTitle:String,incoming:List<Lesson>):Plan{
        if(incoming.isEmpty())return plan
        val term=plan.terms.firstOrNull{it.title==termTitle}?:return plan
        val onlineKeys=incoming.map{lessonKey(it)}.toSet()
        val migrated=JwxtSync.manualMigrated(c)
        val manual=term.lessons.filter{it.manual}.toMutableList()
        if(!migrated){
            term.lessons.filter{!it.manual&&lessonKey(it) !in onlineKeys}.forEach{manual.add(it.copy(manual=true))}
        }
        val manualKeys=manual.map{lessonKey(it)}.toSet()
        val online=incoming.map{if(it.manual)it.copy(manual=false)else it}.filter{lessonKey(it) !in manualKeys}
        val updated=term.copy(lessons=manual+online)
        return plan.copy(terms=plan.terms.map{if(it.title==termTitle)updated else it})
    }

    // ---------- 统一认证原生静默登录（仅无验证码时） ----------

    private fun inputValue(html:String,name:String):String{
        for(tag in Regex("<input[^>]*>").findAll(html).map{it.value}){
            val n=Regex("name\\s*=\\s*[\"']([^\"']*)[\"']").find(tag)?.groupValues?.get(1)
            if(n==name){
                val v=Regex("value\\s*=\\s*[\"']([^\"']*)[\"']").find(tag)?.groupValues?.get(1) ?: ""
                return v.replace("&amp;","&").replace("&lt;","<").replace("&gt;",">").replace("&quot;","\"").replace("&#39;","'")
            }
        }
        return ""
    }

    private val RAND_CHARS="ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678"
    private fun randText(n:Int):String{
        val r=java.security.SecureRandom();val sb=StringBuilder(n)
        repeat(n){sb.append(RAND_CHARS[r.nextInt(RAND_CHARS.length)])}
        return sb.toString()
    }
    private fun encryptPassword(password:String,salt:String):String{
        val data=randText(64)+password
        val cipher=Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE,SecretKeySpec(salt.toByteArray(Charsets.UTF_8),"AES"),IvParameterSpec(randText(16).toByteArray(Charsets.UTF_8)))
        return Base64.encodeToString(cipher.doFinal(data.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
    }

    private fun loginNative(c:Context,account:String,password:String):Boolean{
        val jar=jarFor(c);val client=client(jar)
        var resp:Response?=null
        try{
            val pageReq=Request.Builder().url(AUTH_LOGIN_URL).header("User-Agent",UA).get().build()
            resp=client.newCall(pageReq).execute()
            val page=resp.body?.string().orEmpty()
            val pageUrl=resp.request.url.toString()
            if(isJwxtHome(pageUrl)){
                persist(c,jar);return true
            }
            if(!page.contains("casLoginForm"))return false
            val lt=inputValue(page,"lt");val execution=inputValue(page,"execution")
            val dllt=inputValue(page,"dllt").ifBlank{"userNamePasswordLogin"}
            val eventId=inputValue(page,"_eventId").ifBlank{"submit"}
            val rmShown=inputValue(page,"rmShown").ifBlank{"1"}
            var salt=Regex("pwdDefaultEncryptSalt\\s*=\\s*[\"']([^\"']+)[\"']").find(page)?.groupValues?.get(1).orEmpty()
            if(lt.isBlank()||execution.isBlank()||salt.isBlank())return false
            // 先问服务端该用户名是否需要验证码/滑块；要求验证就直接交给 WebView 手动处理。
            val capUrl=AUTH_ROOT+"needCaptcha.html?username="+URLEncoder.encode(account,"UTF-8")+"&pwdEncrypt2=pwdEncryptSalt&v="+System.currentTimeMillis()
            resp.close()
            resp=client.newCall(Request.Builder().url(capUrl).header("User-Agent",UA)
                .header("Referer",AUTH_LOGIN_URL).get().build()).execute()
            val cap=resp.body?.string().orEmpty()
            val capMain=cap.substringBefore("::::").trim().trim('"')
            if(capMain.equals("true",true))return false
            val capSalt=cap.substringAfter("::::","").trim()
            if(capSalt.isNotBlank())salt=capSalt
            resp.close()
            val fb=FormBody.Builder()
                .add("username",account).add("password",encryptPassword(password,salt))
                .add("lt",lt).add("dllt",dllt).add("execution",execution)
                .add("_eventId",eventId).add("rmShown",rmShown).add("language","zh_CN")
            val postReq=Request.Builder().url(AUTH_LOGIN_URL).header("User-Agent",UA)
                .header("Referer",AUTH_LOGIN_URL).post(fb.build()).build()
            resp=client.newCall(postReq).execute()
            val body=resp.body?.string().orEmpty()
            val finalUrl=resp.request.url.toString()
            val ok=isJwxtHome(finalUrl)
            if(ok)persist(c,jar)
            return ok
        }catch(_:Exception){
            return false
        }finally{runCatching{resp?.close()}}
    }

    private fun rsaEncrypt(password:String,modulusB64:String,exponentB64:String):String{
        val mod=BigInteger(1,android.util.Base64.decode(modulusB64,android.util.Base64.DEFAULT))
        val exp=BigInteger(1,android.util.Base64.decode(exponentB64,android.util.Base64.DEFAULT))
        val key=KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(mod,exp))
        val cipher=Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        return android.util.Base64.encodeToString(cipher.doFinal(password.toByteArray(Charsets.UTF_8)),android.util.Base64.NO_WRAP)
    }

    /** 兜底：直接走正方 v9 账号密码登录（CAS 需要跳转/JS 时使用）。无验证码才成功，否则交给 WebView。 */
    private fun directLogin(c:Context,account:String,password:String):Boolean{
        val jar=SessionJar(emptyList());val client=client(jar)
        var resp:Response?=null
        try{
            val loginUrl=JWXT_ROOT+"xtgl/login_slogin.html"
            resp=client.newCall(Request.Builder().url(loginUrl).header("User-Agent",UA).get().build()).execute()
            val page=resp.body?.string().orEmpty()
            if(Regex("id\\s*=\\s*[\"']?yzm",RegexOption.IGNORE_CASE).containsMatchIn(page))return false
            val csrf=Regex("id=[\"']csrftoken[\"'][^>]*value=[\"']([^\"']+)").find(page)?.groupValues?.getOrNull(1).orEmpty()
            if(csrf.isBlank())return false
            resp.close()
            resp=client.newCall(Request.Builder().url(JWXT_ROOT+"xtgl/login_getPublicKey.html").header("User-Agent",UA)
                .header("Referer",loginUrl).get().build()).execute()
            val keyResp=resp.body?.string().orEmpty()
            val keyJson=runCatching{JSONObject(keyResp)}.getOrNull()?:return false
            val modulus=keyJson.optString("modulus");val exponent=keyJson.optString("exponent")
            if(modulus.isBlank()||exponent.isBlank())return false
            resp.close()
            val fb=FormBody.Builder().add("csrftoken",csrf).add("yhm",account).add("mm",rsaEncrypt(password,modulus,exponent)).build()
            resp=client.newCall(Request.Builder().url(loginUrl).header("User-Agent",UA).header("Referer",loginUrl)
                .header("Accept","text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8").post(fb).build()).execute()
            val body=resp.body?.string().orEmpty();val finalUrl=resp.request.url.toString()
            val ok=resp.isSuccessful&&!body.contains("login_slogin",true)&&!body.contains("id=\"yhm\"")&&
                !body.contains("验证码")&&isJwxtHome(finalUrl)
            if(ok)persist(c,jar)
            return ok
        }catch(_:Exception){
            return false
        }finally{runCatching{resp?.close()}}
    }
}
