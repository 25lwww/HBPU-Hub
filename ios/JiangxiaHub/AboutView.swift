import SwiftUI

enum AppMeta {
    static let repo = "https://github.com/25lwww/HBPU-Hub"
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
        ("江夏校园通 (Jiangxia-Hub)", "https://github.com/25lwww/jiangxia-hub"),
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
        ("PTU Campus", "https://github.com/jbin5012-commits/PTU-campus"),
        ("Mashiro2000/volunteer", "https://github.com/Mashiro2000/volunteer"),
        ("ZYH-Lite", "https://github.com/m3144732936-droid/ZYH-Lite"),
        ("kkkzbh/bot", "https://github.com/kkkzbh/bot"),
        ("ydsj-auto", "https://github.com/blackpineapple114514/ydsj-auto"),
        ("Zhuchen00123/sportworld", "https://github.com/Zhuchen00123/android_wh_sportworld_analyse"),
        ("BillHughChen03/Electricity_HBPU", "https://github.com/BillHughChen03/Electricity_HBPU"),
        ("hfut-elec-monitor", "https://github.com/homebrew-fat-ice/hfut-elec-monitor"),
        ("astrbot_plugin_nuist_power", "https://github.com/wild0408/astrbot_plugin_nuist_power"),
        ("Cleanwash", "https://github.com/MRhuang-zy/Cleanwash"),
        ("YYYYYuanZi/HBLGLIB", "https://github.com/YYYYYuanZi/HBLGLIB"),
        ("ZFCheckScores", "https://github.com/BillHughChen03/ZFCheckScores"),
        ("GPA_HBPU", "https://github.com/BillHughChen03/GPA_HBPU"),
        ("openschoolcn/zfn_api", "https://github.com/openschoolcn/zfn_api")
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
                    Text("湖理校园通 (by @25lwww)")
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
                    Text("本应用仅供学习交流、技术研究与个人非商业使用，不得用于商业用途或任何违法违规场景；请在下载后 24 小时内自行删除。软件按“现状”提供，使用者应自行确认所在学校及相关服务的使用规则，因使用或改作本应用产生的风险由使用者自行承担。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                        .lineSpacing(4)
                    Text("本软件非湖北理工学院官方作品，仅由个人开发与维护，与学校官方及校内任何机构不存在隶属、合作、授权或赞助关系；软件中出现的学校名称、系统入口仅用于说明兼容对象，相关校园系统的知识产权归其权利人所有。")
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
