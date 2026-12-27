package edu.fjjxu.hub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object LifeLinks {
    const val QQ_CHANNEL="https://pd.qq.com/s/1tv5z2s8q6?b=9"
    const val JDY="https://syyevby6wd.jiandaoyun.com/dash/63ada59be131a9000a3ed2d6"
    const val DEKT="https://dektcjd.fjjxu.edu.cn/student/"
    const val PAYMENT="https://cloud.life.ccb.com/life/mb/index.html#/H5/cloudBillSearch?wParam=zeF%2F5iy93nWnB5fnn2XgieGqmidvio7MCvdGw8WljFOe82eVKG%2F3lphaaRA0hoX2eKQexycpHwRmZeYPeAg4LYREVS%2F8Ba0rtCFBbSntDIuv9TBDBsbAavBCHvsYdSpIM6lFu7QPMUhoqANs6%2FfV8UYOiOS3dNCO2gqzG9CVdWcgsBRRZeFvSqIujkXH24Zon1IjyK5bT3zCc6VwN4L%2FNzU43LBDm2ZR8wkHBp%2Bsj7%2B9D7PSc61crBm1EESR98%2F1PXX6e7n9vz3q2Tb0E0t7Nl9AzBSaO2s1hwZtVOT0GHYi3vut%2BrIY2S38us6Gu%2FCRuC9eMQu%2Bpl2tcgwSJqkH2VXwvfpVH7QE9MdsHIWMABVb%2FZaooQQmvw%3D%3D&encryptParams=2A2C0403FA83488EEC8070DA9EB6AD84EAFC54234E5519016B9BC07CA958F2A569CBB8C9504E4A25F9FDCB877E862960D5A24C2D9996F3EECA15ACF915B3441F71AF1416835C986710F9E80F9B95A7B1750089D71F465F6C774840165FF3B66EB09054B2AC3D7BEFAE9E4B9534DC496B4D284F779C6E14F537AF3AD260FAC2049268910A0D562738E42D160EF33C85BED48243A13F59C550C3F45458EE46E4643B04027060CCA07B4ABB4ADFF81A53880D814E9D080E5B67344309E8A369E16AE975047B6C2B4A73BB8503CDC3126BFD&lcsParam=&channelCode=QR&"
    const val SCHOOL="https://www.fjjxu.edu.cn"
    const val ZHIZI="https://www.ezlook.top/hall"
    const val LEX_WECHAT_APPID="wxc83b34a65e93b730"
    const val LEX_WECHAT_SHORT="#小程序://乐校通/ez4gxHp47B3Hixh"
    const val LEX_WECHAT_SCHEME="weixin://dl/business/?appid=wxc83b34a65e93b730&path=pages/home/index&query="
    const val LEX_ALIPAY="alipays://platformapi/startapp?appId=2021002121631750&page=pages%2Fhome%2Findex"
    const val LEX_ALIPAY_FALLBACK="https://render.alipay.com/p/s/i/?scheme=alipays%3A%2F%2Fplatformapi%2Fstartapp%3FappId%3D2021002121631750%26page%3Dpages%252Fhome%252Findex"

    fun openUri(c:Context,uri:String):Boolean=runCatching{
        c.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));true
    }.getOrDefault(false)

    fun openQqChannel(c:Context):String?=if(openUri(c,QQ_CHANNEL))null else "无法打开 QQ 频道链接"

    /** 直接拉起微信首页（购电 / 报修入口都在公众号里）。 */
    fun openWechat(c:Context):Boolean{
        val launch=c.packageManager.getLaunchIntentForPackage("com.tencent.mm")?:return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching{c.startActivity(launch);true}.getOrDefault(false)
    }

    fun openLexiaotongAlipay(c:Context):String?{
        if(openUri(c,LEX_ALIPAY))return null
        if(openUri(c,LEX_ALIPAY_FALLBACK))return null
        return "未检测到支付宝，请先安装支付宝客户端"
    }

    /**
     * 乐校通微信小程序：短链页 s.c1ns.cn/f0t7Y 最终会跳转到下面的明文 scheme
     * （path=pages/home/index）。之前写成 pages/index/index 才会被微信判 noaccess。
     * 直接发这个 scheme，用户点一下即可进小程序，无需中转页和“允许打开微信”提示。
     */
    fun openLexiaotongWechat(c:Context):String{
        if(openUri(c,LEX_WECHAT_SCHEME))return ""
        runCatching{
            val cm=c.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("乐校通小程序",LEX_WECHAT_SHORT))
        }
        val launch=c.packageManager.getLaunchIntentForPackage("com.tencent.mm")
            ?:return "未安装微信；小程序链接已复制"
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if(runCatching{c.startActivity(launch)}.isSuccess)
            "未能直接拉起小程序，已复制短链并打开微信，请粘贴到聊天里点击打开"
        else "无法打开微信，链接已复制"
    }

    /** WeChat blocks arbitrary web pages from external apps; copy the URL and open WeChat so it can be opened in its browser. */
    fun openInWechatWeb(c:Context,url:String):String{
        runCatching{
            val cm=c.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("校园生活链接",url))
        }
        val launch=c.packageManager.getLaunchIntentForPackage("com.tencent.mm")
        if(launch==null){
            if(openUri(c,url))return "未安装微信，已用浏览器打开"
            return "未安装微信，且无法打开链接"
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if(runCatching{c.startActivity(launch)}.isSuccess)
            "链接已复制并打开微信，请粘贴到聊天里点击，会在微信内置浏览器打开"
        else "无法打开微信，链接已复制"
    }

    fun jumpLexiaotong(c:Context){
        val channel=LexiaotongPrefs.channel(c)
        val msg=if(channel=="alipay")openLexiaotongAlipay(c) else openLexiaotongWechat(c)
        if(LexiaotongPrefs.hintEnabled(c)){
            val label=if(channel=="alipay")"支付宝小程序" else "微信小程序"
            Toast.makeText(c,"正在跳转乐校通（$label）· 长按可更换跳转方式",Toast.LENGTH_SHORT).show()
        }
        if(!msg.isNullOrBlank())Toast.makeText(c,msg,Toast.LENGTH_LONG).show()
    }
}

