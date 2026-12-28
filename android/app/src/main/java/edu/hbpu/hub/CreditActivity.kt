package edu.hbpu.hub

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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

fun openCredit(context:Context){
    context.startActivity(Intent(context,CreditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private object CreditProfile {
    private const val PREF="credit_profile"
    fun grade(c:Context):String=c.getSharedPreferences(PREF,0).getString("grade","2026")?: "2026"
    fun category(c:Context):String=c.getSharedPreferences(PREF,0).getString("category","理工类")?: "理工类"
    fun save(c:Context,grade:String,category:String){
        c.getSharedPreferences(PREF,0).edit().putString("grade",grade).putString("category",category).apply()
    }
}

private data class ModuleCredit(val name:String,val earned:Double,val required:Double)
private data class PassedCredit(val title:String,val group:String,val credit:Double,val score:String)
private data class CreditSummary(
    val modules:List<ModuleCredit>,val totalEarned:Double,val totalRequired:Double,
    val passed:List<PassedCredit>,val otherCredits:Double
)

private fun normalizeCreditTitle(s:String)=courseTitleKey(s).replace(Regex("\\s+"),"").replace('（','(').replace('）',')')

private fun creditModuleName(group:String):String?{
    val g=group.replace(" ","")
    return when{
        g.contains("自然科学")->"自然科学"
        g.contains("社会科学")->"社会科学"
        g.contains("美育")->"美育教育"
        g.contains("安全")||g.contains("健康")->"安全健康教育"
        g.contains("创新创业")||g.contains("职业素养")->"创新创业与职业素养类"
        g.isNotBlank()&&g!="未标注"->g
        else->null
    }
}

private fun passedGrade(g:JwxtApi.Grade):Boolean{
    g.percentage.toDoubleOrNull()?.let{return it>=60.0}
    g.score.toDoubleOrNull()?.let{return it>=60.0}
    val t=g.score.trim()
    if(t.isEmpty())return false
    if(t.contains("不及格")||t.contains("不合格")||t.contains("缺考")||t.contains("缓考"))return false
    return t.contains("优秀")||t.contains("良好")||t.contains("中等")||t.contains("及格")||t.contains("合格")||t.contains("通过")
}

private fun requiredCredits(grade:String,category:String):Map<String,Double>{
    val science=category=="理工类"
    return mapOf(
        "自然科学" to if(science)0.0 else 2.0,
        "社会科学" to if(science)2.0 else 0.0,
        "美育教育" to if(grade!="2026"&&category=="艺术类")0.0 else 1.0,
        "安全健康教育" to 1.0,
        "创新创业与职业素养类" to 0.0
    )
}

private fun buildCreditSummary(grades:List<JwxtApi.Grade>,courses:List<JwxtApi.CreditCourse>,grade:String,category:String):CreditSummary{
    val byCode=courses.filter{it.code.isNotBlank()}.associateBy{it.code}
    val byTitle=courses.associateBy{normalizeCreditTitle(it.title)}
    val req=requiredCredits(grade,category)
    val mutableEarned=req.keys.associateWith{mutableListOf<Double>()}.toMutableMap()
    val seen=HashSet<String>()
    val passed=mutableListOf<PassedCredit>()
    for(g in grades){
        if(!passedGrade(g))continue
        val title=normalizeCreditTitle(g.title)
        val mapped=byCode[g.courseCode]?:byTitle[title]
        val code=g.courseCode.ifBlank{mapped?.code.orEmpty()}
        val key=if(code.isNotBlank())"c:$code"else"t:$title"
        if(!seen.add(key))continue
        val group=g.courseGroup.ifBlank{mapped?.group.orEmpty()}
        val nature=g.courseNature.ifBlank{mapped?.nature.orEmpty()}
        val mod=creditModuleName(group)
        if(mapped==null&&mod==null&&!nature.contains("任选")&&!nature.contains("公选"))continue
        val credit=g.credit.toDoubleOrNull()?.takeIf{it>0.0}?:mapped?.credit?.toDoubleOrNull()?:0.0
        passed.add(PassedCredit(g.title,group.ifBlank{"未标注"},credit,g.score))
        if(mod!=null){mutableEarned.getOrPut(mod){mutableListOf()}.add(credit)}
    }
    val names=req.keys.toMutableList()
    for(p in passed){val mod=creditModuleName(p.group)?:continue;if(mod !in names)names.add(mod)}
    val modules=names.map{name->ModuleCredit(name,mutableEarned[name]?.sum()?:0.0,req[name]?:0.0)}
    val totalCredits=passed.sumOf{it.credit}
    val other=totalCredits-modules.sumOf{it.earned}
    return CreditSummary(modules,totalCredits,8.0,passed,other)
}

class CreditActivity:HapticActivity(){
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
            MaterialTheme(colorScheme=scheme){HubInteractionFeedback{CreditScreen(colors,onBack={finish()})}}
        }
    }
}

@Composable private fun CreditScreen(colors:JwxtDataColors,onBack:()->Unit){
    val context=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var loading by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var grades by remember{mutableStateOf<List<JwxtApi.Grade>>(emptyList())}
    var courses by remember{mutableStateOf<List<JwxtApi.CreditCourse>>(emptyList())}
    var summary by remember{mutableStateOf<CreditSummary?>(null)}
    var grade by remember{mutableStateOf(CreditProfile.grade(context))}
    var category by remember{mutableStateOf(CreditProfile.category(context))}
    var showSettings by remember{mutableStateOf(false)}

    fun recompute(){summary=buildCreditSummary(grades,courses,grade,category)}
    fun loadCache(){
        val g=JwxtCache.grades(context,JwxtCache.ALL_TERMS)
        grades=g.items
        courses=JwxtCache.creditCourses(context).items
        recompute()
        message=if(g.updatedAt<=0L&&courses.isEmpty())"暂无缓存，点击刷新" else ""
    }
    fun load(){
        if(loading)return
        loading=true;message="正在查询成绩与任选课课程库…"
        scope.launch{
            val term=PlanStore.load(context).currentTerm()
            val gResult=withContext(Dispatchers.IO){JwxtApi.fetchGrades(context,term,allTerms=true)}
            when(val g=gResult){
                is JwxtApi.ApiResult.Ok->{grades=g.data;JwxtCache.saveGrades(context,JwxtCache.ALL_TERMS,g.data)}
                JwxtApi.ApiResult.Expired->message="教务登录已失效，自动登录未成功，请先打开教务系统重新登录"
                is JwxtApi.ApiResult.Error->message="读取成绩失败：${g.message}"
            }
            if(gResult is JwxtApi.ApiResult.Ok){
                when(val r=withContext(Dispatchers.IO){JwxtApi.fetchCreditCourses(context)}){
                    is JwxtApi.ApiResult.Ok->{courses=r.data;JwxtCache.saveCreditCourses(context,r.data);message=""}
                    JwxtApi.ApiResult.Expired->if(grades.isNotEmpty())message="任选课课程库读取失败：教务登录已失效"
                    is JwxtApi.ApiResult.Error->if(grades.isNotEmpty())message="任选课课程库读取失败：${r.message}"
                }
                recompute()
            }
            if(message=="正在查询成绩与任选课课程库…")message=""
            loading=false
        }
    }
    LaunchedEffect(Unit){loadCache()}

    Column(Modifier.fillMaxSize().background(colors.bg).windowInsetsPadding(WindowInsets.safeDrawing)){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onBack){Text("返回",color=colors.accent)}
            Text("查看学分",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
            TextButton(onClick={showSettings=true}){Text("设置",color=colors.accent)}
            TextButton(onClick={load()},enabled=!loading){Text("刷新",color=colors.accent)}
        }
        Text("${grade}级${category}学生 · 依据学校公共选修课学分要求",
            fontSize=11.sp,color=colors.secondary,modifier=Modifier.padding(horizontal=16.dp))
        if(message.isNotBlank())Text(message,Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),fontSize=12.sp,
            color=if(message.contains("失败")||message.contains("失效"))colors.danger else colors.secondary)
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=6.dp),color=colors.accent)

        val uniqueCourses=remember(courses){courses.distinctBy{if(it.code.isNotBlank())"c:${it.code}" else "t:${normalizeCreditTitle(it.title)}"}
            .sortedWith(compareBy({it.group.ifBlank{"未标注"}},{it.title}))}
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(horizontal=14.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            item{
                summary?.let{CreditSummaryCard(it,colors)}
            }
            item{Text("已修公选课（${summary?.passed?.size?:0}）",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=colors.fg,modifier=Modifier.padding(top=4.dp))}
            val passed=summary?.passed.orEmpty()
            if(passed.isEmpty()) item{Text("暂无可统计的已修公选课",fontSize=12.sp,color=colors.secondary)}
            else items(passed,key={it.title+"|"+it.group}){p->PassedCreditRow(p,colors)}
            item{Text("任选课课程库（${uniqueCourses.size}）",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=colors.fg,modifier=Modifier.padding(top=6.dp))}
            if(uniqueCourses.isEmpty()) item{Text("暂无任选课课程数据",fontSize=12.sp,color=colors.secondary)}
            else items(uniqueCourses,key={if(it.code.isNotBlank())"c:${it.code}" else "t:${normalizeCreditTitle(it.title)}"}){c->CreditCourseRow(c,colors)}
        }
    }
    if(showSettings){
        CreditSettingsDialog(grade,category,colors,onDismiss={showSettings=false}){g,c->
            grade=g;category=c;CreditProfile.save(context,g,c);recompute();showSettings=false
        }
    }
}

