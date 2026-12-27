package edu.fjjxu.hub

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

fun openDormPower(context:Context){
    context.startActivity(Intent(context,DormPowerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

class DormPowerActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){override fun handleOnBackPressed(){finish()}})
        setContent{
            val plan=remember{PlanStore.load(applicationContext)}
            val dark=when(plan.theme){1->true;2->false;else->isSystemInDarkTheme()}
            val colors=if(dark)JwxtDataColors(
                bg=Color(0xFF0D1726),surface=Color(0xFF1B2B42),fg=Color(0xFFEAF3FF),
                secondary=Color(0xFFA7BCD7),accent=Color(0xFF8FC2FF),danger=Color(0xFFFF8A8A)
            )else JwxtDataColors(
                bg=Color(0xFFF4FAFF),surface=Color(0xFFFDFEFF),fg=Color(0xFF17324D),
                secondary=Color(0xFF5D7690),accent=Color(0xFF2F7BFF),danger=Color(0xFFB24F5F)
            )
            val scheme=if(dark)darkColorScheme(primary=colors.accent,secondary=Color(0xFFB6C3E0),background=colors.bg,surface=colors.surface,onBackground=colors.fg,onSurface=colors.fg,error=colors.danger).hubSurfaces(dark)
                else lightColorScheme(primary=colors.accent,secondary=Color(0xFF6483DC),background=colors.bg,surface=colors.surface,onBackground=colors.fg,onSurface=colors.fg,error=colors.danger).hubSurfaces(dark)
            SideEffect{
                runCatching{
                    val c=WindowCompat.getInsetsController(window,window.decorView)
                    c.isAppearanceLightStatusBars=!dark
                    c.isAppearanceLightNavigationBars=!dark
                }
            }
            MaterialTheme(colorScheme=scheme){HubInteractionFeedback{DormPowerScreen(colors,onBack={finish()})}}
        }
    }
}

