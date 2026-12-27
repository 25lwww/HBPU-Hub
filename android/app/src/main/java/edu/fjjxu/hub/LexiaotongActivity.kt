package edu.fjjxu.hub

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

object LexiaotongStore {
    private const val PREF="lexiaotong"
    private fun p(c:Context)=c.getSharedPreferences(PREF,0)
    fun token(c:Context)=p(c).getString("token","")?:""
    fun phone(c:Context)=p(c).getString("phone","")?:""
    fun schoolId(c:Context)=p(c).getString("school_id","")?:""
    fun investorId(c:Context)=p(c).getString("investor_id","")?:""
    fun walletKey(c:Context)=p(c).getString("wallet_key","")?:""
    fun saveLogin(c:Context,token:String,phone:String){p(c).edit().putString("token",token).putString("phone",phone).apply()}
    fun saveConfig(c:Context,schoolId:String,investorId:String,walletKey:String){p(c).edit().putString("school_id",schoolId).putString("investor_id",investorId).putString("wallet_key",walletKey).apply()}
    fun clear(c:Context){p(c).edit().remove("token").apply()}
}

fun openLexiaotong(context:Context){context.startActivity(android.content.Intent(context,LexiaotongActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))}

class LexiaotongActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){enableEdgeToEdge();super.onCreate(savedInstanceState);setContent{
        val plan=remember{PlanStore.load(applicationContext)}
        val dark=when(plan.theme){1->true;2->false;else->isSystemInDarkTheme()}
        val hc=hubColors(dark)
        val scheme=(if(dark)darkColorScheme(primary=hc.accent,background=hc.bgBottom,surface=hc.surface,onBackground=hc.fg,onSurface=hc.fg) else lightColorScheme(primary=hc.accent,background=hc.bgBottom,surface=hc.surface,onBackground=hc.fg,onSurface=hc.fg)).hubSurfaces(dark)
        MaterialTheme(colorScheme=scheme){HubInteractionFeedback{LexiaotongScreen(hc,onBack={finish()})}}
    }}
}

