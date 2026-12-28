package edu.hbpu.hub

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.app.AlarmManager
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.HazeStyle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import java.time.format.DateTimeFormatter
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext

private val base=Color(0xFFF4FAFF)
private val brand=Color(0xFF17324D)
private val accent=Color(0xFF2F7BFF)
private val weekNames=listOf("一","二","三","四","五","六","日")
private val courseColors=listOf(
    Pair(Color(0xFFF0EDFC),Color(0xFFC7B3F5)), Pair(Color(0xFFEDF4FC),Color(0xFFAECDF4)),
    Pair(Color(0xFFFFF8E8),Color(0xFFF1D47D)), Pair(Color(0xFFEDFAF0),Color(0xFFA8E1AE)),
    Pair(Color(0xFFFFF0F2),Color(0xFFF1B8C6)), Pair(Color(0xFFFFEEDB),Color(0xFFF5A14C)),
    Pair(Color(0xFFEAF8F8),Color(0xFFA5DDDA)), Pair(Color(0xFFF4F6F8),Color(0xFFC5D0DA)),
    Pair(Color(0xFFF6EBE2),Color(0xFFB98562)), Pair(Color(0xFFF1F6E8),Color(0xFFC7DDA4)),
    Pair(Color(0xFFFFE9EC),Color(0xFFF28C9D)), Pair(Color(0xFFFFF1F5),Color(0xFFE9A7C0)),
    Pair(Color(0xFFF3E8DF),Color(0xFFA47B5D))
)

class MainActivity:HapticActivity(){
 private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
  if(res.values.any{it}) runCatching{ resetNotificationChannels(this) }
 }
 override fun onCreate(savedInstanceState:Bundle?){
  enableEdgeToEdge()
  super.onCreate(savedInstanceState)
  if(Build.VERSION.SDK_INT>=29)window.isNavigationBarContrastEnforced=false
  if(Build.VERSION.SDK_INT>=33)permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
  ensureChannels(this)
  ensureNotificationDefaults(this)
  hideFromRecents()
  ensureKeepAlive()
  setContent { HubApp(this) }
 }
 override fun onResume(){super.onResume();ensureNotificationDefaults(this);runCatching{KeepAliveOverlay.ensure(this)};hideFromRecents();ensureKeepAlive();Thread({reschedule(this);refreshWidgets(this)},"hub-widget-refresh").start()}

 /** 参考 GKD：在「最近任务」隐藏本应用卡片（默认开启且不可关闭）。 */
 private fun hideFromRecents(){
  runCatching{ getSystemService(ActivityManager::class.java).appTasks.forEach{ it.setExcludeFromRecents(true) } }
 }

 /** 用户已开启「后台常驻」但通知/服务因升级、系统清理消失时，打开或回到 App 时自动补启动（无常驻轮询）。 */
 private fun ensureKeepAlive(){
  runCatching{ if(KeepAliveService.enabled(this)&&!KeepAliveService.running)KeepAliveService.start(this) }
 }
}

