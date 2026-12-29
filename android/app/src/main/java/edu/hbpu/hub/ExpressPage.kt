package edu.hbpu.hub

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

private const val PICKUP_VERIFY_UA="Mozilla/5.0 (Linux; Android 6.0; Nexus 5 Build/MRA58N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

/** Deep-link entries adapted from QuickJump (https://github.com/chuhe0719/QuickJump, MIT). */
data class ExpressChain(val pkg:String,val uris:List<String>)
data class ExpressEntry(val title:String,val app:String,val chains:List<ExpressChain>,val openAppPkgs:List<String> = emptyList(),val webUri:String?=null,val icon:Int=0)

object ExpressLauncher {
    private const val PKG_DOUYIN="com.ss.android.ugc.aweme"
    private const val PKG_DOUYIN_LITE="com.ss.android.ugc.aweme.lite"

    val entries:List<ExpressEntry> = listOf(
        ExpressEntry("菜鸟身份码","菜鸟裹裹",listOf(ExpressChain("com.cainiao.wireless",listOf("cainiao://desktop/station_code","cainiao://client.main"))),listOf("com.cainiao.wireless"),null,icon=R.drawable.ic_qj_cainiao),
        ExpressEntry("淘宝身份码","淘宝",listOf(ExpressChain("com.taobao.taobao",listOf(
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue",
            "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue"))),webUri="https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code?x-ssr=true",icon=R.drawable.ic_qj_taobao),
        ExpressEntry("淘宝待取快递","淘宝",listOf(ExpressChain("com.taobao.taobao",listOf(
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1100333%2Flast-mile-fe%2Fm-end-school-tab%2Fhome",
            "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1100333%2Flast-mile-fe%2Fm-end-school-tab%2Fhome"))),webUri="https://pages-fast.m.taobao.com/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home",icon=R.drawable.ic_qj_taobao),
        ExpressEntry("拼多多身份码","拼多多",listOf(ExpressChain("com.xunmeng.pinduoduo",listOf(
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11&refer_page_name=login&refer_page_sn=10169",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package"))),webUri="https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0",icon=R.drawable.ic_qj_pdd),
        ExpressEntry("拼多多待取快递","拼多多",listOf(ExpressChain("com.xunmeng.pinduoduo",listOf("pinduoduo://com.xunmeng.pinduoduo/mdkd/package"))),listOf("com.xunmeng.pinduoduo"),"https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0",icon=R.drawable.ic_qj_pdd),
        ExpressEntry("抖音待取快递","抖音 / 抖音极速版",listOf(
            ExpressChain(PKG_DOUYIN,listOf("snssdk1128://ecom_order_list","snssdk1128://wallet")),
            ExpressChain(PKG_DOUYIN_LITE,listOf("snssdk2329://ecom_order_list","snssdk2329://wallet"))),listOf(PKG_DOUYIN,PKG_DOUYIN_LITE),icon=R.drawable.ic_qj_douyin),
        ExpressEntry("京东待取快递","京东",listOf(ExpressChain("com.jingdong.app.mall",listOf("openjd://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22orderlist%22%7D"))),listOf("com.jingdong.app.mall"),"https://order.jd.com/center/list.action",icon=R.drawable.ic_qj_jd)
    )

    private fun tryOpen(c:Context,uri:String,pkg:String?):Boolean{
        val i=Intent(Intent.ACTION_VIEW,Uri.parse(uri))
        if(pkg!=null)i.setPackage(pkg)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return try{c.startActivity(i);true}catch(_:Exception){false}
    }
    /** Same fallback order as QuickJump: direct links -> open app home -> web page. Returns a user message or null on success. */
    fun launch(c:Context,e:ExpressEntry):String?{
        for(chain in e.chains)for(u in chain.uris)if(tryOpen(c,u,chain.pkg))return null
        for(pkg in e.openAppPkgs){
            val launch=c.packageManager.getLaunchIntentForPackage(pkg)?:continue
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if(runCatching{c.startActivity(launch)}.isSuccess){
                Toast.makeText(c,"${e.title}没有公开直达链接，已打开${e.app}，请在 App 内查看",Toast.LENGTH_LONG).show()
                return null
            }
        }
        e.webUri?.let{web->
            for(chain in e.chains)if(tryOpen(c,web,chain.pkg))return null
            if(tryOpen(c,web,null))return null
        }
        return "暂时无法打开「${e.title}」，请确认已安装${e.app}或稍后重试"
    }
}