@Composable private fun LexiaotongScreen(hc:HubColors,onBack:()->Unit){
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var token by remember{mutableStateOf(LexiaotongStore.token(context))}
    var phone by remember{mutableStateOf(LexiaotongStore.phone(context))}
    var password by remember{mutableStateOf("")}
    var code by remember{mutableStateOf("")}
    var codeB64 by remember{mutableStateOf("")}
    var schoolId by remember{mutableStateOf(LexiaotongStore.schoolId(context))}
    var investorId by remember{mutableStateOf(LexiaotongStore.investorId(context))}
    var walletKey by remember{mutableStateOf(LexiaotongStore.walletKey(context))}
    var building by remember{mutableStateOf("")}
    var room by remember{mutableStateOf("")}
    var devices by remember{mutableStateOf(emptyList<JSONObject>())}
    var balance by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    val image = remember(codeB64){runCatching{val b=codeB64.substringAfter(",",codeB64);val bytes=Base64.decode(b,Base64.DEFAULT);BitmapFactory.decodeByteArray(bytes,0,bytes.size)?.asImageBitmap()}.getOrNull()}
    fun refreshCode(){
        if(phone.isBlank()){status="请输入手机号";return}
        scope.launch{busy=true;try{codeB64=withContext(Dispatchers.IO){LexiaotongClient.getLoginCode(phone)};status=""}catch(t:Throwable){status="验证码获取失败：${t.message}"}finally{busy=false}}
    }
    fun login(){
        if(phone.isBlank()||password.isBlank()||code.isBlank()){status="请输入手机号、密码和验证码";return}
        scope.launch{busy=true;status="正在登录乐校通…";try{
            val t=withContext(Dispatchers.IO){LexiaotongClient.login(phone,password,code)}
            token=t;LexiaotongStore.saveLogin(context,t,phone);LexiaotongStore.saveConfig(context,schoolId,investorId,walletKey);status="登录成功"
        }catch(e:Throwable){status="登录失败：${e.message}"}finally{busy=false}}
    }
    fun query(){
        if(schoolId.isBlank()||investorId.isBlank()||walletKey.isBlank()){status="请填写学校ID、投资人ID和水表设备编号";return}
        LexiaotongStore.saveConfig(context,schoolId,investorId,walletKey)
        scope.launch{busy=true;status="正在查询水费余额…";try{
            val j=withContext(Dispatchers.IO){LexiaotongClient.queryBalance(token,schoolId,investorId,walletKey)}
            val d=j.optJSONObject("Data")?:(if(j.opt("Data") is JSONObject)j.optJSONObject("Data") else null)
            balance=if(d!=null)String.format(java.util.Locale.US,"可用余额 ¥%.2f · 累计用水 %.0f 升",d.optDouble("canUseMoney",0.0)/100.0,d.optDouble("waterVolume",0.0)/1000.0) else j.optString("Message","查询成功")
            status=""
        }catch(e:Throwable){status="查询失败：${e.message}"}finally{busy=false}}
    }
    fun find(){
        if(schoolId.isBlank()){status="请填写学校ID";return}
        scope.launch{busy=true;status="正在查找设备…";try{devices=withContext(Dispatchers.IO){LexiaotongClient.findDevices(token,schoolId,building,room)};status="找到 ${devices.size} 台设备"}catch(e:Throwable){status="查找失败：${e.message}"}finally{busy=false}}
    }
    fun valve(d:JSONObject,open:Boolean){
        val id=d.optString("machineId");val tid=d.optInt("typeId",1);val ver=d.optString("deviceVer","01,A4").ifBlank{"01,A4"}
        scope.launch{busy=true;status=if(open)"正在发送开阀指令…" else "正在发送关阀指令…";try{
            val j=withContext(Dispatchers.IO){if(open)LexiaotongClient.openValve(token,id,tid,ver)else LexiaotongClient.closeValve(token,id,tid,ver)}
            status="指令已发送：${j.optString("Message","成功")}"
        }catch(e:Throwable){status="指令失败：${e.message}"}finally{busy=false}}
    }
    LaunchedEffect(Unit){if(token.isBlank()&&phone.isNotBlank())refreshCode()}
    HubSkyBackground(hc){
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)){
            Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=onBack){Text("‹ 返回",color=hc.accent)}
                Text("乐校通",Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold,color=hc.fg)
                if(token.isNotBlank())TextButton(onClick={token="";LexiaotongStore.clear(context);devices=emptyList();status="已退出登录"},enabled=!busy){Text("退出",color=hc.accent)}
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=18.dp).padding(bottom=30.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                if(status.isNotBlank())Text(status,fontSize=12.sp,color=if(status.contains("失败")||status.contains("请输入"))androidx.compose.ui.graphics.Color(0xFFD64545)else hc.secondary)
                if(token.isBlank()){
                    HubGlassCard(hc,Modifier.fillMaxWidth(),radius=22){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("乐校通登录",fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=hc.fg)
                        Text("账号密码和验证码只用于本次登录，token 仅保存在本机。",fontSize=11.sp,color=hc.secondary)
                        OutlinedTextField(phone,{phone=it},Modifier.fillMaxWidth(),label={Text("手机号")},singleLine=true,enabled=!busy)
                        OutlinedTextField(password,{password=it},Modifier.fillMaxWidth(),label={Text("密码")},singleLine=true,enabled=!busy,visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation())
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            OutlinedTextField(code,{code=it.filter(Char::isDigit).take(5)},Modifier.weight(1f),label={Text("5位验证码")},singleLine=true,enabled=!busy)
                            TextButton(onClick={refreshCode()},enabled=!busy){Text("刷新验证码")}
                        }
                        if(image!=null)Image(bitmap=image,contentDescription="验证码",modifier=Modifier.height(58.dp).fillMaxWidth())
                        OutlinedTextField(schoolId,{schoolId=it},Modifier.fillMaxWidth(),label={Text("学校ID")},singleLine=true,enabled=!busy)
                        OutlinedTextField(investorId,{investorId=it},Modifier.fillMaxWidth(),label={Text("投资人ID")},singleLine=true,enabled=!busy)
                        Button(onClick={login()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy)"处理中…" else "登录并保存")}
                        Text("学校ID/投资人ID用于水表查询和设备发现，可从乐校通 App 抓包或学校配置获取。",fontSize=10.sp,color=hc.secondary)
                    }}
                }else{
                    HubGlassCard(hc,Modifier.fillMaxWidth(),radius=22){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("水费余额",fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=hc.fg)
                        OutlinedTextField(walletKey,{walletKey=it},Modifier.fillMaxWidth(),label={Text("水表设备编号（walletKey）")},singleLine=true,enabled=!busy)
                        OutlinedTextField(schoolId,{schoolId=it},Modifier.fillMaxWidth(),label={Text("学校ID")},singleLine=true,enabled=!busy)
                        OutlinedTextField(investorId,{investorId=it},Modifier.fillMaxWidth(),label={Text("投资人ID")},singleLine=true,enabled=!busy)
                        Button(onClick={query()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("查询水费余额")}
                        if(balance.isNotBlank())Text(balance,fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=hc.accent)
                    }}
                    HubGlassCard(hc,Modifier.fillMaxWidth(),radius=22){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("查找洗澡设备",fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=hc.fg)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            OutlinedTextField(building,{building=it},Modifier.weight(1f),label={Text("楼栋（可空）")},singleLine=true,enabled=!busy)
                            OutlinedTextField(room,{room=it},Modifier.weight(1f),label={Text("房间（可空）")},singleLine=true,enabled=!busy)
                        }
                        Button(onClick={find()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("查找设备")}
                        if(devices.isEmpty())Text("未找到设备时请检查学校ID/楼栋/房间",fontSize=11.sp,color=hc.secondary)
                        devices.forEach{d->
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Column(Modifier.weight(1f)){
                                    Text(d.optString("deviceName","洗澡阀"),fontSize=13.sp,fontWeight=FontWeight.Medium,color=hc.fg)
                                    Text("${d.optString("_area","")} · ${d.optString("machineId","")}",fontSize=10.sp,color=hc.secondary)
                                }
                                TextButton(onClick={valve(d,true)},enabled=!busy){Text("开阀",color=hc.accent)}
                                TextButton(onClick={valve(d,false)},enabled=!busy){Text("关阀",color=hc.accent)}
                            }
                        }
                    }}
                }
            }
        }
    }
}
