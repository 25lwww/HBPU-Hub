package edu.hbpu.hub

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import java.time.YearMonth

private val COUNTDOWN_CHOICES=listOf(1 to "1分",2 to "2分",5 to "5分",8 to "8分",10 to "10分")

@Stable private class QizhiSectionState(val section:QizhiSection){
    val devices=mutableStateListOf<WaterDevice>()
    val found=mutableStateListOf<FoundWaterDevice>()
    var activeDevice by mutableStateOf<WaterDevice?>(null)
    var startedAt by mutableLongStateOf(0L)
    var elapsed by mutableLongStateOf(0L)
    var bills by mutableStateOf(emptyList<QizhiClient.Bill>())
    var billMonth by mutableStateOf(YearMonth.now())
    var expandedFound by mutableStateOf<String?>(null)
    var wallet by mutableStateOf("")
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var scanning by mutableStateOf(false)
}

private fun sectionAccent(section:QizhiSection):Color = if(section==QizhiSection.DRINKING) Color(0xFF10B981) else Color(0xFF2563EB)

@Composable fun QizhiPage(activity:Activity,fg:Color,secondary:Color,surface:Color,padding:PaddingValues){
    val context=activity.applicationContext
    val scope=rememberCoroutineScope()
    var session by remember{mutableStateOf(QizhiClient.saved(context))}
    var phone by remember{mutableStateOf(session?.telephone.orEmpty())}
    var smsCode by remember{mutableStateOf("")}
    var smsSent by remember{mutableStateOf(false)}
    var loginBusy by remember{mutableStateOf(false)}
    var loginStatus by remember{mutableStateOf("")}
    var keepScreen by remember{mutableStateOf(context.getSharedPreferences("qizhi_session",0).getBoolean("keep_screen",false))}
    val savedCountdown=context.getSharedPreferences("qizhi_session",0).getInt("countdown_minutes",5)
    var countdownChoice by remember{mutableIntStateOf(if(COUNTDOWN_CHOICES.any{it.first==savedCountdown})savedCountdown else 5)}
    var projectAccounts by remember{mutableStateOf(mapOf<String,String>())}
    var projectAccountGroups by remember{mutableStateOf(mapOf<String,List<String>>())}
    var scanDiag by remember{mutableStateOf("")}
    val shower=remember{QizhiSectionState(QizhiSection.SHOWER)}
    val drinking=remember{QizhiSectionState(QizhiSection.DRINKING)}
    val sections=listOf(shower,drinking)
    var selected by remember{mutableStateOf(QizhiSection.SHOWER)}
    val adapter=(context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    var pendingScan by remember{mutableStateOf<QizhiSection?>(null)}
    var pendingBleStart by remember{mutableStateOf<Pair<QizhiSection,WaterDevice>?>(null)}

    fun stateOf(section:QizhiSection):QizhiSectionState=if(section==QizhiSection.DRINKING)drinking else shower
    fun baseSession():QizhiClient.Session?=session
    fun sessionFor(projectId:String,accountId:String=""):QizhiClient.Session?{
        val base=session?:return null
        if(projectId.isBlank()||projectId==base.projectId)return base
        val acc=accountId.ifBlank{projectAccounts[projectId].orEmpty()}
        if(acc.isBlank())return null
        return base.copy(projectId=projectId,accountId=acc)
    }
    fun requestFor(d:WaterDevice):QizhiClient.Session?=sessionFor(d.projectId,d.accountId)
    fun favoriteDevice(j:JSONObject,base:QizhiClient.Session):WaterDevice{
        val mac=j.optString("macAddress")
        val ble=if(j.has("isBle")&&!j.isNull("isBle")) j.optBoolean("isBle") else true
        return WaterDevice(
            name=j.optString("deviceName","热水设备"),mac=mac,sn=j.optString("snCode"),id=j.optString("deviceId"),
            projectId=j.optString("projectId",base.projectId),smallTypeId=j.optInt("smallTypeId"),bigTypeId=j.optInt("bigTypeId"),
            isBle=ble,favourite=true,ledgerMac=mac,bigTypeName=j.optString("bigTypeName"),smallTypeName=j.optString("smallTypeName"),
            accountId=j.optString("accountId"),realMac=j.optString("realMac")
        )
    }
    fun isInUse(st:QizhiSectionState,d:WaterDevice):Boolean{
        if(d.activeOrder.isNotBlank())return true
        val base=session?:return false
        val ble=QizhiStore.bleSession(context,base,st.section.storageKey)?.optString("json")?.takeIf{it.isNotBlank()}
            ?.let{runCatching{QizhiBleController.fromJson(it)}.getOrNull()}
        return ble!=null&&ble.sn==d.sn
    }
    fun upsertDevice(d:WaterDevice){
        val target=stateOf(d.kind)
        for(st in sections){
            if(st!==target&&st.devices.any{it.mac==d.mac&&d.mac.isNotBlank()}){
                st.devices.removeAll{it.mac==d.mac}
                if(st.activeDevice?.mac==d.mac){st.activeDevice=null;st.startedAt=0;st.elapsed=0}
            }
        }
        val index=target.devices.indexOfFirst{it.mac==d.mac&&d.mac.isNotBlank()||it.sn.isNotBlank()&&it.sn==d.sn}
        if(index>=0)target.devices[index]=d else target.devices.add(d)
        if((d.activeOrder.isNotBlank()||isInUse(target,d))&&d.owner){
            target.activeDevice=d
            if(target.startedAt==0L)target.startedAt=System.currentTimeMillis()
        }
    }
    fun setFavoriteState(device:WaterDevice,favourite:Boolean){
        val base=session?:return
        val entries=QizhiStore.favorites(context,base).toMutableList()
        val index=entries.indexOfFirst{it.optString("snCode")==device.sn&&it.optString("projectId")==device.projectId}
        val json=JSONObject().put("projectId",device.projectId).put("deviceId",device.id).put("deviceName",device.name)
            .put("snCode",device.sn).put("macAddress",device.ledgerMac).put("bigTypeId",device.bigTypeId)
            .put("smallTypeId",device.smallTypeId).put("isBle",device.isBle).put("bigTypeName",device.bigTypeName)
            .put("smallTypeName",device.smallTypeName).put("accountId",device.accountId).put("realMac",device.realMac)
        if(favourite&&index<0)entries.add(json) else if(!favourite&&index>=0)entries.removeAt(index)
        QizhiStore.saveFavorites(context,base,entries)
        upsertDevice(device.copy(favourite=favourite))
    }
    suspend fun hydrateDevice(d:WaterDevice,base:QizhiClient.Session,lenient:Boolean=false):WaterDevice?{
        scanDiag="MAC=${d.mac}；备用码=${if(base.altLoginCode.isNotBlank())"有" else "无"}"
        if(projectAccounts.isEmpty()||projectAccountGroups.isEmpty()){
            val groups=withContext(Dispatchers.IO){runCatching{QizhiClient.projectAccountGroups(base)}.getOrDefault(mapOf(base.projectId to listOf(base.accountId)))}
            if(groups.isNotEmpty()){
                projectAccountGroups=projectAccountGroups+groups
                projectAccounts=projectAccountGroups.mapNotNull{(pid,ids)->ids.singleOrNull()?.let{pid to it}}.toMap()+(base.projectId to base.accountId)
            }
        }
        val sessions=linkedMapOf("${base.projectId}:${base.accountId}" to base)
        for((pid,ids) in projectAccountGroups)for(aid in ids)sessions["$pid:$aid"]=base.copy(projectId=pid,accountId=aid)
        for((pid,aid) in projectAccounts)sessionFor(pid,aid)?.let{sessions["$pid:$aid"]=it}
        var info:QizhiClient.FullDevice?=null
        var ledger=d.ledgerMac.takeIf{it.isNotBlank()}?:d.mac
        var matchedSession:QizhiClient.Session?=null
        val candidates=(MacFormat.lookupVariants(d.mac)+listOf(d.mac.lowercase(),d.mac.uppercase().chunked(2).joinToString(":"))).distinct()
        if(base.projectId.isNotBlank()){
            val discovered=candidates.firstNotNullOfOrNull{runCatching{withContext(Dispatchers.IO){QizhiClient.discoverProject(it)}}.getOrNull()}
            if(discovered!=null){
                scanDiag+="；项目=${discovered.name.ifBlank{"未命名"}}(PrjID=${discovered.prjID})"
                if(discovered.prjID.isNotBlank()&&discovered.prjID!=base.projectId){
                    val bind=withContext(Dispatchers.IO){runCatching{QizhiClient.bindProjectResult(base,discovered.prjID)}.getOrDefault(null to "绑定请求异常")}
                    scanDiag+="；${bind.second}"
                    if(bind.first==null&&base.altLoginCode.isBlank())scanDiag+="；备用登录码为空，请退出趣智后重新登录一次"
                    val groups=withContext(Dispatchers.IO){runCatching{QizhiClient.projectAccountGroups(base)}.getOrDefault(projectAccountGroups)}
                    projectAccountGroups=projectAccountGroups+groups
                    projectAccounts=projectAccountGroups.mapNotNull{(pid,ids)->ids.singleOrNull()?.let{pid to it}}.toMap()+(base.projectId to base.accountId)
                    val target=bind.first?.accountId?.takeIf{it.isNotBlank()}?:projectAccountGroups[discovered.prjID]?.firstOrNull()
                    if(target!=null){
                        val ts=base.copy(projectId=discovered.prjID,accountId=target)
                        sessions["${ts.projectId}:${ts.accountId}"]=ts
                        matchedSession=ts
                        scanDiag+="；使用账户=${target}"
                    }else scanDiag+="；无可用项目账户"
                }
            }else scanDiag+="；新接口未返回项目"
        }
        outer@ for(s in sessions.values) for(candidate in candidates){
            val fresh=withContext(Dispatchers.IO){runCatching{QizhiClient.newDeviceByMac(s,candidate)}}.getOrNull()
            if(fresh!=null&&!fresh.first.ok&&fresh.first.message.isNotBlank())scanDiag+="；新接口=${fresh.first.message}"
            if(fresh!=null&&fresh.first.ok&&fresh.second==null)scanDiag+="；新接口仅返回项目信息"
            if(fresh!=null&&fresh.first.ok&&fresh.second!=null){
                val d=fresh.second!!
                if(d.projectId.isNotBlank()&&d.projectId!=s.projectId){
                    val br=withContext(Dispatchers.IO){runCatching{QizhiClient.bindProjectResult(s,d.projectId)}.getOrDefault(null to "绑定请求异常")}
                    scanDiag+="；${br.second}"
                    val bs=br.first
                    if(bs!=null)matchedSession=base.copy(projectId=d.projectId,accountId=bs.accountId)
                }
                info=d;ledger=candidate;if(matchedSession==null)matchedSession=s;break@outer
            }
            val pair=withContext(Dispatchers.IO){runCatching{QizhiClient.fullDeviceByMac(s,candidate)}}.getOrNull()?:continue
            if(pair.first.ok&&pair.second!=null){info=pair.second;ledger=candidate;matchedSession=s;break@outer}
            if(!pair.first.ok&&pair.first.message.isNotBlank())scanDiag+="；查询=${pair.first.message}"
        }
        if(info==null){
            val globals=listOf(base.copy(projectId="",accountId=""),base.copy(projectId="0",accountId="0"))
            outer@ for(s in globals) for(candidate in candidates){
                val pair=withContext(Dispatchers.IO){runCatching{QizhiClient.fullDeviceByMac(s,candidate)}}.getOrNull()?:continue
                if(pair.first.ok&&pair.second!=null){info=pair.second;ledger=candidate;matchedSession=s;break@outer}
            }
        }
        val resolved=info?:run{scanDiag+="；完整设备查询失败";return null}
        if(resolved.projectId.isNotBlank()&&resolved.projectId!=base.projectId&&projectAccounts[resolved.projectId]==null){
            val map=withContext(Dispatchers.IO){runCatching{QizhiClient.projectAccountMap(base)}.getOrDefault(emptyMap())}
            if(map.isNotEmpty())projectAccounts=projectAccounts+map
        }
        val req=matchedSession?.takeIf{it.projectId==resolved.projectId}?:sessionFor(resolved.projectId)?:matchedSession?:base
        val order=withContext(Dispatchers.IO){runCatching{QizhiClient.queryUsing(req,resolved.sn)}}.getOrNull()
        if(!lenient&&(order==null||!order.apiOk||(order.orderNo.isNotBlank()&&!order.isOwner)))return null
        var keepOrder=""
        if(order?.orderNo.isNullOrBlank()){
            val saved=listOf(QizhiSection.SHOWER.storageKey,QizhiSection.DRINKING.storageKey)
                .mapNotNull{QizhiStore.activeOrder(context,req,it)}.firstOrNull{it.optString("sn")==resolved.sn}
            if(saved!=null){
                val savedOrder=saved.optString("order")
                if(savedOrder.isNotBlank()&&withContext(Dispatchers.IO){QizhiClient.unsettledPreDeduct(req,resolved.sn,savedOrder)}!=false)keepOrder=savedOrder
            }
        }
        val active=if(order?.apiOk==true&&order.isOwner)order.orderNo else ""
        return d.copy(name=resolved.name,sn=resolved.sn,id=resolved.id,projectId=resolved.projectId,
            bigTypeId=resolved.bigTypeId,smallTypeId=resolved.smallTypeId,isBle=resolved.isBle?:d.isBle,
            bigTypeName=resolved.bigTypeName,smallTypeName=resolved.smallTypeName,realMac=resolved.realMac,
            accountId=req.accountId,ledgerMac=ledger,activeOrder=active.ifBlank{keepOrder},
            owner=active.isNotBlank()||keepOrder.isNotBlank())
    }
    /** 淋浴与江夏一致：只用登录默认项目解析设备并查询订单，不经过饮水多项目/全局兜底。 */
    suspend fun hydrateShower(d:WaterDevice,base:QizhiClient.Session):WaterDevice?{
        var info:QizhiClient.FullDevice?=null
        var ledger=d.ledgerMac.takeIf{it.isNotBlank()}?:d.mac
        for(candidate in MacFormat.lookupVariants(d.mac)){
            val pair=withContext(Dispatchers.IO){runCatching{QizhiClient.fullDeviceByMac(base,candidate)}}.getOrNull()?:continue
            if(pair.first.ok&&pair.second!=null){info=pair.second;ledger=candidate;break}
        }
        val resolved=info?:return null
        val order=withContext(Dispatchers.IO){runCatching{QizhiClient.queryUsing(base,resolved.sn)}}.getOrNull()?:return null
        if(!order.apiOk||(order.orderNo.isNotBlank()&&!order.isOwner))return null
        var keepOrder=""
        if(order.orderNo.isBlank()){
            val saved=QizhiStore.activeOrder(context,base,QizhiSection.SHOWER.storageKey)
            if(saved?.optString("sn")==resolved.sn){
                val savedOrder=saved.optString("order")
                if(savedOrder.isNotBlank()&&withContext(Dispatchers.IO){QizhiClient.unsettledPreDeduct(base,resolved.sn,savedOrder)}!=false)keepOrder=savedOrder
            }
        }
        return d.copy(name=resolved.name,sn=resolved.sn,id=resolved.id,projectId=resolved.projectId,
            bigTypeId=resolved.bigTypeId,smallTypeId=resolved.smallTypeId,isBle=resolved.isBle?:true,
            ledgerMac=ledger,bigTypeName=resolved.bigTypeName,smallTypeName=resolved.smallTypeName,
            realMac=resolved.realMac,activeOrder=order.orderNo.takeIf{order.isOwner}.orEmpty().ifBlank{keepOrder},
            owner=order.orderNo.isNotBlank()&&order.isOwner||keepOrder.isNotBlank())
    }
    fun bindQr(raw:String){
        var base=session?:run{stateOf(selected).status="请先登录趣智校园";return}
        val sn=parseQizhiQrSn(raw)
        if(sn==null){stateOf(selected).status="未识别到趣智设备二维码";return}
        val st=stateOf(selected)
        scope.launch{
            if(base.altLoginCode.isBlank()){
                val refreshed=withContext(Dispatchers.IO){runCatching{QizhiClient.refreshAltLoginCode(base)}.getOrNull()}
                if(refreshed!=null&&refreshed.altLoginCode.isNotBlank()){
                    QizhiClient.save(context,refreshed);session=refreshed;base=refreshed
                }
            }
            st.busy=true;st.status="正在识别二维码设备…"
            val hydrated=hydrateDevice(WaterDevice("热水器",sn,"","","",0,0,null),base,true)
            st.busy=false
            if(hydrated==null){st.status="二维码设备查询失败："+scanDiag.take(500);return@launch}
            val favs=QizhiStore.favorites(context,base)
            val favourite=favs.any{it.optString("snCode")==hydrated.sn&&it.optString("projectId")==hydrated.projectId}
            upsertDevice(hydrated.copy(favourite=favourite))
            selected=hydrated.kind
            stateOf(hydrated.kind).status="二维码识别成功：${hydrated.displayName}"
        }
    }
    fun loadLocalState(base:QizhiClient.Session){
        for(j in QizhiStore.favorites(context,base)){
            val d=favoriteDevice(j,base)
            if(d.mac.isNotBlank()||d.sn.isNotBlank()){
                val target=stateOf(d.kind)
                if(target.devices.none{it.mac==d.mac&&d.mac.isNotBlank()||it.sn==d.sn})target.devices.add(d)
            }
        }
        for(st in sections){
            val o=QizhiStore.activeOrder(context,base,st.section.storageKey)?:continue
            val fromOrder=QizhiStore.deviceFromOrder(base,o,"${st.section.title}设备")
            val existing=st.devices.firstOrNull{it.sn==fromOrder.sn}?:sections.flatMap{it.devices}.firstOrNull{it.sn==fromOrder.sn}
            val merged=(existing?:fromOrder).copy(
                activeOrder=fromOrder.activeOrder.ifBlank{o.optString("order")},owner=true,autoEndAt=o.optLong("autoEnd"),
                projectId=fromOrder.projectId.ifBlank{existing?.projectId?:base.projectId},
                accountId=fromOrder.accountId.ifBlank{existing?.accountId.orEmpty()}
            )
            val target=stateOf(merged.kind)
            val idx=target.devices.indexOfFirst{it.mac==merged.mac&&merged.mac.isNotBlank()||it.sn==merged.sn}
            if(idx>=0)target.devices[idx]=merged else target.devices.add(merged)
            target.activeDevice=merged
            target.startedAt=o.optLong("started",System.currentTimeMillis())
        }
        QizhiWatchService.sync(context,base)
    }
    suspend fun restoreFavorites(base:QizhiClient.Session){
        for(j in QizhiStore.favorites(context,base)){
            val d=favoriteDevice(j,base)
            val favs=QizhiStore.favorites(context,base)
            val hydrated=if(d.kind==QizhiSection.SHOWER)hydrateShower(d,base)?:d else hydrateDevice(d,base)?:d
            val favourite=favs.any{it.optString("snCode")==hydrated.sn&&it.optString("projectId")==hydrated.projectId}
            upsertDevice(hydrated.copy(favourite=favourite))
        }
        QizhiWatchService.sync(context,base)
    }
    fun registerPending(st:QizhiSectionState,orderNo:String,device:WaterDevice,startedAtMs:Long){
        val base=session?:return
        if(orderNo.isBlank())return
        val now=System.currentTimeMillis()
        val elapsed=if(startedAtMs>0)((now-startedAtMs)/1000).toInt().coerceAtLeast(0) else 0
        QizhiStore.addPendingSettlement(context,base,PendingSettlement(orderNo,device.sn,device.name,startedAtMs,now,elapsed,
            device.projectId.ifBlank{base.projectId},device.accountId,st.section.storageKey))
    }
    suspend fun reconcilePending(base:QizhiClient.Session){
        val list=QizhiStore.pendingSettlements(context,base)
        if(list.isEmpty())return
        var resolvedName:String?=null;var resolvedAmount:Double?=null;var resolvedScope=QizhiSection.SHOWER.storageKey
        for(item in list){
            val age=System.currentTimeMillis()-item.createdAt
            if(age>7L*24*3600*1000){QizhiStore.removePendingSettlement(context,base,item.orderNo);continue}
            val req=when{
                item.projectId.isBlank()||item.projectId==base.projectId->base
                item.accountId.isNotBlank()->base.copy(projectId=item.projectId,accountId=item.accountId)
                projectAccounts[item.projectId]!=null->base.copy(projectId=item.projectId,accountId=projectAccounts[item.projectId]!!)
                else->continue
            }
            var amount:Double?=null
            val res=withContext(Dispatchers.IO){runCatching{QizhiClient.consumeResult(req,item.sn,item.orderNo)}.getOrNull()}
            val raw=res?.data?.optDouble("consumeMoney",Double.NaN)?:Double.NaN
            if(raw.isFinite()&&raw>0.0)amount=raw/1000.0
            if(amount==null){
                val ym=java.time.Instant.ofEpochMilli(item.createdAt).atZone(java.time.ZoneId.systemDefault()).let{YearMonth.of(it.year,it.monthValue)}
                val type=if(req.projectId==base.projectId)2 else 0
                val bills=withContext(Dispatchers.IO){runCatching{QizhiClient.monthBills(req,ym.toString(),type)}.getOrNull()?.second}.orEmpty()
                val bill=bills.firstOrNull{it.orderId==item.orderNo||it.orderNo==item.orderNo}
                val m=bill?.money?.toDoubleOrNull()
                if(m!=null&&m>0.0)amount=m
                else if(bill!=null&&m==null&&age>6L*3600*1000)amount=0.0
                else if(bill==null&&raw.isFinite()&&raw==0.0&&age>10*60*1000)amount=0.0
                else if(bill==null&&!raw.isFinite()&&age>24L*3600*1000)amount=0.0
            }
            if(amount!=null){
                QizhiStore.removePendingSettlement(context,base,item.orderNo)
                resolvedName=item.deviceName;resolvedAmount=amount;resolvedScope=item.scope.ifBlank{QizhiSection.SHOWER.storageKey}
            }
        }
        if(resolvedAmount!=null){
            val amt=resolvedAmount!!
            val st=stateOf(if(resolvedScope==QizhiSection.DRINKING.storageKey)QizhiSection.DRINKING else QizhiSection.SHOWER)
            st.status=if(amt>0.0)"上一笔${st.section.title}已结算：${resolvedName?:"设备"} 消费 ¥${"%.3f".format(amt)}" else "上一笔${st.section.title}已结束，无消费"
        }
    }
    fun clearActiveOrder(st:QizhiSectionState,d:WaterDevice){
        val base=session?:return
        QizhiStore.clearOrder(context,base,st.section.storageKey)
        QizhiStore.clearBleSession(context,base,st.section.storageKey)
        st.activeDevice=null;st.startedAt=0L;st.elapsed=0L
        val updated=d.copy(activeOrder="",owner=false,autoEndAt=0)
        val idx=st.devices.indexOfFirst{it.mac==d.mac&&d.mac.isNotBlank()||it.sn==d.sn}
        if(idx>=0)st.devices[idx]=updated
        QizhiWatchService.sync(context,base)
    }
    fun registerActiveOrder(st:QizhiSectionState,d:WaterDevice,order:String,at:Long,ble:QizhiBleController.BleSession?=null){
        val base=session?:return
        val end=if(countdownChoice>0)at+countdownChoice*60_000L else 0L
        val updated=d.copy(activeOrder=order,owner=true,autoEndAt=end)
        val idx=st.devices.indexOfFirst{it.mac==d.mac&&d.mac.isNotBlank()||it.sn==d.sn}
        if(idx>=0)st.devices[idx]=updated else st.devices.add(updated)
        st.activeDevice=updated;st.startedAt=at
        QizhiStore.saveOrder(context,base,st.section.storageKey,updated,order,at,end)
        if(ble!=null)QizhiStore.saveBleSession(context,base,st.section.storageKey,QizhiBleController.serialize(ble),at)
        else QizhiStore.clearBleSession(context,base,st.section.storageKey)
        QizhiWatchService.sync(context,base)
    }
    fun contextForSection(st:QizhiSectionState):QizhiClient.Session?{
        val base=session?:return null
        val device=st.activeDevice?:st.devices.firstOrNull{it.projectId.isNotBlank()}
        if(device!=null)return sessionFor(device.projectId,device.accountId)
        return if(st.section==QizhiSection.SHOWER)base else null
    }
    fun refreshWallet(st:QizhiSectionState){
        val req=contextForSection(st)?:run{st.status="请先扫描并识别一台${st.section.title}设备";return}
        scope.launch{st.busy=true
            val res=withContext(Dispatchers.IO){runCatching{QizhiClient.wallet(req)}}
            st.busy=false
            res.onSuccess{st.wallet=it.data?.optString("money","").orEmpty();st.status=it.message}
                .onFailure{st.status=it.message?:"余额读取失败"}}
    }
    fun refreshBills(st:QizhiSectionState){
        val base=session?:return
        val req=contextForSection(st)?:run{st.status="请先扫描并识别一台${st.section.title}设备";return}
        val month=st.billMonth.toString()
        val type=if(req.projectId==base.projectId)2 else 0
        scope.launch{st.busy=true
            val res=withContext(Dispatchers.IO){runCatching{QizhiClient.monthBills(req,month,type)}}
            st.busy=false
            res.onSuccess{(api,rows)->
                st.bills=rows.filter{if(st.section==QizhiSection.DRINKING)it.isDrinkingWater else !it.isDrinkingWater}
                st.status=if(api.ok)"$month 账单 ${st.bills.size} 条" else api.message}
                .onFailure{st.status=it.message?:"账单读取失败"}}
    }
    fun clearPage(st:QizhiSectionState){
        st.found.clear();st.bills=emptyList();st.expandedFound=null;st.wallet="";st.status=""
        st.devices.removeAll{!it.favourite&&it.activeOrder.isBlank()}
        val stillActive=st.devices.firstOrNull{it.activeOrder.isNotBlank()||isInUse(st,it)}
        st.activeDevice=stillActive
        if(stillActive==null){st.startedAt=0L;st.elapsed=0L}
    }
    suspend fun hydrateFound(st:QizhiSectionState){
        val base=session?:return
        val list=st.found.toList()
        if(list.isEmpty())return
        var showerCount=0;var drinkCount=0
        for(f in list){
            val existing=sections.flatMap{it.devices}.firstOrNull{it.mac==f.mac}
            if(existing!=null)continue
            val candidate=WaterDevice("热水器",f.mac,"","","",0,0,null)
            val hydrated=if(st.section==QizhiSection.SHOWER)hydrateShower(candidate,base) else hydrateDevice(candidate,base,true)
            if(hydrated==null)continue
            val favs=QizhiStore.favorites(context,base)
            val favourite=favs.any{it.optString("snCode")==hydrated.sn&&it.optString("projectId")==hydrated.projectId}
            upsertDevice(hydrated.copy(favourite=favourite))
            if(hydrated.kind==QizhiSection.DRINKING)drinkCount++ else showerCount++
        }
        st.status=if(showerCount+drinkCount>0)"扫描识别完成：淋浴 $showerCount 台，饮水 $drinkCount 台" else st.status
    }
    fun beginScan(st:QizhiSectionState){
        if(adapter==null||!adapter.isEnabled){st.status="请先开启蓝牙";return}
        st.found.clear();st.scanning=true;st.status="正在扫描附近${st.section.title}设备…"
        beginWaterScan(context,adapter,st.found,{},{message->
            st.scanning=false;st.status=message
            if(st.found.isNotEmpty())scope.launch{hydrateFound(st)}
        })
    }
    fun inspectFound(st:QizhiSectionState,f:FoundWaterDevice){
        val base=session?:return
        scope.launch{st.busy=true
            val existing=sections.flatMap{it.devices}.firstOrNull{it.mac==f.mac}
            val candidate=WaterDevice("热水器",f.mac,"","","",0,0,null)
            val hydrated=existing?:if(st.section==QizhiSection.SHOWER)hydrateShower(candidate,base) else hydrateDevice(candidate,base,true)
            st.busy=false
            if(hydrated==null){st.status="未能核验设备信息/订单状态，暂不加入可控设备";return@launch}
            val favs=QizhiStore.favorites(context,base)
            val favourite=favs.any{it.optString("snCode")==hydrated.sn&&it.optString("projectId")==hydrated.projectId}
            upsertDevice(hydrated.copy(favourite=favourite))
            if(hydrated.kind==st.section)st.expandedFound=f.mac
            st.status=if(hydrated.activeOrder.isNotBlank())"已恢复本人进行中的订单" else "设备已验证空闲，可以开始${if(st.section==QizhiSection.DRINKING)"接水" else "用水"}"
        }
    }
    fun startUsage(st:QizhiSectionState,d:WaterDevice){
        val base=session?:return
        val req=requestFor(d)?:run{st.status="设备所属项目账户缺失，请刷新设备或在官方 App 确认";return}
        scope.launch{st.busy=true
            try{
                if(d.isBle!=false){
                    val full=QizhiClient.FullDevice(d.id,d.name,d.sn,d.ledgerMac,"",1,d.bigTypeId,d.smallTypeId,d.projectId,true,d.bigTypeName,d.smallTypeName,d.realMac)
                    when(val result=QizhiBleController.open(context,base,req,full,d.mac,st.section.storageKey)){
                        is QizhiBleController.OpenResult.Opened->{registerActiveOrder(st,d,result.session.orderNo,System.currentTimeMillis(),result.session);st.status="已通过蓝牙流程确认开阀"}
                        is QizhiBleController.OpenResult.NotBleDevice->st.status="此设备不包含水控蓝牙服务"
                        is QizhiBleController.OpenResult.Unconfirmed->st.status=result.message
                        is QizhiBleController.OpenResult.Failed->st.status=result.message
                    }
                    return@launch
                }
                val pre=withContext(Dispatchers.IO){runCatching{QizhiClient.currentOrder(req,d.sn)}.getOrNull()}
                if(pre==null){st.status="无法确认设备空闲，未发送开水请求";return@launch}
                val data=pre.data
                val occupied=data?.optString("orderNo","").orEmpty()
                val inUse=pre.code==307||occupied.isNotBlank()
                if(!pre.ok&&!inUse){st.status="无法确认设备空闲，未发送开水请求";return@launch}
                if(inUse){
                    val owner=data?.optBoolean("isOwner",false)==true
                    if(owner&&occupied.isNotBlank()){registerActiveOrder(st,d,occupied,System.currentTimeMillis());st.status="已恢复本人进行中的订单"}
                    else st.status="设备正由其他账户使用，未发送开水请求"
                    return@launch
                }
                val started=withContext(Dispatchers.IO){runCatching{QizhiClient.start(req,d.sn)}.getOrNull()}
                if(started?.ok!=true){st.status="开水请求未确认：${started?.message?:"网络失败"}；请先核对设备状态，不会自动重发";return@launch}
                val deadline=System.currentTimeMillis()+12_000L
                var confirmed:JSONObject?=null
                for(attempt in 0 until 12){
                    if(attempt>0&&System.currentTimeMillis()>=deadline)break
                    delay(700)
                    val check=withContext(Dispatchers.IO){runCatching{QizhiClient.startResult(req,d.sn)}.getOrNull()}
                    val data=check?.data
                    if(check?.ok==true&&data!=null&&data.optString("orderNo").isNotBlank()&&data.optString("deviceSnCode")==d.sn){confirmed=data;break}
                }
                var no=confirmed?.optString("orderNo","").orEmpty()
                if(no.isBlank()&&System.currentTimeMillis()<deadline){
                    val q=withContext(Dispatchers.IO){runCatching{QizhiClient.queryUsing(req,d.sn)}}.getOrNull()
                    if(q?.apiOk==true&&q.isOwner&&q.orderNo.isNotBlank())no=q.orderNo
                }
                if(no.isBlank())st.status="开启结果未确认，请检查是否出水"
                else{registerActiveOrder(st,d,no,System.currentTimeMillis());st.status="已确认开始${if(st.section==QizhiSection.DRINKING)"接水" else "用水"}"}
            }catch(t:Throwable){
                st.status="操作失败：${t.message?:t.javaClass.simpleName}"
            }finally{st.busy=false}
        }
    }
    fun stopUsage(st:QizhiSectionState,d:WaterDevice){
        val base=session?:return
        val req=requestFor(d)?:run{st.status="设备所属项目账户缺失，请刷新设备";return}
        scope.launch{st.busy=true
            try{
                val bleJson=QizhiStore.bleSession(context,base,st.section.storageKey)
                val ble=bleJson?.optString("json")?.takeIf{it.isNotBlank()}?.let{runCatching{QizhiBleController.fromJson(it)}.getOrNull()}
                if(ble!=null&&ble.sn==d.sn){
                    val bleReq=sessionFor(ble.projectId,ble.accountId)?:req
                    when(val res=QizhiBleController.close(context,base,bleReq,ble,st.section.storageKey)){
                        is QizhiBleController.CloseResult.Closed->{clearActiveOrder(st,d);val money=res.result?.data?.optString("upMoney").orEmpty();st.status="${st.section.title}已结束并完成结算"+(if(money.isNotBlank())" · 消费 ¥$money" else "");return@launch}
                        is QizhiBleController.CloseResult.SettledPending->{registerPending(st,ble.orderNo,d,st.startedAt);clearActiveOrder(st,d);st.status=res.message;return@launch}
                        is QizhiBleController.CloseResult.Pending->st.status=res.message
                        is QizhiBleController.CloseResult.Failed->st.status=res.message
                    }
                    // 蓝牙关水未确认时继续走云端关水；云端也冲突则强制结束本地记录
                }
                val pre=withContext(Dispatchers.IO){runCatching{QizhiClient.currentOrder(req,d.sn)}.getOrNull()}
                val order=pre?.data?.optString("orderNo","").orEmpty();val isOwner=pre?.data?.optBoolean("isOwner",false)?:false
                if(pre?.ok!=true||!isOwner||order!=d.activeOrder){
                    val old=d.activeOrder
                    if(old.isNotBlank())registerPending(st,old,d,st.startedAt)
                    clearActiveOrder(st,d)
                    st.status="订单状态冲突，已强制结束本地用水记录；如已扣费请稍后核对账单"
                    return@launch
                }
                val close=withContext(Dispatchers.IO){runCatching{QizhiClient.stop(req,d.sn,d.activeOrder)}.getOrNull()}
                if(close?.ok!=true){st.status="关水命令未确认：${close?.message?:"网络失败"}";return@launch}
                st.status="关水请求已受理，正在检查设备订单状态"
                for(attempt in 1..6){
                    delay(1500)
                    val check=withContext(Dispatchers.IO){runCatching{QizhiClient.currentOrder(req,d.sn)}.getOrNull()}
                    if(check?.ok==true){
                        val current=check.data?.optString("orderNo","").orEmpty();val stillOwner=check.data?.optBoolean("isOwner",false)?:false
                        if(current.isBlank()||current!=d.activeOrder){
                            val result=withContext(Dispatchers.IO){runCatching{QizhiClient.consumeResult(req,d.sn,d.activeOrder)}.getOrNull()}
                            val raw=result?.data?.optDouble("consumeMoney",Double.NaN)?:Double.NaN
                            if(raw.isFinite()&&raw>0.0){clearActiveOrder(st,d);st.status="关水已确认，消费 ¥${"%.3f".format(raw/1000.0)}"}
                            else{registerPending(st,d.activeOrder,d,st.startedAt);clearActiveOrder(st,d);st.status="关水已确认，金额稍后到账（账单有延迟）"}
                            return@launch
                        }
                        if(!stillOwner){
                            val old=d.activeOrder
                            if(old.isNotBlank())registerPending(st,old,d,st.startedAt)
                            clearActiveOrder(st,d)
                            st.status="订单状态变化，已强制结束本地用水记录，请稍后核对账单"
                            return@launch
                        }
                    }
                    if(attempt==6){
                        val old=d.activeOrder
                        if(old.isNotBlank())registerPending(st,old,d,st.startedAt)
                        clearActiveOrder(st,d)
                        st.status="设备未确认空闲，已强制结束本地用水记录，请稍后核对账单"
                    }
                }
            }catch(t:Throwable){
                st.status="操作失败：${t.message?:t.javaClass.simpleName}"
            }finally{st.busy=false}
        }
    }

    val permissionLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){result->
        if(result.values.all{it}){
            val pending=pendingBleStart
            if(pending!=null){pendingBleStart=null;startUsage(stateOf(pending.first),pending.second)}
            else{
                val sec=pendingScan;pendingScan=null
                if(sec!=null)beginScan(stateOf(sec))
            }
        }else{pendingBleStart=null;pendingScan=null;selected.let{stateOf(it).status="蓝牙权限未授予，可在设置中允许后重试"}}
    }
    fun blePermissions():Array<String> = if(Build.VERSION.SDK_INT>=31)arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun missingBlePermission():Boolean=blePermissions().any{ContextCompat.checkSelfPermission(activity,it)!=PackageManager.PERMISSION_GRANTED}
    fun scanSection(st:QizhiSectionState){
        if(adapter==null||!adapter.isEnabled){st.status="请先开启蓝牙";return}
        if(missingBlePermission()){pendingScan=st.section;permissionLauncher.launch(blePermissions())}else beginScan(st)
    }
    fun requestStart(st:QizhiSectionState,d:WaterDevice){
        if(d.isBle!=false&&missingBlePermission()){pendingBleStart=st.section to d;st.status="请授予附近设备/蓝牙权限后自动开始";permissionLauncher.launch(blePermissions())}
        else startUsage(st,d)
    }

    DisposableEffect(keepScreen){
        context.getSharedPreferences("qizhi_session",0).edit().putBoolean("keep_screen",keepScreen).apply()
        if(keepScreen)activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose{activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
    }
    LaunchedEffect(session?.loginCode){
        val base=session
        if(base!=null){
            phone=base.telephone
            if(base.altLoginCode.isBlank()){
                val refreshed=withContext(Dispatchers.IO){runCatching{QizhiClient.refreshAltLoginCode(base)}.getOrNull()}
                if(refreshed!=null&&refreshed.altLoginCode.isNotBlank()){
                    QizhiClient.save(context,refreshed);session=refreshed
                }
            }
            val groups=withContext(Dispatchers.IO){runCatching{QizhiClient.projectAccountGroups(base)}.getOrDefault(mapOf(base.projectId to listOf(base.accountId)))}
            projectAccountGroups=groups
            projectAccounts=groups.mapNotNull{(p,ids)->ids.singleOrNull()?.let{p to it}}.toMap()+(base.projectId to base.accountId)
            loadLocalState(base)
            restoreFavorites(base)
            reconcilePending(base)
            while(true){delay(20000);reconcilePending(base)}
        }
    }
    LaunchedEffect(Unit){
        while(true){
            delay(1000)
            for(st in sections){
                val active=st.activeDevice
                if(active!=null&&isInUse(st,active)&&st.startedAt>0){
                    st.elapsed=((System.currentTimeMillis()-st.startedAt)/1000).coerceAtLeast(0)
                }
            }
        }
    }

    val qrLauncher=rememberQrScanLauncher{raw->bindQr(raw)}

    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal=18.dp)){
        Spacer(Modifier.height(16.dp))
        Text("趣智校园",style=MaterialTheme.typography.headlineSmall,color=fg)
        Text("淋浴与饮水独立管理 · 智能蓝牙/云端水控",fontSize=12.sp,color=secondary)
        Spacer(Modifier.height(12.dp))
        if(session==null){
            QzCard(surface){
                Text("手机号登录",style=MaterialTheme.typography.titleMedium,color=fg)
                OutlinedTextField(value=phone,onValueChange={phone=it.filter(Char::isDigit).take(11);smsSent=false},modifier=Modifier.fillMaxWidth(),label={Text("手机号")},singleLine=true,enabled=!loginBusy)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    OutlinedTextField(value=smsCode,onValueChange={smsCode=it.filter(Char::isDigit).take(6)},modifier=Modifier.weight(1f),label={Text("短信验证码")},singleLine=true,enabled=!loginBusy)
                    Spacer(Modifier.width(8.dp))
                    Button(onClick={scope.launch{
                        loginBusy=true
                        val r=withContext(Dispatchers.IO){runCatching{QizhiClient.sendSms(phone)}}
                        loginBusy=false
                        r.onSuccess{loginStatus=it.message;smsSent=it.ok}.onFailure{loginStatus=it.message?:"验证码发送失败"}
                    }},enabled=!loginBusy&&phone.length==11&&!smsSent){Text(if(smsSent)"已发送" else "获取验证码")}
                }
                Button(onClick={scope.launch{
                    loginBusy=true
                    val r=withContext(Dispatchers.IO){runCatching{QizhiClient.loginSms(phone,smsCode)}}
                    loginBusy=false
                    r.onSuccess{(s,msg)->if(s==null)loginStatus=msg else{
                        val saved=QizhiClient.save(context,s)
                        if(!saved){loginStatus="登录成功，但保存本机会话失败，请重试"}else{session=s;loginStatus=msg}
                    }}.onFailure{loginStatus=it.message?:"登录失败"}
                }},modifier=Modifier.fillMaxWidth(),enabled=!loginBusy&&smsSent&&smsCode.length==6){Text(if(loginBusy)"处理中…" else "登录趣智校园")}
                Text("发码和登录均由你主动操作。会话令牌经 Android Keystore 加密后保存在本机。",fontSize=11.sp,color=secondary)
                if(loginStatus.isNotBlank())Text(loginStatus,fontSize=12.sp,color=secondary)
            }
        }else{
            QzCard(surface){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){Text(session?.userName?.takeIf{it.isNotBlank()&&it!="null"}?:"湖理学子",style=MaterialTheme.typography.titleMedium,color=fg);Text(maskPhone(phone),fontSize=12.sp,color=secondary)}
                    TextButton(onClick={QizhiClient.clear(context);session=null;projectAccounts=emptyMap();shower.devices.clear();drinking.devices.clear();shower.activeDevice=null;drinking.activeDevice=null;shower.found.clear();drinking.found.clear();shower.bills=emptyList();drinking.bills=emptyList();shower.wallet="";drinking.wallet="";loginStatus="已退出登录";QizhiWatchService.stop(context)}){Text("退出")}
                }
                Row(verticalAlignment=Alignment.CenterVertically){Text("用水时屏幕常亮",Modifier.weight(1f),fontSize=13.sp,color=fg);Switch(keepScreen,{keepScreen=it})}
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("超时关水",fontSize=12.sp,color=secondary);Spacer(Modifier.width(5.dp))
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
                        COUNTDOWN_CHOICES.forEach{(m,label)->FilterChip(countdownChoice==m,{countdownChoice=m;context.getSharedPreferences("qizhi_session",0).edit().putInt("countdown_minutes",m).apply()},label={Text(label,maxLines=1,softWrap=false)})}
                    }
                }
            }
            Button(onClick={qrLauncher()},modifier=Modifier.fillMaxWidth().padding(bottom=10.dp).height(48.dp),enabled=!shower.busy&&!drinking.busy,colors=ButtonDefaults.buttonColors(containerColor=sectionAccent(selected))){
                Text("扫码识别饮水/淋浴设备")
            }
            Row(Modifier.fillMaxWidth().padding(bottom=10.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                QizhiSectionTab(QizhiSection.SHOWER,selected==QizhiSection.SHOWER,fg,secondary,surface,Modifier.weight(1f)){selected=QizhiSection.SHOWER}
                QizhiSectionTab(QizhiSection.DRINKING,selected==QizhiSection.DRINKING,fg,secondary,surface,Modifier.weight(1f)){selected=QizhiSection.DRINKING}
            }
            val st=stateOf(selected)
            val accent=sectionAccent(st.section)
            QzCard(surface){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(st.section.symbol,fontSize=22.sp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)){Text("${st.section.title}设备",style=MaterialTheme.typography.titleMedium,color=fg);Text(st.section.subtitle,fontSize=11.sp,color=secondary)}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    Button(onClick={scanSection(st)},enabled=!st.busy&&!st.scanning,colors=ButtonDefaults.buttonColors(containerColor=accent)){Text(if(st.scanning)"正在扫描…" else "扫描附近${st.section.title}设备")}
                    TextButton(onClick={refreshWallet(st)},enabled=!st.busy){Text(if(st.wallet.isBlank())"读取余额" else "余额 ¥${st.wallet}",color=accent)}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    TextButton(onClick={refreshBills(st)},enabled=!st.busy){Text("读取历史账单",color=accent)}
                    TextButton(onClick={scope.launch{val base=session?:return@launch;restoreFavorites(base)}},enabled=!st.busy){Text("刷新常用",color=accent)}
                    TextButton(onClick={clearPage(st)},enabled=!st.busy){Text("清空",color=MaterialTheme.colorScheme.error)}
                }
                if(st.status.isNotBlank())Text(st.status,fontSize=12.sp,color=secondary)
            }
            val visibleFound=st.found.filter{f->
                val known=sections.flatMap{it.devices}.firstOrNull{it.mac==f.mac}
                known==null||known.kind==st.section
            }
            if(visibleFound.isNotEmpty())QzCard(surface){
                Text("附近${st.section.title}设备",style=MaterialTheme.typography.titleSmall,color=fg)
                Text("信号 dBm 越接近 0 越强；识别后会自动归入淋浴或饮水板块。",fontSize=11.sp,color=secondary)
                visibleFound.sortedByDescending{it.rssi}.forEach{ f->
                    val dev=sections.flatMap{it.devices}.firstOrNull{it.mac==f.mac}
                    Row(Modifier.fillMaxWidth().clickable{if(dev==null)inspectFound(st,f) else st.expandedFound=if(st.expandedFound==f.mac)null else f.mac}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text(dev?.displayName?:"识别中…",color=fg,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                            Text(if(dev!=null)"${dev.typeLabel} · 信号 ${f.rssi} dBm" else "信号 ${f.rssi} dBm",color=secondary,fontSize=11.sp)
                        }
                        if(dev?.favourite==true)Text("★",color=accent,fontSize=12.sp)
                        if(st.busy&&dev==null)Text("识别中…",color=secondary,fontSize=12.sp)
                    }
                    if(dev!=null&&st.expandedFound==f.mac){
                        DeviceBlock(st,dev,fg,secondary,accent,st.busy,isInUse(st,dev),st.elapsed,
                            onFavorite={setFavoriteState(dev,!dev.favourite);st.status=if(!dev.favourite)"已加入常用设备" else "已移出常用设备"},
                            onToggleChannel={val next=!(dev.isBle!=false);upsertDevice(dev.copy(isBle=next));st.status=if(next)"已切换为蓝牙直连" else "已切换为云端"},
                            onStart={requestStart(st,dev)},
                            onStop={stopUsage(st,dev)})
                    }
                }
            }
            if(st.bills.isNotEmpty())QzCard(surface){
                Row(verticalAlignment=Alignment.CenterVertically){TextButton(onClick={st.billMonth=st.billMonth.minusMonths(1);refreshBills(st)}){Text("‹",color=accent)};Text(st.billMonth.toString(),Modifier.weight(1f),color=fg);TextButton(onClick={st.billMonth=st.billMonth.plusMonths(1);refreshBills(st)}){Text("›",color=accent)}}
                st.bills.take(20).forEach{b->Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(b.description.ifBlank{"趣智消费"},fontSize=12.sp,color=fg);Text(b.date,fontSize=10.sp,color=secondary)};Text("¥${b.money}",fontSize=12.sp,color=fg)}}
            }
            st.devices.filter{d->visibleFound.none{it.mac==d.mac}}.forEach{device->
                QzCard(surface){
                    DeviceBlock(st,device,fg,secondary,accent,st.busy,isInUse(st,device),st.elapsed,
                        onFavorite={setFavoriteState(device,!device.favourite);st.status=if(!device.favourite)"已加入常用设备" else "已移出常用设备"},
                        onToggleChannel={val next=!(device.isBle!=false);upsertDevice(device.copy(isBle=next));st.status=if(next)"已切换为蓝牙直连" else "已切换为云端"},
                        onStart={requestStart(st,device)},
                        onStop={stopUsage(st,device)})
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable private fun QizhiSectionTab(section:QizhiSection,selected:Boolean,fg:Color,secondary:Color,surface:Color,modifier:Modifier,onClick:()->Unit){
    val accent=sectionAccent(section)
    Surface(modifier=modifier.clickable(onClick=onClick),shape=RoundedCornerShape(20.dp),color=if(selected)accent else surface,tonalElevation=1.dp,border=if(selected)null else BorderStroke(1.dp,secondary.copy(alpha=0.25f))){
        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
            Text(section.symbol,fontSize=20.sp)
            Spacer(Modifier.width(7.dp))
            Column{Text(section.title,fontSize=15.sp,fontWeight=FontWeight.Bold,color=if(selected)Color.White else fg);Text(section.subtitle,fontSize=10.sp,color=if(selected)Color.White.copy(alpha=0.85f) else secondary,maxLines=1)}
        }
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
    Thread{Thread.sleep(12_000);runCatching{scanner.stopScan(callback)};main.post{onStop(if(found.isEmpty())"扫描结束，未发现趣智校园水控设备" else "扫描结束，发现 ${found.size} 台设备")}}.start()
}

@Composable private fun DeviceBlock(st:QizhiSectionState,device:WaterDevice,fg:Color,secondary:Color,accent:Color,busy:Boolean,inUse:Boolean,elapsed:Long,onFavorite:()->Unit,onToggleChannel:()->Unit,onStart:()->Unit,onStop:()->Unit){
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(if(device.isDrinking) "🚰" else "🚿",fontSize=18.sp)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)){Text(device.displayName,style=MaterialTheme.typography.titleSmall,color=fg);Text("${device.typeLabel} · ${device.sn}",color=secondary,fontSize=11.sp)}
            TextButton(onClick=onFavorite){Text(if(device.favourite)"★ 常用" else "☆ 收藏",color=accent)}
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(if(device.isBle!=false)"通道：蓝牙直连" else "通道：云端",fontSize=12.sp,color=secondary,modifier=Modifier.weight(1f))
            TextButton(onClick=onToggleChannel){Text("切换通道",color=accent)}
        }
        if(inUse){
            Text("${device.statusText} · ${elapsed/60}分${elapsed%60}秒",color=Color(0xFF10B981),fontSize=13.sp)
            Button(onClick=onStop,enabled=!busy,colors=ButtonDefaults.buttonColors(containerColor=accent)){Text(if(busy)"正在复核…" else device.stopLabel)}
        }else{
            Button(onClick=onStart,enabled=!busy,colors=ButtonDefaults.buttonColors(containerColor=accent)){Text(if(busy)"处理中…" else device.startLabel)}
        }
        if(device.isDrinking&&device.waterTemperature!=null)Text("水温：${device.waterTemperature}",fontSize=11.sp,color=accent)
    }
}

private fun maskPhone(phone:String):String = if(phone.length>=7) phone.take(3)+"****"+phone.takeLast(4) else phone
