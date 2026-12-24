package edu.hbpu.hub

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64 as AndroidBase64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

class JwxtSystemActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        setContent{
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF5577D8),background=Color(0xFFF8F9FC),surface=Color.White)){
                JwxtSystemScreen(onBack={finish()})
            }
        }
    }
}

@Composable private fun JwxtSystemScreen(onBack:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val api=remember{JwxtDirectApi()}
    val saved=remember{JwxtStore.loadCredentials(context)}
    var session by remember{mutableStateOf(JwxtDirectStore.loadSession(context))}
    var username by remember{mutableStateOf(saved?.first ?: session?.username ?: "")}
    var password by remember{mutableStateOf(saved?.second ?: "")}
    var saveCreds by remember{mutableStateOf(saved!=null)}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var tab by remember{mutableIntStateOf(0)}
    var captchaFlow by remember{mutableStateOf<JwxtDirectApi.LoginFlow?>(null)}
    var captchaImage by remember{mutableStateOf<String?>(null)}
    var captchaCode by remember{mutableStateOf("")}
    var grades by remember{mutableStateOf<List<JwxtGrade>>(emptyList())}
    var gpa by remember{mutableStateOf<JwxtGpaResult?>(null)}
    var schedule by remember{mutableStateOf<List<JwxtScheduleCourse>>(emptyList())}
    var exams by remember{mutableStateOf<List<JwxtExam>>(emptyList())}
    var loadedGrades by remember{mutableStateOf(false)}
    var loadedSchedule by remember{mutableStateOf(false)}
    var loadedExams by remember{mutableStateOf(false)}
    var termTitle by remember{mutableStateOf("")}
    var gpaCourses by remember{mutableStateOf<List<JwxtGpaCourse>>(emptyList())}
    var showGpaEdit by remember{mutableStateOf(false)}
    var gpaEditIndex by remember{mutableStateOf<Int?>(null)}
    var gpaName by remember{mutableStateOf("")}
    var gpaCredit by remember{mutableStateOf("")}
    var gpaScore by remember{mutableStateOf("")}
    var gpaNature by remember{mutableStateOf("正常考试")}
    var gpaError by remember{mutableStateOf("")}
    var showImportConfirm by remember{mutableStateOf(false)}

    fun handleError(t:Throwable,prefix:String){
        if(t is JwxtAuthException){JwxtDirectStore.clear(context);session=null;grades=emptyList();schedule=emptyList();exams=emptyList();gpa=null;loadedGrades=false;loadedSchedule=false;loadedExams=false;status="教务会话已过期，请重新登录"}
        else status="$prefix：${t.message?:t.javaClass.simpleName}"
    }
    fun loadGrades(){
        val s=session?:return
        busy=true;status="正在读取成绩…"
        scope.launch{
            try{
                val list=withContext(Dispatchers.IO){api.grades(s)};grades=list;gpa=JwxtGpa.compute(list);loadedGrades=true;status=if(list.isEmpty())"暂无成绩" else ""
            }catch(t:Throwable){handleError(t,"读取成绩失败")}finally{busy=false}
        }
    }
    fun loadSchedule(){
        val s=session?:return;val term=JwxtDirectParser.currentTerm();termTitle=term.title
        busy=true;status="正在读取课表…"
        scope.launch{
            try{
                val list=withContext(Dispatchers.IO){api.schedule(s,term)};schedule=list;loadedSchedule=true;status=if(list.isEmpty())"当前学期暂无课表" else ""
            }catch(t:Throwable){handleError(t,"读取课表失败")}finally{busy=false}
        }
    }
    fun loadExams(){
        val s=session?:return;val term=JwxtDirectParser.currentTerm();termTitle=term.title
        busy=true;status="正在读取考试…"
        scope.launch{
            try{
                val list=withContext(Dispatchers.IO){api.exams(s,term)};exams=list;loadedExams=true;status=if(list.isEmpty())"当前学期暂无考试安排" else ""
            }catch(t:Throwable){handleError(t,"读取考试失败")}finally{busy=false}
        }
    }
    fun finishLogin(outcome:JwxtLoginOutcome,flow:JwxtDirectApi.LoginFlow){
        when(outcome){
            is JwxtLoginOutcome.Success->{
                val s=outcome.session
                if(saveCreds)JwxtStore.saveCredentials(context,username,password)
                val sessionToSave=s.copy(name=s.name.ifBlank{username})
                if(!JwxtDirectStore.saveSession(context,sessionToSave)){busy=false;status="登录成功但保存会话失败";return}
                session=sessionToSave;captchaFlow=null;captchaImage=null;captchaCode="";busy=false;status="登录成功";tab=0;loadedGrades=false;loadedSchedule=false;loadedExams=false;loadGrades()
            }
            is JwxtLoginOutcome.Challenge->{captchaFlow=flow;captchaImage=outcome.imageBase64;captchaCode="";busy=false;status="请输入验证码"}
            is JwxtLoginOutcome.Failure->{captchaFlow=null;captchaImage=null;busy=false;status=outcome.message}
        }
    }
    fun startLogin(){
        val u=username.trim();if(u.isEmpty()||password.isEmpty()){status="请输入教务账号和密码";return}
        if(busy)return
        busy=true;status="正在登录教务系统…"
        scope.launch{
            try{
                val flow=api.LoginFlow()
                val challenge=withContext(Dispatchers.IO){flow.prepare()}
                if(challenge!=null){captchaFlow=flow;captchaImage=challenge.imageBase64;captchaCode="";busy=false;status="请输入验证码"}
                else{val outcome=withContext(Dispatchers.IO){flow.submit(u,password,null)};finishLogin(outcome,flow)}
            }catch(t:Throwable){busy=false;handleError(t,"登录失败")}
        }
    }
    fun submitCaptcha(){
        val flow=captchaFlow?:return;val code=captchaCode.trim()
        if(code.isBlank()){status="请输入验证码";return}
        busy=true;status="正在验证登录…"
        scope.launch{
            try{val outcome=withContext(Dispatchers.IO){flow.submit(username.trim(),password,code)};finishLogin(outcome,flow)}
            catch(t:Throwable){busy=false;handleError(t,"登录失败")}
        }
    }
    fun refresh(){when(tab){0->loadGrades();1->loadSchedule();2->loadExams();else->{}}}
    fun logout(){JwxtDirectStore.clear(context);session=null;grades=emptyList();schedule=emptyList();exams=emptyList();gpa=null;loadedGrades=false;loadedSchedule=false;loadedExams=false;status="已退出登录";tab=0}
    fun importToGpa(){
        val rows=JwxtGpa.bestCourses(grades).filter{it.credit>0}
        if(rows.isEmpty()){status="暂无可导入的成绩";return}
        gpaCourses=rows.map{JwxtGpaCourse(it.name,it.credit,it.scoreNumber?:0.0,it.gradeNature)};tab=3;status="已导入 ${gpaCourses.size} 门课程到 GPA 计算"
    }
    fun importSchedule(){
        val list=JwxtImport.parse(JwxtDirectParser.scheduleRaw(schedule))
        if(list.isEmpty()){status="课表为空";return}
        val plan=PlanStore.load(context);val term=plan.currentTerm(LocalDate.now())
        val updated=JwxtOnline.mergeSchedule(plan,term.title,list,JwxtSync.manualMigrated(context))
        PlanStore.save(context,updated);JwxtSync.setManualMigrated(context);JwxtSync.record(context,"手动导课：${list.size} 门课程")
        showImportConfirm=false;status="已导入 ${list.size} 门课程到「${term.title}」"
    }
    fun openGpaEdit(index:Int?){
        gpaEditIndex=index
        if(index!=null&&index in gpaCourses.indices){val c=gpaCourses[index];gpaName=c.name;gpaCredit=formatNumber(c.credit);gpaScore=formatNumber(c.score);gpaNature=c.nature}
        else{gpaName="";gpaCredit="";gpaScore="";gpaNature="正常考试"}
        gpaError="";showGpaEdit=true
    }
    fun saveGpaEdit(){
        val name=gpaName.trim();val credit=gpaCredit.trim().toDoubleOrNull();val score=gpaScore.trim().toDoubleOrNull()
        if(name.isEmpty()){gpaError="请输入课程名称";return}
        if(credit==null||credit<=0){gpaError="请输入有效学分";return}
        if(score==null||score<0||score>100){gpaError="请输入 0-100 的成绩";return}
        val item=JwxtGpaCourse(name,credit,score,gpaNature)
        gpaCourses=if(gpaEditIndex!=null)gpaCourses.toMutableList().also{it[gpaEditIndex!!]=item} else gpaCourses+item
        showGpaEdit=false
    }

    LaunchedEffect(tab,session?.username){
        if(session!=null){when(tab){0->if(!loadedGrades)loadGrades();1->if(!loadedSchedule)loadSchedule();2->if(!loadedExams)loadExams()}}
    }

    Column(Modifier.fillMaxSize().background(Color(0xFFF8F9FC)).statusBarsPadding().navigationBarsPadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("‹ 返回")}
            Text("教务系统",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=18.sp)
            if(session!=null)TextButton(onClick={refresh()},enabled=!busy){Text("刷新")}
        }
        if(status.isNotBlank())Text(status,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=3.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.primary,maxLines=4)
        if(session==null){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Spacer(Modifier.height(8.dp))
                Text("教务系统",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                Text("直接查询正方教务成绩、课表、考试并计算 GPA。账号密码仅用于本机 RSA 加密登录。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value=username,onValueChange={username=it},modifier=Modifier.fillMaxWidth(),label={Text("学号")},singleLine=true,enabled=!busy)
                OutlinedTextField(value=password,onValueChange={password=it},modifier=Modifier.fillMaxWidth(),label={Text("教务密码")},singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=!busy)
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked=saveCreds,onCheckedChange={saveCreds=it},enabled=!busy)
                    Text("登录成功后保存教务账密（本机加密）",fontSize=12.sp)
                }
                Button(onClick={startLogin()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy)"正在登录…" else "登录教务系统")}
                TextButton(onClick={context.startActivity(Intent(context,JwxtActivity::class.java))},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("使用网页登录/导入课表（备用）",fontSize=12.sp)}
                Text("如学校要求验证码，登录时会显示验证码图片。登录态 cookie 使用 Keystore 加密保存。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }else{
            val tabs=listOf("成绩","课表","考试","GPA")
            TabRow(selectedTabIndex=tab){tabs.forEachIndexed{i,t->Tab(selected=tab==i,onClick={tab=i},text={Text(t)})}
            }
            Box(Modifier.fillMaxSize().weight(1f)){
                when(tab){
                    0->GradesTab(grades,gpa,busy,onImport={importToGpa()},onRefresh={loadGrades()})
                    1->ScheduleTab(schedule,termTitle,busy,onImport={showImportConfirm=true},onRefresh={loadSchedule()})
                    2->ExamsTab(exams,busy,onRefresh={loadExams()})
                    else->GpaTab(gpaCourses,onImport={importToGpa()},onAdd={openGpaEdit(null)},onEdit={openGpaEdit(it)},onDelete={i->gpaCourses=gpaCourses.toMutableList().also{it.removeAt(i)}},onClear={gpaCourses=emptyList()})
                }
            }
        }
    }
    if(captchaImage!=null){
        val image=captchaImage.orEmpty()
        val bytes=runCatching{AndroidBase64.decode(image,AndroidBase64.DEFAULT)}.getOrNull()
        val bmp=remember(image){if(bytes==null)null else runCatching{BitmapFactory.decodeByteArray(bytes,0,bytes.size)}.getOrNull()}
        HubAlertDialog(onDismissRequest={captchaImage=null;captchaFlow=null;busy=false},title={Text("教务验证码")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){if(bmp!=null)Image(bmp.asImageBitmap(),contentDescription="验证码",modifier=Modifier.fillMaxWidth().height(90.dp).background(Color.White));OutlinedTextField(value=captchaCode,onValueChange={captchaCode=it.filter{c->c.isLetterOrDigit()}.take(8)},label={Text("验证码")},singleLine=true)}},confirmButton={TextButton(onClick={submitCaptcha()},enabled=!busy){Text("登录")}},dismissButton={TextButton(onClick={captchaImage=null;captchaFlow=null;busy=false}){Text("取消")}})
    }
    if(showImportConfirm){
        HubAlertDialog(onDismissRequest={showImportConfirm=false},title={Text("导入课表")},text={Text("将用当前教务课表覆盖本地当前学期的课程，是否继续？")},confirmButton={TextButton(onClick={importSchedule()}){Text("覆盖导入")}},dismissButton={TextButton(onClick={showImportConfirm=false}){Text("取消")}})
    }
    if(showGpaEdit){
        HubAlertDialog(onDismissRequest={showGpaEdit=false},title={Text(if(gpaEditIndex==null)"添加 GPA 课程" else "编辑 GPA 课程")},text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedTextField(value=gpaName,onValueChange={gpaName=it},label={Text("课程名称")},singleLine=true)
            OutlinedTextField(value=gpaCredit,onValueChange={gpaCredit=it},label={Text("学分")},singleLine=true)
            OutlinedTextField(value=gpaScore,onValueChange={gpaScore=it},label={Text("成绩（0-100）")},singleLine=true)
            Text("成绩性质",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("正常考试","补考","重修").forEach{n->FilterChip(selected=gpaNature==n,onClick={gpaNature=n},label={Text(n,fontSize=11.sp)})}}
            if(gpaError.isNotBlank())Text(gpaError,color=Color(0xFFB91C1C),fontSize=12.sp)
        }},confirmButton={TextButton(onClick={saveGpaEdit()}){Text("保存")}},dismissButton={TextButton(onClick={showGpaEdit=false}){Text("取消")}})
    }
}