@Composable fun ExpressPage(fg:Color,secondary:Color,surface:Color,padding:PaddingValues){
    val context=androidx.compose.ui.platform.LocalContext.current
    val scope=rememberCoroutineScope()
    var status by remember{mutableStateOf("")}
    var query by remember{mutableStateOf("")}
    var identityCode by remember{mutableStateOf<com.palmzzu.app.domain.pickup.IdentityCode?>(null)}
    var verifyReq by remember{mutableStateOf<com.palmzzu.app.domain.pickup.PickupError.NeedsVerification?>(null)}
    var showTrack by remember{mutableStateOf(false)}
    val topTitles=listOf("菜鸟身份码","淘宝身份码","拼多多身份码","抖音待取快递")
    val top=topTitles.mapNotNull{t->ExpressLauncher.entries.firstOrNull{it.title==t}}
    val rest=ExpressLauncher.entries.filter{it.title !in topTitles}
    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal=18.dp)){
        Spacer(Modifier.height(16.dp))
        Text("快递取件",style=MaterialTheme.typography.headlineSmall,color=fg)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            top.forEach{entry->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable{
                    if((entry.title=="淘宝身份码"||entry.title=="菜鸟身份码") && com.palmzzu.app.domain.pickup.PickupSource.TAOBAO in PickupSync.load(context)){
                        scope.launch{ val r=PickupSync.identity(context,com.palmzzu.app.domain.pickup.PickupSource.TAOBAO); if(r.isSuccess){identityCode=r.getOrNull()} else {status=r.exceptionOrNull()?.message?:"获取身份码失败";Toast.makeText(context,status,Toast.LENGTH_LONG).show()} }
                    } else status=ExpressLauncher.launch(context,entry).orEmpty()
                }.padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Surface(shape=RoundedCornerShape(14.dp),color=surface,tonalElevation=1.dp,modifier=Modifier.size(52.dp)){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Image(painter=painterResource(entry.icon),contentDescription=entry.title,modifier=Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)),contentScale=ContentScale.Crop)}}
                    Spacer(Modifier.height(6.dp))
                    Text(entry.title,fontSize=10.sp,color=fg,maxLines=1,softWrap=false)
                }
            }
        }
        if(status.isNotBlank())Text(status,Modifier.padding(vertical=6.dp),fontSize=12.sp,color=secondary)
        OutlinedTextField(query,{query=it},label={Text("搜索取件码 / 驿站 / 平台")},singleLine=true,modifier=Modifier.fillMaxWidth().padding(vertical=4.dp))
        Spacer(Modifier.height(10.dp))
        var items by remember{mutableStateOf(PickupStore.load(context))}
        var accounts by remember{mutableStateOf(PickupSync.load(context))}
        var loginSrc by remember{mutableStateOf<com.palmzzu.app.domain.pickup.PickupSource?>(null)}
        var syncing by remember{mutableStateOf(false)}
        Spacer(Modifier.height(8.dp))
        Text("平台账号（取件码自动同步）",fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=secondary)
        Surface(shape=RoundedCornerShape(20.dp),color=surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth().padding(top=6.dp,bottom=8.dp)){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            PickupSync.supported.forEach{src->Row(verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text(src.displayName,fontWeight=FontWeight.SemiBold,color=fg);Text(if(src in accounts)"已登录（凭证本地加密保存）" else "未登录 · 短信验证码登录",fontSize=11.sp,color=secondary)}
                TextButton(onClick={loginSrc=src}){Text(if(src in accounts)"重新登录" else "登录",fontSize=12.sp)}
            }}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Button(onClick={
                    if(syncing)return@Button
                    scope.launch{ syncing=true; status=PickupSync.syncAll(context); accounts=PickupSync.load(context); items=PickupStore.load(context); syncing=false; Toast.makeText(context,status,Toast.LENGTH_LONG).show() }
                },enabled=!syncing,modifier=Modifier.weight(1f)){Text(if(syncing)"同步中…" else "同步取件",fontSize=13.sp)}
                OutlinedButton(onClick={showTrack=true},modifier=Modifier.weight(1f)){Text("单号查询",fontSize=13.sp)}
            }
        }}
        loginSrc?.let{src->
            var phone by remember(src){mutableStateOf("")}
            var code by remember(src){mutableStateOf("")}
            var msg by remember(src){mutableStateOf("")}
            var busy by remember(src){mutableStateOf(false)}
            var sfCaptcha by remember(src){mutableStateOf(false)}
            if(sfCaptcha) SfCaptchaDialog(onDismiss={sfCaptcha=false}) { payload ->
                sfCaptcha=false; busy=true; msg=""
                scope.launch {
                    val r=PickupSync.sendCode(context,com.palmzzu.app.domain.pickup.PickupSource.SF,phone,payload)
                    msg=r.exceptionOrNull()?.message?:"验证码已发送"; busy=false
                }
            }
            HubAlertDialog(onDismissRequest={loginSrc=null},title={Text("登录${src.displayName}")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(phone,{phone=it.filter(Char::isDigit).take(11)},label={Text("手机号")},singleLine=true,modifier=Modifier.fillMaxWidth())
                Row(verticalAlignment=Alignment.CenterVertically){
                    OutlinedTextField(code,{code=it.filter(Char::isDigit).take(6)},label={Text("短信验证码")},singleLine=true,modifier=Modifier.weight(1f))
                    TextButton(enabled=!busy&&phone.length>=11,onClick={
                        if(src==com.palmzzu.app.domain.pickup.PickupSource.SF){ sfCaptcha=true } else {
                            scope.launch{busy=true;msg="";val r=PickupSync.sendCode(context,src,phone);msg=r.exceptionOrNull()?.message?:"验证码已发送";busy=false}
                        }
                    }){Text("获取验证码",fontSize=12.sp)}
                }
                if(msg.isNotBlank())Text(msg,fontSize=12.sp,color=secondary)
            }},confirmButton={TextButton(enabled=!busy,onClick={scope.launch{busy=true;msg="";val r=PickupSync.login(context,src,phone,code);val ex=r.exceptionOrNull();if(r.isSuccess){accounts=PickupSync.load(context);loginSrc=null;Toast.makeText(context,"${src.displayName} 登录成功",Toast.LENGTH_SHORT).show();status=PickupSync.syncAll(context);items=PickupStore.load(context)}else if(ex is com.palmzzu.app.domain.pickup.PickupError.NeedsVerification){verifyReq=ex;loginSrc=null}else{msg=ex?.message?:"登录失败"};busy=false}}){Text("登录")}},dismissButton={TextButton(onClick={loginSrc=null}){Text("取消")}})
        }
        var showAdd by remember{mutableStateOf(false)}
        var editItem by remember{mutableStateOf<PickupStore.Item?>(null)}
        var undoItem by remember{mutableStateOf<PickupStore.Item?>(null)}
        var retention by remember{mutableStateOf(PickupStore.retentionDays(context))}
        var showRetention by remember{mutableStateOf(false)}
        LaunchedEffect(undoItem){ if(undoItem!=null){ kotlinx.coroutines.delay(6000); undoItem=null } }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("待取件",fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=secondary,modifier=Modifier.weight(1f))
            TextButton(onClick={showAdd=true}){Text("添加",fontSize=12.sp)}
            TextButton(onClick={runCatching{context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}}){Text("短信识别",fontSize=12.sp)}
            TextButton(onClick={showRetention=true}){Text("已取${retention}天清除",fontSize=11.sp)}
        }
        if(undoItem!=null)Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
            Text("已删除取件码 ${undoItem?.code}",fontSize=12.sp,color=fg,modifier=Modifier.weight(1f))
            TextButton(onClick={ val u=undoItem; if(u!=null){PickupStore.restore(context,u);items=PickupStore.load(context)}; undoItem=null }){Text("撤销",fontSize=12.sp)}
        }
        if(items.isEmpty())Text("暂无取件码。点击「添加」记录驿站与取件码，或开启短信识别自动提取。",fontSize=12.sp,color=secondary)
        items.filter{ query.isBlank() || it.station.contains(query,true) || it.code.contains(query,true) || it.platform.contains(query,true) }.forEach{it->
            Surface(shape=RoundedCornerShape(20.dp),color=surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth().padding(bottom=8.dp)){Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).clickable{
                    runCatching{context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("取件码",it.code))}
                    Toast.makeText(context,"已复制取件码：${it.code}",Toast.LENGTH_SHORT).show()
                }){Text(it.station.ifBlank{"快递"} + " · " + it.code,color=fg,fontWeight=FontWeight.SemiBold);if(it.picked)Text("（已取）",color=Color(0xFF2E9E6B),fontWeight=FontWeight.SemiBold,fontSize=12.sp);Text("${it.platform} · ${if(it.picked)"已取件" else "待取"} · 点击复制",fontSize=11.sp,color=secondary)}
                TextButton(onClick={PickupStore.togglePicked(context,it.id);items=PickupStore.load(context)}){Text(if(it.picked)"未取" else "已取",fontSize=11.sp)}
                TextButton(onClick={editItem=it}){Text("编辑",fontSize=11.sp)}
            }}
        }
        if(showAdd){
            var station by remember{mutableStateOf("")}
            var code by remember{mutableStateOf("")}
            HubAlertDialog(onDismissRequest={showAdd=false},title={Text("添加取件码")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(station,{station=it},label={Text("驿站/备注")},singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(code,{code=it},label={Text("取件码")},singleLine=true,modifier=Modifier.fillMaxWidth())
            }},confirmButton={TextButton(onClick={
                if(station.isNotBlank()&&code.isNotBlank()){PickupStore.add(context,"手动",station.trim(),code.trim());items=PickupStore.load(context);showAdd=false}
            }){Text("添加")}},dismissButton={TextButton(onClick={showAdd=false}){Text("取消")}})
        }
        editItem?.let{it->
            var station by remember(it.id){mutableStateOf(it.station)}
            var code by remember(it.id){mutableStateOf(it.code)}
            HubAlertDialog(onDismissRequest={editItem=null},title={Text("编辑取件码")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(station,{station=it},label={Text("驿站/备注")},singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(code,{code=it},label={Text("取件码")},singleLine=true,modifier=Modifier.fillMaxWidth())
            }},confirmButton={Row{TextButton(onClick={editItem=null}){Text("取消")};TextButton(onClick={
                if(station.isNotBlank()&&code.isNotBlank()){PickupStore.update(context,it.id,station.trim(),code.trim());items=PickupStore.load(context);editItem=null}
            }){Text("保存")}}},dismissButton={TextButton(onClick={PickupStore.remove(context,it.id);items=PickupStore.load(context);undoItem=it;editItem=null}){Text("删除",color=MaterialTheme.colorScheme.error)}})
        }
        if(showRetention){
            var daysText by remember{mutableStateOf(retention.toString())}
            HubAlertDialog(onDismissRequest={showRetention=false},title={Text("已取件自动清除天数")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("标记为已取的取件码会在超过指定天数后自动删除，默认 7 天。",fontSize=12.sp,color=secondary)
                OutlinedTextField(daysText,{daysText=it.filter(Char::isDigit)},label={Text("天数（1-365）")},singleLine=true,modifier=Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){ listOf(1,3,7,14,30).forEach{d->FilterChip(daysText==d.toString(),{daysText=d.toString()},label={Text("${d}天",maxLines=1,softWrap=false)})} }
            }},confirmButton={TextButton(onClick={
                val d=daysText.toIntOrNull()?.coerceIn(1,365)?:7
                PickupStore.setRetentionDays(context,d);retention=d;items=PickupStore.load(context);showRetention=false
            }){Text("保存")}},dismissButton={TextButton(onClick={showRetention=false}){Text("取消")}})
        }
        identityCode?.let{ic->
            HubDialog(onDismissRequest={identityCode=null},properties=DialogProperties(usePlatformDefaultWidth=false)){
                val view=LocalView.current
                val window=(view.parent as? DialogWindowProvider)?.window
                DisposableEffect(Unit){ val old=window?.attributes?.screenBrightness; window?.let{w->val lp=w.attributes;lp.screenBrightness=1f;w.attributes=lp}; onDispose{window?.let{w->val lp=w.attributes;lp.screenBrightness=old?:-1f;w.attributes=lp}} }
                Box(Modifier.fillMaxSize().padding(14.dp),contentAlignment=Alignment.Center){
                    Surface(shape=RoundedCornerShape(20.dp),color=Color.White,modifier=Modifier.fillMaxWidth(0.8f)){Column(Modifier.padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("菜鸟身份码",fontSize=17.sp,fontWeight=FontWeight.Bold,color=Color(0xFF17324D))
                        val bmp=remember(ic.content,ic.type){makeCodeBitmap(ic.content,ic.type=="BARCODE")}
                        if(bmp!=null)Image(bitmap=bmp.asImageBitmap(),contentDescription="身份码",modifier=Modifier.fillMaxWidth().height(300.dp),contentScale=ContentScale.Fit)
                        Text(ic.content,fontSize=12.sp,color=Color(0xFF5D7690))
                        Text("屏幕亮度已调至最亮，请对准驿站扫码",fontSize=11.sp,color=Color(0xFF5D7690))
                        TextButton(onClick={identityCode=null}){Text("关闭")}
                    }}
                }
            }
        }
        verifyReq?.let{vr->
            HubDialog(onDismissRequest={verifyReq=null},properties=DialogProperties(usePlatformDefaultWidth=false)){
                var busy by remember{mutableStateOf(false)}
                Column(Modifier.fillMaxSize().background(Color.White).windowInsetsPadding(WindowInsets.safeDrawing)){
                    Row(Modifier.fillMaxWidth().padding(6.dp),verticalAlignment=Alignment.CenterVertically){
                        Text("完成${vr.source.displayName}安全验证",Modifier.weight(1f),fontSize=15.sp,fontWeight=FontWeight.SemiBold)
                        TextButton(onClick={verifyReq=null}){Text("取消")}
                        TextButton(enabled=!busy,onClick={scope.launch{busy=true;val cookies=collectVerifyCookies(vr.verificationUrl,vr.cookies);val r=PickupSync.completeVerification(context,vr.source,cookies);if(r.isSuccess){verifyReq=null;accounts=PickupSync.load(context);status=PickupSync.syncAll(context);items=PickupStore.load(context);Toast.makeText(context,"验证完成",Toast.LENGTH_SHORT).show()}else{Toast.makeText(context,r.exceptionOrNull()?.message?:"验证失败",Toast.LENGTH_LONG).show()};busy=false}}){Text("我已完成")}
                    }
                    AndroidView(modifier=Modifier.fillMaxWidth().weight(1f),factory={c->
                        val cm=android.webkit.CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        val isPdd=vr.source==com.palmzzu.app.domain.pickup.PickupSource.PDD
                        val pddHosts=listOf("https://mobile.yangkeduo.com","https://yangkeduo.com")
                        val taobaoHosts=listOf("https://login.m.taobao.com","https://m.taobao.com","https://www.taobao.com","https://h5.m.taobao.com","https://main.m.taobao.com")
                        val tmallHosts=listOf("https://pass.tmall.com","https://login.tmall.com","https://www.tmall.com","https://m.tmall.com")
                        if(isPdd){
                            clearVerifyCookies(cm,pddHosts,listOf("PDDAccessToken","pdd_user_id","pdd_user_uin"),null)
                            vr.cookies.forEach{(k,v)->cm.setCookie("https://mobile.yangkeduo.com","$k=$v; Path=/")}
                        }else{
                            val names=listOf("unb","cookie2","_nk_","tracknick","_m_h5_tk","_m_h5_tk_enc")
                            clearVerifyCookies(cm,taobaoHosts,names,".taobao.com")
                            clearVerifyCookies(cm,tmallHosts,names,".tmall.com")
                            vr.cookies.forEach{(k,v)->
                                cm.setCookie("https://login.m.taobao.com","$k=$v; Path=/")
                                cm.setCookie("https://www.taobao.com","$k=$v; Domain=.taobao.com; Path=/")
                                cm.setCookie("https://pass.tmall.com","$k=$v; Path=/")
                                cm.setCookie("https://www.tmall.com","$k=$v; Domain=.tmall.com; Path=/")
                            }
                        }
                        cm.flush()
                        android.webkit.WebView(c).apply{
                            settings.javaScriptEnabled=true;settings.domStorageEnabled=true;settings.databaseEnabled=true
                            settings.loadWithOverviewMode=true;settings.useWideViewPort=true
                            settings.userAgentString=PICKUP_VERIFY_UA
                            settings.mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this,true)
                            webViewClient=object:android.webkit.WebViewClient(){
                                override fun shouldOverrideUrlLoading(view:android.webkit.WebView?,request:android.webkit.WebResourceRequest?):Boolean{
                                    val scheme=request?.url?.scheme?.lowercase()
                                    return scheme!="http"&&scheme!="https"
                                }
                            }
                            loadUrl(vr.verificationUrl)
                        }
                    })
                }
            }
        }
        if(showTrack){
            var no by remember{mutableStateOf("")}
            var tail by remember{mutableStateOf("")}
            var result by remember{mutableStateOf("")}
            var busy by remember{mutableStateOf(false)}
            HubAlertDialog(onDismissRequest={showTrack=false},title={Text("单号物流查询")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(no,{no=it},label={Text("运单号")},singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(tail,{tail=it.filter(Char::isDigit).take(4)},label={Text("收件手机后4位（顺丰可选）")},singleLine=true,modifier=Modifier.fillMaxWidth())
                if(busy)Text("查询中…",fontSize=12.sp,color=Color(0xFF5D7690))
                if(result.isNotBlank())Text(result,fontSize=12.sp,color=Color(0xFF17324D))
            }},confirmButton={TextButton(enabled=!busy&&no.isNotBlank(),onClick={scope.launch{busy=true;result="";val r=PickupSync.track(context,no,tail);val d=r.getOrNull();if(d!=null){result=listOfNotNull(d.courier?.takeIf{it.isNotBlank()},d.statusDesc?.takeIf{it.isNotBlank()},d.trackingNo?.takeIf{it.isNotBlank()}).joinToString(" · ")+"\n"+d.tracks.takeLast(5).joinToString("\n"){t->(t.time+" "+t.description).trim()};if(!d.pickupCode.isNullOrBlank()){PickupStore.addExternal(context,"单号查询",d.station?.ifBlank{"快递"}?:"快递",d.pickupCode!!,System.currentTimeMillis(),false);items=PickupStore.load(context)}}else{result=r.exceptionOrNull()?.message?:"查询失败"};busy=false}}){Text("查询")}},dismissButton={TextButton(onClick={showTrack=false}){Text("关闭")}})
        }
        Spacer(Modifier.height(12.dp))
        Text("隐私说明：未登录平台时，取件码、编辑、删除与短信识别均在本地完成，并使用 Android Keystore AES-GCM 加密存储；无自建后端、不上传任何数据，源码开源可追溯。只有你主动登录平台账号时才会与该平台通信；平台安全验证页仅在本地 WebView 中完成。",fontSize=11.sp,color=secondary,lineHeight=17.sp)
        Spacer(Modifier.height(16.dp))
    }
}

