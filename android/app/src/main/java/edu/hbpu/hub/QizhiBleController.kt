// Transaction flow adapted from LinYu BleShowerController (https://github.com/yehu-imei/linyu),
// Copyright 2026 LinYu Contributors, MIT License; see third_party/linyu/LICENSE.
package edu.hbpu.hub

import android.content.Context
import edu.hbpu.hub.ble.BleConnectResult
import edu.hbpu.hub.ble.BleController
import edu.hbpu.hub.ble.DeviceQueryState
import edu.hbpu.hub.qizhi.BleSignBuilder
import edu.hbpu.hub.qizhi.KlcxkjCrypto
import edu.hbpu.hub.qizhi.MacFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Adapted transaction flow from LinYu BleShowerController; no raw valve command bypasses this class. */
object QizhiBleController {
    data class BleSession(val mac:String,val ledgerMac:String,val deviceId:String,val sn:String,val projectId:String,val accountId:String,val protocol:String,val random:String,val consumeDate:String,val orderNo:String)
    sealed interface OpenResult { data class Opened(val session:BleSession):OpenResult;data class Failed(val message:String):OpenResult;data class Unconfirmed(val message:String):OpenResult;data object NotBleDevice:OpenResult }
    sealed interface CloseResult {
        data class Closed(val result:QizhiClient.ApiResult?):CloseResult
        /** 阀门已确认关闭，但账单结算未确认（可安全退出使用页、停止计时，金额稍后看账单） */
        data class SettledPending(val message:String):CloseResult
        /** 关阀或重连失败：设备可能仍在出水，保留使用页以便重试 */
        data class Pending(val message:String):CloseResult
        data class Failed(val message:String):CloseResult
    }
    private val active=java.util.concurrent.ConcurrentHashMap<String,BleController>()

    suspend fun open(context:Context,baseSession:QizhiClient.Session,account:QizhiClient.Session,device:QizhiClient.FullDevice,radioMac:String,scope:String):OpenResult{
        val ledgerMac=device.mac
        val connectMac=MacFormat.connectAddressFor(ledgerMac)
        val ble=BleController(context.applicationContext)
        when(val c=ble.connect(connectMac)){
            BleConnectResult.Ready->Unit
            BleConnectResult.NoService->{ble.disconnect();return OpenResult.NotBleDevice}
            is BleConnectResult.Failed->{ble.disconnect();return OpenResult.Failed(c.reason)}
        }
        val state=ble.query()?:run{ble.disconnect();return OpenResult.Failed("设备无响应，请靠近后重试")}
        // 与 LinYu BleShowerController 一致：state=3/6 是「设备已关阀，但留有未结算消费记录」
        if(state.state==3||state.state==6){
            val settled=settlePending(account,ble,state)
            if(!settled.uploaded){ble.disconnect();return OpenResult.Failed("设备有未结算记录，自动补结算失败：${settled.message}")}
            if(!settled.cleared){ble.disconnect();return OpenResult.Failed("账单已结清，设备清理未确认，请靠近后重试")}
            // 补结算写回 0x86 后必须断开重连才能拿到新的会话参数（立即用旧 random 开阀会被服务端判 226）
            ble.disconnect()
            return OpenResult.Failed("上笔账单已结清，请重新点一次「开始用水」")
        }
        if(state.state!=0){
            ble.disconnect()
            return OpenResult.Failed(if(state.state==1) "设备当前正在使用中" else "设备当前状态（${state.state}）不可开启，请稍后重试")
        }
        val signature=BleSignBuilder.signRateOrder(account.loginCode,account.telephone,device.id,"0",state.randomNumber)
            ?:run{ble.disconnect();return OpenResult.Failed("费率签名失败")}
        val rateCall=withContext(Dispatchers.IO){runCatching{QizhiClient.bleRate(account,device.id,ledgerMac,BleSignBuilder.macType(state.devType,state.a1),device.bigTypeId.toString(),device.smallTypeId.toString(),state.protocolType,state.randomNumber,"0",signature)}.getOrNull()}
        if(rateCall==null){ble.disconnect();return OpenResult.Failed("网络异常，未向设备写入费率包")}
        val (api,rate)=rateCall
        if(!api.ok||rate==null||rate.downData.isBlank()){ble.disconnect();return OpenResult.Failed(api.message.ifBlank{"服务端没有返回蓝牙费率包"})}
        val bytes=edu.hbpu.hub.ble.BleFrame.fromHex(rate.downData)?:run{ble.disconnect();return OpenResult.Failed("费率包格式无效，未写入设备")}
        val opened=ble.writeRate(bytes)
        if(!opened){ble.disconnect();return OpenResult.Unconfirmed("费率命令已发送但设备未确认，结果未知；请检查设备，勿重复操作")}
        val session=BleSession(connectMac,ledgerMac,device.id,device.sn,device.projectId,account.accountId,state.protocolType,state.randomNumber,rate.consumeDate,rate.orderNo)
        runCatching{QizhiStore.saveBleSession(context,baseSession,scope,session.toJson(),System.currentTimeMillis())}
        active[session.sn]=ble
        return OpenResult.Opened(session)
    }

