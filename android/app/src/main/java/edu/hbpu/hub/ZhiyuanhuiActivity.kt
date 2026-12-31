package edu.hbpu.hub

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import edu.hbpu.hub.ZhiyuanhuiApi.Activity as ZyhActivity
import edu.hbpu.hub.ZhiyuanhuiApi.Record as ZyhRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class ZhiyuanhuiActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent{
            val dark=when(PlanStore.load(applicationContext).theme){1->true;2->false;else->isSystemInDarkTheme()}
            val scheme=(if(dark)darkColorScheme(primary=Color(0xFF8FC2FF),secondary=Color(0xFFB6C3E0),background=Color(0xFF0D1726),surface=Color(0xFF1B2B42),onBackground=Color(0xFFEAF3FF),onSurface=Color(0xFFEAF3FF),error=Color(0xFFFF8A8A))
                else lightColorScheme(primary=Color(0xFF2F7BFF),secondary=Color(0xFF6483DC),background=Color(0xFFF4FAFF),surface=Color(0xFFFDFEFF),onBackground=Color(0xFF17324D),onSurface=Color(0xFF17324D))).hubSurfaces(dark)
            MaterialTheme(colorScheme=scheme){
                HubInteractionFeedback{ZhiyuanhuiScreen(onBack={finish()})}
            }
        }
    }
}

private val zyhTimeFmt=SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA)
private val zyhMonthFmt=SimpleDateFormat("yyyy-MM",Locale.CHINA)
private val zyhDayFmt=SimpleDateFormat("MM-dd HH:mm",Locale.CHINA)
private fun zyhFormat(ms:Long?):String=ms?.let{zyhTimeFmt.format(Date(it))}?:"时间未知"
private fun zyhMonth(ms:Long?):String=ms?.let{zyhMonthFmt.format(Date(it))}?:"未知月份"
private fun zyhDay(ms:Long?):String=ms?.let{zyhDayFmt.format(Date(it))}?:"日期未知"

private fun maskName(s:String,fallback:String=""):String{val t=if(s.isNotBlank()&&s.any{it!='*'})s.trim()else fallback.trim();return if(t.isEmpty())"志愿汇用户" else t.take(1)+"*".repeat((t.length-1).coerceAtLeast(0))}
private val previewProfile=ZhiyuanhuiApi.Profile("江夏学子","预览账号","138****0000","福建 福州",12.5,8.0,4.5,0.0,120.0,"1000+")
private fun previewNearby():List<ZyhActivity>{
    val now=System.currentTimeMillis()
    return listOf(
        ZyhActivity("p1","校园清洁志愿服务","校团委","图书馆广场",now+3600_000,now+3*3600_000,2.0,"可报名"),
        ZyhActivity("p2","图书馆整理志愿活动","校青协","图书馆一楼",now+24*3600_000,now+26*3600_000,2.0,"可报名"),
        ZyhActivity("p3","社区公益宣传","青年志愿者协会","桂花广场",now+48*3600_000,now+50*3600_000,2.0,"可报名")
    )
}
private fun previewSignups():List<ZyhActivity>{
    val now=System.currentTimeMillis()
    return listOf(
        ZyhActivity("s1","校园文明引导","校青协","校门广场",now+30*60_000,now+2*3600_000,1.5,"已报名"),
        ZyhActivity("s2","实验室安全宣传","学院青协","教学楼A",now+24*3600_000,now+25*3600_000,1.0,"已报名")
    )
}
private fun previewRecords():List<ZyhRecord>{
    val now=System.currentTimeMillis()
    return listOf(
        ZyhRecord("r1","迎新志愿服务","校青协",4.0,now-20*24*3600_000),
        ZyhRecord("r2","图书馆整理","校青协",2.5,now-50*24*3600_000),
        ZyhRecord("r3","社区清洁","院青协",2.0,now-80*24*3600_000)
    )
}