@Composable private fun DormPowerScreen(colors:JwxtDataColors,onBack:()->Unit){
    val context=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var areas by remember{mutableStateOf<List<WanxiaoPower.RoomNode>>(emptyList())}
    var buildings by remember{mutableStateOf<List<WanxiaoPower.RoomNode>>(emptyList())}
    var units by remember{mutableStateOf<List<WanxiaoPower.RoomNode>>(emptyList())}
    var rooms by remember{mutableStateOf<List<WanxiaoPower.RoomNode>>(emptyList())}
    var areaId by remember{mutableStateOf("")};var areaName by remember{mutableStateOf("")}
    var buildId by remember{mutableStateOf("")};var buildName by remember{mutableStateOf("")}
    var unitId by remember{mutableStateOf("")};var unitName by remember{mutableStateOf("")}
    var roomVerify by remember{mutableStateOf(DormPowerStore.roomVerify(context))}
    var roomName by remember{mutableStateOf(DormPowerStore.roomName(context))}
    var reading by remember{mutableStateOf(DormPowerStore.cachedReading(context))}
    var loading by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var showSettings by remember{mutableStateOf(false)}
    var chartMode by remember{mutableStateOf(0)}
    var rebind by remember{mutableStateOf(false)}
    var enabled by remember{mutableStateOf(DormPowerStore.enabled(context))}
    var intervalText by remember{mutableStateOf(DormPowerStore.intervalHours(context).toString())}
    var thresholdText by remember{mutableStateOf(String.format(Locale.US,"%.1f",DormPowerStore.threshold(context)))}
    val permLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){}

    fun loadAreas(){
        loading=true;message="正在读取校区…"
        scope.launch{
            try{
                areas=withContext(Dispatchers.IO){WanxiaoPower.fetchAreas()}
                message=""
            }catch(t:Throwable){message="读取校区失败：${t.message?:t.javaClass.simpleName}"}
            loading=false
        }
    }
    fun chooseArea(node:WanxiaoPower.RoomNode){
        areaId=node.id;areaName=node.name;buildId="";buildName="";unitId="";unitName="";buildings=emptyList();units=emptyList();rooms=emptyList()
        loading=true;message="正在读取楼栋…"
        scope.launch{
            try{buildings=withContext(Dispatchers.IO){WanxiaoPower.fetchBuildings(node.id)};message=""}
            catch(t:Throwable){message="读取楼栋失败：${t.message}"}
            loading=false
        }
    }
    fun chooseBuilding(node:WanxiaoPower.RoomNode){
        buildId=node.id;buildName=node.name;unitId="";unitName="";units=emptyList();rooms=emptyList()
        loading=true;message="正在读取单元/楼层…"
        scope.launch{
            try{units=withContext(Dispatchers.IO){WanxiaoPower.fetchUnits(areaId,node.id)};message=""}
            catch(t:Throwable){message="读取单元失败：${t.message}"}
            loading=false
        }
    }
    fun chooseUnit(node:WanxiaoPower.RoomNode){
        unitId=node.id;unitName=node.name;rooms=emptyList()
        loading=true;message="正在读取房间…"
        scope.launch{
            try{rooms=withContext(Dispatchers.IO){WanxiaoPower.fetchRooms(areaId,buildId,node.id)};message=""}
            catch(t:Throwable){message="读取房间失败：${t.message}"}
            loading=false
        }
    }
    fun chooseRoom(node:WanxiaoPower.RoomNode){
        roomName=node.name;roomVerify=node.id;reading=null;rooms=emptyList();rebind=false
        DormPowerStore.saveBinding(context,"",WanxiaoPower.DEFAULT_SCHOOL_CODE,node.name,node.id)
        DormPowerScheduler.schedule(context);DormPowerScheduler.runNow(context)
    }
    fun refresh(){
        if(loading)return
        if(roomVerify.isBlank()){message="请先选择宿舍房间";return}
        loading=true;message="正在查询电量…"
        scope.launch{
            try{
                val r=withContext(Dispatchers.IO){WanxiaoPower.fetchReading(roomName,roomVerify)}
                reading=r;DormPowerStore.record(context,r);message=""
            }catch(t:Throwable){message="查询失败：${t.message?:t.javaClass.simpleName}"}
            loading=false
        }
    }
    fun saveSchedule():Boolean{
        val hours=intervalText.toIntOrNull();val threshold=thresholdText.toDoubleOrNull()
        if(hours==null||hours !in 1..24){message="查询间隔请输入 1-24 小时";return false}
        if(threshold==null||threshold<0.0){message="请输入有效的低电阈值";return false}
        DormPowerStore.setEnabled(context,enabled);DormPowerStore.setSchedule(context,hours,threshold)
        if(enabled&&Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        DormPowerScheduler.schedule(context);if(enabled)DormPowerScheduler.runNow(context)
        message=if(enabled)"已保存：每 $hours 小时自动查询" else "已关闭定时查询"
        return true
    }
    LaunchedEffect(Unit){if(roomVerify.isBlank()||rebind)loadAreas()else if(reading==null)refresh()}
    LaunchedEffect(rebind){if(rebind&&areas.isEmpty()&&!loading)loadAreas()}
    LaunchedEffect(roomVerify,loading){if(roomVerify.isNotBlank()&&reading==null&&!loading)refresh()}

    val history=DormPowerStore.history(context).sortedBy{it.first}
    val avg=reading?.let{DormPowerMath.averageDailyUse(it,history)}
    val remainHours=reading?.let{DormPowerMath.remainingHours(it.odd,avg)}
    val forecast=reading?.let{DormPowerMath.forecastTime(System.currentTimeMillis(),it.odd,avg)}
    val alert=reading?.let{DormPowerMath.alertMessage(it,avg,thresholdText.toDoubleOrNull()?:DormPowerStore.threshold(context),System.currentTimeMillis())}

    Column(Modifier.fillMaxSize().background(colors.bg).windowInsetsPadding(WindowInsets.safeDrawing)){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("返回",color=colors.accent)}
            Text("宿舍电量查询",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
            TextButton(onClick={showSettings=true}){Text("设置",color=colors.accent)}
            if(roomVerify.isNotBlank())TextButton(onClick={refresh()},enabled=!loading){Text("刷新",color=colors.accent)}
        }
        if(message.isNotBlank())Text(message,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),fontSize=12.sp,
            color=if(message.contains("失败"))colors.danger else colors.secondary)
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth(),color=colors.accent)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=14.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(roomVerify.isBlank()||rebind){
                Surface(shape=RoundedCornerShape(16.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                        Text("选择缴费房间",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
                        Text("缴费单位：福建江夏学院 · 项目：电费支出（云缴费）",fontSize=12.sp,color=colors.secondary)
                        Text("按 主校区 → 楼栋 → 单元/楼层 → 房间 选择；无需登录账号。",fontSize=11.sp,color=colors.secondary)
                        if(areaId.isNotBlank())Text("当前：$areaName${if(buildName.isNotBlank())" · $buildName" else ""}${if(unitName.isNotBlank())" · $unitName" else ""}",fontSize=12.sp,color=colors.accent)
                        TreeStep("校区",areas,areaId,colors,::chooseArea)
                        if(areaId.isNotBlank())TreeStep("楼栋",buildings,buildId,colors,::chooseBuilding)
                        if(buildId.isNotBlank())TreeStep("单元/楼层",units,unitId,colors,::chooseUnit)
                        if(unitId.isNotBlank())TreeStep("房间",rooms,"",colors,::chooseRoom)
                        if(roomVerify.isNotBlank())TextButton(onClick={rebind=false}){Text("取消更换",color=colors.accent)}
                    }
                }
            }else{
                Surface(shape=RoundedCornerShape(16.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(roomName.ifBlank{"已绑定房间"},Modifier.weight(1f),fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
                            TextButton(onClick={rebind=true;areas=emptyList();buildings=emptyList();units=emptyList();rooms=emptyList();message=""}){Text("更换房间",color=colors.accent)}
                        }
                        Text("缴费单位：福建江夏学院 · 项目：电费支出（云缴费）",fontSize=11.sp,color=colors.secondary)
                    }
                }
                Surface(shape=RoundedCornerShape(16.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text("当前电量",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
                        if(reading==null)Text(if(loading)"正在查询…" else "暂无数据，点击右上角刷新",fontSize=13.sp,color=colors.secondary)
                        else{
                            val r=reading!!
                            Text("${String.format(Locale.US,"%.1f",r.odd)} 度",fontSize=32.sp,fontWeight=FontWeight.Bold,color=colors.accent)
                            Text("约 ¥${String.format(Locale.US,"%.2f",r.odd*WanxiaoPower.ELECTRIC_PRICE)}（电价 0.533 元/度）",fontSize=12.sp,color=colors.secondary)
                            Text("近期日均：${avg?.let{String.format(Locale.US,"%.1f",it)+" 度/天"}?:"数据积累中"}",fontSize=12.sp,color=colors.fg)
                            Text("当前电量还能用：${DormPowerMath.durationText(remainHours)}",fontSize=12.sp,color=colors.fg)
                            Text("预计用完：${DormPowerMath.formatTime(forecast)}",fontSize=12.sp,color=colors.fg)
                            Text("最近查询：${DormPowerMath.formatTime(r.at)}",fontSize=11.sp,color=colors.secondary)
                        }
                        if(alert!=null)Text(alert,fontSize=12.sp,color=colors.danger,lineHeight=17.sp)
                        Text("学校每日 00:00–00:30 为一卡通结算时段；低电预警按“撑到次日 08:00 + 20% 余量”计算，避免夜间突然断电。",
                            fontSize=11.sp,color=colors.secondary,lineHeight=16.sp)
                    }
                }
                Surface(shape=RoundedCornerShape(16.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
                    DormPowerChartCard(history,chartMode,colors){chartMode=it}
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    if(showSettings){
        AlertDialog(
            onDismissRequest={showSettings=false},
            title={Text("定时查询与低电预警")},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("开启定时查询",Modifier.weight(1f),fontSize=13.sp,color=colors.fg)
                    Switch(checked=enabled,onCheckedChange={enabled=it
                        if(it&&Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)})
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("每",fontSize=13.sp,color=colors.fg)
                    OutlinedTextField(intervalText,{intervalText=it.filter{ch->ch.isDigit()}},Modifier.width(72.dp),label={Text("小时")},singleLine=true)
                    Text("小时自动查询",fontSize=13.sp,color=colors.fg)
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("低电阈值",fontSize=13.sp,color=colors.fg)
                    OutlinedTextField(thresholdText,{thresholdText=it.filter{ch->ch.isDigit()||ch=='.'}},Modifier.width(84.dp),label={Text("度")},singleLine=true)
                    Text("度",fontSize=13.sp,color=colors.fg)
                }
                Text("低电预警按撑到次日 08:00 + 20% 余量计算；学校每日 00:00–00:30 结算。",fontSize=11.sp,color=colors.secondary,lineHeight=16.sp)
            }},
            confirmButton={TextButton(onClick={if(saveSchedule())showSettings=false}){Text("保存")}},
            dismissButton={TextButton(onClick={showSettings=false}){Text("取消")}}
        )
    }
}

@Composable private fun DormPowerChartCard(history:List<Pair<Long,Double>>,mode:Int,colors:JwxtDataColors,onMode:(Int)->Unit){
    val sorted=history.sortedBy{it.first}
    val points=if(mode==0) sorted.zipWithNext().mapNotNull{(a,b)->val d=a.second-b.second;if(d>0.0)b.first to d else null} else sorted
    Surface(shape=RoundedCornerShape(16.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={onMode(0)}){Text("用量",color=if(mode==0)colors.accent else colors.secondary)}
                TextButton(onClick={onMode(1)}){Text("余量",color=if(mode==1)colors.accent else colors.secondary)}
                Spacer(Modifier.weight(1f))
                Text(if(mode==0)"单次消耗电量" else "剩余电量",fontSize=11.sp,color=colors.secondary)
            }
            if(points.size<2)Box(Modifier.fillMaxWidth().height(180.dp),contentAlignment=Alignment.Center){Text("数据积累中，定时/手动查询后会生成折线",fontSize=12.sp,color=colors.secondary)}
            else{
                Canvas(Modifier.fillMaxWidth().height(190.dp)){
                    val t0=points.first().first;val t1=points.last().first
                    val span=(t1-t0).coerceAtLeast(1L)
                    val maxY=(points.maxOf{it.second}.coerceAtLeast(0.1));val minY=0.0
                    val lineColor=colors.secondary.copy(alpha=.30f)
                    val text=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=colors.secondary.toArgb();textSize=9.sp.toPx();typeface=android.graphics.Typeface.DEFAULT}
                    val yLabels=(0..3).map{String.format(Locale.US,"%.1f",maxY*(3-it)/3.0)}
                    val axisLeft=yLabels.maxOf{text.measureText(it)}+14f;val plotLeft=axisLeft+10f;val right=16f;val top=22f;val bottom=38f
                    val plotRight=size.width-right;val w=(plotRight-plotLeft).coerceAtLeast(1f);val h=(size.height-top-bottom).coerceAtLeast(1f)
                    for(i in 0..3){val y=top+h*i/3f;drawLine(lineColor,Offset(plotLeft,y),Offset(plotRight,y),strokeWidth=1f);val label=yLabels[i];drawContext.canvas.nativeCanvas.drawText(label,axisLeft-text.measureText(label)-6f,y+4.sp.toPx(),text)}
                    drawLine(lineColor,Offset(axisLeft,top),Offset(axisLeft,top+h),strokeWidth=1f)
                    drawLine(lineColor,Offset(axisLeft,top+h),Offset(plotRight,top+h),strokeWidth=1f)
                    val fmt=when{span<=24*3600_000L->"HH:mm";span<=45*24*3600_000L->"MM/dd";else->"yyyy/MM"}
                    val df=java.text.SimpleDateFormat(fmt,Locale.CHINA)
                    val path=Path();var first=true
                    points.forEachIndexed{idx,(tm,v)->
                        val x=plotLeft+w*(tm-t0).toFloat()/span.toFloat()
                        val y=top+h*(1f-((v-minY)/(maxY-minY)).toFloat())
                        if(first){path.moveTo(x,y);first=false}else path.lineTo(x,y)
                        drawCircle(colors.accent,2.5f,Offset(x,y))
                        if(idx==0||idx==points.lastIndex){
                            val label=df.format(java.util.Date(tm));val tw=text.measureText(label)
                            val tx=if(idx==0)plotLeft else plotRight-tw
                            drawContext.canvas.nativeCanvas.drawText(label,tx,size.height-8f,text)
                        }
                    }
                    drawPath(path,colors.accent,style=androidx.compose.ui.graphics.drawscope.Stroke(width=2f,cap=StrokeCap.Round))
                }
            }
        }
    }
}

@Composable private fun TreeStep(title:String,nodes:List<WanxiaoPower.RoomNode>,selectedId:String,colors:JwxtDataColors,onPick:(WanxiaoPower.RoomNode)->Unit){
    if(nodes.isEmpty())return
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(1.dp)){
        Text(title,fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=colors.secondary,modifier=Modifier.padding(top=4.dp))
        nodes.forEach{node->
            val selected=node.id==selectedId
            Row(Modifier.fillMaxWidth().clickable{onPick(node)}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                Text(node.name,Modifier.weight(1f),fontSize=13.sp,color=if(selected)colors.accent else colors.fg)
                if(selected)Text("已选",fontSize=11.sp,color=colors.accent)
            }
        }
    }
}
