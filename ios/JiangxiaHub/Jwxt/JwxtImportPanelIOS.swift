import SwiftUI

/// 课表页“导课”弹窗：定期更新开关 + 天数 + 手动导课/更新当前课表。
struct JwxtImportPanelIOS: View {
    @EnvironmentObject var store: PlanStore
    @EnvironmentObject var router: HubRouter
    @Environment(\.colorScheme) private var scheme
    @Binding var showing: Bool
    var onRefreshFinished: () -> Void

    @State private var autoEnabled = JwxtSyncIOS.enabled
    @State private var daysText = String(JwxtSyncIOS.intervalDays)
    @State private var error = ""
    @State private var busy = false

    private func applySettings() -> Bool {
        if autoEnabled {
            guard let d = Int(daysText), (1...30).contains(d) else {
                error = "请输入 1-30 的天数"
                return false
            }
            JwxtSyncIOS.setAuto(enabled: true, days: d)
        } else {
            JwxtSyncIOS.setAuto(enabled: false, days: JwxtSyncIOS.intervalDays)
        }
        return true
    }

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        let term = store.plan.currentTerm()
        ZStack {
            Color.black.opacity(0.35).ignoresSafeArea()
                .onTapGesture { showing = false }
            VStack(alignment: .leading, spacing: 12) {
                Text("导课与课表更新")
                    .font(.system(size: 17, weight: .bold))
                    .foregroundColor(palette.fg)
                Text("当前学期：\(term.title)")
                    .font(.system(size: 12))
                    .foregroundColor(palette.secondary)
                Toggle(isOn: $autoEnabled) {
                    Text("定期更新当前课表").font(.system(size: 13)).foregroundColor(palette.fg)
                }
                .toggleStyle(SwitchToggleStyle())
                HStack(spacing: 8) {
                    Text("每").font(.system(size: 13)).foregroundColor(palette.fg)
                    TextField("天数", text: $daysText)
                        .keyboardType(.numberPad)
                        .textFieldStyle(RoundedBorderTextFieldStyle())
                        .frame(width: 64)
                        .disabled(!autoEnabled)
                        .onChange(of: daysText) { v in
                            daysText = String(v.filter { $0.isNumber })
                        }
                    Text("天更新一次").font(.system(size: 13)).foregroundColor(palette.fg)
                }
                if !error.isEmpty {
                    Text(error).font(.system(size: 11)).foregroundColor(Color(hex: 0xD64545))
                }
                Text("手动导课：进入教务页面识别导入（有保存账密时会自动登录）。\n更新当前课表：静默抓取当前学期课表，覆盖以前识别的课程，保留手动添加的课程。")
                    .font(.system(size: 11))
                    .foregroundColor(palette.secondary)
                if busy {
                    ProgressView().frame(maxWidth: .infinity)
                }
                HStack {
                    Button("手动导课") {
                        guard applySettings() else { return }
                        showing = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            router.sheet = .jwxtLogin
                        }
                    }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(palette.accent)
                    Spacer()
                    Button("更新当前课表") {
                        guard applySettings() else { return }
                        if term.lessons.isEmpty {
                            error = "当前课表为空，请先手动导课"
                            return
                        }
                        busy = true
                        error = ""
                        JwxtSyncIOS.runIfDue(force: true) { _ in
                            busy = false
                            showing = false
                            onRefreshFinished()
                            router.showToast(JwxtSyncIOS.lastResult.isEmpty ? "课表更新完成" : JwxtSyncIOS.lastResult)
                        }
                    }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(palette.accent)
                    .disabled(busy)
                }
            }
            .padding(18)
            .frame(maxWidth: 330)
            .background(palette.surface)
            .cornerRadius(20)
            .padding(.horizontal, 24)
        }
    }
}
