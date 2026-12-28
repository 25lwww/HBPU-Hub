package edu.hbpu.hub

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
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

/** 胖乖生活登录阿里云 Captcha 2.0 滑块；用户手动完成后回传 captchaVerifyParam。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable fun PangguaiCaptchaDialog(onDismiss:()->Unit,onVerify:(String)->Unit){
    var status by remember{mutableStateOf("正在加载阿里云安全验证…")}
    HubDialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth(0.94f).padding(16.dp)){
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("胖乖生活安全验证",style=MaterialTheme.typography.titleMedium)
                Text(status,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=3)
                AndroidView(modifier=Modifier.fillMaxWidth().height(520.dp),factory={ctx->
                    WebView(ctx).apply{
                        settings.javaScriptEnabled=true;settings.domStorageEnabled=true
                        settings.allowFileAccess=false;settings.allowContentAccess=false
                        settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.setSupportZoom(false);settings.builtInZoomControls=false;settings.displayZoomControls=false
                        webViewClient=object:WebViewClient(){}
                        addJavascriptInterface(object{
                            @JavascriptInterface fun getCaptchaVerifyParam(p:String){Handler(Looper.getMainLooper()).post{onVerify(p)}}
                            @JavascriptInterface fun captchaReady(){Handler(Looper.getMainLooper()).post{status="请手动拖动滑块完成安全验证"}}
                            @JavascriptInterface fun captchaClose(p:String){Handler(Looper.getMainLooper()).post{onDismiss()}}
                            @JavascriptInterface fun captchaError(p:String){Handler(Looper.getMainLooper()).post{status="安全验证加载失败：$p"}}
                        },"QeCaptchaBridge")
                        val html=runCatching{ctx.assets.open("pg_captcha.html").bufferedReader(Charsets.UTF_8).use{it.readText()}}.getOrNull()
                        if(html!=null)loadDataWithBaseURL("https://appassets.androidplatform.net/",html,"text/html","utf-8",null)
                        else{status="找不到验证页面资源"}
                    }
                })
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){TextButton(onClick=onDismiss){Text("取消")}}
            }
        }
    }
}
