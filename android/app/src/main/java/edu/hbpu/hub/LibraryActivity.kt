package edu.hbpu.hub

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class LibraryActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        setContent{
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF3F6DA8),background=Color(0xFFF5F8FC),surface=Color.White)){
                LibraryScreen(onBack={finish()})
            }
        }
    }
}

private fun defaultLibraryDate():LocalDate{
    val today=LocalDate.now();return if(LocalTime.now().hour>=22)today.plusDays(1) else today
}

@Composable private fun LibraryScreen(onBack:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var session by remember{mutableStateOf(LibraryStore.loadSession(context))}
    var rooms by remember{mutableStateOf<List<LibRoom>>(emptyList())}
    var selectedRoomId by remember{mutableLongStateOf(0L)}
    var date by remember{mutableStateOf(defaultLibraryDate())}
    var seats by remember{mutableStateOf<List<LibSeat>>(emptyList())}
    var query by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var showLogin by remember{mutableStateOf(false)}
    var roomMenu by remember{mutableStateOf(false)}
    var seatDialog by remember{mutableStateOf<LibSeat?>(null)}
    val today=LocalDate.now()
    val selectedRoom=rooms.firstOrNull{it.id==selectedRoomId}

    fun handleError(t:Throwable,prefix:String){
        if(t is LibException&&t.code==300){LibraryStore.clearSession(context);session=null;rooms=emptyList();seats=emptyList();selectedRoomId=0L;status="登录已过期，请重新登录统一身份认证"}
        else status="$prefix：${t.message?:t.javaClass.simpleName}"
    }
    fun loadSeats(){
        val s=session?:return;val rid=selectedRoomId
        if(rid==0L)return
        busy=true;status="正在读取座位…"
        scope.launch{
            try{
                val env=withContext(Dispatchers.IO){LibraryApi.area(s,rid,date)}
                val list=LibParser.parseSeats(env);seats=list
                status=if(list.isEmpty())"该日期暂无可预约座位（可能尚未开放预约）" else ""
            }catch(t:Throwable){seats=emptyList();handleError(t,"读取座位失败")}
            finally{busy=false}
        }
    }
    fun loadRooms(){
        val s=session?:return
        busy=true;status="正在读取自习室…"
        scope.launch{
            try{
                val env=withContext(Dispatchers.IO){LibraryApi.seatMenu(s)}
                val list=LibParser.parseRooms(env);rooms=list
                if(list.isEmpty()){selectedRoomId=0L;status="没有可预约的自习室"}else{
                    if(list.none{it.id==selectedRoomId})selectedRoomId=list.first().id
                    if(status.startsWith("正在读取"))status=""
                }
            }catch(t:Throwable){handleError(t,"读取自习室失败")}
            finally{busy=false}
        }
    }
    fun handleLogin(raw:String,cookie:String){
        showLogin=false
        scope.launch{
            busy=true;status="正在完成登录…"
            try{
                val initial=LibParser.parseUserInfo(raw,cookie)
                val finalSession=if(initial==null||initial.token.isBlank()||initial.accNo.isBlank()){
                    val env=withContext(Dispatchers.IO){LibraryApi.userInfo(cookie)}
                    LibParser.parseUserInfoResponse(initial?:LibSession("",cookie,"","",""),env)
                }else initial
                if(finalSession.token.isBlank()){status="未获取到图书馆登录凭据，请重试";busy=false;return@launch}
                if(!LibraryStore.saveSession(context,finalSession)){status="登录成功但保存会话失败";busy=false;return@launch}
                session=finalSession;rooms=emptyList();seats=emptyList();selectedRoomId=0L;status="登录成功"
            }catch(t:Throwable){handleError(t,"登录失败")}
            finally{busy=false}
        }
    }
    fun submitReservation(seat:LibSeat,start:String,end:String){
        val s=session?:return
        seatDialog=null;busy=true;status="正在提交预约…"
        scope.launch{
            try{
                val msg=withContext(Dispatchers.IO){LibraryApi.reserve(s,seat.devId,date,start,end)}
                status="$msg：${seat.devName} ${start}-${end}";loadSeats()
            }catch(t:Throwable){handleError(t,"预约失败")}
            finally{busy=false}
        }
    }
    fun logout(){LibraryStore.clearSession(context);session=null;rooms=emptyList();seats=emptyList();selectedRoomId=0L;status="已退出登录"}
    fun openOfficial(){runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("http://zwyd.hbpu.edu.cn/#/ic/home")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.onFailure{status="未找到可用浏览器"}}

    LaunchedEffect(session?.token){if(session!=null)loadRooms()}
    LaunchedEffect(selectedRoomId,date,session?.token){if(session!=null&&selectedRoomId!=0L)loadSeats()}

    val filtered=seats.filter{query.isBlank()||it.devName.contains(query,true)}

    Column(Modifier.fillMaxSize().background(Color(0xFFF5F8FC)).statusBarsPadding().navigationBarsPadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("‹ 返回")}
            Text("图书馆预约",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=18.sp)
            if(session!=null)TextButton(onClick={loadSeats()},enabled=!busy){Text("刷新")}
        }
        if(status.isNotBlank())Text(status,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=3.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.primary,maxLines=4)
        if(session==null){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Spacer(Modifier.height(8.dp))
                Text("图书馆座位预约",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                Text("使用学校统一身份认证登录；预约成功后需在开始前 30 分钟至开始后 30 分钟内签到。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick={showLogin=true},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy)"处理中…" else "统一身份认证登录")}
                Text("登录态（token 与 cookie）使用 Keystore 加密保存在本机，不保存账号密码。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }else{
            LazyColumn(Modifier.fillMaxSize().weight(1f).padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(top=6.dp,bottom=20.dp)){
                item{
                    Surface(shape=RoundedCornerShape(18.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
                        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Column(Modifier.weight(1f)){Text(session!!.name.ifBlank{"图书馆用户"} + " · " + session!!.accNo,fontSize=13.sp,fontWeight=FontWeight.Medium);Text(session!!.logonName,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                                TextButton(onClick={logout()},enabled=!busy){Text("退出")}
                            }
                            Box{
                                OutlinedButton(onClick={roomMenu=true},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(selectedRoom?.path ?: "选择自习室",maxLines=2,fontSize=12.sp)}
                                DropdownMenu(expanded=roomMenu,onDismissRequest={roomMenu=false}){
                                    rooms.forEach{r->DropdownMenuItem(text={Text("${r.path} · 余 ${r.remain}",fontSize=12.sp)},onClick={selectedRoomId=r.id;roomMenu=false})}
                                }
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                                Text("日期",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                listOf(today,today.plusDays(1)).forEach{d->
                                    FilterChip(selected=date==d,onClick={date=d},label={Text(if(d==today)"今天 ${d.monthValue}/${d.dayOfMonth}" else "明天 ${d.monthValue}/${d.dayOfMonth}",fontSize=12.sp)},enabled=!busy)
                                }
                            }
                            OutlinedTextField(value=query,onValueChange={query=it},modifier=Modifier.fillMaxWidth(),label={Text("搜索座位号")},singleLine=true,enabled=!busy)
                            Text("共 ${seats.size} 个座位；点座位选择时段并提交预约。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if(filtered.isEmpty()){
                    item{Text(if(busy)"正在加载…" else "没有匹配的座位",Modifier.fillMaxWidth().padding(20.dp),fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                }
                items(filtered,key={it.devId}){seat->
                    val blocked=(seat.devProp and 1)!=0
                    val occupied=seat.occupied.count{(it.status and 128)==0}
                    Surface(shape=RoundedCornerShape(14.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth().clickable(enabled=!busy&&!blocked){seatDialog=seat}){
                        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){
                                Text(seat.devName,fontSize=14.sp,fontWeight=FontWeight.Medium,color=if(blocked)Color.Gray else MaterialTheme.colorScheme.onSurface)
                                Text("${seat.openStart}-${seat.openEnd} · ${if(occupied>0)"有 $occupied 段预约" else "暂无预约记录"}",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(if(blocked)"网页端不可预约" else "选择时段",fontSize=12.sp,color=if(blocked)Color.Gray else MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                item{
                    Column(Modifier.fillMaxWidth().padding(top=6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        OutlinedButton(onClick={openOfficial()},modifier=Modifier.fillMaxWidth()){Text("打开官方预约页（签到/暂离/取消）")}
                        Text("预约开放与取消时间以图书馆系统为准；通常可预约今明两天，22:30 后开放次日。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if(showLogin)LibraryLoginDialog(onDismiss={showLogin=false},onLogin={raw,cookie->handleLogin(raw,cookie)})
    seatDialog?.let{seat->LibrarySeatDialog(seat,date,busy,onDismiss={seatDialog=null},onSubmit={start,end->submitReservation(seat,start,end)})}
}

@Composable private fun LibrarySeatDialog(seat:LibSeat,date:LocalDate,busy:Boolean,onDismiss:()->Unit,onSubmit:(String,String)->Unit){
    val openStart=LibTime.parseClock(seat.openStart)?:420
    val openEnd=LibTime.parseClock(seat.openEnd)?:1320
    val minMin=seat.rule.minMinutes.coerceIn(1,1440)
    val maxMin=seat.rule.maxMinutes.coerceAtLeast(minMin)
    val interval=seat.rule.interval.coerceIn(1,1440)
    val now=LocalTime.now();val nowMin=now.hour*60+now.minute
    val isToday=date==LocalDate.now()
    val allStart=generateSequence(openStart){if(it+interval<=openEnd-minMin)it+interval else null}.toList()
    val startOptions=allStart.filter{!isToday||it>nowMin}
    val defaultStart=startOptions.firstOrNull()?:openStart
    var start by remember(seat.devId,date){mutableStateOf(LibTime.formatClock(defaultStart))}
    var end by remember(seat.devId,date){mutableStateOf(LibTime.formatClock((defaultStart+minOf(maxMin,120)).coerceAtMost(openEnd)))}
    var startMenu by remember{mutableStateOf(false)}
    var endMenu by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val startMin=LibTime.parseClock(start)?:defaultStart
    val endOptions=generateSequence(openStart+minMin){if(it+interval<=openEnd)it+interval else null}.toList().filter{it>startMin}
    val occupiedToday=seat.occupied.filter{o->
        if((o.status and 128)!=0)return@filter false
        val a=LibTime.parseDateTime(o.start);val b=LibTime.parseDateTime(o.end);a!=null&&b!=null&&!b.toLocalDate().isBefore(date)&&!a.toLocalDate().isAfter(date)
    }
    LaunchedEffect(start){
        val e=LibTime.parseClock(end)?:0
        if(e<=startMin)endOptions.firstOrNull()?.let{end=LibTime.formatClock(it)}
    }
    fun validate():String?{
        val s=LibTime.parseClock(start)?:return "请选择开始时间"
        val e=LibTime.parseClock(end)?:return "请选择结束时间"
        if(s>=e)return "结束时间必须晚于开始时间"
        if(s<openStart||e>openEnd)return "时间需在 ${seat.openStart}-${seat.openEnd} 内"
        val dur=e-s
        if(dur<minMin)return "预约时长不能少于 $minMin 分钟"
        if(dur>maxMin)return "预约时长不能超过 $maxMin 分钟"
        if(isToday&&s<=nowMin)return "开始时间需晚于当前时间"
        val a=LocalDateTime.of(date,LocalTime.of(s/60,s%60))
        val b=LocalDateTime.of(date,LocalTime.of(e/60,e%60))
        for(o in seat.occupied){
            if((o.status and 128)!=0)continue
            val os=LibTime.parseDateTime(o.start)?:continue;val oe=LibTime.parseDateTime(o.end)?:continue
            if(os.isBefore(b)&&oe.isAfter(a))return "该时段已被预约：${o.start.take(16)} - ${o.end.take(16)}"
        }
        return null
    }
    HubDialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(shape=RoundedCornerShape(20.dp),modifier=Modifier.fillMaxWidth(0.94f).padding(16.dp)){
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(seat.devName,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                Text("${date} · 开放 ${seat.openStart}-${seat.openEnd} · 时长 $minMin-$maxMin 分钟",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(startOptions.isEmpty())Text("今天已无可预约时段，请选择明天。",fontSize=13.sp,color=Color(0xFFB91C1C))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("开始",fontSize=12.sp)
                    Box{
                        OutlinedButton(onClick={startMenu=true},enabled=!busy&&startOptions.isNotEmpty()){Text(start,fontSize=13.sp)}
                        DropdownMenu(expanded=startMenu,onDismissRequest={startMenu=false}){startOptions.forEach{t->DropdownMenuItem(text={Text(LibTime.formatClock(t),fontSize=13.sp)},onClick={start=LibTime.formatClock(t);startMenu=false})}}
                    }
                    Text("结束",fontSize=12.sp)
                    Box{
                        OutlinedButton(onClick={endMenu=true},enabled=!busy&&endOptions.isNotEmpty()){Text(end,fontSize=13.sp)}
                        DropdownMenu(expanded=endMenu,onDismissRequest={endMenu=false}){endOptions.forEach{t->DropdownMenuItem(text={Text(LibTime.formatClock(t),fontSize=13.sp)},onClick={end=LibTime.formatClock(t);endMenu=false})}}
                    }
                }
                if(occupiedToday.isNotEmpty()){
                    Text("已有预约",fontSize=12.sp,fontWeight=FontWeight.Medium)
                    occupiedToday.take(8).forEach{o->Text("${o.start} - ${o.end}",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                }
                if(error.isNotBlank())Text(error,fontSize=12.sp,color=Color(0xFFB91C1C))
                Text("预约成功后请按时签到；开始前 30 分钟至开始后 30 分钟内未签到会记违约。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.fillMaxWidth()){
                    TextButton(onClick=onDismiss,enabled=!busy,modifier=Modifier.weight(1f)){Text("取消")}
                    Button(onClick={
                        val err=validate()
                        if(err!=null)error=err else onSubmit(start,end)
                    },enabled=!busy&&startOptions.isNotEmpty(),modifier=Modifier.weight(1f)){Text(if(busy)"提交中…" else "提交预约")}
                }
            }
        }
    }
}
