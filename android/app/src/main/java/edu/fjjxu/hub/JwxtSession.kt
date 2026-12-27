package edu.fjjxu.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 教务统一认证 / 正方 v9 的会话 Cookie 持久化与探活。
 *
 * WebView 的 CookieManager 会保存会话 Cookie，但会话 Cookie 没有 Expires，进程被系统回收后会丢；
 * 这里把 authserver、jwxt 的 Cookie 另存一份（Android Keystore AES-GCM 加密），下次打开教务页面
 * 前回填，并在进页面前用受保护页面探活，失效则回到统一认证登录页。
 */
object JwxtSession {
    const val AUTH_LOGIN_URL="https://authserver.fjjxu.edu.cn/authserver/login?service=https%3A%2F%2Fjwxt.fjjxu.edu.cn%2Fsso%2Fjznewsixlogin"
    const val JWXT_MENU_URL="https://jwxt.fjjxu.edu.cn/jwglxt/xtgl/index_initMenu.html?jsdm=xs&echarts=1"
    const val PROBE_URL="https://jwxt.fjjxu.edu.cn/jwglxt/xtgl/index_initMenu.html?jsdm=xs&echarts=1"
    private const val USER_AGENT="Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    private const val PREF="jwxt_session"
    private const val KEY="cookies_v1"
    private const val ALIAS="edu.fjjxu.hub.jwxt.session.aes"

    private data class Target(val url:String,val path:String)
    // CookieManager 只能拿到 name/value，拿不到单个 Cookie 的 path；这两个站点用固定路径回填。
    private val TARGETS=listOf(
        Target("https://authserver.fjjxu.edu.cn/authserver/","/"),
        Target("https://jwxt.fjjxu.edu.cn/jwglxt/","/jwglxt")
    )
    data class SavedCookie(val url:String,val path:String,val name:String,val value:String)
    enum class ProbeState { VALID, EXPIRED, UNKNOWN }
    data class ProbeResult(val state:ProbeState,val finalUrl:String="",val detail:String="")

