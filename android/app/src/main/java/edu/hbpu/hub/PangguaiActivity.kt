package edu.hbpu.hub

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.alipay.sdk.app.PayTask
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PangguaiActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        setContent{
            HubActivityTheme {
PangguaiScreen(onBack={finish()})
            }
        }
    }
}

@Composable private fun PangguaiScreen(onBack:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var session by remember{mutableStateOf(PangguaiStore.loadSession(context))}
    var phone by remember{mutableStateOf(session?.phone.orEmpty())}
    var smsCode by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var countdown by remember{mutableIntStateOf(0)}
    var showCaptcha by remember{mutableStateOf(false)}
    var captchaPhone by remember{mutableStateOf("")}
    var input by remember{mutableStateOf("")}
    var keyName by remember{mutableStateOf("NQT")}
    var bundle by remember{mutableStateOf<PgBundle?>(null)}
    var favorites by remember{mutableStateOf<List<PgFavorite>>(emptyList())}
    var currentKey by remember{mutableStateOf("NQT")}
    var currentValue by remember{mutableStateOf("")}
    var currentMachineUrl by remember{mutableStateOf<String?>(null)}
    var selectedSku by remember{mutableStateOf<PgSku?>(null)}
    var confirmSku by remember{mutableStateOf<PgSku?>(null)}
    var confirmAmount by remember{mutableStateOf<Double?>(null)}
    var currentWash by remember{mutableStateOf(PangguaiWashStore.load(context,session?.phone))}
    var nowTick by remember{mutableLongStateOf(System.currentTimeMillis())}

    fun handleError(t:Throwable,prefix:String){
        if(t is PgException&&t.code==2){PangguaiStore.clearSession(context);session=null;bundle=null;favorites=emptyList();status="登录已失效，请重新登录"}
        else status="$prefix：${t.message?:t.javaClass.simpleName}"
    }
    fun loadFavorites(s:PgSession?){favorites=if(s==null)emptyList() else PangguaiStore.favorites(context,s.phone)}
    fun sendSms(p:String){
        busy=true;status="正在发送验证码…"
        scope.launch{
            try{
                withContext(Dispatchers.IO){PangguaiApi.sendSmsCode(p,context)}
                status="验证码已发送，请查收短信";countdown=60
            }catch(t:Throwable){handleError(t,"发送验证码失败")}
            finally{busy=false}
        }
    }
    fun requestSms(){
        val p=phone.trim();if(!p.matches(Regex("^1[3-9]\\d{9}$"))){status="请输入 11 位手机号";return}
        if(busy||countdown>0)return
        busy=true;status="正在检查是否需要安全验证…";captchaPhone=p
        scope.launch{
            try{
                val need=withContext(Dispatchers.IO){PangguaiApi.needCaptcha(p,context)}
                if(need){showCaptcha=true;status="请手动完成阿里云滑块验证";busy=false}
                else{sendSms(p)}
            }catch(t:Throwable){busy=false;handleError(t,"检查安全验证失败")}
        }
    }
    fun verifyCaptcha(param:String){
        val p=captchaPhone;showCaptcha=false;busy=true;status="正在校验安全验证…"
        scope.launch{
            try{
                val ok=withContext(Dispatchers.IO){PangguaiApi.checkCaptcha(p,param,context)}
                if(!ok){status="安全验证未通过，请重试";busy=false;return@launch}
                sendSms(p)
            }catch(t:Throwable){busy=false;handleError(t,"安全验证失败")}
        }
    }
    fun doLogin(){
        val p=phone.trim();val c=smsCode.trim()
        if(!p.matches(Regex("^1[3-9]\\d{9}$"))){status="请输入 11 位手机号";return}
        if(!c.matches(Regex("^\\d{4,6}$"))){status="请输入 4-6 位短信验证码";return}
        busy=true;status="正在登录胖乖生活…"
        scope.launch{
            try{
                val (s,forced)=withContext(Dispatchers.IO){PangguaiApi.login(p,c,context)}
                if(!PangguaiStore.saveSession(context,s)){status="登录成功但保存会话失败";busy=false;return@launch}
                session=s;phone=s.phone;smsCode="";bundle=null;loadFavorites(s);countdown=0;currentWash=PangguaiWashStore.load(context,s.phone)
                status=if(forced)"登录成功；该账号需在官方客户端完成手机号绑定" else ""
                busy=false
            }catch(t:Throwable){busy=false;handleError(t,"登录失败")}
        }
    }
    fun queryDevice(k:String,v:String,params:Map<String,String>,machineUrl:String){
        val s=session?:return
        if(v.isBlank()){status="请输入设备码或二维码链接";return}
        busy=true;status="正在查询设备…"
        scope.launch{
            try{
                val b=withContext(Dispatchers.IO){PangguaiApi.queryDevice(k,v,s.token,context,machineUrl,params)}
                bundle=b;currentKey=k;currentValue=v;currentMachineUrl=machineUrl;selectedSku=null;status=""
            }catch(t:Throwable){handleError(t,"查询设备失败")}
            finally{busy=false}
        }
    }
    fun resolveAndQuery(){
        val raw=input.trim();if(raw.isEmpty()){status="请粘贴二维码链接或设备码";return}
        if(raw.startsWith("http://")||raw.startsWith("https://")){
            val qr=PangguaiQr.parse(raw)
            if(qr==null){status="不是支持的胖乖设备二维码";return}
            if(qr.provider=="haier"){status="海尔机身码暂不支持，请使用胖乖生活设备贴纸";return}
            keyName=qr.key;queryDevice(qr.key,qr.value,qr.params,qr.machineUrl)
        }else{
            val params=mapOf(keyName to raw)
            queryDevice(keyName,raw,params,PangguaiQr.miniLink(params))
        }
    }
    fun queryFavorite(f:PgFavorite){
        val params=mapOf(f.key to f.value)
        input=f.value;keyName=f.key
        queryDevice(f.key,f.value,params,if(f.machineUrl.isBlank())PangguaiQr.miniLink(params) else f.machineUrl)
    }
    fun favoriteCurrent(){
        val s=session?:return;val b=bundle?:return
        val f=PgFavorite(currentKey,currentValue,currentMachineUrl.orEmpty(),b.goods.goodsId,b.goods.name)
        favorites=PangguaiStore.addFavorite(context,s.phone,f);status="已收藏"
    }
    fun removeFavorite(f:PgFavorite){
        val s=session?:return;favorites=PangguaiStore.removeFavorite(context,s.phone,f.goodsId);status="已取消收藏"
    }
    fun openOfficial(){
        val link=currentMachineUrl.orEmpty()
        if(link.isBlank()){status="当前设备没有可用的支付宝小程序链接";return}
        runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.onFailure{status="未找到可用浏览器"}
    }
    fun pasteFromClipboard(){
        val cm=context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text=cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if(text.isBlank()){status="剪贴板为空"}else{input=text.trim();status="已粘贴"}
    }
    fun logout(){
        PangguaiStore.clearSession(context);session=null;bundle=null;favorites=emptyList();smsCode="";countdown=0;currentWash=null;status="已退出登录"
    }

    fun remainingText(w:PgWashState):String{
        if(!w.paid)return if(w.expectedEnd>0) "等待支付确认" else "已创建订单，等待支付"
        val ms=(w.expectedEnd-nowTick).coerceAtLeast(0L)
        val sec=(ms/1000L).toInt();return "${sec/60} 分 ${sec%60} 秒"
    }
    fun clearWash(message:String){
        PangguaiWashStore.clear(context);currentWash=null;bundle=null;selectedSku=null;confirmSku=null;confirmAmount=null;status=message
    }
    fun markPaid(w:PgWashState){
        val now=System.currentTimeMillis();val minutes=w.durationMinutes.coerceAtLeast(1)
        val next=w.copy(paid=true,startAt=now,expectedEnd=now+minutes*60_000L)
        currentWash=next;PangguaiWashStore.save(context,next)
        if(next.reminder)PangguaiWashStore.scheduleReminder(context,next.expectedEnd)
    }
    fun refreshWash(){
        val s=session?:return;val w=currentWash?:return
        scope.launch{
            try{
                val d=withContext(Dispatchers.IO){PangguaiApi.orderDetail(w.orderNo,w.orderId,s.token,context)}
                if(currentWash?.orderNo!=w.orderNo)return@launch
                val paid=d.orderStatus==2||d.orderStatus==3||withContext(Dispatchers.IO){runCatching{PangguaiApi.payStatus(w.orderNo,13,s.token,context)}.getOrDefault(false)}
                if(!w.paid&&paid)markPaid(w)
                if(d.orderStatus==3){clearWash("洗衣已完成，本次设备状态已清除");return@launch}
                if(d.orderStatus==1||d.orderStatus==4||d.orderStatus==5){clearWash("订单已结束或失效，本次设备状态已清除");return@launch}
                if(d.orderStatus==2&&currentWash?.paid==false&&!paid)status="订单状态：使用中"
            }catch(t:Throwable){if(t is PgException&&t.code==2)handleError(t,"刷新洗衣状态")}
        }
    }
    fun payOrder(w:PgWashState){
        val s=session?:return
        if(w.amount<=0.0){
            busy=true;status="正在确认零元订单…"
            scope.launch{try{withContext(Dispatchers.IO){PangguaiApi.payZero(w.orderNo,s.token,context)};markPaid(w);status="零元订单已确认"}catch(t:Throwable){handleError(t,"确认零元订单")}finally{busy=false}}
            return
        }
        busy=true;status="正在获取支付宝支付参数…"
        scope.launch{
            try{
                val orderStr=withContext(Dispatchers.IO){PangguaiApi.prePay(w.orderNo,13,s.token,context)}
                if(orderStr.isBlank()||!orderStr.contains("alipay.trade.app.pay"))throw PgException("支付宝支付参数不可用，请先刷新订单或稍后重试")
                busy=false;status="正在打开支付宝…"
                Thread{
                    val result=runCatching{PayTask(context as android.app.Activity).payV2(orderStr,true)}.getOrElse{mapOf("resultStatus" to "SDK_ERROR")}
                    val code=result["resultStatus"]?:""
                    Handler(Looper.getMainLooper()).post{
                        status=if(code=="9000")"支付宝付款完成，正在确认设备状态…" else "支付未完成（$code），可继续支付或刷新订单"
                        refreshWash()
                    }
                }.start()
            }catch(t:Throwable){handleError(t,"获取支付参数失败");busy=false}
        }
    }
    fun createOrderAndPay(sku:PgSku,amount:Double){
        val s=session?:return;val b=bundle?:return
        if(currentWash!=null){status="已有进行中的洗衣，请先完成或等待本次结束";return}
        busy=true;status="正在核对设备与订单…"
        scope.launch{
            try{
                val h=withContext(Dispatchers.IO){PangguaiApi.health(b.goods.goodsId,s.token,context)}
                if(h!=null&&!h.healthy)throw PgException(h.faultDesc.ifBlank{"设备自检异常，暂不可下单"})
                if(h?.msgId?.isNotBlank()==true){repeat(5){val ok=withContext(Dispatchers.IO){runCatching{PangguaiApi.machineSync(h.msgId,s.token,context)}.getOrDefault(false)};if(ok)return@repeat;delay(800)}}
                val o=withContext(Dispatchers.IO){PangguaiApi.createOrder(b.goods.goodsId,sku.skuId,s.token,context)}
                val w=PgWashState(s.phone,o.orderNo,o.orderId,b.goods.goodsId,b.goods.name,sku.name,amount,sku.durationMinutes.takeIf{it>0}?:30,0,0,false,false)
                currentWash=w;PangguaiWashStore.save(context,w);busy=false;status="订单已创建，准备付款"
                payOrder(w)
            }catch(t:Throwable){handleError(t,"创建订单失败");busy=false}
        }
    }
    fun chooseSku(sku:PgSku){
        val s=session?:return;val b=bundle?:return
        if(busy)return
        selectedSku=sku;busy=true;status="正在核对所选模式与金额…"
        scope.launch{try{val a=withContext(Dispatchers.IO){PangguaiApi.preview(b.goods.goodsId,sku.skuId,s.token,context)};confirmSku=sku;confirmAmount=a;status=""}catch(t:Throwable){handleError(t,"核对金额失败")}finally{busy=false}}
    }
    fun toggleReminder(){
        val w=currentWash?:return;val next=w.copy(reminder=!w.reminder);currentWash=next;PangguaiWashStore.save(context,next)
        if(next.reminder&&next.expectedEnd>0)PangguaiWashStore.scheduleReminder(context,next.expectedEnd) else PangguaiWashStore.cancelReminder(context)
        status=if(next.reminder)"已开启洗好提醒" else "已关闭洗好提醒"
    }
    LaunchedEffect(currentWash?.orderNo,session?.token){
        while(true){delay(10000);if(currentWash!=null)refreshWash()}
    }
    LaunchedEffect(currentWash?.orderNo){
        while(currentWash!=null){nowTick=System.currentTimeMillis();delay(1000)}
    }
    LaunchedEffect(countdown){if(countdown>0){delay(1000);countdown-=1}}
    LaunchedEffect(session?.phone){loadFavorites(session)}
    val qrLauncher=rememberQrScanLauncher{text->input=text.trim();resolveAndQuery()}

    Column(Modifier.fillMaxSize().background(Color.Transparent).statusBarsPadding().navigationBarsPadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("‹ 返回")}
            Text("胖乖生活",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=18.sp)
            if(session!=null)TextButton(onClick={session?.let{loadFavorites(it)}},enabled=!busy){Text("刷新")}
        }
        if(status.isNotBlank())Text(status,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=3.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.primary,maxLines=4)
        if(session==null){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Spacer(Modifier.height(8.dp))
                Text("胖乖生活登录",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                Text("使用手机号 + 短信验证码登录。首次可能需要手动完成阿里云滑块验证。本页仅查询设备状态，不代下单、不代支付。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value=phone,onValueChange={phone=it.filter{c->c.isDigit()}.take(11)},modifier=Modifier.fillMaxWidth(),label={Text("手机号")},singleLine=true,enabled=!busy)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    OutlinedTextField(value=smsCode,onValueChange={smsCode=it.filter{c->c.isDigit()}.take(6)},modifier=Modifier.weight(1f),label={Text("短信验证码")},singleLine=true,enabled=!busy)
                    OutlinedButton(onClick={requestSms()},enabled=!busy&&countdown==0){Text(if(countdown>0)"${countdown}s" else "获取验证码")}
                }
                Button(onClick={doLogin()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy)"处理中…" else "登录胖乖生活")}
                Text("令牌在本机用 Keystore 加密保存；验证码不保存；收藏按手机号隔离。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }else{
            Column(Modifier.fillMaxSize().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                PgSection("账号与设备"){
                    Text("${maskPhone(session!!.phone)} · 已登录",fontSize=13.sp,fontWeight=FontWeight.Medium)
                    Button(onClick={qrLauncher()},enabled=!busy,modifier=Modifier.fillMaxWidth().height(46.dp)){Text("扫码识别设备")}
                    OutlinedTextField(value=input,onValueChange={input=it},modifier=Modifier.fillMaxWidth(),label={Text("粘贴设备二维码链接或设备码")},minLines=1,maxLines=3,enabled=!busy)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        listOf("NQT","IMEI","SN","goodsId").forEach{k->FilterChip(selected=keyName==k,onClick={keyName=k},label={Text(k,fontSize=11.sp)},enabled=!busy)}
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Button(onClick={resolveAndQuery()},enabled=!busy,modifier=Modifier.weight(1f)){Text(if(busy)"查询中…" else "查询设备")}
                        OutlinedButton(onClick={pasteFromClipboard()},enabled=!busy,modifier=Modifier.weight(1f)){Text("粘贴")}
                    }
                    Text("支持 h5.qiekj.com / h5user.qiekj.com 设备二维码；手动输入时以上方字段类型为准。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                currentWash?.let{w->
                    PgSection("当前洗衣"){
                        Text(w.name,fontSize=17.sp,fontWeight=FontWeight.Bold)
                        Text("${w.mode} · ¥${String.format(Locale.US,"%.2f",w.amount)}",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if(w.paid)"设备状态：正在运行中" else "设备状态：等待支付确认",fontSize=14.sp,fontWeight=FontWeight.Medium,color=if(w.paid)Color(0xFF15803D) else Color(0xFFB45309))
                        if(w.paid){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Text("${w.name} 预计剩余 ${remainingText(w)} 完成",Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
                                OutlinedButton(onClick={toggleReminder()},enabled=!busy){Text(if(w.reminder)"洗好提醒：已开" else "洗好提醒")}
                            }
                            Text("到点会发通知；洗衣完成并核对后，本页会自动清除本次设备状态。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            OutlinedButton(onClick={refreshWash()},enabled=!busy,modifier=Modifier.weight(1f)){Text("刷新订单/设备状态")}
                            if(!w.paid)Button(onClick={payOrder(w)},enabled=!busy,modifier=Modifier.weight(1f)){Text("继续支付")}
                        }
                    }
                }
                val b=bundle
                if(b!=null){
                    PgSection("当前设备"){
                        Text(b.goods.name,fontSize=17.sp,fontWeight=FontWeight.Bold)
                        Text(listOf(b.goods.categoryCode,b.goods.brandName,b.goods.shopId).filter{it.isNotBlank()}.joinToString(" · ").ifBlank{"胖乖生活设备"},fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(pgStatus(b),fontSize=14.sp,fontWeight=FontWeight.Medium,color=if(pgStatus(b).contains("空闲"))Color(0xFF15803D) else Color(0xFFB45309))
                        val h=b.health
                        if(h!=null)Text(if(h.healthy)"设备自检：正常" else "设备自检：${h.faultDesc.ifBlank{"异常"}}",fontSize=12.sp,color=if(h.healthy)MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFB91C1C))
                        if(b.goods.deviceErrorCode.isNotBlank())Text("设备错误：${b.goods.deviceErrorMsg.ifBlank{b.goods.deviceErrorCode}}",fontSize=12.sp,color=Color(0xFFB91C1C))
                        if(b.goods.announcementContent.isNotBlank())Text("公告：${b.goods.announcementContent}",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        b.lastOrder?.let{o->if(o.orderNo.isNotBlank())Text("上次订单：${o.goodsName} · ${o.orderNo}",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Button(onClick={openOfficial()},enabled=!busy,modifier=Modifier.weight(1f)){Text("支付宝打开")}
                            OutlinedButton(onClick={favoriteCurrent()},enabled=!busy,modifier=Modifier.weight(1f)){Text("收藏")}
                        }
                        Text("可直接选择模式并调起支付宝付款；设备状态和订单状态会持续查询。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if(b.skus.isNotEmpty())PgSection("选择洗衣模式"){
                        val usable=pgStatus(b).startsWith("设备空闲")&&currentWash==null
                        b.skus.forEach{s->
                            val selected=selectedSku?.skuId==s.skuId
                            Row(Modifier.fillMaxWidth().padding(vertical=2.dp).clickable(enabled=!busy&&usable){selectedSku=s},verticalAlignment=Alignment.CenterVertically){
                                RadioButton(selected=selected,onClick={selectedSku=s},enabled=!busy&&usable)
                                Column(Modifier.weight(1f)){Text(s.name,fontSize=13.sp,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal);if(s.durationMinutes>0)Text("约 ${s.durationMinutes} 分钟",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                                Text(if(s.price.isBlank())"" else "¥${s.price}",fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
                            }
                        }
                        if(currentWash!=null)Text("当前有进行中的洗衣，完成后才能为下一台设备下单。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else if(selectedSku!=null)Button(onClick={chooseSku(selectedSku!!)},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("确认下单并支付")}
                    }
                    if(b.attachments.isNotEmpty())PgSection("附加项"){
                        b.attachments.forEach{a->Column(Modifier.fillMaxWidth().padding(vertical=2.dp)){Text(a.name,fontSize=13.sp);if(a.description.isNotBlank())Text(a.description,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
                    }
                    if(b.reserves.isNotEmpty())PgSection("可预约服务"){
                        b.reserves.forEach{r->Column(Modifier.fillMaxWidth().padding(vertical=2.dp)){Text(r.functionName,fontSize=13.sp);if(r.functionDescribe.isNotBlank())Text(r.functionDescribe,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
                    }
                }
                if(favorites.isNotEmpty())PgSection("收藏设备（${favorites.size}）"){
                    favorites.forEach{f->Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={queryFavorite(f)},enabled=!busy,modifier=Modifier.weight(1f)){Text(f.name.ifBlank{"设备 ${f.value}"},fontSize=12.sp)}
                        TextButton(onClick={removeFavorite(f)},enabled=!busy){Text("删除",fontSize=12.sp,color=Color(0xFFB91C1C))}
                    }}
                }
                OutlinedButton(onClick={logout()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("退出登录")}
                Spacer(Modifier.height(16.dp))
            }
        }
    }
    val cs=confirmSku;val ca=confirmAmount
    if(cs!=null&&ca!=null){
        AlertDialog(onDismissRequest={if(!busy){confirmSku=null;confirmAmount=null}},title={Text("确认本次洗衣")},text={Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text("设备：${bundle?.goods?.name.orEmpty()}")
            Text("模式：${cs.name}")
            Text("本次应付：¥${String.format(Locale.US,"%.2f",ca)}",fontWeight=FontWeight.Bold)
            Text("确认后将创建订单并直接打开支付宝付款。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }},confirmButton={TextButton(enabled=!busy,onClick={val sku=cs;val amount=ca;confirmSku=null;confirmAmount=null;createOrderAndPay(sku,amount)}){Text("确认下单并支付")}},dismissButton={TextButton(enabled=!busy,onClick={confirmSku=null;confirmAmount=null}){Text("取消")}})
    }
    if(showCaptcha){
        PangguaiCaptchaDialog(onDismiss={showCaptcha=false;if(busy){busy=false;status="已取消安全验证"}},onVerify={p->verifyCaptcha(p)})
    }
}

private fun maskPhone(p:String)=if(p.length==11) p.take(3)+"****"+p.takeLast(4) else "已登录"
private fun pgStatus(b:PgBundle):String{
    val g=b.goods
    if(g.deviceErrorCode.isNotBlank())return "设备异常"
    if(b.health!=null&&!b.health.healthy)return "设备暂不可用：${b.health.faultDesc.ifBlank{"自检异常"}}"
    return when(g.soldState){1->"设备空闲";2->"设备使用中";else->"状态待确认"}
}
@Composable private fun PgSection(title:String,content:@Composable ColumnScope.()->Unit){
    Surface(shape=RoundedCornerShape(18.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Text(title,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
            content()
        }
    }
}