object LexiaotongPrefs {
    private const val PREF="lex_prefs"
    private const val KEY_CHANNEL="channel"
    private const val KEY_HINT="hint"
    private const val KEY_MODE="mode"
    fun mode(c:Context):String=c.getSharedPreferences(PREF,0).getString(KEY_MODE,"builtin")?: "builtin"
    fun channel(c:Context):String=c.getSharedPreferences(PREF,0).getString(KEY_CHANNEL,"wechat")?: "wechat"
    fun hintEnabled(c:Context):Boolean=c.getSharedPreferences(PREF,0).getBoolean(KEY_HINT,true)
    fun save(c:Context,channel:String,hint:Boolean,mode:String="builtin"){
        c.getSharedPreferences(PREF,0).edit().putString(KEY_CHANNEL,channel).putBoolean(KEY_HINT,hint).putString(KEY_MODE,mode).commit()
    }
}

@Composable fun LexiaotongSettingsDialog(onDismiss:()->Unit){
    val context=LocalContext.current.applicationContext
    var channel by remember{ mutableStateOf(LexiaotongPrefs.channel(context)) }
    var hint by remember{ mutableStateOf(LexiaotongPrefs.hintEnabled(context)) }
    var mode by remember{ mutableStateOf(LexiaotongPrefs.mode(context)) }
    HubAlertDialog(
        onDismissRequest=onDismiss,
        title={Text("乐校通跳转设置")},
        text={Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
            listOf("builtin" to "跳转内置入口","wechat" to "跳转微信小程序","alipay" to "跳转支付宝小程序").forEach{(value,label)->
                val choose={
                    if(value=="builtin")mode="builtin" else {mode="external";channel=value}
                }
                Row(Modifier.fillMaxWidth().clickable{choose()}.padding(vertical=2.dp),verticalAlignment=Alignment.CenterVertically){
                    RadioButton(selected=if(value=="builtin")mode=="builtin" else mode!="builtin"&&channel==value,onClick={choose()})
                    Text(label)
                }
            }
            Row(Modifier.fillMaxWidth().clickable{hint=!hint}.padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                Checkbox(hint,{hint=it})
                Text("跳转提示",fontSize=14.sp)
            }
            Text("开启后每次跳转都会吐司提示，长按乐校通可更换方式。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }},
        confirmButton={TextButton(onClick={LexiaotongPrefs.save(context,channel,hint,mode);onDismiss()}){Text("保存")}},
        dismissButton={TextButton(onClick=onDismiss){Text("取消")}}
    )
}