@Composable private fun HubApp(activity:Activity){
 var plan by remember { mutableStateOf(displayPlan(activity)) }
 var resumeTick by remember { mutableStateOf(0) }
 val snackbarHostState=remember{SnackbarHostState()}
 val hazeState=remember{HazeState()}
 val uiScope=rememberCoroutineScope()
 val lifecycleOwner=LocalLifecycleOwner.current
 DisposableEffect(lifecycleOwner){
  val observer=LifecycleEventObserver{_,event->
   if(event==Lifecycle.Event.ON_RESUME){
    resumeTick++
    runCatching{plan=displayPlan(activity)}
   }
  }
  lifecycleOwner.lifecycle.addObserver(observer)
  onDispose{lifecycleOwner.lifecycle.removeObserver(observer)}
 }
 val dark=when(plan.theme){1->true;2->false;else->androidx.compose.foundation.isSystemInDarkTheme()}
 val hc=hubColors(dark)
 val bg=hc.bgBottom
 val surface=hc.surface
 val fg=hc.fg
 val secondary=hc.secondary
 val scheme=(if(dark)darkColorScheme(primary=hc.accent,secondary=Color(0xFFB6C3E0),background=bg,surface=surface,onBackground=fg,onSurface=fg) else lightColorScheme(primary=hc.accent,secondary=Color(0xFF6483DC),background=bg,surface=surface,onBackground=fg,onSurface=fg)).hubSurfaces(dark)
  var section by remember { mutableStateOf(if(activity.intent.hasExtra("date"))"课表" else "首页") }
 var subOrigin by remember { mutableStateOf("首页") }
  var navExpanded by remember { mutableStateOf(false) }
 var date by remember { mutableStateOf(runCatching{LocalDate.parse(activity.intent.getStringExtra("date"))}.getOrDefault(LocalDate.now())) }
 var lessonId by remember { mutableStateOf(activity.intent.getStringExtra("lesson")) }
 var editor by remember { mutableStateOf<Lesson?>(null) };var showEditor by remember { mutableStateOf(false) }
  var editShortcuts by remember { mutableStateOf(false) }
 var termDialog by remember { mutableStateOf(false) }
 var showLexSettings by remember { mutableStateOf(false) }
 var guidePicker by remember { mutableStateOf(false) }
 var focusLessonId by remember { mutableStateOf<String?>(null) }
 var lessonMenu by remember { mutableStateOf<Lesson?>(null) }
 var rescheduleLesson by remember { mutableStateOf<Lesson?>(null) }
 var updateDownloadId by remember { mutableLongStateOf(-1L) }
 var exitArmed by remember { mutableStateOf(false) }
 var syncTick by remember { mutableStateOf(0) }
  var quote by remember { mutableStateOf("") }
 LaunchedEffect(Unit){
  quote=withContext(Dispatchers.IO){runCatching{HitokotoClient.fetch()}.getOrNull()}.orEmpty()
  val lid=activity.intent.getStringExtra("lesson")
  if(!lid.isNullOrBlank()){
   val found=plan.terms.flatMap{it.lessons}.firstOrNull{it.id==lid}
   if(found!=null){section="课表";editor=found;showEditor=true}
  }
 }
 var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
 LaunchedEffect(Unit){
  val release=withContext(Dispatchers.IO){runCatching{GitHubUpdate.fetch()}.getOrNull()}
  if(release!=null&&GitHubUpdate.isNewer(release.version,BuildConfig.VERSION_NAME)&&release.apkUrl.isNotBlank()){
   updateInfo=UpdateInfo(release.version,release.notes,release.apkUrl)
  }
 }
 fun update(p:Plan){plan=p;PlanStore.save(activity,p);runCatching{refreshWidgets(activity)}}
 fun showUndo(message:String,backup:Plan){
  uiScope.launch{
   val res=snackbarHostState.showSnackbar(message,"撤销",duration=SnackbarDuration.Long)
   if(res==SnackbarResult.ActionPerformed)update(backup)
  }
 }
 fun silentUpdateSchedule(){
  val ctx=activity.applicationContext
  val term=PlanStore.load(ctx).currentTerm()
  if(term.lessons.isEmpty()){
   JwxtSync.record(ctx,"更新失败：当前课表为空，请先手动导课")
   Toast.makeText(activity,"当前课表为空，请先点「手动导课」",Toast.LENGTH_LONG).show()
   syncTick++
   return
  }
  uiScope.launch{
   Toast.makeText(activity,"正在更新当前课表…",Toast.LENGTH_SHORT).show()
   when(val r=withContext(Dispatchers.IO){JwxtApi.fetchSchedule(ctx,term)}){
    is JwxtApi.ApiResult.Ok->{
     if(r.data.isEmpty()){JwxtSync.record(ctx,"更新失败：教务返回空课表");Toast.makeText(activity,"教务返回空课表，未改动本地课表",Toast.LENGTH_LONG).show()}
     else{
      val latest=PlanStore.load(ctx)
      val merged=JwxtApi.updateSchedule(ctx,latest,term.title,r.data)
      update(merged)
      JwxtSync.setManualMigrated(ctx)
      JwxtSync.record(ctx,"更新成功：${r.data.size} 门课程")
      Toast.makeText(activity,"课表已更新：${r.data.size} 门课程",Toast.LENGTH_LONG).show()
     }
    }
    JwxtApi.ApiResult.Expired->{JwxtSync.record(ctx,"更新失败：教务登录已失效，自动登录未成功");Toast.makeText(activity,"教务登录已失效，请打开手动导课重新登录",Toast.LENGTH_LONG).show()}
    is JwxtApi.ApiResult.Error->{JwxtSync.record(ctx,"更新失败：${r.message}");Toast.makeText(activity,"更新失败：${r.message}",Toast.LENGTH_LONG).show()}
   }
   syncTick++
  }
 }
 fun openShortcut(name:String){
  when(name){
   "趣智校园","快递取件"->{subOrigin=if(section=="生活")"生活" else "首页";section=name}
   "生活","我的","课表"->{if(name=="课表"){date=LocalDate.now();runCatching{resetWidgetsToToday(activity)}};section=name}
   "查看学分"->openCredit(activity)
   "教务系统"->openJwxt(activity)
   "宿舍电量查询"->openDormPower(activity)
   "智子校园"->Toast.makeText(activity,LifeLinks.openInWechatWeb(activity,LifeLinks.ZHIZI),Toast.LENGTH_LONG).show()
   "成绩查询"->openJwxtData(activity,"grades")
   "考试安排"->openJwxtData(activity,"exams")
   "宿舍购电"->{val ok=LifeLinks.openWechat(activity);Toast.makeText(activity,if(ok)"购电入口：公众号->福建江夏学院->服务->智慧服务大厅->宿舍购电" else "未检测到微信，请先安装微信",Toast.LENGTH_LONG).show()}
   "故障报修"->{val ok=LifeLinks.openWechat(activity);Toast.makeText(activity,if(ok)"报修入口：公众号->福建江夏学院->服务->智慧服务大厅->在线报修" else "未检测到微信，请先安装微信",Toast.LENGTH_LONG).show()}
   "乐校通"->{if(LexiaotongPrefs.mode(activity)=="builtin")openLexiaotong(activity)else LifeLinks.jumpLexiaotong(activity)}
   "乐校通设置"->showLexSettings=true
   "学校官网"->openJwxtTool(activity,"学校官网")
   "第二课堂"->Toast.makeText(activity,LifeLinks.openInWechatWeb(activity,LifeLinks.DEKT),Toast.LENGTH_LONG).show()
   "志愿汇"->activity.startActivity(Intent(activity,ZhiyuanhuiActivity::class.java))
   "胖乖生活"->activity.startActivity(Intent(activity,PangguaiActivity::class.java))
   "运动世界"->activity.startActivity(Intent(activity,SportWorldActivity::class.java))
   "图书馆预约"->activity.startActivity(Intent(activity,LibraryActivity::class.java))
   "学生缴费"->Toast.makeText(activity,LifeLinks.openInWechatWeb(activity,LifeLinks.PAYMENT),Toast.LENGTH_LONG).show()
   "必备指南"->openGuides(activity)
   "快递取件码"->{subOrigin=if(section=="生活")"生活" else "首页";section="快递取件"}
   else->section="生活"
  }
 }
 LaunchedEffect(updateDownloadId){
  val id=updateDownloadId
  if(id<0)return@LaunchedEffect
  while(true){
   delay(700)
   when(downloadStatus(activity,id)){
    DownloadManager.STATUS_SUCCESSFUL->{
     updateDownloadId=-1
     Toast.makeText(activity,if(installDownloadedUpdate(activity))"正在打开系统安装界面" else "无法启动安装，请检查「安装未知应用」权限",Toast.LENGTH_LONG).show()
     break
    }
    DownloadManager.STATUS_FAILED->{updateDownloadId=-1;Toast.makeText(activity,"更新下载失败",Toast.LENGTH_SHORT).show();break}
   }
  }
 }
 BackHandler(enabled=section=="趣智校园"||section=="快递取件"){section=subOrigin}
 BackHandler(enabled=section=="生活"){section="首页"}
 BackHandler(enabled=section!="首页"&&section!="生活"&&section!="趣智校园"&&section!="快递取件"){section="首页"}
 BackHandler(enabled=section=="首页"){
  if(exitArmed)activity.finish() else{
   exitArmed=true
   Toast.makeText(activity,"再按一次返回键退出",Toast.LENGTH_SHORT).show()
  }
 }
 LaunchedEffect(exitArmed){
  if(exitArmed){delay(2000);exitArmed=false}
 }
 MaterialTheme(colorScheme=scheme){
  HubInteractionFeedback{
  HubSkyBackground(hc){
   Box(Modifier.fillMaxSize()){
    Scaffold(modifier=Modifier.hazeSource(hazeState),containerColor=Color.Transparent,snackbarHost={SnackbarHost(snackbarHostState)}){padding->
     AnimatedContent(targetState=section,transitionSpec={fadeIn(tween(160)) togetherWith fadeOut(tween(120))},label="hub-section"){current->
      when(current){
       "课表"->WeekSchedule(plan,date,{date=it},padding,fg,secondary,bg,surface,onJwxt={openJwxt(activity)},onSilentUpdate={silentUpdateSchedule()},syncTick=syncTick,onEditTerm={termDialog=true},
         onAdd={d->editor=Lesson(day=d.dayOfWeek.value);showEditor=true},
        onEdit={l->editor=l;showEditor=true},
        onSkip={l->lessonMenu=l},
        focusLessonId=focusLessonId,onFocusEnd={focusLessonId=null}
       )
       "首页"->HomePage(plan,date,fg,secondary,surface,padding,quote=quote,haze=hazeState,onOpen={name->openShortcut(name)},onPickDate={date=it},onManage={editShortcuts=true},onManageGuides={guidePicker=true},onLessonClick={d,l->date=d;focusLessonId=l.id;section="课表"},onOpenLearning={openXuexitong(activity)},tick=resumeTick)
       "生活"->LifePage(fg,secondary,surface,padding,onOpen={name->openShortcut(name)})
       "趣智校园"->QizhiPage(activity,fg,secondary,surface,padding)
       "快递取件"->ExpressPage(fg,secondary,surface,padding)
       else->MyPage(activity,plan,fg,secondary,surface,padding,::update,onUpdateFound={updateInfo=it},tick=resumeTick,onUndo={msg,backup->showUndo(msg,backup)})
      }
     }
    }
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start=20.dp,end=20.dp,bottom=8.dp),contentAlignment=Alignment.Center){
     val shape=RoundedCornerShape(32.dp)
     Box(Modifier.clip(shape).hazeEffect(hazeState,HazeStyle(backgroundColor=hc.surface.copy(alpha=if(hc.dark)0.34f else 0.22f),blurRadius=18.dp,tints=emptyList())).background(hc.surface.copy(alpha=if(hc.dark)0.72f else 0.60f)).padding(6.dp).widthIn(max=420.dp).fillMaxWidth()){
      val tabs=listOf("首页" to "首页","课表" to "课表","更多" to "生活","我的" to "我的")
      BoxWithConstraints(Modifier.fillMaxWidth()){
       val slot=maxWidth/4
       val selectedIndex=tabs.indexOfFirst{it.second==section}.coerceAtLeast(0)
       Box(Modifier.matchParentSize()){
        Box(Modifier.offset(x=slot*selectedIndex).width(slot).fillMaxHeight().clip(RoundedCornerShape(24.dp)).background(hc.accent.copy(alpha=.16f)))
       }
       Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        tabs.forEach{(label,item)->
         val selected=section==item
         val icon=when(item){"首页"->"home";"课表"->"calendar";"生活"->"more";else->"person"}
         Box(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).clickable{if(section!=item){if(item=="课表"){date=LocalDate.now();runCatching{resetWidgetsToToday(activity)}};section=item}}){
          Column(Modifier.fillMaxWidth().padding(vertical=8.dp,horizontal=4.dp),horizontalAlignment=Alignment.CenterHorizontally){
           HubIcon(icon,Modifier.size(22.dp),if(selected)hc.accent else secondary)
           Spacer(Modifier.height(2.dp))
           Text(label,fontSize=10.sp,color=if(selected)hc.accent else secondary,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal)
          }
         }
        }
       }
      }
     }
    }
   }
  }
  if(showEditor){val initial=editor?:Lesson(day=date.dayOfWeek.value);EditDialog(initial,close={showEditor=false},save={l->
   val existing=plan.currentTerm(date).lessons.any{it.id==l.id}
   val saved=if(existing)l else l.copy(manual=true)
   update(plan.copy(terms=plan.terms.map{t->if(t.title==plan.currentTerm(date).title){val exists=t.lessons.any{it.id==saved.id};t.copy(lessons=if(exists)t.lessons.map{if(it.id==saved.id)saved else it}else t.lessons+saved)}else t}));showEditor=false},delete={val backup=plan;update(plan.copy(terms=plan.terms.map{t->if(t.title==plan.currentTerm(date).title)t.copy(lessons=t.lessons.filterNot{it.id==initial.id})else t}));showEditor=false;uiScope.launch{val res=snackbarHostState.showSnackbar("已删除：${initial.name}","撤销",duration=SnackbarDuration.Long);if(res==SnackbarResult.ActionPerformed)update(backup)}})}
  if(editShortcuts)ShortcutEditor(plan.commonServices,close={editShortcuts=false},save={update(plan.copy(commonServices=it));editShortcuts=false})
  updateInfo?.let{u->
   HubAlertDialog(
    onDismissRequest={if(!u.must)updateInfo=null},
    title={Text("发现新版本 ${u.version}")},
    text={Text(u.notes.ifBlank{"建议更新到最新版本"})},
    confirmButton={Row{
     TextButton(onClick={ if(u.url.isNotBlank())runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(u.url)))}; if(!u.must)updateInfo=null }){Text("浏览器打开")}
     TextButton(onClick={ if(u.url.isNotBlank()){ if(canInstallUpdates(activity)){ updateDownloadId=startUpdateDownload(activity,u.url); if(!u.must)updateInfo=null } else { requestInstallPermission(activity); Toast.makeText(activity,"请允许安装未知应用后再次点「应用内下载」",Toast.LENGTH_LONG).show() } } }){Text("应用内下载")}
    }},
    dismissButton={ if(!u.must)TextButton(onClick={updateInfo=null}){Text("稍后")} }
   )
  }
  lessonMenu?.let{l->
   HubAlertDialog(onDismissRequest={lessonMenu=null},title={Text(l.name)},
    text={Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
     Text("第${l.first}-${l.last}节 · 周${weekNames[l.day.coerceIn(1,7)-1]} · ${l.weeks}周",fontSize=13.sp,color=secondary)
     if(l.room.isNotBlank())Text("教室：${l.room}",fontSize=13.sp,color=secondary)
     if(l.teacher.isNotBlank())Text("教师：${l.teacher}",fontSize=13.sp,color=secondary)
    }},
    confirmButton={Row{
     TextButton(onClick={
      val term=plan.currentTerm(date);val w=term.week(date);val old=l.weeks;val newWeeks=removeWeek(old,w)
      if(newWeeks==old){Toast.makeText(activity,"该周没有这门课",Toast.LENGTH_SHORT).show();lessonMenu=null}else{
       val backup=plan
       update(plan.copy(terms=plan.terms.map{t->if(t.title==term.title)t.copy(lessons=t.lessons.map{if(it.id==l.id)it.copy(weeks=newWeeks)else it})else t}))
       lessonMenu=null
       uiScope.launch{val res=snackbarHostState.showSnackbar("已停课：${l.name}（第${w}周已移除）","撤销",duration=SnackbarDuration.Long);if(res==SnackbarResult.ActionPerformed)update(backup)}
      }
     }){Text("停课")}
     TextButton(onClick={lessonMenu=null;rescheduleLesson=l}){Text("调课")}
    }},
    dismissButton={TextButton(onClick={lessonMenu=null}){Text("取消")}}
   )
  }
  rescheduleLesson?.let{l->
   val term=plan.currentTerm(date)
   val curWeek=term.week(date)
   var targetDate by remember(l.id){mutableStateOf(
    runCatching{LocalDate.parse(l.date)}.getOrNull()
     ?:term.firstMonday().plusWeeks((curWeek-1).toLong()).plusDays((l.day.coerceIn(1,7)-1).toLong()))}
   var firstP by remember(l.id){mutableStateOf(l.first)}
   var lastP by remember(l.id){mutableStateOf(l.last)}
   HubAlertDialog(onDismissRequest={rescheduleLesson=null},title={Text("调课")},
    text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text("${l.name} · 原第${curWeek}周 周${weekNames[l.day.coerceIn(1,7)-1]} ${l.first}-${l.last}节",fontSize=12.sp,color=secondary)
     Row(verticalAlignment=Alignment.CenterVertically){
      TextButton(onClick={targetDate=targetDate.minusWeeks(1)}){Text("◀ 周")}
      Text("第${term.week(targetDate)}周",Modifier.weight(1f),textAlign=TextAlign.Center,fontWeight=FontWeight.Bold)
      TextButton(onClick={targetDate=targetDate.plusWeeks(1)}){Text("周 ▶")}
     }
     Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())){
      listOf("一","二","三","四","五","六","日").forEachIndexed{i,name->FilterChip(targetDate.dayOfWeek.value==i+1,{targetDate=targetDate.monday().plusDays(i.toLong())},label={Text(name)},modifier=Modifier.padding(end=4.dp))}
     }
     OutlinedButton(onClick={
      android.app.DatePickerDialog(activity,{_,y,m,d->targetDate=LocalDate.of(y,m+1,d)},targetDate.year,targetDate.monthValue-1,targetDate.dayOfMonth).show()
     },modifier=Modifier.fillMaxWidth()){Text("具体日期：${targetDate}（与周次/周几同步）",fontSize=12.sp)}
     Text("开始节次",fontSize=12.sp,color=secondary)
     Row(Modifier.horizontalScroll(rememberScrollState())){(1..times.size).forEach{p->FilterChip(firstP==p,{firstP=p;if(lastP<p)lastP=p},label={Text("$p")},modifier=Modifier.padding(end=3.dp))}}
     Text("结束节次",fontSize=12.sp,color=secondary)
     Row(Modifier.horizontalScroll(rememberScrollState())){(firstP..times.size).forEach{p->FilterChip(lastP==p,{lastP=p},label={Text("$p")},modifier=Modifier.padding(end=3.dp))}}
    }},
    confirmButton={TextButton(onClick={
     val backup=plan;val origWeek=term.week(date)
     val orig=l.copy(weeks=removeWeek(l.weeks,origWeek))
     val moved=l.copy(id=UUID.randomUUID().toString(),weeks="1-${term.count}",first=firstP,last=lastP,day=targetDate.dayOfWeek.value,date=targetDate.toString(),skip=emptySet(),manual=true)
     update(plan.copy(terms=plan.terms.map{t->if(t.title==term.title)t.copy(lessons=t.lessons.map{if(it.id==l.id)orig else it}+moved)else t}))
     rescheduleLesson=null
     uiScope.launch{val res=snackbarHostState.showSnackbar("已调课：${l.name} → ${targetDate.monthValue}月${targetDate.dayOfMonth}日 第${firstP}-${lastP}节","撤销",duration=SnackbarDuration.Long);if(res==SnackbarResult.ActionPerformed)update(backup)}
    }){Text("调课")}},
    dismissButton={TextButton(onClick={rescheduleLesson=null}){Text("取消")}}
   )
  }
  if(showLexSettings){LexiaotongSettingsDialog(onDismiss={showLexSettings=false})}
  if(guidePicker){GuidePickerDialog(plan.homeGuides,onDismiss={guidePicker=false},onSave={ids->update(plan.copy(homeGuides=ids));guidePicker=false})}
  if(termDialog){
   val term=plan.currentTerm(date)
   TermStartDialog(term,onDismiss={termDialog=false},onApply={newStart->
    update(plan.copy(terms=plan.terms.map{if(it.title==term.title)it.copy(start=newStart.toString())else it}))
    termDialog=false
    date=LocalDate.now()
   })
  }
  }
 }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable private fun WeekSchedule(plan:Plan,date:LocalDate,setDate:(LocalDate)->Unit,padding:PaddingValues,fg:Color,secondary:Color,bg:Color,surface:Color,onJwxt:()->Unit,onSilentUpdate:()->Unit,syncTick:Int,onEditTerm:()->Unit,onAdd:(LocalDate)->Unit,onEdit:(Lesson)->Unit,onSkip:(Lesson)->Unit,focusLessonId:String?=null,onFocusEnd:()->Unit={}){
 val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
 val term=plan.currentTerm(date);val week=term.week(date).coerceIn(1,term.count);val monday=term.firstMonday().plusWeeks((week-1).toLong())
 var overlapGroup by remember{mutableStateOf<List<Pair<Lesson,Boolean>>?>(null)}
 var showImportDialog by remember{mutableStateOf(false)}
 Column(Modifier.fillMaxSize().padding(padding).padding(bottom=96.dp)){
  Row(Modifier.fillMaxWidth().height(62.dp).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
   Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClick=onEditTerm).padding(start=7.dp)){Text("第${week}周  ▾",fontSize=21.sp,fontWeight=FontWeight.Bold,color=fg);Text(term.title,fontSize=14.sp,color=secondary)}
   IconButton(onClick={setDate(date.minusWeeks(1))}){HubIcon("right",Modifier.size(20.dp).scale(-1f,1f),fg)}
   IconButton(onClick={setDate(date.plusWeeks(1))}){HubIcon("right",Modifier.size(20.dp),fg)}
    IconButton(onClick={showImportDialog=true}){HubIcon("calendar",Modifier.size(23.dp),fg)}
    IconButton(onClick={onAdd(date)}){HubIcon("plus",Modifier.size(25.dp),fg)}
  }
  Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal=5.dp),verticalAlignment=Alignment.CenterVertically){
   Column(Modifier.width(40.dp),horizontalAlignment=Alignment.CenterHorizontally){Text("${monday.monthValue}",fontSize=11.sp,color=secondary);Text("月",fontSize=11.sp,color=secondary)}
   (1..7).forEach{n->val d=monday.plusDays((n-1).toLong());val selected=d==date
    Column(Modifier.weight(1f).fillMaxHeight().clickable{setDate(d)},horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
     Text(weekNames[n-1],fontSize=15.sp,fontWeight=FontWeight.Medium,color=fg)
     Box(Modifier.padding(top=3.dp).size(width=35.dp,height=30.dp).background(if(selected)brand else Color.Transparent,RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center){Text("${d.dayOfMonth}",fontSize=14.sp,color=if(selected)Color.White else secondary)}
    }
   }
  }
   HorizontalDivider(color=if(plan.theme==1)Color(0xFF303844) else Color(0xFFE5E7EC),thickness=0.7.dp)
   val hasThisWeek=(1..7).any{day->term.on(monday.plusDays((day-1).toLong())).isNotEmpty()}
   if(!hasThisWeek&&term.lessons.isNotEmpty()){
    Text("当前周没有课程，点击左上角「第${week}周」设置开学日期；也可在「我的 → 偏好设置」开启显示非本周课程",fontSize=11.sp,color=secondary,modifier=Modifier.padding(horizontal=10.dp,vertical=2.dp))
   }
   val periodHeights=List(times.size){64.dp}
   val scheduleHeight=periodHeights.fold(0.dp){sum,h->sum+h}
   Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal=3.dp).verticalScroll(rememberScrollState())){
    Row(Modifier.fillMaxWidth().height(scheduleHeight)){
    Column(Modifier.width(40.dp).height(scheduleHeight)){
     periodHeights.forEachIndexed{index,h->
      Column(Modifier.fillMaxWidth().height(h),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
       Text("${index+1}",fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=fg,lineHeight=14.sp)
       val tm=times[index]
       Text(tm.substringBefore('-'),fontSize=9.sp,color=secondary,lineHeight=10.sp,softWrap=false)
       Text(tm.substringAfter('-'),fontSize=9.sp,color=secondary,lineHeight=10.sp,softWrap=false)
      }
     }
    }
    Row(Modifier.weight(1f).height(scheduleHeight)){
     (1..7).forEach{day->
      val d=monday.plusDays((day-1).toLong())
      val entries:List<Pair<Lesson,Boolean>> = if(plan.showOtherWeeks)term.onWithStatus(d)else term.on(d).map{it to true}
      val sortedEntries=entries.sortedWith(compareBy<Pair<Lesson,Boolean>>{it.first.first}.thenByDescending{it.first.last})
      val blocks=mutableListOf<MutableList<Pair<Lesson,Boolean>>>()
      sortedEntries.forEach{e->
       val current=blocks.lastOrNull()
       if(current==null||e.first.first>current.maxOf{it.first.last})blocks.add(mutableListOf(e)) else current.add(e)
      }
      androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()){
       val lineColor=if(plan.theme==1)Color(0xFF303844) else Color(0xFFE9EBF0)
       val cumulative=periodHeights.runningFold(0.dp){sum,h->sum+h}
       Canvas(Modifier.fillMaxSize()){
        cumulative.forEach{y->drawLine(lineColor,Offset(0f,y.toPx()),Offset(size.width,y.toPx()),strokeWidth=0.7f)}
       }
       blocks.forEach{block->
        val blockFirst=block.minOf{it.first.first};val blockLast=block.maxOf{it.first.last}
        val primary=block.sortedWith(compareBy<Pair<Lesson,Boolean>>{!it.second}.thenBy{it.first.first}).first()
        val lesson=primary.first;val inWeek=primary.second
        val color=courseColors[lesson.color.coerceIn(0,courseColors.lastIndex)]
        val top=cumulative[blockFirst-1];val height=periodHeights.subList(blockFirst-1,blockLast).fold(0.dp){sum,h->sum+h}
        val cardBg=if(inWeek)color.first else Color(0xFFE0E0E0)
        val border=if(inWeek)color.second else Color(0xFFB0B0B0)
        val titleColor=if(inWeek)Color(0xFF263142) else Color(0xFF6F6F6F)
        val subColor=if(inWeek)Color(0xFF4F5B6B) else Color(0xFF8A8A8A)
        val overlap=block.size>1
        val openAction={if(overlap)overlapGroup=block else onEdit(lesson)}
        val holdAction={if(overlap)overlapGroup=block else onSkip(lesson)}
        var flashOn by remember(focusLessonId,lesson.id){mutableStateOf(true)}
        LaunchedEffect(focusLessonId,lesson.id){
         if(focusLessonId==lesson.id){repeat(4){flashOn=false;delay(170);flashOn=true;delay(170)};onFocusEnd()}
        }
        val flashAlpha=if(focusLessonId==lesson.id&&!flashOn)0.25f else 1f
        Box(Modifier.offset(x=2.dp,y=top+2.dp).width(maxWidth-4.dp).height(height-4.dp).clip(RoundedCornerShape(7.dp)).background(cardBg).alpha((if(inWeek)1f else 0.65f)*flashAlpha).combinedClickable(onClick=openAction,onLongClick=holdAction)){
         Column(Modifier.fillMaxSize()){
          Box(Modifier.fillMaxWidth().height(4.dp).background(border))
          Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal=2.dp,vertical=1.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
           Text(if(inWeek)lesson.name else lesson.name+"（非本周）",fontSize=if(plan.full)9.sp else 10.sp,lineHeight=if(plan.full)10.sp else 11.sp,fontWeight=FontWeight.Bold,color=titleColor,textAlign=TextAlign.Center,maxLines=if(plan.full){if(blockLast>blockFirst)3 else 2}else 5)
           if(plan.full){
            if(lesson.teacher.isNotBlank())Text("师 ${lesson.teacher}",fontSize=7.sp,lineHeight=8.sp,fontWeight=FontWeight.Medium,color=subColor,textAlign=TextAlign.Center,maxLines=1)
            if(lesson.room.isNotBlank())Text(lesson.room,fontSize=7.sp,lineHeight=8.sp,color=subColor,textAlign=TextAlign.Center,maxLines=1)
            Text("${lesson.weeks}周",fontSize=7.sp,lineHeight=8.sp,color=subColor,textAlign=TextAlign.Center,maxLines=1)
            if(blockLast>blockFirst&&lesson.note.isNotBlank())Text(lesson.note,fontSize=7.sp,lineHeight=8.sp,color=subColor,textAlign=TextAlign.Center,maxLines=1)
           }else{
            if(lesson.room.isNotBlank())Text(lesson.room,fontSize=8.sp,lineHeight=9.sp,fontWeight=FontWeight.Medium,color=subColor,textAlign=TextAlign.Center,maxLines=2)
           }
          }
         }
         if(overlap)Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(16.dp).clip(CircleShape).background(Color(0xFF1D4E89)),contentAlignment=Alignment.Center){
          Text("${block.size}",style=TextStyle(fontSize=9.sp,lineHeight=9.sp,fontWeight=FontWeight.Bold,color=Color.White,textAlign=TextAlign.Center,platformStyle=PlatformTextStyle(includeFontPadding=false)),textAlign=TextAlign.Center,modifier=Modifier.align(Alignment.Center))
         }
        }
       }
      }
     }
    }
    }
    Text(remember(syncTick,plan){JwxtSync.statusLine(context)},fontSize=10.sp,color=secondary,textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().padding(horizontal=6.dp).padding(top=8.dp))
    Text("单击课程进行编辑，长按可快捷调课/停课\n注：停课只会去掉当周这节课，不影响后续单双周安排",fontSize=10.sp,color=secondary,textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=10.dp))
  }
 }
 if(showImportDialog){
  var auto by remember{mutableStateOf(JwxtSync.enabled(context))}
  var daysText by remember{mutableStateOf(JwxtSync.intervalDays(context).toString())}
  var err by remember{mutableStateOf("")}
  HubAlertDialog(
   onDismissRequest={
    val d=daysText.toIntOrNull()
    if(!auto)JwxtSync.setAuto(context,false,JwxtSync.intervalDays(context))
    else if(d!=null&&d in 1..30)JwxtSync.setAuto(context,true,d)
    showImportDialog=false
   },
   title={Text("导课与课表更新")},
   text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
    Text("当前学期：${term.title}",fontSize=12.sp,color=secondary)
    Row(verticalAlignment=Alignment.CenterVertically){
     Checkbox(checked=auto,onCheckedChange={auto=it})
     Text("定期更新当前课表",Modifier.weight(1f),fontSize=13.sp,color=fg)
     OutlinedTextField(daysText,{daysText=it.filter(Char::isDigit)},label={Text("每几天")},singleLine=true,enabled=auto,modifier=Modifier.width(96.dp))
    }
    if(err.isNotBlank())Text(err,fontSize=11.sp,color=MaterialTheme.colorScheme.error)
    Text("手动导课：进入教务页面识别导入（有保存账密时会自动登录）。\n更新当前课表：静默抓取当前学期课表，覆盖以前识别的课程，保留手动添加的课程。",fontSize=11.sp,color=secondary)
   }},
   confirmButton={Row{
    TextButton(onClick={
     val days=daysText.toIntOrNull()
     if(auto&&(days==null||days !in 1..30))err="请输入 1-30 的天数"
     else{JwxtSync.setAuto(context,auto,days?:JwxtSync.intervalDays(context));showImportDialog=false;onJwxt()}
    }){Text("手动导课")}
    TextButton(onClick={
     val days=daysText.toIntOrNull()
     if(auto&&(days==null||days !in 1..30))err="请输入 1-30 的天数"
     else if(term.lessons.isEmpty())err="当前课表为空，请先手动导课"
     else{JwxtSync.setAuto(context,auto,days?:JwxtSync.intervalDays(context));showImportDialog=false;onSilentUpdate()}
    }){Text("更新当前课表")}
   }}
  )
 }

 overlapGroup?.let{block->
  HubAlertDialog(
   onDismissRequest={overlapGroup=null},
   title={Text("重叠课程")},
   text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
    block.forEach{entry->
     val l=entry.first
     Row(verticalAlignment=Alignment.CenterVertically){
      Column(Modifier.weight(1f)){
       Text(l.name,fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=fg)
       Text("第${l.first}-${l.last}节 · ${l.weeks}周"+(if(l.room.isNotBlank())" · ${l.room}" else ""),fontSize=11.sp,color=secondary)
       if(l.teacher.isNotBlank())Text("教师：${l.teacher}",fontSize=11.sp,color=secondary)
      }
      TextButton(onClick={overlapGroup=null;onEdit(l)}){Text("编辑")}
     }
    }
   }},
   confirmButton={TextButton(onClick={overlapGroup=null}){Text("关闭")}}
  )
 }
}

