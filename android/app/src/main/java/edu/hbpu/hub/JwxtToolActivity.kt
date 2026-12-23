package edu.hbpu.hub

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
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

private const val CAS_LOGIN_URL="https://cas.hbpu.edu.cn/lyuapServer/login?service=https://portal.hbpu.edu.cn:4106/shiro-cas"
private const val JWXT_MENU=CAS_LOGIN_URL
private const val EHALL_URL=CAS_LOGIN_URL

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
class JwxtToolActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){override fun handleOnBackPressed(){finish()}})
        val name=intent.getStringExtra("name")?:"教务系统"
        setContent{
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF5577D8),background=Color(0xFFF8F9FC),surface=Color.White)){
                JwxtToolScreen(name,onBack={finish()})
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
    var showCred by remember{mutableStateOf(false)}
    val url=remember(name){toolUrl(name)}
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
                        webViewClient=object:WebViewClient(){
                            override fun onPageFinished(view:WebView,pageUrl:String){
                                title=if(pageUrl.contains("authserver")||pageUrl.contains("cas.hbpu.edu.cn"))"统一身份认证" else name
                            }
                        }
                        loadUrl(url)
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
