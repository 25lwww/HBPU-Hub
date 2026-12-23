package edu.hbpu.hub

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

class SportWorldActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        setContent{
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF4773D8),background=Color(0xFFF7F9FD),surface=Color.White)){
                SportWorldScreen(onBack={finish()})
            }
        }
    }
}

private fun swFmt(ms:Long):String=SimpleDateFormat("-MM-dd HH:mm",Locale.CHINA).format(Date(ms)).removePrefix("-")
private fun swRecordDate(o:JSONObject):String{
    val raw=o.opt("startTime")?:o.opt("createTime")?:o.opt("beginTime")?:o.opt("date")
    val v=when(raw){is Number->raw.toLong();is String->raw.toLongOrNull();else->null}?:return ""
    return swFmt(if(v<10_000_000_000L)v*1000 else v)
}

@Composable private fun SportWorldScreen(onBack:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var session by remember{mutableStateOf(SportWorldStore.loadSession(context))}
    var client by remember{mutableStateOf(session?.let{SportWorldStore.sessionToClient(context,it)})}
    var account by remember{mutableStateOf(session?.username.orEmpty())}
    var password by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var policy by remember{mutableStateOf<SwPolicy?>(null)}
    var points by remember{mutableStateOf<List<SwPoint>>(emptyList())}
    var records by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var tab by remember{mutableIntStateOf(0)}
    var showCaptcha by remember{mutableStateOf(false)}
    var captchaClient by remember{mutableStateOf<SwClient?>(null)}
    var captchaUuid by remember{mutableStateOf("")}
    var pendingAction by remember{mutableStateOf<(()->Unit)?>(null)}
    var tick by remember{mutableIntStateOf(0)}
    var loadedUid by remember{mutableStateOf<Long?>(null)}

    fun handleError(t:Throwable,prefix:String){
        if(t is SwApiException&&t.sessionExpired){
            SportWorldStore.clearSession(context);session=null;client=null;policy=null;points=emptyList();records=emptyList();loadedUid=null
            status="登录已失效，请重新登录"
        }else status="$prefix：${t.message?:t.javaClass.simpleName}"
    }
    fun parseRecords(j:JSONObject?):List<JSONObject>{
        if(j==null)return emptyList()
        val d=j.opt("data")
        val arr=when(d){is JSONArray->d;is JSONObject->d.optJSONArray("records")?:d.optJSONArray("list")?:JSONArray();else->JSONArray()}
        val out=mutableListOf<JSONObject>();for(i in 0 until arr.length()){arr.optJSONObject(i)?.let{out.add(it)}}
        return out
    }
    fun refreshAll(){
        val c=client;val s=session
        if(c==null||s==null)return
        scope.launch{
            busy=true;status="正在读取跑步规则…"
            try{
                val pol=withContext(Dispatchers.IO){c.runModePolicy(1)}
                policy=SwClient.parsePolicy(pol)
                val rec=withContext(Dispatchers.IO){runCatching{c.records()}.getOrNull()}
                records=parseRecords(rec)
                val cached=SportWorldStore.loadPoints(context,s.uid)
                if(cached!=null){val p=SwClient.parsePoints(cached);if(p.isNotEmpty())points=p}
                loadedUid=s.uid;status=""
            }catch(t:Throwable){handleError(t,"读取失败")}finally{busy=false}
        }
    }
    suspend fun ensurePoints():List<SwPoint>{
        val s=session?:throw SwApiException("请先登录运动世界")
        val c=client?:throw SwApiException("请先登录运动世界")
        if(points.isNotEmpty())return points
        SportWorldStore.loadPoints(context,s.uid)?.let{val p=SwClient.parsePoints(it);if(p.isNotEmpty()){points=p;return p}}
        val loc=swCurrentLocation(context)?:throw SwApiException("未能获取当前位置，请到空旷处开启 GPS 后重试")
        val gcj=SportWorldCrypto.wgs84ToGcj02(loc.latitude,loc.longitude)
        val j=withContext(Dispatchers.IO){c.points(gcj.first,gcj.second)}
        SportWorldStore.savePoints(context,s.uid,j)
        val p=SwClient.parsePoints(j)
        if(p.isEmpty())throw SwApiException("没有获取到打卡点，请确认账号已加入学校阳光跑")
        points=p;return p
    }
    fun completeLogin(c:SwClient,uuid:String,payload:Map<String,String>?){
        scope.launch{
            busy=true;status="正在登录运动世界…"
            try{
                val s=withContext(Dispatchers.IO){
                    if(payload!=null)c.geeValidate(account,uuid,payload)
                    val s=c.login(account,password,uuid)
                    if(!SportWorldStore.saveSession(context,s))throw SwApiException("保存本机会话失败")
                    s
                }
                session=s;client=c;password="";account=s.username;policy=null;points=emptyList();records=emptyList();loadedUid=null;status="";busy=false
            }catch(t:Throwable){busy=false;handleError(t,"登录失败")}
        }
    }
    fun doLogin(){
        val u=account.trim()
        if(u.isEmpty()||password.isEmpty()){status="请输入运动世界账号和密码";return}
        busy=true;status="正在检查登录环境…"
        val c=SwClient(SportWorldStore.androidDevice(context));val uuid=UUID.randomUUID().toString()
        scope.launch{
            try{
                val white=withContext(Dispatchers.IO){c.checkGeeUse(u,uuid)}
                if(white){busy=false;completeLogin(c,uuid,null)}
                else{captchaClient=c;captchaUuid=uuid;busy=false;status="请完成登录滑块验证";showCaptcha=true}
            }catch(t:Throwable){busy=false;handleError(t,"登录失败")}
        }
    }
    fun logout(){
        val run=SportWorldRunTracker.state
        if(run?.active==true){status="请先结束当前跑步";return}
        val c=client
        busy=true;status="正在退出登录…"
        scope.launch{
            withContext(Dispatchers.IO){runCatching{c?.logout()}}
            SportWorldStore.clearSession(context);session=null;client=null;policy=null;points=emptyList();records=emptyList();SportWorldRunTracker.state=null;loadedUid=null;password="";status="已退出登录";busy=false
        }
    }
    fun requiredPermissions():Array<String>{
        val list=mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        if(Build.VERSION.SDK_INT>=29)list.add(Manifest.permission.ACTIVITY_RECOGNITION)
        return list.filter{ContextCompat.checkSelfPermission(context,it)!=PackageManager.PERMISSION_GRANTED}.toTypedArray()
    }
    val permLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val remain=requiredPermissions()
        if(remain.isEmpty()){val a=pendingAction;pendingAction=null;a?.invoke()}
        else{pendingAction=null;status="需要定位与计步权限才能记录真实跑步"}
    }
    fun ensurePermissions(action:()->Unit){
        val missing=requiredPermissions()
        if(missing.isEmpty())action() else{pendingAction=action;permLauncher.launch(missing)}
    }
    fun syncPoints(){
        val c=client;val s=session
        if(c==null||s==null){status="请先登录运动世界";return}
        ensurePermissions{
            scope.launch{
                busy=true;status="正在定位并读取打卡点…"
                try{
                    val loc=swCurrentLocation(context)?:throw SwApiException("未能获取当前位置，请开启系统 GPS")
                    val gcj=SportWorldCrypto.wgs84ToGcj02(loc.latitude,loc.longitude)
                    val j=withContext(Dispatchers.IO){c.points(gcj.first,gcj.second)}
                    SportWorldStore.savePoints(context,s.uid,j)
                    val p=SwClient.parsePoints(j)
                    points=p;status="已同步 ${p.size} 个打卡点"
                }catch(t:Throwable){handleError(t,"同步打卡点失败")}finally{busy=false}
            }
        }
    }
    fun startRun(){
        val s=session;if(s==null){status="请先登录运动世界";return}
        val st=SportWorldRunTracker.state
        if(st!=null&&!st.active&&st.points.isNotEmpty()){status="请先上传或丢弃上一次跑步";return}
        ensurePermissions{
            scope.launch{
                busy=true;status="正在准备跑步…"
                try{
                    ensurePoints()
                    SportWorldRunTracker.state=null
                    SportWorldRunService.start(context)
                    status="跑步已开始，请保持 GPS 与计步权限"
                }catch(t:Throwable){handleError(t,"开始跑步失败")}finally{busy=false}
            }
        }
    }
    fun uploadRun(){
        val c=client;val s=session;val st=SportWorldRunTracker.state
        if(c==null||s==null||st==null||st.active){status="没有可上传的跑步记录";return}
        if(points.isEmpty()){status="请先同步打卡点后再上传";return}
        busy=true;status="正在生成并上传运动世界记录…"
        scope.launch{
            try{
                val res=withContext(Dispatchers.IO){
                    val off=c.gmtOffsetMs()
                    val built=SportWorldUpload.build(st,points,s.uid,s.unid.toIntOrNull()?:0,s.weight,off)
                    SportWorldUpload.upload(c,built,s.uid)
                }
                SportWorldRunTracker.state=null
                val rec=withContext(Dispatchers.IO){runCatching{c.records()}.getOrNull()}
                records=parseRecords(rec)
                status=res.message
            }catch(t:Throwable){handleError(t,"上传失败")}finally{busy=false}
        }
    }
    fun discardRun(){SportWorldRunTracker.state=null;status="已丢弃本次跑步记录"}

    LaunchedEffect(Unit){while(true){delay(1000);tick++}}
    LaunchedEffect(session?.uid){if(session!=null&&client!=null&&loadedUid!=session?.uid)refreshAll()}
    val run=SportWorldRunTracker.state
    val passed=if(run!=null)swPassedCount(points,run.points) else 0

    Column(Modifier.fillMaxSize().background(Color(0xFFF7F9FD)).statusBarsPadding().navigationBarsPadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("‹ 返回")}
            Text("运动世界",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=18.sp)
            if(session!=null)TextButton(onClick={refreshAll()},enabled=!busy){Text("刷新")}
        }
        if(status.isNotBlank())Text(status,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=3.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.primary,maxLines=3)
        if(session==null){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Spacer(Modifier.height(8.dp))
                Text("运动世界登录",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                Text("使用运动世界校园账号登录。登录会按本机机型建立设备会话；如官方 App 在线可能顶号，换设备登录可能触发 1 小时登录限制。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value=account,onValueChange={account=it},modifier=Modifier.fillMaxWidth(),label={Text("账号")},singleLine=true,enabled=!busy)
                OutlinedTextField(value=password,onValueChange={password=it},modifier=Modifier.fillMaxWidth(),label={Text("密码")},singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=!busy)
                Button(onClick={doLogin()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy)"正在登录…" else "登录运动世界")}
                Text("登录成功后会在本机加密保存会话；退出登录会同时通知服务端退出。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }else{
            val tabs=listOf("跑步","记录")
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                tabs.forEachIndexed{i,t->FilterChip(selected=tab==i,onClick={tab=i},label={Text(t)},enabled=!busy)}
            }
            Column(Modifier.fillMaxSize().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                if(tab==0){
                    SportSection("跑步规则"){
                        val p=policy
                        if(p==null)Text("正在读取跑步规则…",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else{
                            Text(if(p.open)"阳光跑已开放" else "当前不可跑${if(p.closeMsg.isNotBlank())"：${p.closeMsg}" else ""}",fontSize=13.sp,fontWeight=FontWeight.Medium)
                            if(p.dayGoal>0)Text("每日目标：${String.format(Locale.US,"%.0f",p.dayGoal)}",fontSize=12.sp)
                            if(p.minM>0||p.maxM>0)Text("距离范围：${p.minM}–${p.maxM} 米",fontSize=12.sp)
                            if(p.speedTop>0||p.speedBottom>0)Text("速度限制：${String.format(Locale.US,"%.1f",p.speedBottom)}–${String.format(Locale.US,"%.1f",p.speedTop)}",fontSize=12.sp)
                            if(p.validTime.isNotEmpty())Text("有效时间：${p.validTime.joinToString("、")}",fontSize=12.sp)
                            if(p.runAreas.isNotEmpty())Text("运行区域：${p.runAreas.joinToString("、")}",fontSize=12.sp)
                            if(p.face)Text("该学校启用人脸抽查，请按官方要求完成核验。",fontSize=12.sp,color=Color(0xFFB45309))
                        }
                    }
                    SportSection("打卡点（${passed}/${points.size}）"){
                        if(points.isEmpty()){
                            Text("尚未同步打卡点。开始跑步前会按当前位置自动同步。",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }else{
                            points.forEachIndexed{i,p->
                                Row(Modifier.fillMaxWidth().padding(vertical=2.dp),verticalAlignment=Alignment.CenterVertically){
                                    Text(if(i<passed)"✓" else "${i+1}",Modifier.width(26.dp),color=if(i<passed)Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,fontSize=13.sp)
                                    Text(p.name.ifBlank{"打卡点 ${i+1}"},Modifier.weight(1f),fontSize=13.sp)
                                    Text("${p.radius.roundToInt()}m",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if(!busy)TextButton(onClick={syncPoints()}){Text("重新定位并同步打卡点")}
                    }
                    SportSection("本次跑步"){
                        if(run==null){
                            Text("真实 GPS + 硬件计步；不生成模拟轨迹。请按顺序跑过全部打卡点后结束上传。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                Button(onClick={startRun()},enabled=!busy,modifier=Modifier.weight(1f)){Text("开始跑步")}
                                OutlinedButton(onClick={syncPoints()},enabled=!busy,modifier=Modifier.weight(1f)){Text("同步点位")}
                            }
                        }else{
                            val km=run.distance/1000.0;val sec=run.elapsedMs/1000
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                MetricBox("距离",String.format(Locale.US,"%.2f km",km),Modifier.weight(1f))
                                MetricBox("时间",String.format(Locale.US,"%02d:%02d",sec/60,sec%60),Modifier.weight(1f))
                                MetricBox("步数",run.steps.toString(),Modifier.weight(1f))
                            }
                            Text("打卡点进度：$passed/${points.size}${if(!run.stepAvailable)" · 计步传感器不可用" else ""}",fontSize=13.sp)
                            val next=points.getOrNull(passed)
                            if(next!=null&&run.lastLat!=null&&run.lastLng!=null){
                                val d=SportWorldCrypto.haversineMeters(run.lastLat,run.lastLng,next.lat,next.lng)
                                Text("下一打卡点：${if(next.name.isBlank())"打卡点" else next.name} · 约 ${d.roundToInt()} 米",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if(run.active){
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    if(run.paused)Button(onClick={SportWorldRunService.resume(context)},modifier=Modifier.weight(1f)){Text("继续")}
                                    else OutlinedButton(onClick={SportWorldRunService.pause(context)},modifier=Modifier.weight(1f)){Text("暂停")}
                                    Button(onClick={SportWorldRunService.finish(context)},modifier=Modifier.weight(1f)){Text("结束跑步")}
                                }
                                Text(if(run.paused)"已暂停" else "跑步中，可切到后台；服务通知会持续显示",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }else{
                                Text("已结束，待上传",fontSize=13.sp,fontWeight=FontWeight.Medium)
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    Button(onClick={uploadRun()},enabled=!busy,modifier=Modifier.weight(1f)){Text("上传到运动世界")}
                                    OutlinedButton(onClick={discardRun()},enabled=!busy,modifier=Modifier.weight(1f)){Text("丢弃")}
                                }
                            }
                        }
                    }
                    SportSection("账号与设备"){
                        val s=session
                        if(s!=null){Text("${s.name.ifBlank{s.username}} · uid ${s.uid}",fontSize=13.sp);Text("设备：${SportWorldStore.androidDevice(context).deviceName} · ${SportWorldStore.androidDevice(context).osVersion}",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                        OutlinedButton(onClick={logout()},enabled=!busy&&run?.active!=true,modifier=Modifier.fillMaxWidth()){Text("退出登录")}
                    }
                }else{
                    SportSection("最近跑步记录（${records.size}）"){
                        if(records.isEmpty())Text("暂无记录",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else records.forEach{o->
                            val dis=o.optDouble("totalDis",o.optDouble("distance",0.0));val time=o.optDouble("totalTime",0.0)
                            Column(Modifier.fillMaxWidth().padding(vertical=4.dp)){
                                Text("${String.format(Locale.US,"%.2f",dis/1000.0)} km · ${time.toInt()/60} 分 ${time.toInt()%60} 秒",fontSize=13.sp,fontWeight=FontWeight.Medium)
                                Text(if(swRecordDate(o).isBlank())"记录编号 ${o.opt("rrid")?.toString().orEmpty()}" else swRecordDate(o),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
    if(showCaptcha){
        SportWorldCaptchaDialog(onDismiss={showCaptcha=false;status=""},onPayload={payload->
            showCaptcha=false
            val c=captchaClient;val u=captchaUuid
            if(c!=null)completeLogin(c,u,payload)
        })
    }
}

@Composable private fun SportSection(title:String,content:@Composable ColumnScope.()->Unit){
    Surface(shape=RoundedCornerShape(18.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(title,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
            content()
        }
    }
}
@Composable private fun MetricBox(label:String,value:String,modifier:Modifier=Modifier){
    Surface(shape=RoundedCornerShape(14.dp),color=Color(0xFFEEF3FF),modifier=modifier){
        Column(Modifier.padding(10.dp)){Text(value,fontSize=16.sp,fontWeight=FontWeight.Bold,color=Color(0xFF3355AA));Text(label,fontSize=11.sp,color=Color(0xFF667699))}
    }
}
private fun swPassedCount(points:List<SwPoint>,run:List<SwTrackPoint>):Int{
    var idx=0
    for(p in run){
        while(idx<points.size){val c=points[idx];val d=SportWorldCrypto.haversineMeters(p.lat,p.lng,c.lat,c.lng);if(d<=max(30.0,c.radius))idx++ else break}
    }
    return idx
}
private suspend fun swCurrentLocation(context:Context):Location?{
    val lm=context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers=listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER).filter{runCatching{lm.isProviderEnabled(it)}.getOrDefault(false)}
    val last=providers.mapNotNull{runCatching{lm.getLastKnownLocation(it)}.getOrNull()}.maxByOrNull{it.time}
    if(providers.isEmpty())return last
    return suspendCancellableCoroutine{cont->
        var finished=false;val handler=Handler(Looper.getMainLooper());val listeners=mutableListOf<Pair<String,LocationListener>>()
        fun finish(loc:Location?){if(finished)return;finished=true;listeners.forEach{runCatching{lm.removeUpdates(it.second)}};handler.removeCallbacksAndMessages(null);if(cont.isActive)cont.resume(loc?:last)}
        handler.postDelayed({finish(null)},9000)
        for(p in providers){val l=object:LocationListener{override fun onLocationChanged(loc:Location){if(!finished)finish(loc)};override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){};override fun onProviderEnabled(provider:String){};override fun onProviderDisabled(provider:String){}}
            listeners.add(p to l);runCatching{lm.requestLocationUpdates(p,0L,0f,l,Looper.getMainLooper())}}
        cont.invokeOnCancellation{finish(null)}
    }
}