@Composable private fun StudyRow(label:List<String>,items:List<XtNotice>,surface:Color,fg:Color,secondary:Color,onClick:(XtNotice)->Unit){
 Row(Modifier.fillMaxWidth().heightIn(min=104.dp).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
  Column(Modifier.width(34.dp),horizontalAlignment=Alignment.CenterHorizontally){label.forEach{Text(it,fontSize=14.sp,fontWeight=FontWeight.Bold,color=fg)}}
  if(items.isEmpty())Text("暂无",Modifier.padding(start=8.dp),fontSize=12.sp,color=secondary)
  LazyRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(horizontal=4.dp)){
   itemsIndexed(items,key={i,n->"$i-${n.id}"}){_,n->
    Surface(shape=RoundedCornerShape(14.dp),color=surface,tonalElevation=1.dp,modifier=Modifier.width(220.dp).height(116.dp).clickable{onClick(n)}){
     Column(Modifier.fillMaxSize().padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
      Text(n.category,fontSize=10.sp,color=accent)
      Text(n.title,fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=fg,maxLines=2)
      if(n.content.isNotBlank())Text(n.content.take(60),fontSize=11.sp,color=secondary,maxLines=2)
     }
    }
   }
  }
 }
}

@Composable private fun HomePage(plan:Plan,date:LocalDate,fg:Color,secondary:Color,surface:Color,padding:PaddingValues,quote:String,haze:HazeState,onOpen:(String)->Unit,onPickDate:(LocalDate)->Unit,onManage:()->Unit,onManageGuides:()->Unit,onLessonClick:(LocalDate,Lesson)->Unit,onOpenLearning:()->Unit,tick:Int){
 var zoomGuide by remember{mutableStateOf<GuideImage?>(null)}
 val ctx=androidx.compose.ui.platform.LocalContext.current
 var notices by remember{mutableStateOf(XtStore.notices(ctx))}
 var readIds by remember{mutableStateOf(XtStore.readIds(ctx))}
 var archived by remember{mutableStateOf(XtStore.archivedIds(ctx))}
 var loggedIn by remember{mutableStateOf(XtStore.cookies(ctx).isNotBlank())}
 var showManage by remember{mutableStateOf(false)}
 var manageShowAll by remember{mutableStateOf(false)}
 var studyDetail by remember{mutableStateOf<XtNotice?>(null)}
 var studyDetailIsHw by remember{mutableStateOf(true)}
 var studyLoading by remember{mutableStateOf(false)}
 var studyStatus by remember{mutableStateOf("")}
 val homeUi=ctx.getSharedPreferences("home_ui",0)
 val examCacheVersion=JwxtCache.version.value
 var weather by remember{mutableStateOf(WeatherRepository.cached(ctx))}
 var weatherLoading by remember{mutableStateOf(false)}
 var noticesOpen by remember{mutableStateOf(homeUi.getBoolean("notices_open",true))}
 var guidesOpen by remember{mutableStateOf(homeUi.getBoolean("guides_open",true))}
 val weatherScope=rememberCoroutineScope()
 fun refreshWeather(){
  if(weatherLoading)return
  weatherLoading=true
  weatherScope.launch{WeatherRepository.fetch(ctx)?.let{weather=it};weatherLoading=false}
 }
 val hc=hubColors(fg.luminance()>0.5f)
 LaunchedEffect(Unit){ refreshWeather() }
 var undoNoticeId by remember{mutableStateOf<String?>(null)}
 var undoNoticeTitle by remember{mutableStateOf("")}
 var undoMarkRead by remember{mutableStateOf(false)}
 fun archiveNotice(id:String,title:String,markRead:Boolean){
  archived=archived+id; XtStore.setArchived(ctx,id,true)
  if(markRead){readIds=readIds+id; XtStore.markRead(ctx,id)}
  undoNoticeId=id; undoNoticeTitle=title; undoMarkRead=markRead
 }
 fun undoArchiveNotice(){
  val id=undoNoticeId?:return
  archived=archived-id; XtStore.setArchived(ctx,id,false)
  if(undoMarkRead){readIds=readIds-id; XtStore.setRead(ctx,id,false)}
  undoNoticeId=null
 }
 LaunchedEffect(undoNoticeId){ if(undoNoticeId!=null){delay(6000); undoNoticeId=null} }
 suspend fun refreshStudy(){
  val cookies=XtStore.cookies(ctx)
  if(cookies.isBlank()){loggedIn=false;notices=emptyList();studyStatus="";return}
  studyLoading=true
  val (list,err)=fetchXuexitongNotices(cookies)
  if(list!=null){
   val old=notices.map{it.id}.toSet()
   val fresh=list.filter{it.id !in old}
   loggedIn=true;notices=list;XtStore.saveNotices(ctx,list);XtStore.saveLastSync(ctx)
   readIds=XtStore.readIds(ctx);archived=XtStore.archivedIds(ctx);studyStatus=""
   if(old.isNotEmpty()&&fresh.isNotEmpty())runCatching{notifyNewNotices(ctx,fresh)}
  } else { loggedIn=false; studyStatus=err }
  studyLoading=false
 }
 LaunchedEffect(tick){refreshStudy()}
 LaunchedEffect(showManage){ if(showManage) manageShowAll=false }
 Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal=18.dp).padding(bottom=96.dp)){
   Spacer(Modifier.height(17.dp));Text(quote.ifBlank{"你好，今天也顺利"},fontSize=14.sp,color=secondary,maxLines=2)
   Row(Modifier.fillMaxWidth().padding(top=4.dp),verticalAlignment=Alignment.CenterVertically){
    Text("${date.monthValue}月${date.dayOfMonth}日 · 星期${weekNames[date.dayOfWeek.value-1]}",fontSize=23.sp,fontWeight=FontWeight.Bold,color=fg,modifier=Modifier.weight(1f))
    Spacer(Modifier.width(10.dp));HubWeatherMini(weather,weatherLoading,hc,haze,onClick={refreshWeather()})
   }
  Spacer(Modifier.height(16.dp));SectionHeader("今日课程",fg,"查看课表"){onOpen("课表")}
  val today=plan.on(date);val nowTime=java.time.LocalTime.now()
  fun lStart(l:Lesson)=runCatching{java.time.LocalTime.parse(if(l.customStart.isNotBlank())l.customStart else times.getOrElse(l.first-1){times.last()}.substringBefore("-"))}.getOrDefault(java.time.LocalTime.MAX)
  val nextId=today.filter{lStart(it).isAfter(nowTime)}.minByOrNull{lStart(it)}?.id
  Surface(shape=RoundedCornerShape(23.dp),color=surface,tonalElevation=1.dp){Column(Modifier.fillMaxWidth().padding(15.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
   val nearestExam=JwxtCache.nextExam(ctx,plan.currentTerm())
   val examDays=nearestExam?.let{JwxtCache.daysUntilExam(it.time)}
   Text("今天有 ${today.size} 门课"+if(nearestExam!=null&&examDays!=null)" / 还有${examDays.coerceAtLeast(0)}天考试" else "",fontSize=13.sp,color=accent,fontWeight=FontWeight.SemiBold)
   if(today.isEmpty())Text("没有课程安排，留些时间给自己。",color=secondary,fontSize=13.sp)
   today.forEach{l->val st=if(l.customStart.isNotBlank())l.customStart else times.getOrElse(l.first-1){""}.substringBefore("-");val en=if(l.customEnd.isNotBlank())l.customEnd else times.getOrElse(l.last-1){""}.substringAfter("-");Row(Modifier.fillMaxWidth().clickable{onLessonClick(date,l)}.padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.width(88.dp)){Text("${l.first}-${l.last}",color=accent,fontSize=12.sp,fontWeight=FontWeight.Bold);Text("$st-$en",color=secondary,fontSize=10.sp)};Column(Modifier.weight(1f)){Text(l.name,fontSize=14.sp,color=fg,fontWeight=FontWeight.Medium);Text(l.room,fontSize=12.sp,color=secondary)};if(l.id==nextId)Text("下一节课",color=accent,fontSize=10.sp,fontWeight=FontWeight.SemiBold)}}
  }}
  Spacer(Modifier.height(22.dp));SectionHeader("常用服务",fg,"管理"){onManage()}
   plan.commonServices.filterNot{it=="查看学分"||it=="智子校园"||it=="学生缴费"||it=="乐校通"}.chunked(3).forEachIndexed{rowIndex,row->
    Row(Modifier.fillMaxWidth().padding(top=if(rowIndex==0)0.dp else 9.dp),horizontalArrangement=Arrangement.spacedBy(9.dp)){
     row.forEach{service->ServiceCard(service,Modifier.weight(1f),fg,secondary,surface,onLongClick=if(service=="乐校通"){{onOpen("乐校通设置")}} else null){onOpen(service)}}
     repeat(3-row.size){Spacer(Modifier.weight(1f))}
    }
   }
  Spacer(Modifier.height(22.dp));HubExpandableHeader("学习通知",noticesOpen,{noticesOpen=!noticesOpen;homeUi.edit().putBoolean("notices_open",noticesOpen).apply()},hc,if(loggedIn)"管理" else "登录"){ if(loggedIn){manageShowAll=false;showManage=true} else onOpenLearning() }
  if(noticesOpen){
  if(studyLoading)Text("同步中…",fontSize=11.sp,color=secondary)
  val homeHw=notices.filter{(it.category=="作业"||it.category=="考试") && it.id !in archived}
  StudyRow(listOf("作","业"),homeHw,surface,fg,secondary){studyDetail=it;studyDetailIsHw=true}
  if(undoNoticeId!=null)Row(Modifier.fillMaxWidth().padding(vertical=2.dp),verticalAlignment=Alignment.CenterVertically){Text("已归档：$undoNoticeTitle",Modifier.weight(1f),fontSize=12.sp,color=fg,maxLines=1);TextButton(onClick={undoArchiveNotice()}){Text("撤销",fontSize=12.sp)}}
  Spacer(Modifier.height(8.dp))
  val homeInbox=notices.filter{it.id !in readIds && it.id !in archived}
  StudyRow(listOf("收","件","箱"),homeInbox,surface,fg,secondary){studyDetail=it;studyDetailIsHw=false}
  }
  Spacer(Modifier.height(22.dp));HubExpandableHeader("必备指南",guidesOpen,{guidesOpen=!guidesOpen;homeUi.edit().putBoolean("guides_open",guidesOpen).apply()},hc,"管理"){onManageGuides()}
  if(guidesOpen){
  val homeGuides=plan.homeGuides.mapNotNull{Guides.byId(it)}
  if(homeGuides.isEmpty())Text("暂无展示图片，点击右上角「管理」添加",fontSize=12.sp,color=secondary,modifier=Modifier.padding(vertical=6.dp))
  homeGuides.forEach{img->
   GuideImageCard(img){zoomGuide=img}
   Spacer(Modifier.height(10.dp))
  }
  }
  Spacer(Modifier.height(14.dp))
 }
 zoomGuide?.let{GuideZoomDialog(it){zoomGuide=null}}
 studyDetail?.let{n->
  HubAlertDialog(onDismissRequest={studyDetail=null},title={Text(n.title)},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Text("${n.category} · ${listOf(n.sender,n.time).filter{it.isNotBlank()}.joinToString(" · ")}",fontSize=12.sp,color=secondary)
   if(n.content.isNotBlank())Text(n.content,fontSize=13.sp,color=fg)
  }},
  dismissButton={TextButton(onClick={studyDetail=null}){Text("关闭")}},
  confirmButton={TextButton(onClick={
   val cur=studyDetail; studyDetail=null
   if(cur!=null){ if(studyDetailIsHw) archiveNotice(cur.id,cur.title,true) else archiveNotice(cur.id,cur.title,true) }
  }){Text(if(studyDetailIsHw)"已完成" else "已读")}})
 }
 if(showManage){
  val uid=runCatching{java.net.URLDecoder.decode(XtStore.cookies(ctx).split(';').map{it.trim()}.firstOrNull{it.startsWith("_uid=")||it.startsWith("UID=")}?.substringAfter('=').orEmpty(),"UTF-8")}.getOrDefault("")
  HubAlertDialog(onDismissRequest={showManage=false},title={Text("学习通账号管理")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Text("个人学习通信息",fontWeight=FontWeight.SemiBold)
   Text("登录状态：已登录",fontSize=13.sp)
   Text("UID：${uid.ifBlank{"（未获取到）"}}",fontSize=13.sp)
   Text("通知缓存：${notices.size} 条（未读 ${notices.count{it.id !in readIds && it.id !in archived}} / 归档 ${archived.size}）",fontSize=13.sp)
   val last=XtStore.lastSync(ctx)
   Text("上次同步：${if(last>0)java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(last)) else "尚未同步"}",fontSize=12.sp,color=secondary)
   val archivedList=notices.filter{it.id in archived}
   if(archivedList.isNotEmpty()){
    Spacer(Modifier.height(4.dp));Text("归档通知（最近 ${minOf(3,archivedList.size)} 条）",fontWeight=FontWeight.SemiBold,fontSize=13.sp)
    (if(manageShowAll) archivedList else archivedList.take(3)).forEach{n->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(n.title,Modifier.weight(1f),fontSize=12.sp,maxLines=1);TextButton(onClick={archived=archived-n.id;XtStore.toggleArchive(ctx,n.id)}){Text("取消归档",fontSize=11.sp)}}}
    if(archivedList.size>3)TextButton(onClick={manageShowAll=!manageShowAll}){Text(if(manageShowAll)"收起" else "查看更多（共 ${archivedList.size} 条）",fontSize=12.sp)}
   }
   Text("退出会清空学习通 Cookie、通知缓存、已读与归档记录等全部本地敏感信息（不影响课表与快递数据）。",fontSize=11.sp,color=secondary)
  }},confirmButton={TextButton(onClick={showManage=false}){Text("关闭")}},dismissButton={TextButton(onClick={XtStore.clearAll(ctx);loggedIn=false;notices=emptyList();readIds=emptySet();archived=emptySet();studyStatus="";showManage=false}){Text("退出账号",color=MaterialTheme.colorScheme.error)}})
 }
}

