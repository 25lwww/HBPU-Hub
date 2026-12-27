package edu.hbpu.hub

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.core.content.ContextCompat
import edu.hbpu.hub.qizhi.MacFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class FoundWaterDevice(val mac:String,val rssi:Int)
private data class WaterDevice(
    val name:String,val mac:String,val sn:String,val id:String,val projectId:String,
    val smallTypeId:Int,val bigTypeId:Int,val isBle:Boolean?=true,val favourite:Boolean=false,
    val activeOrder:String="",val owner:Boolean=false,val autoEndAt:Long=0L,val ledgerMac:String=mac
)

private val COUNTDOWN_CHOICES=listOf(1 to "1分",2 to "2分",5 to "5分",8 to "8分",10 to "10分")

@Composable fun QizhiPage(activity:Activity,fg:Color,secondary:Color,surface:Color,padding:PaddingValues){
    val context=activity.applicationContext
    val scope=rememberCoroutineScope()
    var session by remember{mutableStateOf(QizhiClient.saved(context))}
    var phone by remember{mutableStateOf(session?.telephone.orEmpty())}
    var smsCode by remember{mutableStateOf("")}
    var smsSent by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var scanning by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var wallet by remember{mutableStateOf("")}
    var keepScreen by remember{mutableStateOf(context.getSharedPreferences("qizhi_session",0).getBoolean("keep_screen",false))}
    val savedCountdown=context.getSharedPreferences("qizhi_session",0).getInt("countdown_minutes",5)
    var countdownChoice by remember{mutableIntStateOf(if(COUNTDOWN_CHOICES.any{it.first==savedCountdown})savedCountdown else 5)}
    var bills by remember{mutableStateOf(emptyList<QizhiClient.Bill>())}
    var billMonth by remember{mutableStateOf(java.time.YearMonth.now())}
    val found=remember{mutableStateListOf<FoundWaterDevice>()}
    val devices=remember{mutableStateListOf<WaterDevice>()}
    var activeOrder by remember{mutableStateOf<WaterDevice?>(null)}
    var pendingBleStart by remember{mutableStateOf<WaterDevice?>(null)}
    var expandedFound by remember{mutableStateOf<String?>(null)}
    var startedAt by remember{mutableLongStateOf(0L)}
    var elapsed by remember{mutableLongStateOf(0L)}
    val adapter=(context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    DisposableEffect(keepScreen){
        context.getSharedPreferences("qizhi_session",0).edit().putBoolean("keep_screen",keepScreen).apply()
        if(keepScreen)activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose{activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
    }
    LaunchedEffect(activeOrder?.activeOrder,startedAt){
        while(activeOrder?.activeOrder?.isNotBlank()==true&&startedAt>0){
            elapsed=((System.currentTimeMillis()-startedAt)/1000).coerceAtLeast(0);delay(1000)
        }
    }

    fun setDevice(d:WaterDevice){
        val i=devices.indexOfFirst{it.mac==d.mac}
        if(i<0)devices.add(d) else devices[i]=d
        if(d.activeOrder.isNotBlank()&&d.owner){activeOrder=d;if(startedAt==0L)startedAt=System.currentTimeMillis()}
    }
    fun setFavorite(d:WaterDevice,favourite:Boolean){
        val index=devices.indexOfFirst{it.mac==d.mac};if(index>=0)devices[index]=devices[index].copy(favourite=favourite)
    }
    fun clearActiveOrder(d:WaterDevice){
        val s=session?:return
        activeOrder=null;startedAt=0L;elapsed=0L
        setDevice(d.copy(activeOrder="",owner=false,autoEndAt=0))
        QizhiStore.clearOrder(context,s);QizhiStore.clearBleSession(context,s);QizhiWatchService.stop(context)
    }
    fun registerActiveOrder(d:WaterDevice,order:String,at:Long,ble:QizhiBleController.BleSession?=null){
        val s=session?:return
        val end=if(countdownChoice>0)at+countdownChoice*60_000L else 0L
        val updated=d.copy(activeOrder=order,owner=true,autoEndAt=end)
        setDevice(updated);activeOrder=updated;startedAt=at
        QizhiStore.saveOrder(context,s,d.id,d.sn,order,at,end)
        if(ble!=null)QizhiStore.saveBleSession(context,s,QizhiBleController.serialize(ble),at) else QizhiStore.clearBleSession(context,s)
        QizhiWatchService.start(context)
    }
    fun setFavoriteState(device:WaterDevice,isFavorite:Boolean){
        val s=session?:return
        val json=JSONObject().put("projectId",device.projectId).put("deviceId",device.id).put("deviceName",device.name)
            .put("snCode",device.sn).put("macAddress",device.ledgerMac).put("bigTypeId",device.bigTypeId)
            .put("smallTypeId",device.smallTypeId).put("isBle",device.isBle)
        val entries=QizhiStore.favorites(context,s).toMutableList()
        val index=entries.indexOfFirst{it.optString("snCode")==device.sn&&it.optString("projectId")==device.projectId}
        if(isFavorite&&index<0)entries.add(json) else if(!isFavorite&&index>=0)entries.removeAt(index)
        QizhiStore.saveFavorites(context,s,entries);setFavorite(device,isFavorite)
    }
    suspend fun hydrate(s:QizhiClient.Session,d:WaterDevice):WaterDevice?{
        var info:QizhiClient.FullDevice?=null
        var ledger=d.ledgerMac.takeIf{it.isNotBlank()}?:d.mac
        for(candidate in MacFormat.lookupVariants(d.mac)){
            val pair=withContext(Dispatchers.IO){runCatching{QizhiClient.fullDeviceByMac(s,candidate)}}.getOrNull() ?: continue
            if(pair.first.ok&&pair.second!=null){info=pair.second;ledger=candidate;break}
        }
        val resolved=info?:return null
        val order=withContext(Dispatchers.IO){runCatching{QizhiClient.queryUsing(s,resolved.sn)}}.getOrNull()?:return null
        if(!order.apiOk||(order.orderNo.isNotBlank()&&!order.isOwner))return null
        return d.copy(name=resolved.name,sn=resolved.sn,id=resolved.id,projectId=resolved.projectId,bigTypeId=resolved.bigTypeId,
            smallTypeId=resolved.smallTypeId,isBle=resolved.isBle?:true,ledgerMac=ledger,
            activeOrder=order.orderNo.takeIf{order.isOwner}.orEmpty(),owner=order.orderNo.isNotBlank()&&order.isOwner)
    }
    fun loadLocalState(){
        val s=session?:return
        val favorites=QizhiStore.favorites(context,s)
        favorites.forEach{j->val mac=j.optString("macAddress")
            if(mac.isNotBlank()&&devices.none{it.mac==mac})devices.add(WaterDevice(
                j.optString("deviceName","热水设备"),mac,j.optString("snCode"),j.optString("deviceId"),
                j.optString("projectId",s.projectId),j.optInt("smallTypeId"),j.optInt("bigTypeId"),
                if(j.has("isBle")&&!j.isNull("isBle"))j.optBoolean("isBle") else true,true,ledgerMac=mac))}
        val saved=QizhiStore.activeOrder(context,s)
        if(saved!=null){
            val row=devices.firstOrNull{it.sn==saved.optString("sn")}
            if(row!=null){
                val order=row.copy(activeOrder=saved.optString("order"),owner=true,autoEndAt=saved.optLong("autoEnd"))
                setDevice(order);startedAt=saved.optLong("started",System.currentTimeMillis())
                QizhiWatchService.start(context)
            }
        }
    }
    /** 关阀后金额延迟到账时，先登记待对账，稍后用结算接口/账单核对 */
    fun registerPending(orderNo:String,device:WaterDevice,startedAtMs:Long){
        val s=session?:return
        if(orderNo.isBlank())return
        val now=System.currentTimeMillis()
        val elapsed=if(startedAtMs>0)((now-startedAtMs)/1000).toInt().coerceAtLeast(0) else 0
        QizhiStore.addPendingSettlement(context,s,PendingSettlement(orderNo,device.sn,device.name,startedAtMs,now,elapsed))
    }
    fun reconcilePending(){
        val s=session?:return
        scope.launch{
            val list=QizhiStore.pendingSettlements(context,s)
            if(list.isEmpty())return@launch
            var resolvedName:String?=null
            var resolvedAmount:Double?=null
            for(item in list){
                val age=System.currentTimeMillis()-item.createdAt
                if(age>7L*24*3600*1000){QizhiStore.removePendingSettlement(context,s,item.orderNo);continue}
                var amount:Double?=null
                // ① 直接问这一单的结算结果（consumeMoney 单位是厘，数字）
                val res=withContext(Dispatchers.IO){runCatching{QizhiClient.consumeResult(s,item.sn,item.orderNo)}.getOrNull()
                }
                val raw=res?.data?.optDouble("consumeMoney",Double.NaN)?:Double.NaN
                if(raw.isFinite()&&raw>0.0)amount=raw/1000.0
                // ② 回退账单列表（consumeMoney 是元，字符串；金额未算好时是占位 "0.0"）
                if(amount==null){
                    val ym=java.time.Instant.ofEpochMilli(item.createdAt).atZone(java.time.ZoneId.systemDefault()).let{java.time.YearMonth.of(it.year,it.monthValue)}
                    val bills=withContext(Dispatchers.IO){runCatching{QizhiClient.monthBills(s,ym.toString())}.getOrNull()?.second}.orEmpty()
                    val bill=bills.firstOrNull{it.orderId==item.orderNo}
                    val m=bill?.money?.toDoubleOrNull()
                    if(m!=null&&m>0.0)amount=m
                    else if(bill!=null&&m==null&&age>6L*3600*1000)amount=0.0
                    else if(bill==null&&raw.isFinite()&&raw==0.0&&age>10*60*1000)amount=0.0
                    else if(bill==null&&!raw.isFinite()&&age>24L*3600*1000)amount=0.0
                }
                if(amount!=null){
                    QizhiStore.removePendingSettlement(context,s,item.orderNo)
                    resolvedName=item.deviceName; resolvedAmount=amount
                }
            }
            if(resolvedAmount!=null){
                val amt=resolvedAmount!!
                status=if(amt>0.0)"上一笔用水已结算：${resolvedName?:"热水器"} 消费 ¥${"%.3f".format(amt)}" else "上一笔用水已结束，无消费"
            }
        }
    }

    /** 清空页面信息流：账单、附近设备、已查询但未收藏的设备；星标设备与进行中的订单保留 */
    fun clearPage(){
        found.clear()
        bills=emptyList()
        expandedFound=null
        devices.removeAll{!it.favourite&&it.activeOrder.isBlank()}
        val stillActive=devices.firstOrNull{it.activeOrder.isNotBlank()&&it.owner}
        activeOrder=stillActive
        if(stillActive==null){startedAt=0L;elapsed=0L}
        wallet=""
        status=""
    }
    fun refreshWallet(){
        val s=session?:return
        scope.launch{busy=true;val res=withContext(Dispatchers.IO){runCatching{QizhiClient.wallet(s)}};busy=false
            res.onSuccess{wallet=it.data?.optString("money","").orEmpty();status=it.message}.onFailure{status=it.message?:"余额读取失败"}}
    }
    fun refreshBills(){
        val s=session?:return
        val month=billMonth.toString()
        scope.launch{busy=true;val res=withContext(Dispatchers.IO){runCatching{QizhiClient.monthBills(s,month)}};busy=false
            res.onSuccess{(api,rows)->bills=rows;status=if(api.ok)"$month 账单 ${rows.size} 条" else api.message}
                .onFailure{status=it.message?:"账单读取失败"}}
    }
    fun restoreFavorites(){
        val s=session?:return
        val favorites=QizhiStore.favorites(context,s)
        scope.launch{busy=true
            for(j in favorites){
                val mac=j.optString("macAddress");if(mac.isBlank()||devices.any{it.mac==mac})continue
                val d=WaterDevice(j.optString("deviceName","常用热水设备"),mac,j.optString("snCode"),j.optString("deviceId"),
                    j.optString("projectId",s.projectId),j.optInt("smallTypeId"),j.optInt("bigTypeId"),
                    if(j.has("isBle")&&!j.isNull("isBle"))j.optBoolean("isBle") else true,true,ledgerMac=mac)
                val hydrated=hydrate(s,d)
                if(hydrated!=null)setDevice(hydrated) else if(devices.none{it.mac==mac})setDevice(d)
            }
            busy=false
        }
    }
    fun inspectDevice(d:WaterDevice,expand:Boolean=false){
        val s=session?:return
        scope.launch{busy=true
            val hydrated=hydrate(s,d)
            if(hydrated==null){busy=false;status="未能核验设备信息/订单状态，暂不加入可控设备";return@launch}
            val favorite=QizhiStore.favorites(context,s).any{it.optString("snCode")==hydrated.sn&&it.optString("projectId")==hydrated.projectId}
            setDevice(hydrated.copy(favourite=favorite));busy=false
            if(expand)expandedFound=hydrated.mac
            status=if(hydrated.activeOrder.isNotBlank())"已恢复本人进行中的订单" else "设备已验证空闲，可以开始使用"
        }
    }
    /** 扫描结束后自动识别附近设备，让列表直接显示设备名称 */
    fun hydrateFound(){
        val s=session?:return
        val list=found.toList()
        if(list.isEmpty())return
        scope.launch{
            for(f in list){
                if(devices.any{it.mac==f.mac})continue
                val hydrated=hydrate(s,WaterDevice("热水器",f.mac,"","","",0,0,null))?:continue
                val favorite=QizhiStore.favorites(context,s).any{it.optString("snCode")==hydrated.sn&&it.optString("projectId")==hydrated.projectId}
                setDevice(hydrated.copy(favourite=favorite))
            }
        }
    }
    fun startUsage(device:WaterDevice){
        val s=session?:return
        scope.launch{busy=true
            try{
                if(device.isBle!=false){
                    val bleDevice=QizhiClient.FullDevice(device.id,device.name,device.sn,device.ledgerMac,"",1,device.bigTypeId,device.smallTypeId,device.projectId,true)
                    when(val result=QizhiBleController.open(context,s,bleDevice,device.mac)){
                        is QizhiBleController.OpenResult.Opened->{registerActiveOrder(device,result.session.orderNo,System.currentTimeMillis(),result.session);status="已通过蓝牙流程确认开阀"}
                        is QizhiBleController.OpenResult.NotBleDevice->status="此设备不包含水控蓝牙服务"
                        is QizhiBleController.OpenResult.Unconfirmed->status=result.message
                        is QizhiBleController.OpenResult.Failed->status=result.message
                    }
                    return@launch
                }
                if(device.smallTypeId==1){status="该设备仅支持蓝牙直连，请切换回蓝牙通道后再开始";return@launch}
                val pre=withContext(Dispatchers.IO){runCatching{QizhiClient.currentOrder(s,device.sn)}}.getOrNull()
                if(pre==null){status="无法确认设备空闲，未发送开水请求";return@launch}
                // 对齐 LinYu 判定：success 且无订单数据视为空闲；errorCode 307 或有 orderNo 视为占用
                val data=pre.data
                val occupied=data?.optString("orderNo","").orEmpty()
                val inUse=pre.code==307||occupied.isNotBlank()
                if(!pre.ok&&!inUse){status="无法确认设备空闲，未发送开水请求";return@launch}
                if(inUse){
                    val owner=data?.optBoolean("isOwner",false)==true
                    if(owner&&occupied.isNotBlank()){registerActiveOrder(device,occupied,System.currentTimeMillis());status="已恢复本人进行中的订单"}
                    else status="设备正由其他账户使用，未发送开水请求"
                    return@launch
                }
                val started=withContext(Dispatchers.IO){runCatching{QizhiClient.start(s,device.sn)}}.getOrNull()
                if(started?.ok!=true){status="开水请求未确认：${started?.message?:"网络失败"}；请先核对设备状态，不会自动重发";return@launch}
                var confirmed:JSONObject?=null
                for(attempt in 1..8){
                    delay(900)
                    val check=withContext(Dispatchers.IO){runCatching{QizhiClient.startResult(s,device.sn)}}.getOrNull()
                    val data=check?.data
                    if(check?.ok==true&&data!=null&&data.optString("orderNo").isNotBlank()&&data.optString("deviceSnCode")==device.sn){confirmed=data;break}
                }
                val no=confirmed?.optString("orderNo","").orEmpty()
                if(no.isBlank())status="开水结果尚未确认，未重复提交请求；请手动刷新订单状态"
                else{registerActiveOrder(device,no,System.currentTimeMillis());status="已确认开始用水"}
            }catch(t:Throwable){
                status="操作失败：${t.message?:t.javaClass.simpleName}"
            }finally{busy=false}
        }
    }
    fun stopUsage(device:WaterDevice){
        val s=session?:return
        scope.launch{busy=true
            try{
                val bleJson=QizhiStore.bleSession(context,s)
                val ble=bleJson?.optString("json")?.takeIf{it.isNotBlank()}?.let{runCatching{QizhiBleController.fromJson(it)}.getOrNull()}
                if(ble!=null&&ble.sn==device.sn){
                    when(val res=QizhiBleController.close(context,s,ble)){
                        is QizhiBleController.CloseResult.Closed->{clearActiveOrder(device);val money=res.result?.data?.optString("upMoney").orEmpty();status="蓝牙用水已结束并完成结算"+(if(money.isNotBlank())" · 消费 ¥$money" else "");return@launch}
                        is QizhiBleController.CloseResult.SettledPending->{registerPending(ble.orderNo,device,startedAt);clearActiveOrder(device);status=res.message;return@launch}
                        is QizhiBleController.CloseResult.Pending->status=res.message
                        is QizhiBleController.CloseResult.Failed->status=res.message
                    }
                    // 蓝牙关水未确认时继续走云端关水；云端也冲突则强制结束本地记录
                }
                val pre=withContext(Dispatchers.IO){runCatching{QizhiClient.currentOrder(s,device.sn)}}.getOrNull()
                val order=pre?.data?.optString("orderNo","").orEmpty();val isOwner=pre?.data?.optBoolean("isOwner",false)?:false
                if(pre?.ok!=true||!isOwner||order!=device.activeOrder){
                    val old=device.activeOrder
                    if(old.isNotBlank())registerPending(old,device,startedAt)
                    clearActiveOrder(device)
                    status="订单状态冲突，已强制结束本地用水记录；如已扣费请稍后核对账单"
                    return@launch
                }
                val close=withContext(Dispatchers.IO){runCatching{QizhiClient.stop(s,device.sn,device.activeOrder)}}.getOrNull()
                if(close?.ok!=true){status="关水命令未确认：${close?.message?:"网络失败"}";return@launch}
                status="关水请求已受理，正在检查设备订单状态"
                for(attempt in 1..6){
                    delay(1500)
                    val check=withContext(Dispatchers.IO){runCatching{QizhiClient.currentOrder(s,device.sn)}}.getOrNull()
                    if(check?.ok==true){
                        val current=check.data?.optString("orderNo","").orEmpty();val stillOwner=check.data?.optBoolean("isOwner",false)?:false
                        if(current.isBlank()||current!=device.activeOrder){
                            val result=withContext(Dispatchers.IO){runCatching{QizhiClient.consumeResult(s,device.sn,device.activeOrder)}}.getOrNull()
                            val raw=result?.data?.optDouble("consumeMoney",Double.NaN)?:Double.NaN
                            if(raw.isFinite()&&raw>0.0){
                                clearActiveOrder(device)
                                status="关水已确认，消费 ¥${"%.3f".format(raw/1000.0)}"
                            }else{
                                registerPending(device.activeOrder,device,startedAt)
                                clearActiveOrder(device)
                                status="关水已确认，金额稍后到账（账单有延迟）"
                            }
                            return@launch
                        }
                        if(!stillOwner){
                            if(device.activeOrder.isNotBlank())registerPending(device.activeOrder,device,startedAt)
                            clearActiveOrder(device)
                            status="订单状态变化，已强制结束本地用水记录，请稍后核对账单"
                            return@launch
                        }
                    }
                    if(attempt==6){
                        if(device.activeOrder.isNotBlank())registerPending(device.activeOrder,device,startedAt)
                        clearActiveOrder(device)
                        status="设备未确认空闲，已强制结束本地用水记录，请稍后核对账单"
                    }
                }
            }catch(t:Throwable){
                status="操作失败：${t.message?:t.javaClass.simpleName}"
            }finally{busy=false}
        }
    }

    LaunchedEffect(session?.loginCode){
        if(session!=null){
            phone=session!!.telephone;loadLocalState();restoreFavorites();reconcilePending()
            while(true){delay(20000);reconcilePending()}
        }
    }
    val permissionLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){result->
        if(result.values.all{it}){
            val pending=pendingBleStart
            if(pending!=null){pendingBleStart=null;status="";startUsage(pending)}
            else beginWaterScan(context,adapter,found,{scanning=true},{scanning=false;status=it;hydrateFound()})
        } else {pendingBleStart=null;status="蓝牙权限未授予，可在设置中允许后重试"}
    }
    fun blePermissions():Array<String> = if(Build.VERSION.SDK_INT>=31)arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun missingBlePermission():Boolean=blePermissions().any{ContextCompat.checkSelfPermission(activity,it)!=PackageManager.PERMISSION_GRANTED}
    fun scan(){
        if(adapter==null||!adapter.isEnabled){status="请先开启蓝牙";return}
        if(missingBlePermission())permissionLauncher.launch(blePermissions())
        else beginWaterScan(context,adapter,found,{scanning=true},{scanning=false;status=it;hydrateFound()})
    }

    fun requestStart(device:WaterDevice){
        if(device.isBle!=false&&missingBlePermission()){
            pendingBleStart=device
            status="请授予附近设备/蓝牙权限后自动开始"
            permissionLauncher.launch(blePermissions())
        } else startUsage(device)
    }

    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal=18.dp)){
        Spacer(Modifier.height(16.dp))
        Text("趣智校园",style=MaterialTheme.typography.headlineSmall,color=fg)
        Text("宿舍热水 · 智能蓝牙/云端水控",fontSize=12.sp,color=secondary)
        Spacer(Modifier.height(12.dp))
        if(session==null){
            QzCard(surface){
                Text("手机号登录",style=MaterialTheme.typography.titleMedium,color=fg)
                OutlinedTextField(value=phone,onValueChange={phone=it.filter(Char::isDigit).take(11);smsSent=false},modifier=Modifier.fillMaxWidth(),label={Text("手机号")},singleLine=true,enabled=!busy)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    OutlinedTextField(value=smsCode,onValueChange={smsCode=it.filter(Char::isDigit).take(6)},modifier=Modifier.weight(1f),label={Text("短信验证码")},singleLine=true,enabled=!busy)
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick={scope.launch{
                            busy=true
                            val r=withContext(Dispatchers.IO){runCatching{QizhiClient.sendSms(phone)}}
                            busy=false
                            r.onSuccess{status=it.message;smsSent=it.ok}.onFailure{status=it.message?:"验证码发送失败"}
                        }},
                        enabled=!busy&&phone.length==11&&!smsSent
                    ){Text(if(smsSent)"已发送" else "获取验证码")}
                }
                Button(
                    onClick={scope.launch{
                        busy=true
                        val r=withContext(Dispatchers.IO){runCatching{QizhiClient.loginSms(phone,smsCode)}}
                        busy=false
                        r.onSuccess{(s,msg)->if(s==null)status=msg else{
                            val saved=QizhiClient.save(context,s)
                            if(!saved){status="登录成功，但保存本机会话失败，请重试"}else{session=s;status=msg;refreshWallet()}
                        }}.onFailure{status=it.message?:"登录失败"}
                    }},
                    modifier=Modifier.fillMaxWidth(),enabled=!busy&&smsSent&&smsCode.length==6
                ){Text(if(busy)"处理中…" else "登录趣智校园")}
                Text("发码和登录均由你主动操作。会话令牌经 Android Keystore 加密后保存在本机。",fontSize=11.sp,color=secondary)
            }
        }else{
            QzCard(surface){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){Text(session?.userName?.takeIf{it.isNotBlank()&&it!="null"}?:"江夏学子",style=MaterialTheme.typography.titleMedium,color=fg);Text(maskPhone(phone),fontSize=12.sp,color=secondary)}
                    TextButton(onClick={QizhiClient.clear(context);session=null;devices.clear();activeOrder=null;startedAt=0;wallet="";status="已退出登录"}){Text("退出")}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    Button(onClick={scan()},enabled=!busy&&!scanning){Text(if(scanning)"正在扫描…" else "扫描附近热水器")}
                    TextButton(onClick={refreshWallet()},enabled=!busy){Text(if(wallet.isBlank())"读取余额" else "余额 ¥$wallet")}
                }
                Row(verticalAlignment=Alignment.CenterVertically){Text("用水时屏幕常亮",Modifier.weight(1f),fontSize=13.sp,color=fg);Switch(keepScreen,{keepScreen=it})}
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("超时关水",fontSize=12.sp,color=secondary)
                    Spacer(Modifier.width(5.dp))
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
                        COUNTDOWN_CHOICES.forEach{(m,label)->FilterChip(countdownChoice==m,{countdownChoice=m;context.getSharedPreferences("qizhi_session",0).edit().putInt("countdown_minutes",m).apply()},label={Text(label,maxLines=1,softWrap=false)})}
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    TextButton(onClick={context.startActivity(Intent(context,QizhiBillsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))},enabled=!busy){Text("查看账单")}
                    TextButton(onClick={restoreFavorites()},enabled=!busy){Text("刷新常用")}
                    TextButton(onClick={clearPage()},enabled=!busy){Text("清空",color=MaterialTheme.colorScheme.error)}
                }
            }
            if(found.isNotEmpty())QzCard(surface){
                Text("附近设备",style=MaterialTheme.typography.titleSmall,color=fg)
                Text("提示：信号 dBm 数值越接近 0 信号越强，说明设备距离你的手机越近（例如 -50 dBm 比 -80 dBm 更强）。",fontSize=11.sp,color=secondary,lineHeight=15.sp,modifier=Modifier.padding(top=2.dp))
                found.sortedByDescending{it.rssi}.forEachIndexed{idx,f->
                    val dev=devices.firstOrNull{it.mac==f.mac}
                    if(dev==null){
                        Row(Modifier.fillMaxWidth().clickable{inspectDevice(WaterDevice("热水器",f.mac,"","","",0,0,null),true)}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){Text("热水器",color=fg,fontSize=13.sp,fontWeight=FontWeight.SemiBold);Text("信号 ${f.rssi} dBm",color=secondary,fontSize=11.sp)}
                            if(idx==0) Text("（推荐）该设备信号最强，最有可能是你要用的设备",fontSize=10.sp,color=MaterialTheme.colorScheme.primary,lineHeight=13.sp,modifier=Modifier.widthIn(max=150.dp).padding(start=6.dp),textAlign=androidx.compose.ui.text.style.TextAlign.End)
                            if(busy)Text("识别中…",color=secondary,fontSize=12.sp)
                        }
                    }else{
                        Row(Modifier.fillMaxWidth().clickable{expandedFound=if(expandedFound==dev.mac)null else dev.mac}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){Text(dev.name,color=fg,fontSize=13.sp,fontWeight=FontWeight.SemiBold);Text("信号 ${f.rssi} dBm",color=secondary,fontSize=11.sp)}
                            if(idx==0) Text("（推荐）该设备信号最强，最有可能是你要用的设备",fontSize=10.sp,color=MaterialTheme.colorScheme.primary,lineHeight=13.sp,modifier=Modifier.widthIn(max=150.dp).padding(start=6.dp),textAlign=androidx.compose.ui.text.style.TextAlign.End)
                            if(dev.favourite)Text("★",color=MaterialTheme.colorScheme.primary,fontSize=12.sp)
                        }
                        if(expandedFound==dev.mac){
                            DeviceBlock(dev,fg,secondary,busy,elapsed,
                                onFavorite={setFavoriteState(dev,!dev.favourite);status=if(!dev.favourite)"已加入常用设备" else "已移出常用设备"},
                                onToggleChannel={val currentlyBle=dev.isBle!=false;val next=!currentlyBle;if(!next&&dev.smallTypeId==1){status="该设备仅支持蓝牙直连，不能切换到云端"}else{setDevice(dev.copy(isBle=next));status=if(next)"已切换为蓝牙直连" else "已切换为云端"}},
                                onStart={requestStart(dev)},
                                onStop={stopUsage(dev)})
                        }
                    }
                }
            }
            devices.filter{d->found.none{it.mac==d.mac}}.forEach{device->
                QzCard(surface){
                    DeviceBlock(device,fg,secondary,busy,elapsed,
                        onFavorite={setFavoriteState(device,!device.favourite);status=if(!device.favourite)"已加入常用设备" else "已移出常用设备"},
                        onToggleChannel={val currentlyBle=device.isBle!=false;val next=!currentlyBle;if(!next&&device.smallTypeId==1){status="该设备仅支持蓝牙直连，不能切换到云端"}else{setDevice(device.copy(isBle=next));status=if(next)"已切换为蓝牙直连" else "已切换为云端"}},
                        onStart={requestStart(device)},
                        onStop={stopUsage(device)})
                }
            }
        }
        if(status.isNotBlank())Text(status,Modifier.padding(vertical=8.dp),fontSize=12.sp,color=secondary)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable private fun QzCard(surface:Color,content:@Composable ColumnScope.()->Unit){
    Surface(Modifier.fillMaxWidth().padding(bottom=10.dp),shape=RoundedCornerShape(22.dp),color=surface,tonalElevation=1.dp){
        Column(Modifier.padding(15.dp),verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
    }
}

private fun beginWaterScan(context:Context,adapter:BluetoothAdapter?,found:MutableList<FoundWaterDevice>,onStart:()->Unit,onStop:(String)->Unit){
    if(adapter==null){onStop("设备不支持蓝牙");return}
    val scanner=runCatching{adapter.bluetoothLeScanner}.getOrNull()?:run{onStop("蓝牙扫描器不可用");return}
    found.clear();onStart();val main=Handler(Looper.getMainLooper())
    val callback=object:ScanCallback(){
        override fun onScanResult(type:Int,result:ScanResult){
            val name=runCatching{result.device.name?:result.scanRecord?.deviceName.orEmpty()}.getOrDefault("")
            if(name.contains("KLCXKJ-Water",true)){val item=FoundWaterDevice(result.device.address,result.rssi);main.post{if(found.none{it.mac==item.mac})found.add(item)}}
        }
        override fun onScanFailed(errorCode:Int){main.post{onStop("蓝牙扫描失败（$errorCode）")}}
    }
    val settings=ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
    runCatching{scanner.startScan(null,settings,callback)}.onFailure{main.post{onStop(it.message?:"启动扫描失败")}}
    Thread{Thread.sleep(12_000);runCatching{scanner.stopScan(callback)};main.post{onStop(if(found.isEmpty())"扫描结束，未发现趣智校园热水器" else "扫描结束，发现 ${found.size} 台设备")}}.start()
}

@Composable private fun DeviceBlock(device:WaterDevice,fg:Color,secondary:Color,busy:Boolean,elapsed:Long,onFavorite:()->Unit,onToggleChannel:()->Unit,onStart:()->Unit,onStop:()->Unit){
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){Text(device.name,style=MaterialTheme.typography.titleSmall,color=fg);Text(device.sn,color=secondary,fontSize=11.sp)}
            TextButton(onClick=onFavorite){Text(if(device.favourite)"★ 常用" else "☆ 收藏")}
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(if(device.isBle!=false)"通道：蓝牙直连" else "通道：云端",fontSize=12.sp,color=secondary,modifier=Modifier.weight(1f))
            TextButton(onClick=onToggleChannel){Text("切换通道")}
        }
        if(device.activeOrder.isNotBlank()){
            Text("用水中 · ${elapsed/60}分${elapsed%60}秒",color=Color(0xFF4C9875),fontSize=13.sp)
            Button(onClick=onStop,enabled=!busy){Text(if(busy)"正在复核…" else "结束用水")}
        }else{
            Button(onClick=onStart,enabled=!busy){Text(if(busy)"处理中…" else "开始用水")}
        }
    }
}

private fun maskPhone(phone:String):String = if(phone.length>=7) phone.take(3)+"****"+phone.takeLast(4) else phone