@Composable private fun CreditSummaryCard(s:CreditSummary,colors:JwxtDataColors){
    Surface(shape=RoundedCornerShape(16.dp),color=colors.surface,tonalElevation=1.dp,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("学分进度",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
            val needTotal=(s.totalRequired-s.totalEarned).coerceAtLeast(0.0)
            Row(verticalAlignment=Alignment.Bottom){
                Text(String.format(Locale.US,"%.1f",s.totalEarned),fontSize=28.sp,fontWeight=FontWeight.Bold,color=colors.accent)
                Text(" / ${String.format(Locale.US,"%.0f",s.totalRequired)} 总学分",fontSize=13.sp,color=colors.secondary,modifier=Modifier.padding(bottom=4.dp))
                Spacer(Modifier.weight(1f))
                Text(if(needTotal<=0.0)"已修满" else "还差 ${String.format(Locale.US,"%.1f",needTotal)}",fontSize=12.sp,
                    color=if(needTotal<=0.0)Color(0xFF4C9875) else colors.danger)
            }
            s.modules.forEach{m->
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(m.name,Modifier.weight(1f),fontSize=13.sp,color=colors.fg)
                    if(m.required<=0.0)Text("不限",fontSize=12.sp,color=colors.secondary)
                    else{
                        val left=(m.required-m.earned).coerceAtLeast(0.0)
                        Text("${String.format(Locale.US,"%.1f",m.earned)} / ${String.format(Locale.US,"%.1f",m.required)}",fontSize=12.sp,
                            color=if(left<=0.0)Color(0xFF4C9875) else colors.danger)
                        Spacer(Modifier.width(8.dp))
                        Text(if(left<=0.0)"已满" else "差 ${String.format(Locale.US,"%.1f",left)}",fontSize=11.sp,
                            color=if(left<=0.0)Color(0xFF4C9875) else colors.secondary)
                    }
                }
            }
            if(s.otherCredits>0.01)Text("其中其他归属课程 ${String.format(Locale.US,"%.1f",s.otherCredits)} 学分",fontSize=11.sp,color=colors.secondary)
            Text("规则：总学分至少 8；模块要求以选课时的「课程归属」为准。",fontSize=11.sp,color=colors.secondary)
        }
    }
}