private fun makeCodeBitmap(content:String,barcode:Boolean):android.graphics.Bitmap? = runCatching{
    val w=if(barcode)1000 else 700; val h=if(barcode)320 else 700
    val hints=mapOf(com.google.zxing.EncodeHintType.MARGIN to 1)
    val m=com.google.zxing.MultiFormatWriter().encode(content,if(barcode)com.google.zxing.BarcodeFormat.CODE_128 else com.google.zxing.BarcodeFormat.QR_CODE,w,h,hints)
    val bmp=android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888)
    for(x in 0 until w) for(y in 0 until h) bmp.setPixel(x,y,if(m[x,y])android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    bmp
}.getOrNull()

private fun clearVerifyCookies(cm:android.webkit.CookieManager,hosts:List<String>,names:List<String>,domain:String?){
    val d=if(domain.isNullOrBlank())"" else "; Domain=$domain"
    for(base in hosts)for(name in names)cm.setCookie(base,"$name=; Path=/$d; Max-Age=0")
}

private fun collectVerifyCookies(url:String,seed:Map<String,String>):Map<String,String>{
    val out=seed.toMutableMap()
    val cm=android.webkit.CookieManager.getInstance()
    listOf(url,"https://www.taobao.com","https://login.taobao.com","https://login.m.taobao.com","https://m.taobao.com","https://h5.m.taobao.com","https://main.m.taobao.com","https://pass.tmall.com","https://login.tmall.com","https://www.tmall.com","https://m.tmall.com","https://mobile.yangkeduo.com","https://yangkeduo.com","https://m.sf-express.com","https://www.sf-express.com").forEach{ d->
        runCatching{ cm.getCookie(d) }.getOrNull()?.split(";")?.forEach{ part->
            val kv=part.trim(); val k=kv.substringBefore('='); val v=kv.substringAfter('=',"")
            if(k.isNotBlank()&&v.isNotBlank()) out[k]=v
        }
    }
    return out
}