@Composable private fun SectionHeader(title:String,fg:Color,action:String?=null,onAction:()->Unit={}){Row(Modifier.fillMaxWidth().padding(bottom=10.dp),verticalAlignment=Alignment.CenterVertically){Text(title,Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.Bold,color=fg);if(action!=null)TextButton(onClick=onAction){Text(action,fontSize=12.sp)}}}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable private fun ServiceCard(name:String,modifier:Modifier,fg:Color,secondary:Color,surface:Color,onLongClick:(()->Unit)?=null,onClick:()->Unit){
 val shape=RoundedCornerShape(19.dp)
 Surface(modifier=modifier.height(95.dp).clip(shape).combinedClickable(onClick=onClick,onLongClick=onLongClick),shape=shape,color=surface,tonalElevation=1.dp){Column(Modifier.fillMaxSize().padding(11.dp),verticalArrangement=Arrangement.SpaceBetween,horizontalAlignment=Alignment.CenterHorizontally){HubIcon(serviceIcon(name),Modifier.size(25.dp),accent);Text(name,fontSize=11.sp,fontWeight=FontWeight.Medium,color=fg,maxLines=1,textAlign=TextAlign.Center)}}
}
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable private fun ShortcutEditor(current:List<String>,close:()->Unit,save:(List<String>)->Unit){
 val allChoices=listOf("胖乖生活","趣智校园","快递取件","成绩查询","考试安排","教务系统","宿舍电量查询","志愿汇","运动世界","图书馆预约","必备指南")
 var selected by remember{mutableStateOf(current.toSet())}
 var items by remember{mutableStateOf((current.filter{it in allChoices}+allChoices.filter{it !in current}).distinct())}
 var dragging by remember{mutableStateOf<String?>(null)}
 var dragOffset by remember{mutableFloatStateOf(0f)}
 val rowHeight=46.dp
 val rowHeightPx=with(androidx.compose.ui.platform.LocalDensity.current){rowHeight.toPx()}
 HubAlertDialog(
  onDismissRequest=close,
  title={Text("编辑常用服务")},
  text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState())){
   Text("勾选要显示的快捷方式；按住右侧三条横杠拖动排序，靠前的显示在前。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
   items.forEach{id->
    key(id){
    Row(Modifier.fillMaxWidth().height(rowHeight).alpha(if(dragging==id)0.6f else 1f),verticalAlignment=Alignment.CenterVertically){
     Row(Modifier.weight(1f).clickable{selected=if(id in selected)selected-id else selected+id},verticalAlignment=Alignment.CenterVertically){
      Checkbox(id in selected,{checked->selected=if(checked)selected+id else selected-id})
      HubIcon(serviceIcon(id),Modifier.size(20.dp),accent);Spacer(Modifier.width(10.dp));Text(id)
     }
     Box(Modifier.size(42.dp).pointerInput(id){
      detectDragGestures(
       onDragStart={dragging=id;dragOffset=0f},
       onDrag={change,amount->
        change.consume()
        if(dragging==id){
         dragOffset+=amount.y
         val from=items.indexOf(id)
         if(from>=0){
          val shift=(dragOffset/rowHeightPx).roundToInt()
          val to=(from+shift).coerceIn(0,items.lastIndex)
          if(to!=from){
           val list=items.toMutableList();list.removeAt(from);list.add(to,id);items=list
           dragOffset-=(to-from)*rowHeightPx
          }
         }
        }
       },
       onDragEnd={dragging=null;dragOffset=0f},
       onDragCancel={dragging=null;dragOffset=0f}
      )
     },contentAlignment=Alignment.Center){HubIcon("menu",Modifier.size(20.dp),MaterialTheme.colorScheme.onSurfaceVariant)}
    }
    }
   }
  }},
  confirmButton={TextButton(onClick={save(items.filter{it in selected})}){Text("保存")}},
  dismissButton={TextButton(onClick=close){Text("取消")}}
 )
}

