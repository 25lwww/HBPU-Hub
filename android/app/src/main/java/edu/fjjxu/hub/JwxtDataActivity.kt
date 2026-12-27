package edu.fjjxu.hub

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal data class JwxtDataColors(val bg:Color,val surface:Color,val fg:Color,val secondary:Color,val accent:Color,val danger:Color)
private data class GpaStats(val gpa:String,val percentageGpa:String,val credits:Double,val count:Int)

fun openJwxtData(context:android.content.Context,mode:String){
    context.startActivity(Intent(context,JwxtDataActivity::class.java).putExtra("mode",mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** 教务成绩查询 / 考试安排。 */
class JwxtDataActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){override fun handleOnBackPressed(){finish()}})
        val mode=intent.getStringExtra("mode")?:"grades"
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
            MaterialTheme(colorScheme=scheme){
                HubInteractionFeedback{JwxtDataScreen(mode,colors,onBack={finish()})}
            }
        }
    }
}

@Composable private fun JwxtDataScreen(mode:String,colors:JwxtDataColors,onBack:()->Unit){
    val context=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var loading by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var grades by remember{mutableStateOf<List<JwxtApi.Grade>>(emptyList())}
    var exams by remember{mutableStateOf<List<JwxtApi.Exam>>(emptyList())}
    var unpublished by remember{mutableStateOf<List<JwxtApi.SelectedCourse>>(emptyList())}
    var unpublishedStatus by remember{mutableStateOf("")}
    var term by remember{mutableStateOf(PlanStore.load(context).currentTerm())}
    val title=if(mode=="exams")"考试安排" else "成绩查询"

    fun load(){
        if(loading)return
        loading=true;message="正在查询…";unpublishedStatus=""
        val t=term
        scope.launch{
            if(mode=="exams"){
                when(val r=withContext(Dispatchers.IO){JwxtApi.fetchExams(context,t)}){
                    is JwxtApi.ApiResult.Ok->{exams=r.data;message=if(r.data.isEmpty())"暂无考试安排" else ""}
                    JwxtApi.ApiResult.Expired->message="教务登录已失效，自动登录未成功，请先打开教务系统重新登录"
                    is JwxtApi.ApiResult.Error->message="查询失败：${r.message}"
                }
            }else{
                when(val r=withContext(Dispatchers.IO){JwxtApi.fetchGrades(context,t,allTerms=true)}){
                    is JwxtApi.ApiResult.Ok->{
                        grades=r.data.sortedWith(compareByDescending<JwxtApi.Grade>{it.time.ifBlank{"1970-01-01 00:00:00"}})
                        message=if(r.data.isEmpty())"暂无成绩" else ""
                        when(val s=withContext(Dispatchers.IO){JwxtApi.fetchSelectedCourses(context,t)}){
                            is JwxtApi.ApiResult.Ok->unpublished=unpublishedCourses(grades,s.data)
                            JwxtApi.ApiResult.Expired->{if(grades.isNotEmpty())unpublishedStatus="未公布成绩列表读取失败：教务登录已失效"}
                            is JwxtApi.ApiResult.Error->unpublishedStatus="未公布成绩列表读取失败：${s.message}"
                        }
                    }
                    JwxtApi.ApiResult.Expired->message="教务登录已失效，自动登录未成功，请先打开教务系统重新登录"
                    is JwxtApi.ApiResult.Error->message="查询失败：${r.message}"
                }
            }
            loading=false
        }
    }
    LaunchedEffect(mode){term=PlanStore.load(context).currentTerm();load()}

    Column(Modifier.fillMaxSize().background(colors.bg).windowInsetsPadding(WindowInsets.safeDrawing)){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("返回",color=colors.accent)}
            Text(title,Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
            TextButton(onClick={load()},enabled=!loading){Text("刷新",color=colors.accent)}
        }
        Text(if(mode=="exams")"${term.title} · 数据来自正方教务（考试查询）" else "全部学期 · 数据来自正方教务（成绩查询）",
            fontSize=11.sp,color=colors.secondary,modifier=Modifier.padding(horizontal=16.dp))
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=6.dp),color=colors.accent)
        if(message.isNotBlank()){
            Text(message,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),fontSize=12.sp,
                color=if(message.startsWith("查询失败")||message.contains("失效"))colors.danger else colors.secondary)
            if(message.contains("失效")){
                TextButton(onClick={context.startActivity(Intent(context,JwxtToolActivity::class.java).putExtra("name","教务系统").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}){
                    Text("去教务系统重新登录",color=colors.accent)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=14.dp).padding(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(mode=="exams"){
                exams.forEach{exam->ExamCard(exam,colors)}
            }else{
                if(grades.isNotEmpty())GpaSummary(grades,colors)
                if(!loading)UnpublishedSection(unpublished,unpublishedStatus,colors)
                grades.forEach{grade->GradeCard(grade,colors)}
            }
        }
    }
}

private fun normalizeGradeTitle(s:String)=courseTitleKey(s).replace(Regex("\\s+"),"").replace('（','(').replace('）',')')

private fun unpublishedCourses(grades:List<JwxtApi.Grade>,selected:List<JwxtApi.SelectedCourse>):List<JwxtApi.SelectedCourse>{
    val gradeIds=grades.map{it.classId}.filter{it.isNotBlank()}.toSet()
    val gradeTitles=grades.map{normalizeGradeTitle(it.title)}.toSet()
    val useIds=gradeIds.isNotEmpty()
    return selected.filter{sc->
        if(useIds&&sc.classId.isNotBlank())sc.classId !in gradeIds
        else normalizeGradeTitle(sc.title) !in gradeTitles
    }.distinctBy{if(it.classId.isNotBlank())it.classId else normalizeGradeTitle(it.title)}
}

