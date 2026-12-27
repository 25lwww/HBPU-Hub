package edu.fjjxu.hub

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth

class QizhiBillsActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        setContent{
            val plan=remember{PlanStore.load(applicationContext)}
            val dark=when(plan.theme){1->true;2->false;else->isSystemInDarkTheme()}
            val hc=hubColors(dark)
            val scheme=(if(dark)darkColorScheme(primary=hc.accent,background=hc.bgBottom,surface=hc.surface,onBackground=hc.fg,onSurface=hc.fg) else lightColorScheme(primary=hc.accent,background=hc.bgBottom,surface=hc.surface,onBackground=hc.fg,onSurface=hc.fg)).hubSurfaces(dark)
            MaterialTheme(colorScheme=scheme){HubInteractionFeedback{QizhiBillsScreen(hc,onBack={finish()})}}
        }
    }
}

@Composable private fun QizhiBillsScreen(hc:HubColors,onBack:()->Unit){
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    val session=remember{QizhiClient.saved(context)}
    var month by remember{mutableStateOf(YearMonth.now())}
    var bills by remember{mutableStateOf(emptyList<QizhiClient.Bill>())}
    var loading by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    fun load(){
        val s=session?:run{message="请先登录趣智校园";return}
        if(loading)return
        loading=true;message=""
        scope.launch{
            val res=withContext(Dispatchers.IO){runCatching{QizhiClient.monthBills(s,month.toString())}}
            res.onSuccess{(api,rows)->bills=rows;if(!api.ok)message=api.message;else message=""}
                .onFailure{message="账单读取失败：${it.message?:"未知错误"}"}
            loading=false
        }
    }
    LaunchedEffect(month){load()}
    HubSkyBackground(hc){
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)){
            Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=onBack){Text("‹ 返回",color=hc.accent)}
                Text("趣智账单",Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold,color=hc.fg)
                TextButton(onClick={load()},enabled=!loading){Text("刷新",color=hc.accent)}
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                HubGlassCard(hc,Modifier.fillMaxWidth(),radius=22){
                    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={month=month.minusMonths(1)}){Text("‹ 上个月",color=hc.accent)}
                        Text(month.toString(),Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=hc.fg,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                        TextButton(onClick={month=month.plusMonths(1)}){Text("下个月 ›",color=hc.accent)}
                    }
                }
                if(message.isNotBlank())Text(message,fontSize=12.sp,color=Color(0xFFD64545))
                when{
                    loading->Box(Modifier.fillMaxWidth().padding(24.dp),contentAlignment=Alignment.Center){CircularProgressIndicator(color=hc.accent)}
                    bills.isEmpty()->HubGlassCard(hc,Modifier.fillMaxWidth(),radius=22){
                        Text("该月无消费账单",Modifier.fillMaxWidth().padding(28.dp),textAlign=androidx.compose.ui.text.style.TextAlign.Center,fontSize=13.sp,color=hc.secondary)
                    }
                    else->bills.forEach{b->
                        HubGlassCard(hc,Modifier.fillMaxWidth(),radius=18){
                            Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                                Column(Modifier.weight(1f)){
                                    Text(b.description.ifBlank{"趣智消费"},fontSize=14.sp,fontWeight=FontWeight.Medium,color=hc.fg)
                                    Text(b.date,fontSize=11.sp,color=hc.secondary)
                                }
                                Text("¥${b.money}",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=hc.accent)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
