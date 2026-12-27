import SwiftUI
import UserNotifications

extension Term: Identifiable {
    var id: String { title }
}

struct ChipRow: View {
    let options: [(String, Int)]
    let selected: Int
    let palette: HubPalette
    let onPick: (Int) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(options.indices, id: \.self) { i in
                    let opt = options[i]
                    Button(action: { onPick(opt.1) }) {
                        Text(opt.0)
                            .font(.system(size: 12))
                            .foregroundColor(selected == opt.1 ? .white : palette.fg)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(selected == opt.1 ? palette.accent : palette.line.opacity(0.55))
                            .cornerRadius(14)
                    }
                    .buttonStyle(PlainButtonStyle())
                }
            }
        }
    }
}

struct SettingRow: View {
    let label: String
    let palette: HubPalette
    @Binding var isOn: Bool

    var body: some View {
        Toggle(isOn: $isOn) {
            Text(label).font(.system(size: 13)).foregroundColor(palette.fg)
        }
        .toggleStyle(SwitchToggleStyle())
    }
}

private enum TermAction: Identifiable {
    case clear(Term)
    case delete(Term)
    var id: String {
        switch self {
        case .clear(let t): return "clear|\(t.title)"
        case .delete(let t): return "delete|\(t.title)"
        }
    }
    var term: Term {
        switch self { case .clear(let t), .delete(let t): return t }
    }
}

struct MeView: View {
    @EnvironmentObject var store: PlanStore
    @EnvironmentObject var router: HubRouter
    @Environment(\.colorScheme) private var scheme