private fun calculateGpa(grades:List<JwxtApi.Grade>):GpaStats{
    val eligible=grades.mapNotNull{g->
        val pct=g.percentage.toDoubleOrNull()?:g.score.toDoubleOrNull()?:return@mapNotNull null
        val credit=g.credit.toDoubleOrNull()?:0.0
        if(pct<60.0||credit<=0.0)return@mapNotNull null
        val point=g.gpa.toDoubleOrNull()?:0.0
        val xfjd=g.xfjd.toDoubleOrNull()?.takeIf{it>0.0}?:(point*credit)
        Triple(pct,credit,xfjd)
    }
    val totalCredit=eligible.sumOf{it.second}
    if(totalCredit<=0.0)return GpaStats("--","--",0.0,0)
    val gpa=eligible.sumOf{it.third}/totalCredit
    val pct=eligible.sumOf{it.first*it.second}/totalCredit
    return GpaStats(String.format(Locale.US,"%.2f",gpa),String.format(Locale.US,"%.2f",pct),totalCredit,eligible.size)
}

@Composable private fun GpaSummary(grades:List<JwxtApi.Grade>,colors:JwxtDataColors){
    val stats=calculateGpa(grades)
    Surface(shape=RoundedCornerShape(14.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("GPA 统计",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Column(Modifier.weight(1f)){Text(stats.gpa,fontSize=22.sp,fontWeight=FontWeight.Bold,color=colors.accent);Text("GPA（计入 ${stats.count} 门）",fontSize=11.sp,color=colors.secondary)}
                Column(Modifier.weight(1f)){Text(stats.percentageGpa,fontSize=22.sp,fontWeight=FontWeight.Bold,color=colors.accent);Text("百分制 GPA",fontSize=11.sp,color=colors.secondary)}
                Column(Modifier.weight(1f)){Text(String.format(Locale.US,"%.1f",stats.credits),fontSize=22.sp,fontWeight=FontWeight.Bold,color=colors.accent);Text("计入学分",fontSize=11.sp,color=colors.secondary)}
            }
            Text("仅统计百分制成绩 ≥60 的课程；GPA=(学分×绩点)之和/学分之和。",fontSize=11.sp,color=colors.secondary)
        }
    }
}

@Composable private fun UnpublishedSection(list:List<JwxtApi.SelectedCourse>,status:String,colors:JwxtDataColors){
    Surface(shape=RoundedCornerShape(14.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text(if(list.isEmpty())"未公布成绩" else "未公布成绩（${list.size}）",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
            if(status.isNotBlank())Text(status,fontSize=12.sp,color=colors.danger)
            else if(list.isEmpty())Text("暂无未公布成绩",fontSize=12.sp,color=colors.secondary)
            else list.forEach{sc->
                Text(sc.title,fontSize=13.sp,fontWeight=FontWeight.Medium,color=colors.fg,maxLines=2,overflow=TextOverflow.Ellipsis)
                val meta=listOf(sc.teacher,sc.className).filter{it.isNotBlank()}.joinToString(" · ")
                if(meta.isNotBlank())Text(meta,fontSize=11.sp,color=colors.secondary)
            }
        }
    }
}

@Composable private fun GradeCard(g:JwxtApi.Grade,colors:JwxtDataColors){
    val displayScore=if(g.score.isBlank())"--" else if(g.score.toDoubleOrNull()==null&&g.percentage.isNotBlank())"${g.score}（${g.percentage}）" else g.score
    Surface(shape=RoundedCornerShape(14.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(verticalAlignment=Alignment.Top){
                Text(g.title,Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=colors.fg,maxLines=2,overflow=TextOverflow.Ellipsis)
                Spacer(Modifier.width(8.dp))
                Text(displayScore,fontSize=20.sp,fontWeight=FontWeight.Bold,color=colors.accent,maxLines=1)
            }
            val meta1=listOf("学分 ${g.credit.ifBlank{"--"}}","绩点 ${g.gpa.ifBlank{"--"}}",if(g.teacher.isNotBlank())"教师 ${g.teacher}" else "").filter{it.isNotBlank()}.joinToString(" · ")
            if(meta1.isNotBlank())Text(meta1,fontSize=11.sp,color=colors.secondary)
            val meta2=listOf(if(g.time.isNotBlank())"提交时间 ${g.time}" else "",if(g.submitter.isNotBlank())"提交人 ${g.submitter}" else "").filter{it.isNotBlank()}.joinToString(" · ")
            if(meta2.isNotBlank())Text(meta2,fontSize=11.sp,color=colors.secondary)
        }
    }
}

@Composable private fun ExamCard(e:JwxtApi.Exam,colors:JwxtDataColors){
    Surface(shape=RoundedCornerShape(14.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(e.title,fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=colors.fg,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(e.time.isNotBlank())Text("时间：${e.time}",fontSize=12.sp,color=colors.fg)
            val place=listOf(if(e.location.isNotBlank())"地点 ${e.location}" else "",if(e.seat.isNotBlank())"座位 ${e.seat}" else "").filter{it.isNotBlank()}.joinToString(" · ")
            if(place.isNotBlank())Text(place,fontSize=12.sp,color=colors.fg)
            val meta=listOf(e.examName,if(e.teacher.isNotBlank())"教师 ${e.teacher}" else "",e.note).filter{it.isNotBlank()}.joinToString(" · ")
            if(meta.isNotBlank())Text(meta,fontSize=11.sp,color=colors.secondary)
        }
    }
}