private fun lifeTone(name:String):Color=when(name){
 "胖乖生活"->Color(0xFF0EA5E9);"运动世界"->Color(0xFFEF4444);"图书馆预约"->Color(0xFF6366F1)
 "趣智校园"->Color(0xFF3B82F6);"乐校通"->Color(0xFF14B8A6);"快递取件"->Color(0xFFF59E0B)
 "志愿汇"->Color(0xFFEC4899);"成绩查询"->Color(0xFF8B5CF6);"考试安排"->Color(0xFF0EA5E9)
 "查看学分"->Color(0xFF22C55E);"宿舍电量查询"->Color(0xFFE07A2D);"教务系统"->Color(0xFF6366F1)
 "网上办事大厅"->Color(0xFF3B82F6);"学生缴费"->Color(0xFF14B8A6);"必备指南"->Color(0xFFF59E0B)
 "智子校园"->Color(0xFF8B5CF6);else->accent
}

@Composable private fun LifePage(fg:Color,secondary:Color,surface:Color,padding:PaddingValues,onOpen:(String)->Unit){
 val dark=fg.luminance()>0.5f
 val hc=hubColors(dark)
 val groups=listOf(
  "学习教务" to listOf("成绩查询" to "教务成绩","考试安排" to "教务考试","教务系统" to "选课/查询/教评"),
  "校园服务" to listOf("志愿汇" to "活动 · 签到 · 工时","运动世界" to "跑步记录 / 校园跑","图书馆预约" to "座位预约 / 签到","必备指南" to "地图 / 校历"),
  "生活工具" to listOf("胖乖生活" to "洗衣 / 洗鞋 / 设备查询","趣智校园" to "淋浴 · 饮水","快递取件" to "取件 / 身份码","宿舍电量查询" to "慧新易校 · 低电预警")
 )
 Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal=18.dp).padding(bottom=96.dp)){
  Spacer(Modifier.height(18.dp))
  Text("校园生活",fontSize=28.sp,fontWeight=FontWeight.Bold,color=fg,letterSpacing=(-0.5).sp)
  Text("学习、办事与日常，都在这里",fontSize=12.sp,color=secondary,modifier=Modifier.padding(top=2.dp,bottom=14.dp))
  groups.forEach{(title,items)->
   HubGroupTitle(title,hc)
   items.chunked(2).forEach{row->
    Row(Modifier.fillMaxWidth().padding(bottom=9.dp),horizontalArrangement=Arrangement.spacedBy(9.dp)){
     row.forEach{(name,sub)->
      val tone=lifeTone(name)
      val card=lerp(surface,tone,if(dark)0.16f else 0.10f)
      LifeTile(name,sub,fg,secondary,card,tone,Modifier.weight(1f),onLongClick=if(name=="乐校通"){{onOpen("乐校通设置")}} else null){onOpen(if(name=="快递取件")"快递取件" else name)}
     }
     if(row.size==1)Spacer(Modifier.weight(1f))
    }
   }
   Spacer(Modifier.height(6.dp))
  }
 }
}
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable private fun LifeTile(name:String,sub:String,fg:Color,secondary:Color,surface:Color,tone:Color,modifier:Modifier=Modifier,onLongClick:(()->Unit)?=null,onClick:()->Unit){
 val shape=RoundedCornerShape(20.dp)
 Surface(modifier=modifier.clip(shape).combinedClickable(onClick=onClick,onLongClick=onLongClick),shape=shape,color=surface,tonalElevation=0.dp){
  Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically){
   HubIcon(serviceIcon(name),Modifier.size(22.dp),tone);Spacer(Modifier.width(9.dp))
   Column(Modifier.weight(1f)){Text(name,fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=fg,maxLines=1);AutoSizeSubtitle(sub,secondary)}
  }
 }
}
@Composable private fun AutoSizeSubtitle(text:String,color:Color){
 val measurer=rememberTextMeasurer()
 BoxWithConstraints(Modifier.fillMaxWidth()){
  val maxWidth=constraints.maxWidth
  var size=11f
  fun measure():Int=measurer.measure(text,style=TextStyle(fontSize=size.sp,color=color),maxLines=1,softWrap=false).size.width
  var w=measure()
  while(w>maxWidth&&size>4f){
   size-=0.5f
   w=measure()
  }
  Text(text,fontSize=size.sp,color=color,maxLines=1,softWrap=false)
 }
}

