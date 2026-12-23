package edu.hbpu.hub

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HuiXinActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        setContent{
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF4F6FD8),background=Color(0xFFF7F9FD),surface=Color.White)){
                HuiXinScreen(onBack={finish()})
            }
        }
    }
}

private fun hxFmt(ms:Long)=SimpleDateFormat("MM-dd HH:mm",Locale.CHINA).format(Date(ms))

@Composable private fun HuiXinScreen(onBack:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var session by remember{mutableStateOf(HuiXinStore.loadSession(context))}
    var username by remember{mutableStateOf(session?.username.orEmpty())}
    var password by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var room by remember{mutableStateOf<HxRoom?>(null)}
    var reading by remember{mutableStateOf<HxReading?>(null)}
    var history by remember{mutableStateOf<List<HxReading>>(emptyList())}
    var alertEnabled by remember{mutableStateOf(false)}
    var thresholdText by remember{mutableStateOf("10")}
    var loadedSno by remember{mutableStateOf<String?>(null)}
    var showPicker by remember{mutableStateOf(false)}
    var pickerLevel by remember{mutableStateOf(0)}
    var pickerOptions by remember{mutableStateOf<List<HxOption>>(emptyList())}
    var pickerBusy by remember{mutableStateOf(false)}
    var pickerStatus by remember{mutableStateOf("")}
    var selectedCampus by remember{mutableStateOf<HxOption?>(null)}
    var selectedBuilding by remember{mutableStateOf<HxOption?>(null)}
    var manualCampus by remember{mutableStateOf("")}
    var manualBuilding by remember{mutableStateOf("")}
    var manualRoom by remember{mutableStateOf("")}

    fun saveSession(ns:HxSession){session=ns;HuiXinStore.saveSession(context,ns)}
    fun helperError(t:Throwable,prefix:String){
        if(t is HxException&&t.sessionExpired){HuiXinStore.clearSession(context);session=null;room=null;reading=null;history=emptyList();loadedSno=null;status="登录已失效，请重新登录"}
        else status="$prefix：${t.message?:t.javaClass.simpleName}"
    }
    fun maybeNotify(r:HxReading){
        if(!alertEnabled)return
        val th=thresholdText.toDoubleOrNull()?:return
        if(r.surplusKwh>th)return
        val sno=session?.sno?:return
        if(System.currentTimeMillis()-HuiXinStore.lastAlertAt(context,sno)<12L*3600*1000)return
        val nm=context.getSystemService(NotificationManager::class.java)
        if(Build.VERSION.SDK_INT>=26&&nm.getNotificationChannel("hx_alert")==null){
            nm.createNotificationChannel(NotificationChannel("hx_alert","慧新易校电费提醒",NotificationManager.IMPORTANCE_HIGH))
        }
        val pi=PendingIntent.getActivity(context,0x4858,Intent(context,HuiXinActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text="剩余 ${String.format(Locale.US,"%.2f",r.surplusKwh)} 度，低于设定的 ${String.format(Locale.US,"%.1f",th)} 度"
        NotificationManagerCompat.from(context).notify(0x4858,NotificationCompat.Builder(context,"hx_alert").setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("慧新易校 · 电费余额偏低").setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true).build())
        HuiXinStore.markAlert(context,sno)
    }
    fun syncAll(){
        val s0=session?:return
        scope.launch{
            busy=true;status="正在同步慧新易校…"
            try{
                var s=s0
                var r=room
                if(r==null){
                    val (found,ns)=withContext(Dispatchers.IO){HuiXinApi.discoverRoom(s)};s=ns;saveSession(s)
                    if(found!=null){room=found;r=found;HuiXinStore.saveRoom(context,found)}
                }
                if(r==null){status="请选择宿舍房间";return@launch}
                val q=withContext(Dispatchers.IO){HuiXinApi.query(s,r)};saveSession(q.session)
                reading=q.reading;history=HuiXinStore.appendHistory(context,s.sno,q.reading);status="";maybeNotify(q.reading)
            }catch(t:Throwable){helperError(t,"读取失败")}finally{busy=false}
        }
    }
    fun queryNow(){
        val s=session;val r=room
        if(s==null||r==null){status="请先登录并选择宿舍";return}
        busy=true;status="正在查询电费…"
        scope.launch{
            try{
                val q=withContext(Dispatchers.IO){HuiXinApi.query(s,r)};saveSession(q.session)
                reading=q.reading;history=HuiXinStore.appendHistory(context,s.sno,q.reading);status="";maybeNotify(q.reading)
            }catch(t:Throwable){helperError(t,"查询失败")}finally{busy=false}
        }
    }
    fun loadOptions(s:HxSession,level:Int,campus:HxOption?,building:HxOption?){
        pickerBusy=true;pickerStatus=""
        scope.launch{
            try{
                val res=withContext(Dispatchers.IO){HuiXinApi.select(s,level,campus?.value,building?.value)}
                saveSession(res.session);pickerLevel=level;pickerOptions=res.options
                if(res.options.isEmpty())pickerStatus="没有可选项，可尝试手填参数"
            }catch(t:Throwable){pickerStatus=t.message?:"读取失败"}
            finally{pickerBusy=false}
        }
    }
    fun openPicker(s:HxSession?=session,level:Int=0,campus:HxOption?=selectedCampus,building:HxOption?=selectedBuilding){
        if(s==null)return
        showPicker=true;pickerLevel=level;pickerOptions=emptyList();pickerStatus="";selectedCampus=campus;selectedBuilding=building
        loadOptions(s,level,campus,building)
    }
    fun autoDetect(){
        val s=session?:return
        busy=true;status="正在识别当前宿舍…"
        scope.launch{
            try{
                val (r,ns)=withContext(Dispatchers.IO){HuiXinApi.discoverRoom(s)};saveSession(ns)
                if(r!=null){
                    room=r;HuiXinStore.saveRoom(context,r)
                    val q=withContext(Dispatchers.IO){HuiXinApi.query(ns,r)};saveSession(q.session)
                    reading=q.reading;history=HuiXinStore.appendHistory(context,ns.sno,q.reading);status="";maybeNotify(q.reading)
                }else{
                    status="未识别到已绑定宿舍，请选择宿舍房间";openPicker(s,0,null,null)
                }
            }catch(t:Throwable){helperError(t,"识别失败")}finally{busy=false}
        }
    }
    fun choose(o:HxOption){
        val s=session?:return
        when(pickerLevel){
            0->{selectedCampus=o;loadOptions(s,1,o,null)}
            1->{selectedBuilding=o;loadOptions(s,2,selectedCampus,o)}
            else->{
                val c=selectedCampus?:return;val b=selectedBuilding?:return
                val r=HxRoom("221",c.value,c.name,b.value,b.name,o.value,o.name,0.55,s.sno)
                room=r;HuiXinStore.saveRoom(context,r);showPicker=false;queryNow()
            }
        }
    }
    fun useManual(){
        val s=session?:return
        val c=manualCampus.trim();val b=manualBuilding.trim();val rm=manualRoom.trim()
        if(c.isEmpty()||b.isEmpty()||rm.isEmpty()){pickerStatus="请填写校区、楼栋、房间编号";return}
        val r=HxRoom("221",c,c,b,b,rm,rm,0.55,s.sno);room=r;HuiXinStore.saveRoom(context,r);showPicker=false;queryNow()
    }
    fun doLogin(){
        val u=username.trim();if(u.isEmpty()||password.isEmpty()){status="请输入学号和密码";return}
        busy=true;status="正在登录慧新易校…"
        scope.launch{
            try{
                val s=withContext(Dispatchers.IO){HuiXinApi.login(u,password)}
                if(!HuiXinStore.saveSession(context,s)){status="登录成功但保存会话失败";busy=false;return@launch}
                session=s;username=s.username;password="";reading=null;history=emptyList();room=HuiXinStore.loadRoom(context,s.sno)
                alertEnabled=HuiXinStore.alertEnabled(context,s.sno);thresholdText=String.format(Locale.US,"%.1f",HuiXinStore.alertThreshold(context,s.sno))
                loadedSno=null;busy=false;status=""
            }catch(t:Throwable){busy=false;helperError(t,"登录失败")}
        }
    }
    fun logout(){
        HuiXinStore.clearSession(context);session=null;room=null;reading=null;history=emptyList();loadedSno=null;password="";status="已退出登录"
    }
    fun openOfficial(){
        runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://ecard.hbpu.edu.cn/charge-app/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.onFailure{status="未找到可用浏览器"}
    }
    fun openPickerSafe(){
        val s=session
        if(s==null){status="请先登录";return}
        openPicker(s,0,null,null)
    }

    LaunchedEffect(session?.sno){
        val s=session
        if(s!=null&&loadedSno!=s.sno){
            val r=HuiXinStore.loadRoom(context,s.sno);room=r
            history=HuiXinStore.history(context,s.sno)
            alertEnabled=HuiXinStore.alertEnabled(context,s.sno)
            thresholdText=String.format(Locale.US,"%.1f",HuiXinStore.alertThreshold(context,s.sno))
            loadedSno=s.sno;syncAll()
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFFF7F9FD)).statusBarsPadding().navigationBarsPadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("‹ 返回")}
            Text("慧新易校",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=18.sp)
            if(session!=null)TextButton(onClick={syncAll()},enabled=!busy){Text("刷新")}
        }
        if(status.isNotBlank())Text(status,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=3.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.primary,maxLines=3)
        if(session==null){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Spacer(Modifier.height(8.dp))
                Text("慧新易校登录",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                Text("账号一般为学号，密码一般为身份证后六位；由学校慧新e校系统校验，无需验证码。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value=username,onValueChange={username=it},modifier=Modifier.fillMaxWidth(),label={Text("学号")},singleLine=true,enabled=!busy)
                OutlinedTextField(value=password,onValueChange={password=it},modifier=Modifier.fillMaxWidth(),label={Text("密码")},singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=!busy)
                Button(onClick={doLogin()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy)"正在登录…" else "登录慧新易校")}
                Text("令牌在本机加密保存；电费接口直连 ecard.hbpu.edu.cn，不经过第三方服务器。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }else{
            Column(Modifier.fillMaxSize().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                HxSection("宿舍与账号"){
                    val s=session!!
                    Text("${s.name.ifBlank{"同学"}} · ${s.sno}",fontSize=13.sp,fontWeight=FontWeight.Medium)
                    val r=room
                    Text(if(r==null)"尚未选择宿舍" else "当前宿舍：${r.campusName} · ${r.buildingName} · ${r.roomName}",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OutlinedButton(onClick={autoDetect()},enabled=!busy,modifier=Modifier.weight(1f)){Text("识别当前宿舍",fontSize=12.sp)}
                        OutlinedButton(onClick={openPickerSafe()},enabled=!busy,modifier=Modifier.weight(1f)){Text("选择宿舍",fontSize=12.sp)}
                    }
                    OutlinedButton(onClick={openOfficial()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("打开官方电费/充值页")}
                }
                HxSection("电费余额"){
                    val r=reading
                    if(r==null)Text("暂无数据，点右上角刷新或选择宿舍后查询。",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    else{
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            HxMetric("剩余电量",String.format(Locale.US,"%.2f 度",r.surplusKwh),Modifier.weight(1f))
                            HxMetric("估算余额",String.format(Locale.US,"¥%.2f",r.balanceRmb),Modifier.weight(1f))
                        }
                        if(r.totalKwh!=null)Text("电表总用电量：${String.format(Locale.US,"%.2f",r.totalKwh)} 度",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("查询时间：${hxFmt(r.timestamp)}${if(room!=null)" · 按 ${String.format(Locale.US,"%.2f",room!!.pricePerKwh)} 元/度估算" else ""}",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        val th=thresholdText.toDoubleOrNull()?:Double.MAX_VALUE
                        if(alertEnabled&&r.surplusKwh<=th)Text("余额偏低：已低于提醒阈值 ${String.format(Locale.US,"%.1f",th)} 度",fontSize=13.sp,fontWeight=FontWeight.Medium,color=Color(0xFFB91C1C))
                        Button(onClick={queryNow()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy)"查询中…" else "刷新电费")}
                    }
                }
                HxSection("低电量提醒"){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("低于阈值时本地通知",Modifier.weight(1f),fontSize=13.sp)
                        Switch(checked=alertEnabled,onCheckedChange={v->alertEnabled=v;HuiXinStore.saveAlert(context,session!!.sno,v,thresholdText.toDoubleOrNull()?:10.0)},enabled=!busy)
                    }
                    OutlinedTextField(value=thresholdText,onValueChange={v->
                        thresholdText=v.filter{c->c.isDigit()||c=='.'||c=='-'}.take(8)
                        thresholdText.toDoubleOrNull()?.let{th->HuiXinStore.saveAlert(context,session!!.sno,alertEnabled,th)}
                    },modifier=Modifier.fillMaxWidth(),label={Text("提醒阈值（度）")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                    Text("提醒在刷新判断后发送，同一账号 12 小时内不重复提醒；未授予系统通知权限时只在本页提示。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HxSection("最近读数（${history.size}）"){
                    if(history.isEmpty())Text("暂无历史读数",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    else history.take(12).forEach{h->Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){Text(String.format(Locale.US,"%.2f 度",h.surplusKwh),fontSize=13.sp);Text(hxFmt(h.timestamp),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                        Text(String.format(Locale.US,"¥%.2f",h.balanceRmb),fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
                    }}
                }
                OutlinedButton(onClick={logout()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("退出登录")}
                Spacer(Modifier.height(16.dp))
            }
        }
    }
    if(showPicker){
        Dialog(onDismissRequest={showPicker=false}){
            Surface(shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth().padding(16.dp)){
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(when(pickerLevel){0->"选择校区";1->"选择楼栋";else->"选择宿舍"},fontSize=17.sp,fontWeight=FontWeight.Bold)
                    if(pickerStatus.isNotBlank())Text(pickerStatus,fontSize=12.sp,color=MaterialTheme.colorScheme.primary,maxLines=3)
                    if(pickerBusy)Text("正在加载…",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.heightIn(max=330.dp).verticalScroll(rememberScrollState())){
                        pickerOptions.forEach{o->TextButton(onClick={choose(o)},modifier=Modifier.fillMaxWidth()){Text("${o.name}",maxLines=2,fontSize=13.sp)}}
                    }
                    if(pickerLevel>0)TextButton(onClick={openPicker(session,0,null,null)}){Text("返回选择校区")}
                    Text("手填参数（备用）",fontSize=12.sp,fontWeight=FontWeight.Medium)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        OutlinedTextField(value=manualCampus,onValueChange={manualCampus=it},modifier=Modifier.weight(1f),label={Text("校区ID",fontSize=10.sp)},singleLine=true)
                        OutlinedTextField(value=manualBuilding,onValueChange={manualBuilding=it},modifier=Modifier.weight(1f),label={Text("楼栋ID",fontSize=10.sp)},singleLine=true)
                        OutlinedTextField(value=manualRoom,onValueChange={manualRoom=it},modifier=Modifier.weight(1f),label={Text("房间ID",fontSize=10.sp)},singleLine=true)
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Button(onClick={useManual()},enabled=!pickerBusy){Text("使用手填")}
                        TextButton(onClick={showPicker=false}){Text("取消")}
                    }
                }
            }
        }
    }
}

@Composable private fun HxSection(title:String,content:@Composable ColumnScope.()->Unit){
    Surface(shape=RoundedCornerShape(18.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(title,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
            content()
        }
    }
}
@Composable private fun HxMetric(label:String,value:String,modifier:Modifier=Modifier){
    Surface(shape=RoundedCornerShape(14.dp),color=Color(0xFFEEF3FF),modifier=modifier){
        Column(Modifier.padding(10.dp)){Text(value,fontSize=16.sp,fontWeight=FontWeight.Bold,color=Color(0xFF3355AA));Text(label,fontSize=11.sp,color=Color(0xFF667699))}
    }
}