    @State private var pendingTermAction: TermAction?
    @State private var authStatus: UNAuthorizationStatus = .notDetermined
    @State private var pendingCount = 0
    @State private var coverage: Date?
    @State private var showSponsor = false

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        let plan = store.plan
        let term = plan.currentTerm()
        ScrollView {
            VStack(alignment: .leading, spacing: 13) {
                // 课表概况
                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("课表概况").font(.system(size: 15, weight: .bold)).foregroundColor(palette.fg)
                        Text("\(term.title) · \(term.count) 周").font(.system(size: 13)).foregroundColor(palette.secondary)
                        Text("化繁为简 · 便利省心 · 一切为了大学生").font(.system(size: 12)).foregroundColor(palette.secondary)
                    }
                    Spacer()
                    Button("赞助") { showSponsor = true }
                        .font(.system(size: 13))
                        .foregroundColor(palette.accent)
                }
                .padding(15)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.surface)
                .cornerRadius(21)

                // 课程提醒
                VStack(alignment: .leading, spacing: 8) {
                    Text("提醒").font(.system(size: 15, weight: .bold)).foregroundColor(palette.fg)
                    Toggle(isOn: bind(\.enabled)) {
                        Text("上课提醒").font(.system(size: 13)).foregroundColor(palette.fg)
                    }
                    HStack(spacing: 8) {
                        Text("课前提醒").font(.system(size: 13)).foregroundColor(palette.fg)
                        ChipRow(options: [("关闭", -1), ("5分", 5), ("10分", 10), ("15分", 15), ("20分", 20), ("25分", 25), ("30分", 30), ("40分", 40), ("50分", 50), ("60分", 60), ("90分", 90), ("120分", 120)],
                                selected: plan.start ? max(0, plan.minutes) : -1, palette: palette) { v in
                            store.update { p in
                                if v < 0 { p.start = false } else { p.start = true; p.minutes = v }
                            }
                        }
                    }
                    HStack(spacing: 8) {
                        Text("下课提醒").font(.system(size: 13)).foregroundColor(palette.fg)
                        ChipRow(options: [("关闭", -1), ("立即", 0), ("5分", 5), ("10分", 10), ("15分", 15), ("20分", 20), ("30分", 30)],
                                selected: plan.end ? max(0, plan.endMinutes) : -1, palette: palette) { v in
                            store.update { p in
                                if v < 0 { p.end = false } else { p.end = true; p.endMinutes = v }
                            }
                        }
                    }
                    Toggle(isOn: soundOn) {
                        Text("提示音").font(.system(size: 13)).foregroundColor(palette.fg)
                    }
                    Toggle(isOn: bind(\.summary)) {
                        Text("前晚汇总").font(.system(size: 13)).foregroundColor(palette.fg)
                    }
                    HStack(spacing: 8) {
                        Text("汇总时间").font(.system(size: 13)).foregroundColor(palette.fg)
                        Spacer()
                        DatePicker("", selection: summaryTimeBinding, displayedComponents: .hourAndMinute)
                            .labelsHidden()
                    }
                    Text(reminderStatusText)
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                    Button(action: { handleNotificationAction() }) {
                        Text(authStatus == .authorized || authStatus == .provisional ? "刷新提醒排程" : "开启通知权限")
                            .font(.system(size: 13))
                    }
                    .foregroundColor(palette.accent)
                }
                .padding(15)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.surface)
                .cornerRadius(21)

                // 偏好设置
                VStack(alignment: .leading, spacing: 8) {
                    Text("偏好设置").font(.system(size: 15, weight: .bold)).foregroundColor(palette.fg)
                    Toggle(isOn: bind(\.haptic)) {
                        Text("交互震感反馈").font(.system(size: 13)).foregroundColor(palette.fg)
                    }
                    Toggle(isOn: bind(\.full)) {
                        Text("课程完整信息").font(.system(size: 13)).foregroundColor(palette.fg)
                    }
                    Toggle(isOn: bind(\.showOtherWeeks)) {
                        Text("显示非本周课程").font(.system(size: 13)).foregroundColor(palette.fg)
                    }
                    Text("主题模式").font(.system(size: 13)).foregroundColor(palette.fg)
                    ChipRow(options: [("跟随系统", 0), ("深色", 1), ("浅色", 2)],
                            selected: plan.theme, palette: palette) { v in store.update { $0.theme = v } }
                }
                .padding(15)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.surface)
                .cornerRadius(21)

                // 学期管理
                VStack(alignment: .leading, spacing: 6) {
                    Text("学期管理").font(.system(size: 15, weight: .bold)).foregroundColor(palette.fg)
                    ForEach(plan.terms) { t in
                        HStack {
                            Text("\(t.title) · \(t.lessons.count)门")
                                .font(.system(size: 12))
                                .foregroundColor(palette.secondary)
                                .lineLimit(1)
                            Spacer()
                            Button(plan.activeTerm == t.title ? "当前" : "切换") {
                                store.update { $0.activeTerm = t.title }
                            }
                            .font(.system(size: 12))
                            .foregroundColor(palette.accent)
                            if !t.lessons.isEmpty {
                                Button("清空") { pendingTermAction = .clear(t) }
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.accent)
                            } else {
                                Button("删除") { pendingTermAction = .delete(t) }
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.accent)
                            }
                        }
                    }
                    Button("＋ 新建学期") { addTerm() }
                        .font(.system(size: 13))
                        .foregroundColor(palette.accent)
                }
                .padding(15)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.surface)
                .cornerRadius(21)

                BackupPanel()

                NavigationLink(destination: AboutView()) {
                    Text("关于与开源致谢")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(palette.fg)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(15)
                        .background(palette.surface)
                        .cornerRadius(21)
                }
                .buttonStyle(PlainButtonStyle())

                Button(action: {
                    let subject = "江夏校园通反馈与建议".addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
                    if let url = URL(string: "mailto:erwuliang@qq.com?subject=\(subject)"), UIApplication.shared.canOpenURL(url) {
                        UIApplication.shared.open(url)
                    } else {
                        router.showToast("欢迎向该邮箱提出任何宝贵的意见：erwuliang@qq.com")
                    }
                }) {
                    Text("反馈与建议")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(palette.fg)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(15)
                        .background(palette.surface)
                        .cornerRadius(21)
                }
                .buttonStyle(PlainButtonStyle())

                NavigationLink(destination: PrivacyView()) {
                    Text("声明与隐私边界")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(palette.fg)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(15)
                        .background(palette.surface)
                        .cornerRadius(21)
                }
                .buttonStyle(PlainButtonStyle())

            }
            .padding(.horizontal, 18)
            .padding(.top, 8)
            .padding(.bottom, 24)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationBarTitle("我的", displayMode: .large)
        .onAppear {
            refreshReminderStatus()
            ReminderCenter.shared.authorizationStatus { authStatus = $0 }
        }
        .sheet(isPresented: $showSponsor) {
            SponsorView().environmentObject(store)
        }
        .alert(item: $pendingTermAction) { action in
            let t = action.term
            switch action {
            case .delete:
                return Alert(title: Text("删除学期"),
                             message: Text("确定删除「\(t.title)」吗？"),
                             primaryButton: .destructive(Text("删除")) { deleteTerm(t) },
                             secondaryButton: .cancel(Text("取消")))
            case .clear:
                return Alert(title: Text("清空学期课程"),
                             message: Text("确定清空「\(t.title)」的 \(t.lessons.count) 门课程吗？清空后课程为 0 时可再删除。"),
                             primaryButton: .destructive(Text("清空")) { clearTerm(t) },
                             secondaryButton: .cancel(Text("取消")))
            }
        }
    }

    private var reminderStatusText: String {
        var parts: [String] = []
        switch authStatus {
        case .authorized, .provisional: parts.append("通知已授权")
        case .denied: parts.append("通知被关闭，请在系统设置中开启")
        default: parts.append("尚未开启通知")
        }
        parts.append("已排 \(pendingCount) 条")
        if let coverage = coverage {
            let f = DateFormatter()
            f.locale = Locale(identifier: "zh_CN")
            f.dateFormat = "M月d日 HH:mm"
            parts.append("覆盖至 \(f.string(from: coverage))")
        }
        return parts.joined(separator: " · ")
    }

    private func refreshReminderStatus() {
        ReminderCenter.shared.pendingSummary { count, latest in
            pendingCount = count
            coverage = latest
        }
    }

    private func handleNotificationAction() {
        if authStatus == .denied {
            if let url = URL(string: UIApplication.openSettingsURLString) {
                UIApplication.shared.open(url, options: [:], completionHandler: nil)
            }
            return
        }
        if authStatus == .notDetermined {
            ReminderCenter.shared.requestAuthorization { ok in
                ReminderCenter.shared.reschedule(plan: store.plan)
                authStatus = ok ? .authorized : .denied
                refreshReminderStatus()
            }
        } else {
            ReminderCenter.shared.reschedule(plan: store.plan)
            refreshReminderStatus()
            router.showToast("已刷新提醒排程")
        }
    }

    private func bind(_ keyPath: WritableKeyPath<Plan, Bool>) -> Binding<Bool> {
        Binding(get: { store.plan[keyPath: keyPath] },
                set: { newValue in store.update { $0[keyPath: keyPath] = newValue } })
    }

    private var soundOn: Binding<Bool> {
        Binding(get: { store.plan.sound != 2 },
                set: { on in store.update { $0.sound = on ? 0 : 2 } })
    }

    private var summaryTimeBinding: Binding<Date> {
        Binding(get: {
            let parts = store.plan.summaryTime.components(separatedBy: ":")
            let h = Int(parts.first ?? "21") ?? 21
            let m = Int(parts.last ?? "0") ?? 0
            return HubDate.at(HubDate.today, minutes: h * 60 + m)
        }, set: { date in
            let comps = HubDate.cal.dateComponents([.hour, .minute], from: date)
            let text = String(format: "%02d:%02d", comps.hour ?? 21, comps.minute ?? 0)
            store.update { $0.summaryTime = text }
        })
    }

    private func addTerm() {
        var n = 1
        while store.plan.terms.contains(where: { $0.title == "新学期\(n)" }) { n += 1 }
        let title = "新学期\(n)"
        store.update { p in
            p.terms.append(Term(title: title, start: HubDate.string(HubDate.monday(Date()))))
            p.activeTerm = title
        }
    }

    private func clearTerm(_ t: Term) {
        let backup = store.plan
        store.update { p in
            if let idx = p.terms.firstIndex(where: { $0.title == t.title }) {
                p.terms[idx].lessons = []
            }
        }
        router.showUndo("已清空「\(t.title)」的 \(t.lessons.count) 门课程") { store.replace(backup) }
        pendingTermAction = nil
    }

    private func deleteTerm(_ t: Term) {
        guard t.lessons.isEmpty else { pendingTermAction = nil; return }
        store.update { p in
            let wasActive = p.activeTerm == t.title
            p.terms.removeAll { $0.title == t.title }
            if p.terms.isEmpty { p.terms = [Term()] }
            if wasActive || p.activeTerm.isEmpty || !p.terms.contains(where: { $0.title == p.activeTerm }) {
                p.activeTerm = p.terms.first?.title ?? ""
            }
        }
        pendingTermAction = nil
    }
}
