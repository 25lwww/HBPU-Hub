import SwiftUI

enum AppMeta {
    static let repo = "https://github.com/25lwww/jiangxia-hub"
    static var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0.3.0"
    }
}

struct AboutView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @State private var prompt: GitHubUpdatePrompt?
    @State private var updateMessage = ""
    @State private var checking = false

    private let credits: [(String, String)] = [
        ("CampusHub-User", "https://github.com/qianyumeng0228/CampusHub-User"),
        ("WUTer-pocket", "https://github.com/adrian147258/WUTer-pocket"),
        ("Android Design System Skills", "https://github.com/Yang-Ya-Chao/android-design-system-skills"),
        ("FolkPatch", "https://github.com/LyraVoid/FolkPatch"),
        ("QuickJump", "https://github.com/chuhe0719/QuickJump"),
        ("LinYu", "https://github.com/yehu-imei/linyu"),
        ("GKD", "https://github.com/gkd-kit/gkd"),
        ("ZZUPocket", "https://github.com/3beuml/ZZUPocket"),
        ("PalmZZU", "https://github.com/Hutong1337/PalmZZU"),
        ("Schedule", "https://gitcode.com/2401_87059416/Schedule"),
        ("shangkeschedule", "https://github.com/qiqqqqq517/shangkeschedule"),
        ("轻屿课表", "https://github.com/Mutx163/mikcb"),
        ("HBPU-Hub", "https://github.com/25lwww/HBPU-Hub"),
        ("perfect-campus_electricity-alert", "https://github.com/zuwei522/perfect-campus_electricity-alert"),
        ("wanmeixiaoyuandianfei", "https://github.com/peterli222/wanmeixiaoyuandianfei"),
        ("campus-electricity-monitor", "https://github.com/jialiangh/campus-electricity-monitor"),
        ("wanxiao-electric-apis", "https://github.com/Jursin/wanxiao-electric-apis"),
        ("WMXY", "https://github.com/Mokusei-Hana/WMXY"),
        ("campus-power-monitor", "https://github.com/devfishzen/campus-power-monitor"),
        ("astrbot_plugin_wanmei_dorm_power", "https://github.com/cyqmq/astrbot_plugin_wanmei_dorm_power"),
        ("sleepy", "https://github.com/lingion/sleepy"),
        ("torn-pda", "https://github.com/Manuito83/torn-pda"),
        ("DSHA", "https://github.com/DSH-APP/DSHA")
    ]

    private func checkUpdate() {
        checking = true
        updateMessage = ""
        GitHubUpdate.fetch { info in
            checking = false
            guard let info = info else {
                updateMessage = "无法连接 GitHub 检查更新，请检查网络"
                return
            }
            if GitHubUpdate.isNewer(info.version, AppMeta.version) && (!info.ipaUrl.isEmpty || !info.pageUrl.isEmpty) {
                prompt = GitHubUpdatePrompt(info: info)
            } else {
                updateMessage = "已是最新版本"
            }
        }
    }

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("关于与开源致谢")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(palette.fg)
                    Text("江夏校园通 (by @25lwww)")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(palette.fg)
                    Text("版本 \(AppMeta.version)  ·  Apache-2.0")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                    HStack(spacing: 16) {
                        Button(action: { checkUpdate() }) {
                            Text(checking ? "检查中…" : "检查更新").font(.system(size: 13))
                        }
                        .foregroundColor(palette.accent)
                        .disabled(checking)
                        Button(action: { LifeLinks.openUri(AppMeta.repo) }) {
                            Text("GitHub 仓库").font(.system(size: 13))
                        }
                        .foregroundColor(palette.accent)
                    }
                    .padding(.top, 4)
                    if !updateMessage.isEmpty {
                        Text(updateMessage).font(.system(size: 12)).foregroundColor(palette.secondary)
                    }
                    ForEach(credits, id: \.0) { name, url in
                        Button(action: { LifeLinks.openUri(url) }) {
                            Text(name).font(.system(size: 12))
                        }
                        .foregroundColor(palette.accent)
                    }
                }
                .padding(15)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.surface)
                .cornerRadius(21)

            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("关于")
        .navigationBarTitleDisplayMode(.inline)
        .alert(item: $prompt) { item in
            Alert(title: Text("发现新版本 \(item.info.version)"),
                  message: Text(item.info.notes.isEmpty ? "建议更新到最新版本" : item.info.notes),
                  primaryButton: .default(Text("前往下载")) {
                      let url = item.info.ipaUrl.isEmpty ? item.info.pageUrl : item.info.ipaUrl
                      if !url.isEmpty { LifeLinks.openUri(url) }
                  },
                  secondaryButton: .cancel(Text("稍后")))
        }
    }
}

struct PrivacyView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 8) {
                    Text("声明与隐私边界")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(palette.fg)
                    Text("本软件非福建江夏学院官方作品，仅由个人开发与维护，与学校官方及校内任何机构不存在隶属、合作、授权或赞助关系；软件中出现的学校名称、系统入口仅用于说明兼容对象，相关校园系统的知识产权归其权利人所有。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                        .lineSpacing(4)
                    Text("安全与本地化：课表导入通过应用内置网页直接访问学校教务系统，不在第三方服务器中继或保存账号密码；课表、提醒、偏好及备份数据均保存在手机本地，APP 不进行云端上传，备份与恢复只通过本地文件完成。账号、密码、验证码等敏感信息不会写入日志。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                        .lineSpacing(4)
                    Text("透明开源：本应用以 Apache-2.0 许可开源，源代码及第三方开源项目的许可信息见项目仓库与 NOTICE 文件。趣智校园、快递、缴费、教务等第三方功能仅在你主动点击后与对应服务通信。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                        .lineSpacing(4)
                    Text("使用提示：学校教务、缴费、水控等第三方系统可能调整接口或规则，相关功能以实际可用为准；因使用第三方服务产生的账号、费用及数据风险由用户自行承担。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                        .lineSpacing(4)
                    Text("仅供学习交流：本应用仅供学习、交流及个人校园生活辅助使用，不得用于商业用途、违法用途或对第三方系统进行干扰、滥用；请遵守学校规定及相关平台服务条款。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                        .lineSpacing(4)
                    Text("免责声明：本应用与所对接的学校教务、完美校园、志愿汇、快递平台等第三方服务不存在隶属、合作、授权或赞助关系，相关名称、接口、商标及数据权利归各自权利人所有。因使用本应用产生的直接或间接损失、账号风险、数据风险、服务中断或合规责任，由使用者自行承担；如权利人认为相关内容侵犯其权益，请联系维护者处理。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                        .lineSpacing(4)
                }
                .padding(15)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.surface)
                .cornerRadius(21)
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("声明与隐私边界")
        .navigationBarTitleDisplayMode(.inline)
    }
}
