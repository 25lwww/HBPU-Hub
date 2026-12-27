package edu.hbpu.hub

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val LOGIN_URL="https://cas.hbpu.edu.cn/lyuapServer/login?service=https://portal.hbpu.edu.cn:4106/shiro-cas"

class JwxtActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){
            override fun handleOnBackPressed(){finish()}
        })
        setContent{
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xFF2F7BFF),background=Color(0xFFF4FAFF),surface=Color(0xFFFDFEFF))){
                HubInteractionFeedback { JwxtScreen(onBack={finish()}) }
            }
        }
    }
}

@Composable private fun JwxtScreen(onBack:()->Unit){
    val context=LocalContext.current.applicationContext
    var title by remember{mutableStateOf("统一身份认证")}
    var web by remember{mutableStateOf<WebView?>(null)}
    var status by remember{mutableStateOf("")}
    var autoReloginArmed by remember{mutableStateOf(false)}
    var autoReloginTried by remember{mutableStateOf(false)}
    var working by remember{mutableStateOf(false)}
    var showHelp by remember{mutableStateOf(false)}
    var showCred by remember{mutableStateOf(false)}
    var pendingImport by remember{mutableStateOf<List<Lesson>?>(null)}
    var pendingTermTitle by remember{mutableStateOf("")}
    var termSetup by remember{mutableStateOf<Term?>(null)}

    fun fillLogin(account:String,password:String){
        val view=web
        if(view==null){status="页面尚未加载";return}
        view.evaluateJavascript(fillJs(account,password)){raw->
            val res=runCatching{JSONArray("[$raw]").optString(0)}.getOrDefault("")
            status=when{
                res.startsWith("11")->"已填充账号和密码，请点击登录并完成验证"
                res.startsWith("1")->"已填充账号，未找到密码输入框，请确认在登录页"
                res.startsWith("01")->"已填充密码，未找到账号输入框，请确认在登录页"
                else->"未找到登录输入框，请确认当前页面是统一身份认证登录页"
            }
        }
    }
    fun quickFill(){
        val saved=JwxtStore.loadCredentials(context)
        if(saved==null){status="请先设置教务账密（长按右下角钥匙）";showCred=true}
        else fillLogin(saved.first,saved.second)
    }
    fun maybeAutoLogin(view:WebView){
        if(!autoReloginArmed||autoReloginTried)return
        val saved=JwxtStore.loadCredentials(context)
        if(saved==null){autoReloginArmed=false;status="教务登录已失效，未保存账密，请手动登录";return}
        autoReloginTried=true
        status="正在自动重新登录…"
        view.evaluateJavascript(JwxtSession.autoLoginJs(saved.first,saved.second)){raw->
            val res=runCatching{JSONArray("[$raw]").optString(0)}.getOrDefault("")
            if(res.isBlank()||res=="nofields"){
                autoReloginArmed=false;status="自动登录未成功，请手动登录"
            }else{
                // 页面被验证码/滑块拦住时不会跳转，超时后停止自动尝试并让用户手动完成。
                Handler(Looper.getMainLooper()).postDelayed({
                    val u=view.url.orEmpty()
                    if(autoReloginArmed&&u.contains("cas.hbpu.edu.cn")){
                        autoReloginArmed=false;status="自动登录未成功（可能需要验证码），请手动登录"
                    }
                },5000)
            }
        }
    }
    fun importLessons(lessons:List<Lesson>,clear:Boolean){
        val plan=PlanStore.load(context)
        val active=plan.terms.firstOrNull{it.title==plan.activeTerm}?:plan.currentTerm(LocalDate.now())
        val desiredTitle=pendingTermTitle.ifBlank{active.title}
        var terms=plan.terms
        var target=terms.firstOrNull{it.title==desiredTitle}
        if(target==null){
            target=Term(title=desiredTitle,start=LocalDate.now().monday().toString(),count=active.count)
            terms=terms+target
        }
        val newLessons=if(clear)lessons else{
            val kept=target.lessons.filterNot{e->lessons.any{i->courseTitleKey(i.name)==courseTitleKey(e.name)&&i.day==e.day&&i.first==e.first&&i.last==e.last}}
            kept+lessons
        }
        val updatedTerms=terms.map{if(it.title==target!!.title)it.copy(lessons=newLessons)else it}
        val updated=plan.copy(terms=updatedTerms,activeTerm=target!!.title)
        PlanStore.save(context,updated)
        JwxtSync.record(context,"手动导课：${lessons.size} 门课程")
        pendingImport=null
        status="已导入 ${lessons.size} 门课程到「${target!!.title}」，请设定开学日期"
        termSetup=updatedTerms.firstOrNull{it.title==target!!.title}
    }
    fun extract(){
        val view=web
        if(view==null){status="页面尚未加载";return}
        working=true;status="正在识别课表…"
        view.evaluateJavascript(GRID_JS){raw->
            working=false
            val grid=runCatching{JSONArray("[$raw]").optString(0)}.getOrDefault("")
            val lessons=runCatching{JwxtImport.parse(grid)}.getOrDefault(emptyList())
            if(lessons.isEmpty())status="未识别到课表：请先进入 信息查询 → 个人课表查询 并等课表加载完成"
            else view.evaluateJavascript(TERM_JS){termRaw->
                val rawTerm=runCatching{JSONArray("[$termRaw]").optString(0)}.getOrDefault("")
                pendingTermTitle=normalizeTermTitle(rawTerm)
                pendingImport=lessons
                status="识别到 ${pendingTermTitle.ifBlank{"课表"}} · ${lessons.size} 门课程，请确认导入"
            }
        }
    }
    // 首次进入先恢复上次会话并探活：有效直接进教务菜单，失效回统一认证登录页。
    LaunchedEffect(web){
        val view=web?:return@LaunchedEffect
        val header=JwxtSession.cookieHeader(context,JwxtSession.PROBE_URL)
        if(header.isNotBlank()){
            status="正在检查教务登录状态…"
            val r=withContext(Dispatchers.IO){JwxtSession.probe(JwxtSession.PROBE_URL,header)}
            when(r.state){
                JwxtSession.ProbeState.VALID->{autoReloginArmed=false;autoReloginTried=false;status="教务登录状态有效";view.loadUrl(JwxtSession.JWXT_MENU_URL);return@LaunchedEffect}
                JwxtSession.ProbeState.EXPIRED->{autoReloginArmed=true;autoReloginTried=false;status="教务登录已失效，正在尝试自动登录…";view.loadUrl(LOGIN_URL);return@LaunchedEffect}
                JwxtSession.ProbeState.UNKNOWN->{}
            }
        }
        if(JwxtStore.loadCredentials(context)!=null){autoReloginArmed=true;autoReloginTried=false}
        view.loadUrl(LOGIN_URL)
    }
    DisposableEffect(Unit){
        onDispose{JwxtSession.captureAndSave(context)}
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)){
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)){
            Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=onBack){Text("返回")}
                Text(title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                TextButton(onClick={web?.reload()},enabled=web!=null){Text("刷新")}
            }
            if(status.isNotBlank()){
                Text(status,Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=2.dp),fontSize=12.sp,
                    color=MaterialTheme.colorScheme.primary,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
            Box(Modifier.fillMaxWidth().weight(1f)){
                AndroidView(
                    factory={ctx->
                        WebView(ctx).apply{
                            web=this
                            settings.javaScriptEnabled=true
                            settings.domStorageEnabled=true
                            settings.javaScriptCanOpenWindowsAutomatically=false
                            webViewClient=object:WebViewClient(){
                                override fun onPageFinished(view:WebView,url:String){
                                    title=when{
                                        (url.contains("authserver")||url.contains("cas.hbpu.edu.cn"))->"统一身份认证"
                                        (url.contains("jwxt")||url.contains("jwglnew.hbpu.edu.cn"))->"教务系统"
                                        else->"教务页面"
                                    }
                                    when{
                                        url.contains("login_slogin.html")->{autoReloginArmed=true;autoReloginTried=false;status="教务登录已失效，正在尝试自动登录…";view.loadUrl(LOGIN_URL)}
                                        url.contains("jwglnew.hbpu.edu.cn/")->{autoReloginArmed=false;autoReloginTried=false;JwxtSession.captureAndSave(ctx)}
                                        url.contains("cas.hbpu.edu.cn")->{
                                            if(autoReloginArmed){
                                                if(autoReloginTried){autoReloginArmed=false;status="自动登录未成功（可能需要验证码），请手动登录"}
                                                else maybeAutoLogin(view)
                                            }
                                        }
                                        else->{}
                                    }
                                }
                            }
                            if(JwxtSession.restore(ctx)>0)status="已恢复上次教务登录状态，正在验证…"
                        }
                    },
                    update={view->if(web!==view)web=view},
                    modifier=Modifier.fillMaxSize()
                )
                QuickFillFab(Modifier.align(Alignment.BottomEnd),onFill={quickFill()},onEdit={showCred=true})
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),horizontalArrangement=Arrangement.spacedBy(2.dp),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={showHelp=true},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=2.dp,vertical=6.dp)){
                    Text("帮助教程",fontSize=13.sp,maxLines=1,softWrap=false)
                }
                TextButton(onClick={extract()},enabled=!working,modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=2.dp,vertical=6.dp)){
                    Text("识别导课",fontSize=13.sp,maxLines=1,softWrap=false)
                }
            }
            Text("登录页面由学校系统处理；识别导课为辅助解析，导入后请手动核对课程。",style=MaterialTheme.typography.bodySmall,
                modifier=Modifier.padding(horizontal=14.dp,vertical=4.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if(showHelp){
        HubAlertDialog(
            onDismissRequest={showHelp=false},
            title={Text("课表导入教程")},
            text={Column(Modifier.verticalScroll(rememberScrollState())){
                Text("1. 在本页完成学校统一身份认证登录（账号密码由你手动输入）。\n2. 登录成功后点击右上角三条杠菜单 → 信息查询 → 个人课表查询。\n3. 选好对应学期后等待完整课表页面加载完成。\n4. 点击底部「识别导课」，确认后替换当前学期本地课表。\n5. 识别结果为辅助解析，导入后请在课表中核对，必要时手动修改。\n6. 右下角钥匙按钮可快速填充账密，长按可修改保存的学号/密码；账密用 Android Keystore 加密保存在本机，不会上传云端。",fontSize=13.sp)
            }},
            confirmButton={TextButton(onClick={showHelp=false}){Text("知道了")}},
            dismissButton={TextButton(onClick={showHelp=false;showCred=true}){Text("管理保存的账密")}}
        )
    }

    if(showCred){
        JwxtCredentialDialog(onDismiss={showCred=false},onSaved={a,pw->showCred=false;fillLogin(a,pw)})
    }

    termSetup?.let{term->
        TermStartDialog(term,onDismiss={termSetup=null},onApply={newStart->
            val latest=PlanStore.load(context)
            val updatedTerm=latest.terms.firstOrNull{it.title==term.title}
            if(updatedTerm!=null){
                PlanStore.save(context,latest.copy(terms=latest.terms.map{if(it.title==term.title)it.copy(start=newStart.toString())else it}))
            }
            termSetup=null
            onBack()
        })
    }

    pendingImport?.let{lessons->
        HubAlertDialog(
            onDismissRequest={pendingImport=null},
            title={Text("导入课表")},
            text={Text("识别到 ${pendingTermTitle.ifBlank{"当前学期"}} · ${lessons.size} 门课程。\n清空并导入：清空当前学期的课程后导入。\n覆盖：保留当前学期其他课程，只覆盖名称、星期、节次相同的课程。")},
            confirmButton={Row{
                TextButton(onClick={importLessons(lessons,clear=true)}){Text("清空并导入")}
                TextButton(onClick={importLessons(lessons,clear=false)}){Text("覆盖")}
            }},
            dismissButton={TextButton(onClick={pendingImport=null}){Text("取消")}}
        )
    }

}

private fun normalizeTermTitle(raw:String):String{
    val t=raw.replace(Regex("\\s+")," ").trim()
    val m=Regex("(\\d{4}-\\d{4})\\s*学年第?([12])\\s*学期").find(t)
    return if(m!=null) "${m.groupValues[1]} 第${m.groupValues[2]}学期" else ""
}

private const val TERM_JS = "(function(){var e=document.querySelector('.timetable_title h6.pull-left')||document.querySelector('.timetable_title h6')||document.querySelector('#kbgrid_table_0 h6');return e?e.textContent.trim():'';})()"

internal fun fillJs(account:String,password:String):String{
    return """
(function(acc,pwd){
  function set(el,v){if(!el)return false;var d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');if(d&&d.set){d.set.call(el,v);}else{el.value=v;}el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));return true;}
  var inputs=Array.prototype.slice.call(document.querySelectorAll('input'));
  function visible(i){var t=(i.type||'text').toLowerCase();return t!=='hidden'&&t!=='submit'&&t!=='checkbox'&&t!=='radio'&&t!=='button'&&i.offsetParent!==null;}
  var pass=inputs.filter(function(i){return (i.type||'').toLowerCase()==='password'&&visible(i);})[0];
  var user=inputs.filter(function(i){return visible(i)&&i!==pass&&((i.type||'text').toLowerCase()==='text'||(i.type||'').toLowerCase()==='email'||(i.type||'').toLowerCase()==='tel');})[0];
  var a=set(user,acc),b=set(pass,pwd);
  return (a?'1':'0')+(b?'1':'0');
})(${JSONObject.quote(account)},${JSONObject.quote(password)});
""".trimIndent()
}

private const val GRID_JS = """
(function(){
  function clean(s){return (s||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();}
  function emit(day,first,last,title,weeks,room,teacher){
    return [day,first,last,title,weeks,room,teacher].map(function(v){
      return String(v==null?'':v).replace(/[\u001e\u001f]/g,' ').trim();
    }).join('\u001F');
  }
  function periodsOf(con){
    var periodsText='',room='',teacher='';
    Array.prototype.forEach.call(con.querySelectorAll('p'),function(p){
      var tip=p.querySelector('span[title]');
      var key=tip?clean(tip.getAttribute('title')):'';
      var val=clean(p.textContent);
      if(key.indexOf('节/周')>=0)periodsText=val;
      else if(key.indexOf('上课地点')>=0)room=val;
      else if(key.indexOf('教师')>=0)teacher=val;
    });
    return {periodsText:periodsText,room:room,teacher:teacher};
  }
  var out=[];
  var grid=document.getElementById('kbgrid_table_0')||document.querySelector('table.timetable1');
  if(grid){
    var cells=grid.querySelectorAll('td.td_wrap');
    Array.prototype.forEach.call(cells,function(td){
      var id=(td.id||'').trim();
      var m=id.match(/^(\d+)-(\d+)\b/);
      if(!m)return;
      var day=parseInt(m[1],10);
      var start=parseInt(m[2],10);
      if(!day||!start)return;
      var rs=td.rowSpan||1;
      Array.prototype.forEach.call(td.querySelectorAll('.timetable_con'),function(con){
        var tEl=con.querySelector('.title');
        var title=clean(tEl?tEl.textContent:'');
        if(!title)return;
        var d=periodsOf(con);
        var all=clean(con.textContent);
        function field(label){
          var re=new RegExp(label+'\\s*[:：]\\s*(.*?)(?=\\s*(?:上课地点|教师|教学班|教学班组成|考核方式|选课备注|课程学时组成|周学时|总学时|学分)\\s*[:：]|$)');
          var m=all.match(re);
          return m?m[1].trim():'';
        }
        var pm=d.periodsText.match(/(\d+)\s*[-~—至到]\s*(\d+)\s*节/);
        var p1=pm?parseInt(pm[1],10):start;
        var p2=pm?parseInt(pm[2],10):(start+rs-1);
        var weeksText=d.periodsText.replace(/\([^)]*节[^)]*\)/g,' ').replace(/（[^）]*节[^）]*）/g,' ').trim();
        if(!weeksText)weeksText=field('周数');
        var room=d.room||field('上课地点');
        var teacher=d.teacher||field('教师');
        out.push(emit(day,p1,p2,title,weeksText,room,teacher));
      });
    });
  }
  var list=document.getElementById('kblist_table');
  if(list){
    Array.prototype.forEach.call(list.querySelectorAll('tbody[id^="xq_"]'),function(tb){
      var day=parseInt((tb.id||'').replace('xq_',''),10)||0;
      if(!day)return;
      var curFest='';
      Array.prototype.forEach.call(tb.querySelectorAll('tr'),function(tr){
        var fest=tr.querySelector('span.festival');
        if(fest)curFest=clean(fest.textContent);
        var con=tr.querySelector('.timetable_con');
        if(!con||!curFest)return;
        var tEl=con.querySelector('.title');
        var title=clean(tEl?tEl.textContent:'');
        if(!title)return;
        var ft=curFest;
        var fm=ft.match(/(\d+)\s*[-~—至到]\s*(\d+)/);
        var p1=fm?parseInt(fm[1],10):(parseInt(ft.replace(/\D/g,''),10)||1);
        var p2=fm?parseInt(fm[2],10):p1;
        var all=clean(con.textContent);
        function field(label){
          var re=new RegExp(label+'\\s*[:：]\\s*(.*?)(?=\\s*(?:上课地点|教师|教学班|教学班组成|考核方式|选课备注|课程学时组成|周学时|总学时|学分)\\s*[:：]|$)');
          var m=all.match(re);
          return m?m[1].trim():'';
        }
        out.push(emit(day,p1,p2,title,field('周数'),field('上课地点'),field('教师')));
      });
    });
  }
  return out.join('\u001E');
})()
"""