@Composable private fun MyPage(activity:Activity,plan:Plan,fg:Color,secondary:Color,surface:Color,padding:PaddingValues,update:(Plan)->Unit,onUpdateFound:(UpdateInfo)->Unit,tick:Int,onUndo:(String,Plan)->Unit){
 var showDebugSched by remember{mutableStateOf(false)}
 var showCourseTest by remember{mutableStateOf(false)}
 var debugResult by remember{mutableStateOf("")}
 val hc=hubColors(fg.luminance()>0.5f)
 Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal=18.dp).padding(bottom=96.dp)){
  Spacer(Modifier.height(18.dp));Text("我的",fontSize=24.sp,fontWeight=FontWeight.Bold,color=fg);Spacer(Modifier.height(14.dp))
  Surface(shape=RoundedCornerShape(21.dp),color=surface){Row(Modifier.fillMaxWidth().padding(15.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("课表概况",fontWeight=FontWeight.Bold,color=fg);Text("${plan.currentTerm().title} · ${plan.currentTerm().count} 周",fontSize=13.sp,color=secondary);Text("化繁为简 · 便利省心 · 一切为了大学生",fontSize=12.sp,color=secondary)};SponsorButton(fg)}}
  Spacer(Modifier.height(16.dp));HubGroupTitle("教务与课表",hc)
  TermManager(plan,fg,secondary,surface,update,onUndo)
  Spacer(Modifier.height(16.dp));HubGroupTitle("提醒与后台",hc)
  Surface(shape=RoundedCornerShape(21.dp),color=surface){Column(Modifier.fillMaxWidth().padding(15.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
   Text("课程提醒",fontWeight=FontWeight.Bold,color=fg);SettingSwitch("上课提醒",plan.enabled,fg){update(plan.copy(enabled=it));if(it){ensureNotificationPermission(activity);ensureExactAlarmPermission(activity)}}
   Row(verticalAlignment=Alignment.CenterVertically){
    Text("课前提醒",Modifier.width(72.dp),fontSize=13.sp,color=fg)
    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
     val startVal=if(plan.start)plan.minutes.coerceAtLeast(0) else -1
     listOf("关闭" to -1,"5分" to 5,"10分" to 10,"15分" to 15,"20分" to 20,"25分" to 25,"30分" to 30,"40分" to 40,"50分" to 50,"60分" to 60,"90分" to 90,"120分" to 120).forEach{(label,v)->
      FilterChip(startVal==v,{if(v<0)update(plan.copy(start=false)) else update(plan.copy(start=true,minutes=v))},label={Text(label,maxLines=1,softWrap=false)},modifier=Modifier.padding(end=5.dp))
     }
    }
   }
   Row(verticalAlignment=Alignment.CenterVertically){
    Text("下课提醒",Modifier.width(86.dp),fontSize=13.sp,color=fg)
    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
     val endVal=if(plan.end)plan.endMinutes.coerceAtLeast(0) else -1
     listOf("关闭" to -1,"立即" to 0,"5分" to 5,"10分" to 10,"15分" to 15,"20分" to 20,"30分" to 30).forEach{(label,v)->
      FilterChip(endVal==v,{if(v<0)update(plan.copy(end=false)) else update(plan.copy(end=true,endMinutes=v))},label={Text(label,maxLines=1,softWrap=false)},modifier=Modifier.padding(end=5.dp))
     }
    }
   }
   SettingSwitch("前晚汇总",plan.summary,fg){update(plan.copy(summary=it));if(it)ensureNotificationPermission(activity)}
   Row(verticalAlignment=Alignment.CenterVertically){
    Text("汇总时间",Modifier.weight(1f),fontSize=13.sp,color=fg)
    val hp=plan.summaryTime.split(":");val hh=hp.getOrNull(0)?.toIntOrNull()?:21;val mm=hp.getOrNull(1)?.toIntOrNull()?:0
    TextButton(onClick={
     android.app.TimePickerDialog(activity,{_,h,m->update(plan.copy(summaryTime=String.format(Locale.CHINA,"%02d:%02d",h,m)))},hh,mm,true).show()
    },enabled=plan.summary){Text(plan.summaryTime,fontSize=13.sp)}
   }
    Row(verticalAlignment=Alignment.CenterVertically){Text("提示方式",Modifier.width(72.dp),fontSize=13.sp,color=fg);Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){listOf("强","中","弱").forEachIndexed{i,s->FilterChip(plan.sound==i,{update(plan.copy(sound=i));Toast.makeText(activity,when(i){0->"强：响铃、震动、锁屏、横幅、桌面角标";1->"中：震动、锁屏、横幅";else->"弱：静音、锁屏、横幅"},Toast.LENGTH_SHORT).show()},label={Text(s,maxLines=1,softWrap=false)},modifier=Modifier.padding(end=5.dp))}}}
    Text("若锁屏、横幅、响铃、震动通知没有生效，请到系统「应用信息 → 通知」中对应开启。",fontSize=11.sp,color=secondary)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
     OutlinedButton(onClick={
      ensureNotificationPermission(activity)
      sendTestNotification(activity)
      Toast.makeText(activity,"已发送测试通知，请在通知栏查看",Toast.LENGTH_SHORT).show()
     },modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=4.dp,vertical=6.dp)){Text("测试通知",fontSize=12.sp,maxLines=1,softWrap=false)}
     OutlinedButton(onClick={showDebugSched=true},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=4.dp,vertical=6.dp)){Text("定时测试",fontSize=12.sp,maxLines=1,softWrap=false)}
     OutlinedButton(onClick={showCourseTest=true},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=4.dp,vertical=6.dp)){Text("课程测试",fontSize=12.sp,maxLines=1,softWrap=false)}
    }
    val schedPrefs=activity.getSharedPreferences("scheduled_alerts",0)
    val schedCount=schedPrefs.getInt("count",0)
    val schedNext=schedPrefs.getString("next","").orEmpty()
    val exactOk=Build.VERSION.SDK_INT<31||(activity.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms()?:true)
    Text(if(schedCount>0)"已排程 $schedCount 条（${if(exactOk)"精确闹钟" else "近似闹钟，可能延迟"}），最近：$schedNext" else "尚未排程：请确认已导入/添加课程并打开「课程提醒」",fontSize=11.sp,color=secondary,modifier=Modifier.padding(top=2.dp))
    if(!exactOk){
     Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
      Text("精确闹钟未开启：请点右侧按钮在系统设置中允许「闹钟和提醒」",Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.error)
      TextButton(onClick={ensureExactAlarmPermission(activity)}){Text("去开启",fontSize=12.sp)}
     }
    }
    if(debugResult.isNotBlank())Text(debugResult,fontSize=11.sp,color=secondary)
  }}
  Spacer(Modifier.height(16.dp));HubGroupTitle("外观与交互",hc)
  Surface(shape=RoundedCornerShape(21.dp),color=surface){Column(Modifier.fillMaxWidth().padding(15.dp)){Text("偏好设置",fontWeight=FontWeight.Bold,color=fg);SettingSwitch("交互震感反馈",plan.haptic,fg){update(plan.copy(haptic=it))};SettingSwitch("课程完整信息",plan.full,fg){update(plan.copy(full=it))};SettingSwitch("显示非本周课程",plan.showOtherWeeks,fg){update(plan.copy(showOtherWeeks=it))};Text("主题模式",fontSize=13.sp,color=fg);Row{listOf("跟随系统","深色","浅色").forEachIndexed{i,label->FilterChip(plan.theme==i,{update(plan.copy(theme=i))},label={Text(label)},modifier=Modifier.padding(end=4.dp))}}
   OutlinedButton(onClick={requestPinWidget(activity)},modifier=Modifier.padding(top=6.dp)){Text("添加桌面小组件",fontSize=13.sp)}}}
  Spacer(Modifier.height(16.dp));HubGroupTitle("数据与备份",hc)
  BackupPanel(plan,fg,secondary,surface,update)
  Spacer(Modifier.height(16.dp));HubGroupTitle("权限",hc)
  Surface(onClick={activity.startActivity(Intent(activity,HubInfoActivity::class.java).putExtra("page","permissions"))},shape=RoundedCornerShape(21.dp),color=surface){Row(Modifier.fillMaxWidth().padding(15.dp),verticalAlignment=Alignment.CenterVertically){Text("权限设置",Modifier.weight(1f),fontWeight=FontWeight.Bold,color=fg);Text(" ›",fontSize=18.sp,color=secondary)}}
  Spacer(Modifier.height(16.dp));HubGroupTitle("关于与声明",hc)
  Surface(onClick={activity.startActivity(Intent(activity,HubInfoActivity::class.java).putExtra("page","about"))},shape=RoundedCornerShape(21.dp),color=surface){Row(Modifier.fillMaxWidth().padding(15.dp),verticalAlignment=Alignment.CenterVertically){Text("关于与开源致谢",Modifier.weight(1f),fontWeight=FontWeight.Bold,color=fg);Text(" ›",fontSize=18.sp,color=secondary)}}
  Spacer(Modifier.height(13.dp));Surface(onClick={
   val ok=runCatching{
    val i=Intent(Intent.ACTION_VIEW,Uri.parse("mqqwpa://im/chat?chat_type=wpa&uin=2495211963&version=1&src_type=web")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    activity.startActivity(i)
   }.isSuccess
   if(!ok)runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://wpa.qq.com/msgrd?v=3&uin=2495211963&site=qq&menu=yes")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.onFailure{Toast.makeText(activity,"未能打开 QQ，请手动联系 QQ：2495211963",Toast.LENGTH_LONG).show()}
  },shape=RoundedCornerShape(21.dp),color=surface){Row(Modifier.fillMaxWidth().padding(15.dp),verticalAlignment=Alignment.CenterVertically){Text("反馈与建议",Modifier.weight(1f),fontWeight=FontWeight.Bold,color=fg);Text(" ›",fontSize=18.sp,color=secondary)}}
  Spacer(Modifier.height(13.dp));Surface(onClick={activity.startActivity(Intent(activity,HubInfoActivity::class.java).putExtra("page","privacy"))},shape=RoundedCornerShape(21.dp),color=surface){Row(Modifier.fillMaxWidth().padding(15.dp),verticalAlignment=Alignment.CenterVertically){Text("声明与隐私边界",Modifier.weight(1f),fontWeight=FontWeight.Bold,color=fg);Text(" ›",fontSize=18.sp,color=secondary)}}
  Spacer(Modifier.height(15.dp))
 }
 if(showDebugSched){
  var dbgTitle by remember{mutableStateOf("调试提醒")}
  var dbgSec by remember{mutableStateOf("60")}
  val notifOkNow=Build.VERSION.SDK_INT<33||ContextCompat.checkSelfPermission(activity,Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED
  val exactOkNow=Build.VERSION.SDK_INT<31||(activity.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms()?:true)
  HubAlertDialog(
   onDismissRequest={showDebugSched=false},
   title={Text("定时测试通知")},
   text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
    Text("通知权限：${if(notifOkNow)"已允许" else "未允许"}　精确闹钟：${if(exactOkNow)"已开启" else "未开启（可能延迟）"}",fontSize=12.sp,color=secondary)
    OutlinedTextField(dbgTitle,{dbgTitle=it},label={Text("通知标题")},singleLine=true,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(dbgSec,{dbgSec=it.filter(Char::isDigit)},label={Text("多少秒后触发（默认 60）")},singleLine=true,modifier=Modifier.fillMaxWidth())
    Text("排程后会立即返回结果；即使 App 在后台或进程被回收，AlarmManager 也会唤醒广播接收器发通知。若在系统里「强行停止」应用或部分系统清理后台会取消闹钟，可重新打开 App 后重试。",fontSize=11.sp,color=secondary)
   }},
   confirmButton={TextButton(onClick={
    val sec=dbgSec.toLongOrNull()?.coerceIn(1,86400)?:60L
    val trigger=System.currentTimeMillis()+sec*1000L
    val fmt=java.text.SimpleDateFormat("HH:mm:ss",Locale.CHINA)
    val body="定时测试通知（触发时间 ${fmt.format(java.util.Date(trigger))}）"
    val res=scheduleDebugNotification(activity,sec,dbgTitle.ifBlank{"调试提醒"},body)
    debugResult=res
    Toast.makeText(activity,res,Toast.LENGTH_LONG).show()
    showDebugSched=false
   }){Text("排程")}},
   dismissButton={TextButton(onClick={showDebugSched=false}){Text("取消")}}
  )
 }
 if(showCourseTest){
  var ctTitle by remember{mutableStateOf("测试课程")}
  var ctStart by remember{mutableStateOf(LocalTime.now().plusMinutes(1).withSecond(0).withNano(0))}
  var ctEnd by remember{mutableStateOf(LocalTime.now().plusMinutes(6).withSecond(0).withNano(0))}
  val tf=java.time.format.DateTimeFormatter.ofPattern("HH:mm",Locale.CHINA)
  HubAlertDialog(
   onDismissRequest={showCourseTest=false},
   title={Text("课程测试（今天）")},
   text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
    OutlinedTextField(ctTitle,{ctTitle=it},label={Text("标题")},singleLine=true,modifier=Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
     OutlinedButton(onClick={
      android.app.TimePickerDialog(activity,{_,h,m->ctStart=LocalTime.of(h,m);if(!ctEnd.isAfter(ctStart))ctEnd=ctStart.plusMinutes(5)},ctStart.hour,ctStart.minute,true).show()
     },modifier=Modifier.weight(1f)){Text("开始 ${ctStart.format(tf)}",fontSize=12.sp)}
     OutlinedButton(onClick={
      android.app.TimePickerDialog(activity,{_,h,m->ctEnd=LocalTime.of(h,m)},ctEnd.hour,ctEnd.minute,true).show()
     },modifier=Modifier.weight(1f)){Text("结束 ${ctEnd.format(tf)}",fontSize=12.sp)}
    }
    Text("将向今天的课表添加一门测试课程，用于验证上课提醒与下课提醒；测试后可到课表删除。若已开启「上课提前提醒」而开始时间距现在不足提前分钟数，该次上课提醒会因时间已过被跳过。",fontSize=11.sp,color=secondary)
   }},
   confirmButton={TextButton(onClick={
    val t=ctTitle.trim().ifBlank{"测试课程"}
    if(!ctEnd.isAfter(ctStart)){Toast.makeText(activity,"结束时间需晚于开始时间",Toast.LENGTH_SHORT).show()}else{
     val starts=times.map{LocalTime.parse(it.substringBefore('-'))}
     val ends=times.map{LocalTime.parse(it.substringAfter('-'))}
     fun nearest(arr:List<LocalTime>,t:LocalTime):Int=arr.indices.minByOrNull{Math.abs(arr[it].toSecondOfDay()-t.toSecondOfDay())}?.plus(1)?:1
     var first=nearest(starts,ctStart);var last=nearest(ends,ctEnd);if(last<first)last=first
     val term=plan.currentTerm()
     val lesson=Lesson(name=t,weeks="1-${term.count}",first=first,last=last,day=LocalDate.now().dayOfWeek.value,date=LocalDate.now().toString(),customStart=ctStart.format(tf),customEnd=ctEnd.format(tf),manual=true)
     update(plan.copy(terms=plan.terms.map{if(it.title==term.title)it.copy(lessons=it.lessons+lesson)else it}))
     showCourseTest=false
     Toast.makeText(activity,"已添加今天的测试课程：${ctStart.format(tf)}-${ctEnd.format(tf)}",Toast.LENGTH_LONG).show()
    }
   }){Text("添加")}},
   dismissButton={TextButton(onClick={showCourseTest=false}){Text("取消")}}
  )
 }
}

