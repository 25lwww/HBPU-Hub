package edu.fjjxu.hub

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object AppMeta {
    /** 公开 GitHub 仓库地址：关于页链接与更新检查都指向这里。 */
    const val GITHUB_REPO="https://github.com/25lwww/jiangxia-hub"
}

@Composable fun AboutContent(activity:Activity,fg:Color,secondary:Color,surface:Color,onUpdateFound:(UpdateInfo)->Unit){
    val scope=rememberCoroutineScope()
    Surface(shape=RoundedCornerShape(21.dp),color=surface){
        Column(Modifier.fillMaxWidth().padding(15.dp)){
            Text("关于与开源致谢",fontWeight=FontWeight.Bold,color=fg)
            Text("江夏校园通 (by @25lwww)",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=fg)
            Text("版本 ${BuildConfig.VERSION_NAME}  ·  Apache-2.0",fontSize=12.sp,color=secondary)
            Row(Modifier.fillMaxWidth().padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(onClick={
                    scope.launch{
                        val release=withContext(Dispatchers.IO){runCatching{GitHubUpdate.fetch()}.getOrNull()}
                        if(release!=null&&GitHubUpdate.isNewer(release.version,BuildConfig.VERSION_NAME)&&release.apkUrl.isNotBlank()){
                            onUpdateFound(UpdateInfo(release.version,release.notes,release.apkUrl))
                        }else{
                            Toast.makeText(activity,if(release==null)"无法连接 GitHub 检查更新，请检查网络" else "已是最新版本",Toast.LENGTH_SHORT).show()
                        }
                    }
                }){Text("检查更新")}
                OutlinedButton(onClick={
                    if(AppMeta.GITHUB_REPO.isBlank())Toast.makeText(activity,"GitHub 仓库尚未发布",Toast.LENGTH_SHORT).show()
                    else if(!LifeLinks.openUri(activity,AppMeta.GITHUB_REPO))Toast.makeText(activity,"无法打开 GitHub 仓库",Toast.LENGTH_SHORT).show()
                }){Text("GitHub仓库")}
            }
            listOf("CampusHub-User" to "https://github.com/qianyumeng0228/CampusHub-User","WUTer-pocket" to "https://github.com/adrian147258/WUTer-pocket","Android Design System Skills" to "https://github.com/Yang-Ya-Chao/android-design-system-skills","FolkPatch" to "https://github.com/LyraVoid/FolkPatch","QuickJump" to "https://github.com/chuhe0719/QuickJump","LinYu" to "https://github.com/yehu-imei/linyu","GKD" to "https://github.com/gkd-kit/gkd","ZZUPocket" to "https://github.com/3beuml/ZZUPocket","PalmZZU" to "https://github.com/Hutong1337/PalmZZU","Schedule" to "https://gitcode.com/2401_87059416/Schedule","shangkeschedule" to "https://github.com/qiqqqqq517/shangkeschedule","轻屿课表" to "https://github.com/Mutx163/mikcb","HBPU-Hub" to "https://github.com/25lwww/HBPU-Hub","perfect-campus_electricity-alert" to "https://github.com/zuwei522/perfect-campus_electricity-alert","wanmeixiaoyuandianfei" to "https://github.com/peterli222/wanmeixiaoyuandianfei","campus-electricity-monitor" to "https://github.com/jialiangh/campus-electricity-monitor","wanxiao-electric-apis" to "https://github.com/Jursin/wanxiao-electric-apis","WMXY" to "https://github.com/Mokusei-Hana/WMXY","campus-power-monitor" to "https://github.com/devfishzen/campus-power-monitor","astrbot_plugin_wanmei_dorm_power" to "https://github.com/cyqmq/astrbot_plugin_wanmei_dorm_power","sleepy" to "https://github.com/lingion/sleepy","torn-pda" to "https://github.com/Manuito83/torn-pda","DSHA" to "https://github.com/DSH-APP/DSHA").forEach{(label,url)->
                TextButton(onClick={LifeLinks.openUri(activity,url)}){Text(label,fontSize=12.sp)}
            }
        }
    }
}

@Composable fun PrivacyContent(fg:Color,secondary:Color,surface:Color){
    Surface(shape=RoundedCornerShape(21.dp),color=surface){
        Column(Modifier.fillMaxWidth().padding(15.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("声明与隐私边界",fontWeight=FontWeight.Bold,color=fg)
            Text("本软件非福建江夏学院官方作品，仅由个人开发与维护，与学校官方及校内任何机构不存在隶属、合作、授权或赞助关系；软件中出现的学校名称、系统入口仅用于说明兼容对象，相关校园系统的知识产权归其权利人所有。",fontSize=12.sp,color=secondary,lineHeight=18.sp)
            Text("安全与本地化：课表导入通过应用内置网页直接访问学校教务系统，不在第三方服务器中继或保存账号密码；课表、提醒、偏好及备份数据均保存在手机本地，APP 不进行云端上传，备份与恢复只通过本地文件完成。账号、密码、验证码等敏感信息不会写入日志。",fontSize=12.sp,color=secondary,lineHeight=18.sp)
            Text("透明开源：本应用以 Apache-2.0 许可开源，源代码及第三方开源项目的许可信息见项目仓库与 NOTICE 文件。更新检查仅在你主动操作或应用启动时访问 GitHub Releases；趣智校园、快递、缴费、教务等第三方功能仅在你主动点击后与对应服务通信。",fontSize=12.sp,color=secondary,lineHeight=18.sp)
            Text("使用提示：学校教务、缴费、水控等第三方系统可能调整接口或规则，相关功能以实际可用为准；因使用第三方服务产生的账号、费用及数据风险由用户自行承担。",fontSize=12.sp,color=secondary,lineHeight=18.sp)
            Text("仅供学习交流：本应用仅供学习、交流及个人校园生活辅助使用，不得用于商业用途、违法用途或对第三方系统进行干扰、滥用；请遵守学校规定及相关平台服务条款。",fontSize=12.sp,color=secondary,lineHeight=18.sp)
            Text("免责声明：本应用与所对接的学校教务、完美校园、志愿汇、快递平台等第三方服务不存在隶属、合作、授权或赞助关系，相关名称、接口、商标及数据权利归各自权利人所有。因使用本应用产生的直接或间接损失、账号风险、数据风险、服务中断或合规责任，由使用者自行承担；如权利人认为相关内容侵犯其权益，请联系维护者处理。",fontSize=12.sp,color=secondary,lineHeight=18.sp)
        }
    }
}
