package edu.hbpu.hub

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.ValueCallback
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
import org.json.JSONTokener

/** 图书馆统一身份认证登录。CAS 完成后读取 sessionStorage.userInfo 与 ic-cookie。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable fun LibraryLoginDialog(onDismiss:()->Unit,onLogin:(String,String)->Unit){
    val context=androidx.compose.ui.platform.LocalContext.current
    val latestOnLogin=rememberUpdatedState(onLogin)
    val handler=remember{Handler(Looper.getMainLooper())}
    val done=remember{mutableStateOf(false)}
    var web by remember{mutableStateOf<WebView?>(null)}
    DisposableEffect(Unit){
        onDispose{
            handler.removeCallbacksAndMessages(null)
            runCatching{web?.stopLoading();web?.destroy()}
        }
    }
    HubDialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(modifier=Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Text("图书馆统一身份认证",Modifier.weight(1f).padding(start=12.dp),style=MaterialTheme.typography.titleMedium)
                    TextButton(onClick=onDismiss){Text("关闭")}
                }
                Text("登录成功后自动返回；本页只负责学校统一身份认证。",Modifier.padding(horizontal=16.dp),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                AndroidView(modifier=Modifier.fillMaxWidth().weight(1f),factory={ctx->
                    WebView(ctx).apply{
                        settings.javaScriptEnabled=true;settings.domStorageEnabled=true
                        settings.allowFileAccess=false;settings.allowContentAccess=false
                        settings.mixedContentMode=WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.setSupportZoom(true);settings.builtInZoomControls=true;settings.displayZoomControls=false
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this,true)
                        webViewClient=object:WebViewClient(){
                            override fun onPageFinished(view:WebView,url:String){
                                val host=runCatching{Uri.parse(url).host}.getOrNull()
                                if(host=="zwyd.hbpu.edu.cn"&&!done.value)pollLogin(view,0,handler,done){raw->
                                    done.value=true
                                    CookieManager.getInstance().flush()
                                    val cookie=CookieManager.getInstance().getCookie("http://zwyd.hbpu.edu.cn").orEmpty()
                                    latestOnLogin.value(raw,cookie)
                                }
                            }
                        }
                        loadUrl("http://zwyd.hbpu.edu.cn/")
                        web=this
                    }
                })
            }
        }
    }
}

private fun pollLogin(view:WebView,attempt:Int,handler:Handler,done:MutableState<Boolean>,onToken:(String)->Unit){
    if(done.value)return
    view.evaluateJavascript("(function(){try{return sessionStorage.getItem('userInfo')||'';}catch(e){return '';}})()",ValueCallback<String>{result->
        if(done.value)return@ValueCallback
        val raw=runCatching{JSONTokener(result).nextValue() as? String}.getOrNull().orEmpty()
        if(raw.isNotBlank()){onToken(raw);return@ValueCallback}
        if(attempt<60)handler.postDelayed({pollLogin(view,attempt+1,handler,done,onToken)},1000)
    })
}