@Composable private fun TermManager(plan:Plan,fg:Color,secondary:Color,surface:Color,update:(Plan)->Unit,onUndo:(String,Plan)->Unit){
 var pendingDelete by remember{mutableStateOf<Term?>(null)}
 var pendingClear by remember{mutableStateOf<Term?>(null)}
 Surface(shape=RoundedCornerShape(21.dp),color=surface){
  Column(Modifier.fillMaxWidth().padding(15.dp)){
   Text("学期管理",fontWeight=FontWeight.Bold,color=fg)
   plan.terms.forEach{t->
    Row(verticalAlignment=Alignment.CenterVertically){
     Text("${t.title} · ${t.lessons.size}门",Modifier.weight(1f),fontSize=12.sp,color=secondary)
     TextButton(onClick={update(plan.copy(activeTerm=t.title))}){Text(if(plan.activeTerm==t.title)"当前" else "切换")}
     if(t.lessons.isNotEmpty()){
      TextButton(onClick={pendingClear=t}){Text("清空")}
     }else{
      TextButton(onClick={pendingDelete=t},enabled=t.title!=plan.activeTerm&&plan.terms.size>1){Text("删除")}
     }
    }
   }
   TextButton(onClick={
    var n=1
    while(plan.terms.any{it.title=="新学期$n"})n++
    val title="新学期$n"
    val start=LocalDate.now().monday()
    update(plan.copy(terms=plan.terms+Term(title=title,start=start.toString()),activeTerm=title))
   }){Text("＋ 新建学期")}
  }
 }
 pendingClear?.let{t->
  HubAlertDialog(
   onDismissRequest={pendingClear=null},
   title={Text("清空学期课程")},
   text={Text("确定清空「${t.title}」的 ${t.lessons.size} 门课程吗？清空后学期仍保留，课程为 0 时可再删除。")},
   confirmButton={TextButton(onClick={
    val backup=plan
    update(plan.copy(terms=plan.terms.map{if(it.title==t.title)it.copy(lessons=emptyList())else it}))
    onUndo("已清空「${t.title}」的 ${t.lessons.size} 门课程",backup)
    pendingClear=null
   }){Text("清空")}},
   dismissButton={TextButton(onClick={pendingClear=null}){Text("取消")}}
  )
 }
 pendingDelete?.let{t->
  HubAlertDialog(
   onDismissRequest={pendingDelete=null},
   title={Text("删除学期")},
   text={Text("确定删除「${t.title}」吗？")},
   confirmButton={TextButton(onClick={
    if(t.title==plan.activeTerm){pendingDelete=null;return@TextButton}
    val remaining=plan.terms.filterNot{it.title==t.title}
    if(remaining.isNotEmpty()&&t.lessons.isEmpty()){
     update(plan.copy(terms=remaining,activeTerm=plan.activeTerm))
    }
    pendingDelete=null
   }){Text("删除")}},
   dismissButton={TextButton(onClick={pendingDelete=null}){Text("取消")}}
  )
 }
}