@Composable private fun GradesTab(grades:List<JwxtGrade>,gpa:JwxtGpaResult?,busy:Boolean,onImport:()->Unit,onRefresh:()->Unit){
    LazyColumn(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(top=8.dp,bottom=24.dp)){
        item{
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    GpaMetric("教务 GPA",gpa?.official,Modifier.weight(1f))
                    GpaMetric("湖理规则 GPA",gpa?.rule,Modifier.weight(1f))
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    GpaMetric("百分制加权",gpa?.percent,Modifier.weight(1f))
                    GpaMetric("学分",gpa?.credits,Modifier.weight(1f),suffix="")
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(onClick={onImport()},enabled=!busy&&grades.isNotEmpty(),modifier=Modifier.weight(1f)){Text("导入 GPA 计算")}
                    OutlinedButton(onClick={onRefresh()},enabled=!busy,modifier=Modifier.weight(1f)){Text("刷新成绩")}
                }
                Text("共 ${grades.size} 条成绩；同名课程按最高成绩计算；“教务 GPA”使用教务返回的学分绩点。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        itemsIndexed(grades){i,g->
            Surface(shape=RoundedCornerShape(14.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(g.name,Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.Medium)
                        Text(g.scoreText.ifBlank{"—"},fontSize=15.sp,fontWeight=FontWeight.Bold,color=Color(0xFF3355AA))
                    }
                    Text(listOf("${formatNumber(g.credit)} 学分",g.gradeNature,g.teacher).filter{it.isNotBlank()}.joinToString(" · "),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(listOf(g.term,g.officialPoint?.let{"绩点 ${formatNumber(it)}"}?:"",g.courseNature).filter{it.isNotBlank()}.joinToString(" · "),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable private fun ScheduleTab(courses:List<JwxtScheduleCourse>,termTitle:String,busy:Boolean,onImport:()->Unit,onRefresh:()->Unit){
    val sorted=courses.sortedWith(compareBy<JwxtScheduleCourse>{it.day}.thenBy{it.first})
    LazyColumn(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(top=8.dp,bottom=24.dp)){
        item{
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(termTitle,fontSize=13.sp,fontWeight=FontWeight.Medium)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(onClick={onImport()},enabled=!busy&&courses.isNotEmpty(),modifier=Modifier.weight(1f)){Text("导入到当前课表")}
                    OutlinedButton(onClick={onRefresh()},enabled=!busy,modifier=Modifier.weight(1f)){Text("刷新课表")}
                }
            }
        }
        items(sorted,key={it.day.toString()+"|"+it.first+"|"+it.name+"|"+it.weeks}){c->
            Surface(shape=RoundedCornerShape(14.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    Text(c.name,fontSize=14.sp,fontWeight=FontWeight.Medium)
                    Text("周${listOf("一","二","三","四","五","六","日").getOrElse(c.day-1){"?"}} 第${c.first}-${c.last}节 · ${c.weeks}",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(listOf(c.room,c.teacher).filter{it.isNotBlank()}.joinToString(" · "),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable private fun ExamsTab(exams:List<JwxtExam>,busy:Boolean,onRefresh:()->Unit){
    LazyColumn(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(top=8.dp,bottom=24.dp)){
        item{OutlinedButton(onClick={onRefresh()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("刷新考试")}}
        items(exams,key={it.name+"|"+it.time+"|"+it.room+"|"+it.seat}){e->
            Surface(shape=RoundedCornerShape(14.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    Text(e.name,fontSize=14.sp,fontWeight=FontWeight.Medium)
                    if(e.time.isNotBlank())Text(e.time,fontSize=12.sp,color=Color(0xFF3355AA))
                    Text(listOf(e.type,e.campus,e.room,e.seat,e.credit).filter{it.isNotBlank()}.joinToString(" · "),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(e.teacher.isNotBlank())Text(e.teacher,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable private fun GpaTab(courses:List<JwxtGpaCourse>,onImport:()->Unit,onAdd:()->Unit,onEdit:(Int)->Unit,onDelete:(Int)->Unit,onClear:()->Unit){
    val result=JwxtGpa.manual(courses)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(top=8.dp,bottom=24.dp)){
        item{
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    GpaMetric("湖理规则 GPA",result.rule,Modifier.weight(1f))
                    GpaMetric("学分",result.credits,Modifier.weight(1f),suffix="")
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(onClick={onImport()},modifier=Modifier.weight(1f),enabled=courses.isEmpty()||true){Text("从成绩导入")}
                    OutlinedButton(onClick={onAdd()},modifier=Modifier.weight(1f)){Text("添加课程")}
                }
                if(courses.isNotEmpty())OutlinedButton(onClick={onClear()},modifier=Modifier.fillMaxWidth()){Text("清空")}
                Text("规则：正常 90+ 4.5 / 80+ 3.5 / 70+ 2.5 / 60+ 1.5；补考合格 1.0；重修 90+ 4.0 / 80+ 3.0 / 70+ 2.0 / 60+ 1.0。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        itemsIndexed(courses){i,c->
            Surface(shape=RoundedCornerShape(14.dp),color=Color.White,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth().clickable{onEdit(i)}){
                Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){Text(c.name,fontSize=14.sp,fontWeight=FontWeight.Medium);Text("${formatNumber(c.credit)} 学分 · ${formatNumber(c.score)} 分 · ${c.nature} · 绩点 ${formatNumber(JwxtGpa.gradePoint(c.score,c.nature))}",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    TextButton(onClick={onDelete(i)}){Text("删除",fontSize=12.sp,color=Color(0xFFB91C1C))}
                }
            }
        }
    }
}

@Composable private fun GpaMetric(label:String,value:Double?,modifier:Modifier=Modifier,suffix:String?=null){
    val text=when{value==null->"—";suffix!=null->String.format(Locale.US,"%.2f",value)+suffix;else->String.format(Locale.US,"%.2f",value)}
    Surface(shape=RoundedCornerShape(14.dp),color=Color(0xFFEEF3FF),modifier=modifier){
        Column(Modifier.padding(10.dp)){Text(text,fontSize=18.sp,fontWeight=FontWeight.Bold,color=Color(0xFF3355AA));Text(label,fontSize=11.sp,color=Color(0xFF667699))}
    }
}
private fun formatNumber(v:Double):String=if(v%1.0==0.0)v.toInt().toString() else String.format(Locale.US,"%.1f",v)