    private suspend fun reportFail(account:QizhiClient.Session,session:BleSession){
        if(session.consumeDate.isBlank())return
        val sig=BleSignBuilder.signFail(account.loginCode,account.telephone,session.consumeDate)?:return
        withContext(Dispatchers.IO){runCatching{QizhiClient.bleFail(account,session.consumeDate,sig)}}
    }

    /** 关阀并结算（对齐 LinYu closeAndSettle）。返回后调用方需按类型决定是否退出使用页。 */
    suspend fun close(context:Context,baseSession:QizhiClient.Session,account:QizhiClient.Session,session:BleSession,scope:String):CloseResult{
        val ble=active[session.sn]?:BleController(context.applicationContext).also{active[session.sn]=it}
        if(!ble.isReady){
            when(val c=ble.connect(session.mac)){
                BleConnectResult.Ready->Unit
                BleConnectResult.NoService->{ble.disconnect();return CloseResult.Failed("设备未提供兼容蓝牙水控服务")}
                is BleConnectResult.Failed->{ble.disconnect();return CloseResult.Pending("关水流程需要重新连接：${c.reason}")}
            }
        }
        // ① 关阀
        if(!ble.closeValve()){
            reportFail(account,session)
            ble.disconnect()
            return CloseResult.Pending("设备未确认关水；保留订单，重新连接后可复核")
        }
        // ② 关阀后必须断开重连再采集（同连接内采集会被服务端判 226）
        ble.disconnect();delay(600)
        var reconnected=ble.connect(session.mac) is BleConnectResult.Ready
        if(!reconnected){delay(500);reconnected=ble.connect(session.mac) is BleConnectResult.Ready}
        if(!reconnected)return CloseResult.SettledPending("已关闭，结算待完成；再次连接后重试")
        // ③ 读取状态：等机械阀从状态 1 落稳
        var st:DeviceQueryState?=null
        for(qAttempt in 1..3){st=ble.query(4000L);if(st!=null)break;if(qAttempt<3)delay(600)}
        if(st!=null&&st.state==1){
            for(poll in 1..4){
                delay(600)
                val again=ble.query(4000L)?:continue
                st=again
                if(again.state!=1)break
            }
        }
        if(st==null)return CloseResult.SettledPending("已关闭，结算待完成；再次连接后重试")
        if(st.state==0){
            ble.disconnect();active.remove(session.sn);QizhiStore.clearBleSession(context,baseSession,scope)
            return CloseResult.Closed(null)
        }
        // ④ 采集 → 上传 → 写回
        val payload=ble.collect()?:return CloseResult.SettledPending("已关闭，账单稍后核对")
        if(payload.size<42||(payload[0].toInt() and 0xff)!=0x80){
            reportFail(account,session)
            return CloseResult.SettledPending("已关闭，设备返回数据未通过校验，账单稍后核对")
        }
        val xfData=edu.hbpu.hub.ble.BleFrame.toHex(payload).lowercase()
        val sig=BleSignBuilder.signUpload(account.loginCode,account.telephone,xfData)
            ?:run{reportFail(account,session);return CloseResult.SettledPending("已关闭，结算签名失败，账单稍后核对")}
        // 对齐 LinYu closeAndSettle：上传用「关阀重连后」状态帧里的 protocolType / randomNumber，而不是开阀时保存的旧值
        val protoType=st.protocolType
        val randNum=st.randomNumber
        val uploadCall=withContext(Dispatchers.IO){runCatching{QizhiClient.bleUpload(account,protoType,randNum,xfData,sig)}.getOrNull()}
        if(uploadCall==null){
            reportFail(account,session)
            return CloseResult.SettledPending("已关闭，结算上传网络异常，金额请稍后查看账单")
        }
        val result=uploadCall
        if(!result.ok&&result.code !in setOf(0,206,209)){
            // 266：服务端结算未就绪/延迟（短时用水常见），不是失败，也不要上报作废
            if(result.code!=266)reportFail(account,session)
            return CloseResult.SettledPending("已关闭，金额稍后到账（账单有延迟${if(result.code==266)"" else "，错误码 ${result.code}"}）")
        }
        val clData=result.data?.optString("clData").orEmpty()
        val plain=KlcxkjCrypto.decryptByAes(clData)
        val backHex=plain?.let{if('-' in it)it.substringAfter('-') else it}.orEmpty()
        val back=edu.hbpu.hub.ble.BleFrame.fromHex(backHex)
        // 写回 0x86 后复查设备状态是否为 0（对齐 LinYu BleSettlementCleanup.confirm，最多两次）
        var cleared=false
        for(attempt in 0 until 2){
            if(back!=null&&back.isNotEmpty())runCatching{ble.writeBack(back)}
            if(ble.query(4000L)?.state==0){cleared=true;break}
            if(attempt==0)delay(400)
        }
        ble.disconnect();active.remove(session.sn);QizhiStore.clearBleSession(context,baseSession,scope)
        if(!cleared)return CloseResult.SettledPending("账单已结清，但设备清理未确认，请靠近设备再点一次")
        return CloseResult.Closed(result)
    }