@Composable private fun ZhiyuanhuiScreen(onBack:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var session by remember{mutableStateOf(ZhiyuanhuiStore.load(context))}
    var preview by remember{mutableStateOf(false)}
    var tab by remember{mutableIntStateOf(0)}
    var account by remember{mutableStateOf(session?.username.orEmpty())}
    var password by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var profile by remember{mutableStateOf<ZhiyuanhuiApi.Profile?>(null)}
    var signState by remember{mutableStateOf<ZhiyuanhuiApi.SignState?>(null)}
    var signActivity by remember{mutableStateOf<ZhiyuanhuiApi.SignActivity?>(null)}
    var nearby by remember{mutableStateOf(emptyList<ZyhActivity>())}
    var signups by remember{mutableStateOf(emptyList<ZyhActivity>())}
    var records by remember{mutableStateOf(emptyList<ZyhRecord>())}
    var code by remember{mutableStateOf(session?.let{ZhiyuanhuiStore.signCode(context,it.userId)}.orEmpty())}
    var location by remember{mutableStateOf<Location?>(null)}
    var locationStatus by remember{mutableStateOf("尚未获取当前位置")}
    var loadedOnce by remember{mutableStateOf(false)}

    fun clearUserData(){
        profile=null;signState=null;signActivity=null;nearby=emptyList();signups=emptyList();records=emptyList()
        code="";loadedOnce=false
    }
    fun handleError(e:Throwable,prefix:String="操作失败"){
        if(e is ZhiyuanhuiApi.ApiException&&e.sessionExpired){
            ZhiyuanhuiStore.clear(context);session=null;clearUserData();preview=false
            status="登录已失效，请重新登录"
        }else status="$prefix：${e.message?:e.javaClass.simpleName}"
    }
    suspend fun loadAll(s:ZhiyuanhuiApi.Session){
        var prof:ZhiyuanhuiApi.Profile?=null
        var lastError:Throwable?=null
        for(attempt in 0..2){
            try{prof=withContext(Dispatchers.IO){ZhiyuanhuiApi.profile(s)};break}
            catch(t:Throwable){
                if(t is ZhiyuanhuiApi.ApiException&&t.sessionExpired)throw t
                lastError=t
                if(attempt<2)delay(450L*(attempt+1))
            }
        }
        val loadedProfile=prof?:throw lastError?:ZhiyuanhuiApi.ApiException("加载失败")
        val st=withContext(Dispatchers.IO){runCatching{ZhiyuanhuiApi.signState(s)}.getOrNull()}
        val detail=if(st!=null&&st.operation=="sign_out"&&st.cardActivityId.isNotBlank())
            withContext(Dispatchers.IO){runCatching{ZhiyuanhuiApi.signDetail(s,st.operation,st.cardActivityId,"",0.0,0.0)}.getOrNull()} else null
        val rec=withContext(Dispatchers.IO){runCatching{ZhiyuanhuiApi.myRecords(s)}.getOrElse{emptyList()}}
        val su=withContext(Dispatchers.IO){runCatching{ZhiyuanhuiApi.mySignups(s,null,null)}.getOrElse{emptyList()}}
        profile=loadedProfile;signState=st;signActivity=detail;records=rec;signups=su
        val loc=location
        if(loc!=null){
            val bd=ZhiyuanhuiApi.wgs84ToBd09(loc.latitude,loc.longitude)
            nearby=withContext(Dispatchers.IO){runCatching{ZhiyuanhuiApi.nearbyActivities(s,bd.first,bd.second)}.getOrElse{emptyList()}}
        }
        loadedOnce=true
    }
    fun reloadAll(showMessage:Boolean=true){
        val s=session
        if(s==null||preview)return
        scope.launch{
            busy=true
            if(showMessage)status="正在读取志愿汇数据…"
            try{loadAll(s);if(showMessage)status=""}
            catch(t:Throwable){handleError(t,"加载失败")}
            finally{busy=false}
        }
    }
    fun doLogin(){
        if(account.isBlank()||password.isEmpty()){status="请输入志愿汇账号和密码";return}
        scope.launch{
            busy=true;status="正在登录志愿汇…"
            try{
                val s=withContext(Dispatchers.IO){ZhiyuanhuiApi.login(account,password)}
                if(!ZhiyuanhuiStore.save(context,s)){status="登录成功，但保存本机会话失败，请重试";return@launch}
                session=s;account=s.username;password="";preview=false;clearUserData()
                code=ZhiyuanhuiStore.signCode(context,s.userId)
                reloadAll(false)
                status=""
            }catch(t:Throwable){status="登录失败：${t.message?:t.javaClass.simpleName}"}
            finally{busy=false}
        }
    }
    fun enterPreview(){
        preview=true;session=null;account="";password="";clearUserData()
        profile=previewProfile;nearby=previewNearby();signups=previewSignups();records=previewRecords()
        signState=null;signActivity=null;status="预览模式：下列为示例数据，登录后可查看真实志愿汇数据"
    }
    fun exitPreview(){preview=false;clearUserData();profile=null;status=""}
    fun logout(){
        ZhiyuanhuiStore.clear(context);session=null;preview=false;clearUserData();profile=null;status="已退出登录"
    }
    suspend fun afterLocation(loc:Location){
        location=loc
        locationStatus="已定位：%.5f, %.5f".format(Locale.US,loc.latitude,loc.longitude)
        val s=session
        if(s!=null&&!preview){
            val bd=ZhiyuanhuiApi.wgs84ToBd09(loc.latitude,loc.longitude)
            nearby=withContext(Dispatchers.IO){runCatching{ZhiyuanhuiApi.nearbyActivities(s,bd.first,bd.second)}.getOrElse{emptyList()}}
        }
    }
    fun hasLocPermission():Boolean=ContextCompat.checkSelfPermission(context,Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED||
        ContextCompat.checkSelfPermission(context,Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED
    fun locateNowInternal(){
        scope.launch{
            locationStatus="正在获取当前位置…"
            val loc=runCatching{zyhCurrentLocation(context)}.getOrNull()
            if(loc!=null)afterLocation(loc) else locationStatus="未能获取当前位置，请开启系统定位（GPS）后重试"
        }
    }
    val locationLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){result->
        if(result.values.any{it})locateNowInternal() else locationStatus="需要定位权限才能签到和查看附近活动"
    }
    fun locateNow(){if(hasLocPermission())locateNowInternal() else locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))}
    fun performSign(){
        if(preview){status="预览模式不可签到";return}
        val s=session?:run{status="请先登录志愿汇";return}
        val clean=code.trim().uppercase(Locale.US)
        if(clean.length!=6||clean.any{!it.isLetterOrDigit()}){status="请输入6位活动编码";return}
        val loc=location?:run{status="请先点击「获取当前位置」";return}
        val st=signState
        val op=if(st?.operation=="sign_out")"sign_out" else "sign_in"
        val card=st?.cardActivityId.orEmpty()
        val bd=ZhiyuanhuiApi.wgs84ToBd09(loc.latitude,loc.longitude)
        scope.launch{
            busy=true;status="正在核验活动与位置…"
            try{
                val detail=withContext(Dispatchers.IO){ZhiyuanhuiApi.signDetail(s,op,card,if(op=="sign_in")clean else "",bd.first,bd.second)}
                signActivity=detail
                if(detail.status!=2){status="当前不在可签到或签退时间";return@launch}
                if(detail.faceRequired){status="该活动要求人脸核验，请使用志愿汇官方 App 完成";return@launch}
                if(detail.positions.isEmpty()){status="该活动未配置签到范围";return@launch}
                val nearest=detail.positions.minByOrNull{ZhiyuanhuiApi.distanceMeters(bd.first,bd.second,it.lat,it.lng)}!!
                val dist=ZhiyuanhuiApi.distanceMeters(bd.first,bd.second,nearest.lat,nearest.lng)
                if(dist>nearest.radius){status="距${nearest.address}约 ${dist.roundToInt()} 米，超出 ${nearest.radius.roundToInt()} 米签到范围";return@launch}
                val msg=withContext(Dispatchers.IO){ZhiyuanhuiApi.submitSign(s,op,detail.id,clean,bd.first,bd.second)}
                status="${detail.title}：$msg"
                if(op=="sign_in"){
                    ZhiyuanhuiStore.saveSignCode(context,s.userId,clean)
                    code=clean
                }else{
                    ZhiyuanhuiStore.clearSignCode(context,s.userId)
                    code=""
                }
                val newState=withContext(Dispatchers.IO){runCatching{ZhiyuanhuiApi.signState(s)}.getOrNull()}
                signState=newState
                signActivity=null
                scope.launch{delay(250);reloadAll(false)}
            }catch(t:Throwable){handleError(t,"签到失败")}
            finally{busy=false}
        }
    }
    fun fillSignCodeAndGo(){
        val s=session?:run{status="请先登录志愿汇";return}
        val saved=ZhiyuanhuiStore.signCode(context,s.userId).ifBlank{code}
        if(saved.length!=6){status="未找到当前活动的6位编码，请在打卡页手动输入";tab=1;return}
        code=saved;tab=1;status="已填入6位活动编码，请获取当前位置后签退"
    }
    fun addCalendar(a:ZyhActivity){
        if(a.startMillis==null){status="该活动没有开始时间，暂时不能写入日历";return}
        val intent=Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,a.startMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME,a.endMillis?:a.startMillis+2*3600_000L)
            .putExtra(CalendarContract.Events.TITLE,a.title)
            .putExtra(CalendarContract.Events.DESCRIPTION,listOf(a.dept,a.status).filter{it.isNotBlank()}.joinToString(" · "))
            .putExtra(CalendarContract.Events.EVENT_LOCATION,a.address)
        runCatching{context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
            .onFailure{status="没有找到可用的系统日历"}
    }
    fun addSignCalendar(){
        val d=signActivity?:return
        addCalendar(ZyhActivity(d.id,d.title,"志愿汇",d.address,d.startMillis,d.endMillis,0.0,""))
    }

    LaunchedEffect(session?.userId){
        if(session!=null&&!preview&&!loadedOnce)reloadAll()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("‹ 返回")}
            Text("志愿汇",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=18.sp,color=MaterialTheme.colorScheme.onBackground)
            if(session!=null&&!preview)TextButton(onClick={reloadAll()},enabled=!busy){Text("刷新")}
        }
        if(!status.isBlank()){
            Text(status,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=3.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.primary,maxLines=3)
        }
        if(session==null&&!preview){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Spacer(Modifier.height(8.dp))
                Text("志愿汇登录",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                Text("使用手机号 / 身份证号 / 登录名登录。账号密码只在本机直接请求志愿汇官方接口，不经过任何第三方服务器。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value=account,onValueChange={account=it},modifier=Modifier.fillMaxWidth(),label={Text("账号")},singleLine=true,enabled=!busy)
                OutlinedTextField(value=password,onValueChange={password=it},modifier=Modifier.fillMaxWidth(),label={Text("密码")},singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=!busy)
                Button(onClick={doLogin()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy)"正在登录…" else "登录志愿汇")}
                OutlinedButton(onClick={enterPreview()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("免登录预览")}
                Text("会话令牌经 Android Keystore 加密保存；退出登录会清除本机会话。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        if(preview){
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                Text("预览模式 · 示例数据",Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
                TextButton(onClick={exitPreview()}){Text("退出预览")}
            }
        }
        val tabs=listOf("活动","打卡","工时","我的")
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            tabs.forEachIndexed{i,t->FilterChip(selected=tab==i,onClick={tab=i},label={Text(t)},enabled=!busy)}
        }
        Column(Modifier.fillMaxSize().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            when(tab){
                0->{
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("当前位置：$locationStatus",Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)
                        TextButton(onClick={locateNow()},enabled=!busy&&!preview){Text(if(location==null)"获取当前位置" else "重新定位")}
                        if(preview)TextButton(onClick={nearby=previewNearby();signups=previewSignups()}){Text("刷新示例")}
                    }
                    ZhiyuanhuiSection("当前签到状态"){
                        val st=signState
                        if(st==null)Text("当前没有可签到或签退的活动",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else{
                            val title=signActivity?.title?.takeIf{it.isNotBlank()}
                            Text(if(st.operation=="sign_out")"已签到，待签退${if(title!=null)"：$title" else ""}" else "当前可以签到${if(title!=null)"：$title" else ""}",fontSize=13.sp)
                            if(st.signTime.isNotBlank())Text("签到时间：${st.signTime}",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            if(signActivity!=null&&signActivity?.startMillis!=null)TextButton(onClick={addSignCalendar()}){Text("加入系统日历")}
                            if(st.operation=="sign_out")TextButton(onClick={fillSignCodeAndGo()}){Text("立即签退")}
                        }
                    }
                    ZhiyuanhuiSection("已报名活动（${signups.size}）"){
                        if(signups.isEmpty())Text("暂无已报名活动",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else signups.forEach{a->
                            val active=signState?.operation=="sign_out"&&(a.id==signActivity?.id||a.title==signActivity?.title)
                            ZyhActivityCard(a,onCalendar={addCalendar(a)},onSignOut=if(active){{fillSignCodeAndGo()}} else null)
                        }
                    }
                    ZhiyuanhuiSection("附近活动（${nearby.size}）"){
                        if(nearby.isEmpty())Text("获取当前位置后显示附近志愿活动",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else nearby.forEach{a->
                            val active=signState?.operation=="sign_out"&&(a.id==signActivity?.id||a.title==signActivity?.title)
                            ZyhActivityCard(a,onCalendar={addCalendar(a)},onSignOut=if(active){{fillSignCodeAndGo()}} else null)
                        }
                    }
                    ZhiyuanhuiSection("历史记录（${records.size}）"){
                        if(records.isEmpty())Text("暂无历史记录",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else records.take(20).forEach{r->ZyhRecordCard(r)}
                    }
                }
                1->{
                    if(preview)Text("预览模式不可签到；登录后可输入活动编码并校验定位。",fontSize=13.sp,color=MaterialTheme.colorScheme.primary)
                    ZhiyuanhuiSection("活动编码签到 / 签退"){
                        Text(if(signState?.operation=="sign_out")"当前活动已签到，下一步为签退" else "当前没有进行中的签到，下一步为签到",fontSize=13.sp)
                        OutlinedTextField(value=code,onValueChange={v->val nv=v.filter{it.isLetterOrDigit()}.uppercase(Locale.US).take(6);code=nv;val s=session;if(s!=null&&!preview&&signState?.operation=="sign_out")ZhiyuanhuiStore.saveSignCode(context,s.userId,nv)},modifier=Modifier.fillMaxWidth(),label={Text("6位活动编码")},singleLine=true,enabled=!busy&&!preview)
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text("定位：$locationStatus",Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)
                            TextButton(onClick={locateNow()},enabled=!busy&&!preview){Text("获取当前位置")}
                        }
                        Button(onClick={performSign()},enabled=!busy&&!preview&&code.length==6,modifier=Modifier.fillMaxWidth()){
                            Text(if(signState?.operation=="sign_out")"签退" else "签到")
                        }
                        if(signActivity?.faceRequired==true)Text("该活动要求人脸核验，请使用志愿汇官方 App 完成。",fontSize=12.sp,color=MaterialTheme.colorScheme.error)
                        if(signActivity!=null){
                            val d=signActivity!!
                            Text("当前活动：${d.title}",fontSize=13.sp,fontWeight=FontWeight.Medium)
                            if(d.positions.isNotEmpty()){
                                val loc=location
                                if(loc!=null){
                                    val bd=ZhiyuanhuiApi.wgs84ToBd09(loc.latitude,loc.longitude)
                                    val p=d.positions.minByOrNull{ZhiyuanhuiApi.distanceMeters(bd.first,bd.second,it.lat,it.lng)}!!
                                    val dist=ZhiyuanhuiApi.distanceMeters(bd.first,bd.second,p.lat,p.lng)
                                    Text("最近签到点：${p.address} · 距你约 ${dist.roundToInt()} 米（允许 ${p.radius.roundToInt()} 米）",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }else Text("签到点：${d.positions.first().address} · 获取当前位置后可查看距离",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text("签到/签退要求活动处于可操作时间、手机在围栏范围内；人脸活动请回官方 App。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                2->{
                    val prof=profile
                    ZhiyuanhuiSection("工时与积分"){
                        if(prof==null)Text("登录后读取",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else{
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                MetricBox("累计工时",String.format(Locale.US,"%.1f",prof.hoursTotal),Modifier.weight(1f))
                                MetricBox("信用时数",String.format(Locale.US,"%.1f",prof.hoursSystem),Modifier.weight(1f))
                                MetricBox("荣誉时数",String.format(Locale.US,"%.1f",prof.hoursHistory),Modifier.weight(1f))
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                MetricBox("培训时长",String.format(Locale.US,"%.1f",prof.training),Modifier.weight(1f))
                                MetricBox("公益益币",String.format(Locale.US,"%.0f",prof.points),Modifier.weight(1f))
                                MetricBox("个人排名",prof.ranking.ifBlank{"-"},Modifier.weight(1f))
                            }
                        }
                    }
                    ZhiyuanhuiSection("按月汇总"){
                        val months=records.filter{it.dateMillis!=null}.groupBy{zyhMonth(it.dateMillis)}
                        if(months.isEmpty())Text("暂无按月工时记录",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else months.entries.sortedByDescending{it.key}.forEach{(m,list)->
                            val sum=list.sumOf{it.hours}
                            Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
                                Text(m,Modifier.weight(1f),fontSize=13.sp)
                                Text(String.format(Locale.US,"%.1f 小时 · %d 条",sum,list.size),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    ZhiyuanhuiSection("工时记录"){
                        if(records.isEmpty())Text("暂无工时记录（累计工时以上方资料为准）",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else records.take(30).forEach{r->ZyhRecordCard(r)}
                    }
                }
                else->{
                    ZhiyuanhuiSection("我的志愿汇"){
                        val prof=profile
                        if(prof==null)Text("登录后读取个人资料",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        else{
                            Text(prof.name.ifBlank{"志愿汇用户"},fontSize=17.sp,fontWeight=FontWeight.Bold)
                            if(prof.nickname.isNotBlank())Text("昵称：${prof.nickname}",fontSize=13.sp)
                            if(prof.mobile.isNotBlank())Text("手机：${prof.mobile}",fontSize=13.sp)
                            if(prof.region.isNotBlank())Text("地区：${prof.region}",fontSize=13.sp)
                            Text("累计工时 ${String.format(Locale.US,"%.1f",prof.hoursTotal)} 小时 · 益币 ${String.format(Locale.US,"%.0f",prof.points)}",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if(!preview)OutlinedButton(onClick={logout()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("退出登录")}
                    }
                    ZhiyuanhuiSection("说明"){
                        Text("本页账号直接连接志愿汇官方接口，不经过第三方服务器；登录会顶掉官方 App 当前会话。人脸核验活动请使用官方 App。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable private fun ZhiyuanhuiSection(title:String,content:@Composable ColumnScope.()->Unit){
    Surface(shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(title,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
            content()
        }
    }
}
@Composable private fun MetricBox(label:String,value:String,modifier:Modifier=Modifier){
    Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceVariant,modifier=modifier){
        Column(Modifier.padding(10.dp)){Text(value,fontSize=17.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary);Text(label,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
}
@Composable private fun ZyhActivityCard(a:ZyhActivity,onCalendar:()->Unit,onSignOut:(()->Unit)?=null){
    Column(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(a.title,Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.Medium)
            TextButton(onClick=onCalendar){Text("加入日历",fontSize=12.sp)}
            if(onSignOut!=null)TextButton(onClick=onSignOut){Text("立即签退",fontSize=12.sp)}
        }
        val hoursText=if(a.hours>0.0)String.format(Locale.US,"%.1f 小时",a.hours) else ""
        val meta=listOf(a.dept,a.status,hoursText).filter{it.isNotBlank()}.joinToString(" · ")
        if(meta.isNotBlank())Text(meta,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${zyhFormat(a.startMillis)} 至 ${zyhFormat(a.endMillis)}",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(a.address.isNotBlank())Text(a.address,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun ZyhRecordCard(r:ZyhRecord){
    Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text(r.title,fontSize=13.sp,fontWeight=FontWeight.Medium);Text(listOf(r.dept,zyhDay(r.dateMillis)).filter{it.isNotBlank()}.joinToString(" · "),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        Text(String.format(Locale.US,"%.1f 小时",r.hours),fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
    }
}

private suspend fun zyhCurrentLocation(context:Context):Location?{
    val lm=context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers=listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER).filter{runCatching{lm.isProviderEnabled(it)}.getOrDefault(false)}
    val last=providers.mapNotNull{runCatching{lm.getLastKnownLocation(it)}.getOrNull()}.maxByOrNull{it.time}
    if(providers.isEmpty())return last
    return kotlinx.coroutines.suspendCancellableCoroutine{cont->
        var finished=false
        val handler=Handler(Looper.getMainLooper())
        val listeners=mutableListOf<Pair<String,LocationListener>>()
        fun finish(loc:Location?){
            if(finished)return
            finished=true
            listeners.forEach{runCatching{lm.removeUpdates(it.second)}}
            handler.removeCallbacksAndMessages(null)
            if(cont.isActive)cont.resume(loc?:last)
        }
        handler.postDelayed({finish(null)},9000)
        for(p in providers){
            val listener=object:LocationListener{
                override fun onLocationChanged(loc:Location){if(!finished)finish(loc)}
                override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
                override fun onProviderEnabled(provider:String){}
                override fun onProviderDisabled(provider:String){}
            }
            listeners.add(p to listener)
            runCatching{lm.requestLocationUpdates(p,0L,0f,listener,Looper.getMainLooper())}
        }
        cont.invokeOnCancellation{finish(null)}
    }
}
