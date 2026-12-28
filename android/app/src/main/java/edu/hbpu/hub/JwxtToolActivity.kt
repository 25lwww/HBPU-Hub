package edu.hbpu.hub

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebSettings
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val JWXT_MENU="https://cas.hbpu.edu.cn/lyuapServer/login?service=https://portal.hbpu.edu.cn:4106/shiro-cas"
// 办事大厅首页会检测浏览器能力，内置 WebView 易被重定向到浏览器不支持页；加 browser=no 跳过检测。
private const val EHALL_URL="https://ehall.hbpu.edu.cn/new/index.html?browser=no"

internal fun toolUrl(name:String)=when(name){
    "教务系统"->JWXT_MENU
    "网上办事大厅"->EHALL_URL
    "学校官网"->LifeLinks.SCHOOL
    else->JWXT_MENU
}

fun openJwxtTool(context:Context,name:String){
    context.startActivity(Intent(context,JwxtToolActivity::class.java).putExtra("name",name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** In-app pages for 教务系统、网上办事大厅 and the 智慧后勤服务大厅 (宿舍购电/故障报修). */
class JwxtToolActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val name=intent.getStringExtra("name")?:"教务系统"
        setContent{
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF2F7BFF),background=Color(0xFFF4FAFF),surface=Color(0xFFFDFEFF))){
                HubInteractionFeedback { JwxtToolScreen(name,onBack={finish()}) }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable private fun JwxtToolScreen(name:String,onBack:()->Unit){
    val context=LocalContext.current.applicationContext
    var title by remember{mutableStateOf(name)}
    var web by remember{mutableStateOf<WebView?>(null)}
    var message by remember{mutableStateOf("")}
    var autoReloginArmed by remember{mutableStateOf(false)}
    var autoReloginTried by remember{mutableStateOf(false)}
    var showCred by remember{mutableStateOf(false)}
    val url=remember(name){toolUrl(name)}
    BackHandler {
        val view=web
        if(view!=null&&view.canGoBack())view.goBack() else onBack()
    }
    val quickFill=name=="教务系统"||name=="网上办事大厅"
    fun fill(account:String,password:String){
        val view=web?:run{message="页面尚未加载";return}
        view.evaluateJavascript(fillJs(account,password)){raw->
            val res=runCatching{JSONArray("[$raw]").optString(0)}.getOrDefault("")
            message=when{
                res.startsWith("11")->"已填充账号和密码，请手动完成登录"
                res.startsWith("1")||res.startsWith("01")->"已填充部分登录字段"
                else->"未找到登录输入框，请先打开登录页"
            }
        }
    }
    fun quickFillNow(){
        val saved=JwxtStore.loadCredentials(context)
        if(saved==null){message="请先设置教务账密（长按右下角钥匙）";showCred=true}
        else fill(saved.first,saved.second)
    }
    fun maybeAutoLogin(view:WebView){
        if(!autoReloginArmed||autoReloginTried)return
        val saved=JwxtStore.loadCredentials(context)
        if(saved==null){autoReloginArmed=false;message="教务登录已失效，未保存账密，请手动登录";return}
        autoReloginTried=true
        message="正在自动重新登录…"
        view.evaluateJavascript(JwxtSession.autoLoginJs(saved.first,saved.second)){raw->
            val res=runCatching{JSONArray("[$raw]").optString(0)}.getOrDefault("")
            if(res.isBlank()||res=="nofields"){
                autoReloginArmed=false;message="自动登录未成功，请手动登录"
            }else{
                Handler(Looper.getMainLooper()).postDelayed({
                    val u=view.url.orEmpty()
                    if(autoReloginArmed&&u.contains("cas.hbpu.edu.cn")){
                        autoReloginArmed=false;message="自动登录未成功（可能需要验证码），请手动登录"
                    }
                },5000)
            }
        }
    }
    // 先恢复上次会话并探活：有效直接进教务首页，失效回统一认证登录页。
    LaunchedEffect(web,name,url){
        val view=web?:return@LaunchedEffect
        if(name=="网上办事大厅"){
            autoReloginArmed=JwxtStore.loadCredentials(context)!=null
            autoReloginTried=false
        }
        if(name=="教务系统"){
            val header=JwxtSession.cookieHeader(context,JwxtSession.PROBE_URL)
            if(header.isNotBlank()){
                message="正在检查教务登录状态…"
                val r=withContext(Dispatchers.IO){JwxtSession.probe(JwxtSession.PROBE_URL,header)}
                    when(r.state){
                    JwxtSession.ProbeState.VALID->{autoReloginArmed=false;autoReloginTried=false;message="教务登录状态有效"}
                    JwxtSession.ProbeState.EXPIRED->{autoReloginArmed=true;autoReloginTried=false;message="教务登录已失效，正在尝试自动登录…";view.loadUrl(JwxtSession.AUTH_LOGIN_URL);return@LaunchedEffect}
                    JwxtSession.ProbeState.UNKNOWN->{}
                }
            }
        }
        view.loadUrl(url)
    }
    DisposableEffect(Unit){onDispose{JwxtSession.captureAndSave(context)}}
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)){
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)){
            Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=onBack){Text("返回")}
                Text(title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                TextButton(onClick={web?.reload()},enabled=web!=null){Text("刷新")}
            }
            if(message.isNotBlank()){
                Text(message,Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=2.dp),fontSize=12.sp,
                    color=MaterialTheme.colorScheme.primary,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
            Box(Modifier.fillMaxWidth().weight(1f)){
                AndroidView(
                    factory={ctx->WebView(ctx).apply{
                        web=this
                        settings.javaScriptEnabled=true
                        settings.domStorageEnabled=true
                        settings.loadWithOverviewMode=true
                        settings.useWideViewPort=true
                        if(name=="网上办事大厅"){
                            // 页面已自带 browser=no 跳过浏览器支持检测；仍用桌面 UA/混合内容兼容其门户脚本。
                            settings.userAgentString="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
                            settings.mixedContentMode=WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            settings.databaseEnabled=true
                        }
                        webViewClient=object:WebViewClient(){
                            override fun onReceivedSslError(view:WebView,handler:SslErrorHandler,error:SslError){
                                val host=runCatching{android.net.Uri.parse(error.url).host}.getOrNull().orEmpty()
                                if(host.endsWith("hbpu.edu.cn")||host.endsWith(".hbpu.edu.cn"))handler.proceed()else{handler.cancel();message="证书错误：${host}"}
                            }
                            override fun onPageFinished(view:WebView,pageUrl:String){
                                title=(if(pageUrl.contains("authserver")||pageUrl.contains("cas.hbpu.edu.cn"))"统一身份认证" else name)
                                if(name=="网上办事大厅"){
                                    when{
                                        pageUrl.contains("cas.hbpu.edu.cn")->{
                                            if(JwxtStore.loadCredentials(context)==null)message="请完成统一认证登录（登录后会自动返回办事大厅）"
                                            else{
                                                if(!autoReloginArmed){autoReloginArmed=true;autoReloginTried=false}
                                                if(autoReloginTried){autoReloginArmed=false;message="自动登录未成功（可能需要验证码），请手动登录"}
                                                else maybeAutoLogin(view)
                                            }
                                        }
                                        pageUrl.contains("ehall.hbpu.edu.cn")->{autoReloginArmed=false;autoReloginTried=false;message="网上办事大厅已打开"}
                                    }
                                }
                                if(name=="教务系统"){
                                    when{
                                        pageUrl.contains("login_slogin.html")->{autoReloginArmed=true;autoReloginTried=false;message="教务登录已失效，正在尝试自动登录…";view.loadUrl(JwxtSession.AUTH_LOGIN_URL)}
                                        pageUrl.contains("jwglnew.hbpu.edu.cn/")->{autoReloginArmed=false;autoReloginTried=false;JwxtSession.captureAndSave(context);message="教务登录状态有效"}
                                        pageUrl.contains("cas.hbpu.edu.cn")->{
                                            if(autoReloginArmed){
                                                if(autoReloginTried){autoReloginArmed=false;message="自动登录未成功（可能需要验证码），请手动登录"}
                                                else maybeAutoLogin(view)
                                            }else message="请完成统一认证登录（登录后会自动返回教务系统）"
                                        }
                                    }
                                }
                            }
                        }
                        if(name=="教务系统")JwxtSession.restore(ctx)
                    }},
                    update={view->if(web!==view)web=view},
                    modifier=Modifier.fillMaxSize()
                )
                if(quickFill)QuickFillFab(Modifier.align(Alignment.BottomEnd),onFill={quickFillNow()},onEdit={showCred=true})
            }
            Text(if(name=="学校官网")"湖北理工学院官网 · 内置浏览器" else "共享教务登录态 · 右下角钥匙快速填充账密，长按修改",fontSize=11.sp,
                color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(horizontal=12.dp,vertical=4.dp))
        }
    }
    if(showCred){
        JwxtCredentialDialog(onDismiss={showCred=false},onSaved={a,pw->showCred=false;fill(a,pw)})
    }
}