    private fun sp(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    private fun seal(text:String):String{
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key())
        return Base64.encodeToString(c.iv+c.doFinal(text.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
    }
    private fun open(text:String):String{
        val bytes=Base64.decode(text,Base64.NO_WRAP)
        require(bytes.size>12)
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        return String(c.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8)
    }

    /** 读取当前 WebView CookieManager 里两个域名下的 Cookie（只取当前可用项）。 */
    fun capture(c:Context):List<SavedCookie>{
        val cm=CookieManager.getInstance();cm.setAcceptCookie(true)
        val out=mutableListOf<SavedCookie>()
        for(t in TARGETS){
            val raw=runCatching{cm.getCookie(t.url)}.getOrNull().orEmpty()
            if(raw.isBlank())continue
            for(pair in raw.split(';')){
                val kv=pair.trim().split('=',limit=2)
                if(kv.size==2&&kv[0].isNotBlank()){
                    val name=kv[0].trim();val value=kv[1]
                    if(out.none{it.url==t.url&&it.name==name})out.add(SavedCookie(t.url,t.path,name,value))
                }
            }
        }
        return out
    }

    fun save(c:Context,list:List<SavedCookie>){
        if(list.isEmpty())return
        val arr=JSONArray()
        list.forEach{arr.put(JSONObject().put("url",it.url).put("path",it.path).put("name",it.name).put("value",it.value))}
        val root=JSONObject().put("savedAt",System.currentTimeMillis()).put("cookies",arr)
        sp(c).edit().putString(KEY,seal(root.toString())).apply()
    }

    /** 页面登录成功/离开页面时调用：把当前 CookieManager 的快照加密保存；空快照不覆盖旧值。 */
    fun captureAndSave(c:Context):Int{
        val list=capture(c)
        if(list.isNotEmpty()){
            runCatching{save(c,list)}
            runCatching{CookieManager.getInstance().flush()}
        }
        return list.size
    }

    private fun loadRoot(c:Context):JSONObject?=runCatching{
        val raw=sp(c).getString(KEY,null)?:return null
        JSONObject(open(raw))
    }.getOrNull()

    fun load(c:Context):List<SavedCookie>{
        val root=loadRoot(c)?:return emptyList()
        val arr=root.optJSONArray("cookies")?:return emptyList()
        val out=mutableListOf<SavedCookie>()
        for(i in 0 until arr.length()){
            val o=arr.optJSONObject(i)?:continue
            val url=o.optString("url");val name=o.optString("name");val value=o.optString("value")
            if(url.isBlank()||name.isBlank())continue
            out.add(SavedCookie(url,o.optString("path","/"),name,value))
        }
        return out
    }
    fun savedAt(c:Context):Long=loadRoot(c)?.optLong("savedAt",0L)?:0L

    /** 把一份 Cookie 快照写入 WebView CookieManager（可在后台线程调用，CookieManager 自身线程安全）。 */
    fun applySaved(c:Context,list:List<SavedCookie>):Int{
        if(list.isEmpty())return 0
        val cm=CookieManager.getInstance();cm.setAcceptCookie(true)
        var n=0
        for(it in list){
            // 统一认证的 JSESSIONID/route、正方 JSESSIONID 都是会话 Cookie；安全属性不影响值，Path 必须对。
            val line="${it.name}=${it.value}; Path=${it.path}; Secure"
            runCatching{cm.setCookie(it.url,line)}
            n++
        }
        runCatching{cm.flush()}
        return n
    }

    /** 把上次保存的 Cookie 回填到 WebView；返回回填数量。 */
    fun restore(c:Context):Int{
        val list=load(c)
        return applySaved(c,list)
    }

    fun cookieHeader(c:Context,url:String):String=
        runCatching{CookieManager.getInstance().getCookie(url)}.getOrNull().orEmpty()

    /**
     * 用当前 Cookie 探活受保护的教务页面。必须在 IO 线程调用。
     * 未登录时正方通常 302 到 login_slogin.html（或统一认证页）；跟随重定向后看最终地址即可。
     */
    fun probe(url:String,cookieHeader:String):ProbeResult=runCatching{
        val conn=(URL(url).openConnection() as HttpURLConnection).apply{
            connectTimeout=8000;readTimeout=12000
            instanceFollowRedirects=true
            setRequestProperty("User-Agent",USER_AGENT)
            setRequestProperty("Accept","text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            if(cookieHeader.isNotBlank())setRequestProperty("Cookie",cookieHeader)
        }
        try{
            val code=conn.responseCode
            val finalUrl=conn.url.toString()
            val body=runCatching{
                val s=if(code in 200..299)conn.inputStream else conn.errorStream
                s?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}.orEmpty()
            }.getOrDefault("")
            val loginPage=finalUrl.contains("login_slogin",true)||finalUrl.contains("authserver.fjjxu.edu.cn",true)||
                body.contains("id=\"yhm\"")||body.contains("id=\"casLoginForm\"")
            val valid=code in 200..299&&finalUrl.contains("jwxt.fjjxu.edu.cn/jwglxt/",true)&&!loginPage
            when{
                valid->ProbeResult(ProbeState.VALID,finalUrl,"HTTP $code")
                loginPage->ProbeResult(ProbeState.EXPIRED,finalUrl,"需要重新登录")
                else->ProbeResult(ProbeState.UNKNOWN,finalUrl,"HTTP $code")
            }
        }finally{conn.disconnect()}
    }.getOrElse{ProbeResult(ProbeState.UNKNOWN,"",it.message?:it.javaClass.simpleName)}
    /** 统一认证页自动填充并点击登录（只用本机已保存账密；遇验证码会由页面拦住，调用方回退手动登录）。 */
    fun autoLoginJs(account:String,password:String):String="""
(function(acc,pwd){
  function set(el,v){if(!el)return false;var d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');if(d&&d.set){d.set.call(el,v);}else{el.value=v;}el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));return true;}
  var inputs=Array.prototype.slice.call(document.querySelectorAll('input'));
  function visible(i){var t=(i.type||'text').toLowerCase();return t!=='hidden'&&t!=='submit'&&t!=='checkbox'&&t!=='radio'&&t!=='button'&&i.offsetParent!==null;}
  var pass=inputs.filter(function(i){return (i.type||'').toLowerCase()==='password'&&visible(i);})[0];
  var user=inputs.filter(function(i){return visible(i)&&i!==pass&&((i.type||'text').toLowerCase()==='text'||(i.type||'').toLowerCase()==='email'||(i.type||'').toLowerCase()==='tel');})[0];
  if(!user||!pass)return 'nofields';
  set(user,acc);set(pass,pwd);
  var btn=document.getElementById('load')||document.querySelector('button[type=submit]');
  if(btn){btn.click();return 'clicked';}
  var form=document.getElementById('casLoginForm')||document.querySelector('form');
  if(form){form.submit();return 'submitted';}
  return 'nofields';
})(${JSONObject.quote(account)},${JSONObject.quote(password)});
""".trimIndent()

}