@Composable private fun PassedCreditRow(p:PassedCredit,colors:JwxtDataColors){
    Surface(shape=RoundedCornerShape(12.dp),color=colors.surface,modifier=Modifier.fillMaxWidth()){
        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text(p.title,fontSize=13.sp,fontWeight=FontWeight.Medium,color=colors.fg,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text("${p.group}${if(p.score.isNotBlank())" · ${p.score}" else ""}",fontSize=11.sp,color=colors.secondary)
            }
            Text("${String.format(Locale.US,"%.1f",p.credit)} 学分",fontSize=12.sp,color=colors.accent)
        }
    }
}

@Composable private fun CreditCourseRow(c:JwxtApi.CreditCourse,colors:JwxtDataColors){
    Surface(shape=RoundedCornerShape(12.dp),color=colors.surface,modifier=Modifier.fillMaxWidth()){
        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text(c.title,fontSize=13.sp,fontWeight=FontWeight.Medium,color=colors.fg,maxLines=2,overflow=TextOverflow.Ellipsis)
                val meta=listOf(c.group.ifBlank{"未标注归属"},c.nature,c.term).filter{it.isNotBlank()}.joinToString(" · ")
                if(meta.isNotBlank())Text(meta,fontSize=11.sp,color=colors.secondary)
            }
            Text("${c.credit.ifBlank{"--"}} 学分",fontSize=12.sp,color=colors.accent)
        }
    }
}

@Composable private fun CreditSettingsDialog(initialGrade:String,initialCategory:String,colors:JwxtDataColors,onDismiss:()->Unit,onSave:(String,String)->Unit){
    var grade by remember{mutableStateOf(initialGrade)}
    var category by remember{mutableStateOf(initialCategory)}
    HubAlertDialog(
        onDismissRequest=onDismiss,
        title={Text("学分统计设置")},
        text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("年级",fontSize=12.sp,color=colors.secondary)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf("2024","2025","2026").forEach{y->
                    FilterChip(selected=grade==y,onClick={grade=y},label={Text("${y}级")})
                }
            }
            Text("学生类别",fontSize=12.sp,color=colors.secondary)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf("理工类","人文社科类","艺术类").forEach{x->
                    FilterChip(selected=category==x,onClick={category=x},label={Text(x)})
                }
            }
            Text("规则来自《关于2026—2027学年第二学期本科生校内公共选修课网上选课的通知》：总学分至少8；模块要求按课程归属统计。",
                fontSize=11.sp,color=colors.secondary,lineHeight=16.sp)
        }},
        confirmButton={TextButton(onClick={onSave(grade,category)}){Text("保存")}},
        dismissButton={TextButton(onClick=onDismiss){Text("取消")}}
    )
}