    private data class SettleResult(val uploaded:Boolean,val cleared:Boolean,val message:String)

    /**
     * 补结算（对齐 LinYu settlePending）：设备已关阀（state=3/6）但有遗留未结算记录。
     * 0x85 采集 → 上传（xfData 小写签名）→ 解密 clData → 0x86 写回 → 复查 state==0 确认清理。
     * 上传成功但清理未确认时不再上报失败。
     */
    private suspend fun settlePending(account:QizhiClient.Session,ble:BleController,state:DeviceQueryState):SettleResult{
        return try{
            val payload=ble.collect()?:return SettleResult(false,false,"未能读取消费数据")
            if(payload.size<42||(payload[0].toInt() and 0xff)!=0x80)return SettleResult(false,false,"设备返回的消费数据无效，请靠近后重试")
            val xfData=edu.hbpu.hub.ble.BleFrame.toHex(payload).lowercase()
            val sig=BleSignBuilder.signUpload(account.loginCode,account.telephone,xfData)?:return SettleResult(false,false,"签名失败")
            val upload=withContext(Dispatchers.IO){runCatching{QizhiClient.bleUpload(account,state.protocolType,state.randomNumber,xfData,sig)}.getOrNull()}
                ?:return SettleResult(false,false,"结算上传网络异常，请稍后重试")
            val accepted=upload.ok||upload.code in setOf(0,206,209)
            val allowNullData=upload.code==206||upload.code==209
            if(!accepted||(upload.data==null&&!allowNullData)){
                val msg=upload.message.ifBlank{"上传失败"}
                return SettleResult(false,false,if(upload.code!=0)"${msg}（错误码 ${upload.code}）" else msg)
            }
            val clData=upload.data?.optString("clData").orEmpty()
            val plain=KlcxkjCrypto.decryptByAes(clData)
            val dataHex=plain?.let{if('-' in it)it.substringAfter('-') else it}?.takeIf{it.isNotBlank()}
            val back=dataHex?.let{edu.hbpu.hub.ble.BleFrame.fromHex(it)}
            var cleared=false
            for(attempt in 0 until 2){
                if(back!=null&&back.isNotEmpty())runCatching{ble.writeBack(back)}
                val st=ble.query(4000L)?.state
                if(st==0){cleared=true;break}
                if(attempt==0)delay(400L)
            }
            SettleResult(true,cleared,"")
        }catch(_:Throwable){SettleResult(false,false,"结算异常")}
    }

    private fun BleSession.toJson()=org.json.JSONObject().put("mac",mac).put("ledgerMac",ledgerMac).put("deviceId",deviceId).put("sn",sn).put("projectId",projectId).put("accountId",accountId).put("protocol",protocol).put("random",random).put("consumeDate",consumeDate).put("orderNo",orderNo).toString()
    fun fromJson(raw:String)=org.json.JSONObject(raw).let{BleSession(it.optString("mac"),it.optString("ledgerMac"),it.optString("deviceId"),it.optString("sn"),it.optString("projectId"),it.optString("accountId"),it.optString("protocol"),it.optString("random"),it.optString("consumeDate"),it.optString("orderNo"))}
    fun serialize(session:BleSession)=session.toJson()
}