@Composable private fun SettingSwitch(label:String,checked:Boolean,fg:Color,onChange:(Boolean)->Unit){Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(label,Modifier.weight(1f),fontSize=13.sp,color=fg);Switch(checked,onChange)}}

internal fun serviceIcon(service:String)=when(service){
 "胖乖生活"->"life_pay";"运动世界"->"chart";"图书馆预约"->"book";
 "趣智校园"->"life_qz";"快递取件","快递取件码"->"life_express";"乐校通"->"life_lxt";"图书馆"->"book";"宿舍购电"->"life_power";"故障报修"->"life_repair";"宿舍电费"->"life_power";"校园网"->"wifi";"校园卡"->"card";"教务系统"->"life_jwxt";"网上办事大厅"->"life_hall";"学校官网"->"life_web";"第二课堂"->"life_second";"志愿汇"->"life_volunteer";"查看学分"->"life_credit";"宿舍电量查询"->"life_power";"智子校园"->"life_zhizi";"学生缴费"->"life_pay";"必备指南"->"life_guide";"成绩查询"->"chart";"考试安排"->"exam";"空教室"->"room";else->"tools"
}

@Composable internal fun HubIcon(name:String,modifier:Modifier,color:Color){
 val res=when(name){
  "home"->R.drawable.ic_hub_home;"calendar"->R.drawable.ic_hub_calendar;"more","life"->R.drawable.ic_hub_more;"person"->R.drawable.ic_hub_person
  "plus"->R.drawable.ic_hub_plus;"left"->R.drawable.ic_hub_left;"right","chevron"->R.drawable.ic_hub_right
  "announcement"->R.drawable.ic_hub_announcement;"menu"->R.drawable.ic_hub_menu;"package"->R.drawable.ic_hub_package;"key"->R.drawable.ic_hub_key
  "life_qz"->R.drawable.ic_hub_life_qz;"life_lxt"->R.drawable.ic_hub_life_lxt;"life_express"->R.drawable.ic_hub_life_express
  "life_power","bolt"->R.drawable.ic_hub_life_power;"life_jwxt"->R.drawable.ic_hub_life_jwxt;"life_hall"->R.drawable.ic_hub_life_hall
  "life_web"->R.drawable.ic_hub_life_web;"life_second"->R.drawable.ic_hub_life_second;"life_volunteer"->R.drawable.ic_hub_life_volunteer
  "life_credit"->R.drawable.ic_hub_life_credit;"life_zhizi"->R.drawable.ic_hub_life_zhizi;"life_pay"->R.drawable.ic_hub_life_pay
  "life_guide"->R.drawable.ic_hub_life_guide;"life_repair"->R.drawable.ic_hub_life_repair;"chart"->R.drawable.ic_hub_chart
  "exam"->R.drawable.ic_hub_exam;"room"->R.drawable.ic_hub_room;"tools"->R.drawable.ic_hub_tools;"book"->R.drawable.ic_hub_book
  "wifi"->R.drawable.ic_hub_wifi;"card"->R.drawable.ic_hub_card;"shower"->R.drawable.ic_hub_life_qz
  "search"->R.drawable.ic_hub_search;"refresh"->R.drawable.ic_hub_refresh;"check"->R.drawable.ic_hub_check;"close"->R.drawable.ic_hub_close
  "delete"->R.drawable.ic_hub_delete;"edit"->R.drawable.ic_hub_edit;"save"->R.drawable.ic_hub_save;"upload"->R.drawable.ic_hub_upload
  "download"->R.drawable.ic_hub_download;"scan"->R.drawable.ic_hub_scan;"qrcode"->R.drawable.ic_hub_qrcode;"info"->R.drawable.ic_hub_info
  "star"->R.drawable.ic_hub_star;"lock"->R.drawable.ic_hub_lock
  else->R.drawable.ic_hub_tools
 }
 Icon(painterResource(res),contentDescription=null,tint=color,modifier=modifier)
}

private const val UPDATE_APK_NAME="jiangxia-hub-update.apk"
internal fun canInstallUpdates(activity:Activity):Boolean=Build.VERSION.SDK_INT<26||activity.packageManager.canRequestPackageInstalls()
internal fun requestInstallPermission(activity:Activity){
 runCatching{activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${activity.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
}
internal fun startUpdateDownload(activity:Activity,url:String):Long=runCatching{
 val dm=activity.getSystemService(DownloadManager::class.java)
 val req=DownloadManager.Request(Uri.parse(url))
  .setTitle("湖理校园通更新")
  .setDescription("正在下载新版本")
  .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
  .setDestinationInExternalFilesDir(activity,Environment.DIRECTORY_DOWNLOADS,UPDATE_APK_NAME)
 dm.enqueue(req)
}.getOrElse{Toast.makeText(activity,"开始下载失败：${it.message}",Toast.LENGTH_SHORT).show();-1L}
internal fun downloadStatus(activity:Activity,id:Long):Int=runCatching{
 val dm=activity.getSystemService(DownloadManager::class.java)
 dm.query(DownloadManager.Query().setFilterById(id)).use{cur->if(cur.moveToFirst())cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else -1}
}.getOrDefault(-1)
internal fun installDownloadedUpdate(activity:Activity):Boolean{
 if(!canInstallUpdates(activity)){requestInstallPermission(activity);return false}
 val file=File(activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),UPDATE_APK_NAME)
 if(!file.exists())return false
 val uri=FileProvider.getUriForFile(activity,"${activity.packageName}.files",file)
 val intent=Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
 return runCatching{activity.startActivity(intent);true}.getOrDefault(false)
}

/** 通知权限首次授予后，把三档通知渠道重置为默认（强：响铃/震动/锁屏/横幅/角标），尽量省去用户再进通知设置逐项开启。 */
internal fun ensureNotificationDefaults(activity:Activity){
 val prefs=activity.getSharedPreferences("hub_notif",0)
 val granted=NotificationManagerCompat.from(activity).areNotificationsEnabled()
 if(granted&&!prefs.getBoolean("granted",false)){runCatching{resetNotificationChannels(activity)}}
 prefs.edit().putBoolean("granted",granted).apply()
}

internal fun ensureNotificationPermission(activity:Activity){
 if(Build.VERSION.SDK_INT<33)return
 if(ContextCompat.checkSelfPermission(activity,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
  runCatching{ActivityCompat.requestPermissions(activity,arrayOf(Manifest.permission.POST_NOTIFICATIONS),1001)}
 }
}

/** 一键唤起系统「添加小组件」界面（Android 8+ 支持 requestPinAppWidget）。 */
internal fun requestPinWidget(activity:Activity){
 if(Build.VERSION.SDK_INT<26){Toast.makeText(activity,"请长按桌面空白处手动添加小组件",Toast.LENGTH_LONG).show();return}
 val mgr=AppWidgetManager.getInstance(activity)
 val provider=ComponentName(activity,DayWidget::class.java)
 if(mgr.isRequestPinAppWidgetSupported){
  val ok=runCatching{mgr.requestPinAppWidget(provider,null,null)}.getOrDefault(false)
  if(!ok)Toast.makeText(activity,"无法唤起添加小组件，请长按桌面空白处手动添加",Toast.LENGTH_LONG).show()
 }else Toast.makeText(activity,"当前桌面不支持一键添加，请长按桌面空白处手动添加",Toast.LENGTH_LONG).show()
}

/** Android 12+ 精确闹钟需要用户在系统里允许；打开课程提醒时引导一次。 */
internal fun ensureExactAlarmPermission(activity:Activity){
 if(Build.VERSION.SDK_INT<31)return
 val am=activity.getSystemService(AlarmManager::class.java)?:return
 if(am.canScheduleExactAlarms())return
 runCatching{activity.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,android.net.Uri.parse("package:${activity.packageName}")))}.onFailure{}
}

/** 从周次表达式中移除某一周（如 2-6,9-19 移除 17 → 2-6,9-16,18-19）。 */
fun removeWeek(weeks:String,week:Int):String{
    val parts=mutableListOf<String>()
    weeks.split(',').forEach{raw->
        val t=raw.trim();if(t.isEmpty())return@forEach
        val a=t.substringBefore('-').toIntOrNull()?:return@forEach
        val b=t.substringAfter('-',t).toIntOrNull()?:a
        if(week<a||week>b){parts+=t}
        else{
            if(a<=week-1)parts+=if(a==week-1)"$a" else "$a-${week-1}"
            if(week+1<=b)parts+=if(week+1==b)"$b" else "${week+1}-$b"
        }
    }
    return parts.joinToString(",")
}

/** 底部栏切换时的轻微触感反馈。 */
private fun hapticTap(activity:android.app.Activity){
 runCatching{
  val v=activity.getSystemService(android.os.Vibrator::class.java)
  if(android.os.Build.VERSION.SDK_INT>=26)v?.vibrate(android.os.VibrationEffect.createOneShot(15,android.os.VibrationEffect.DEFAULT_AMPLITUDE))
  else @Suppress("DEPRECATION") v?.vibrate(15)
 }
}
