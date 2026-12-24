import SwiftUI
import UIKit
import Combine

struct JwxtSystemView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var mode
    private let api = JwxtDirectApi()

    @State private var session: JwxtDirectSession? = JwxtDirectStore.load()
    @State private var username = ""
    @State private var password = ""
    @State private var saveCreds = false
    @State private var busy = false
    @State private var status = ""
    @State private var tab = 0
    @State private var loginFlow: JwxtDirectApi.LoginFlow?
    @State private var captchaImage: String?
    @State private var captchaCode = ""
    @State private var grades: [JwxtGrade] = []
    @State private var gpa: JwxtGpaResult?
    @State private var schedule: [JwxtScheduleCourse] = []
    @State private var exams: [JwxtExam] = []
    @State private var loadedGrades = false
    @State private var loadedSchedule = false
    @State private var loadedExams = false
    @State private var termTitle = ""
    @State private var gpaCourses: [JwxtGpaCourse] = []
    @State private var showGpaEdit = false
    @State private var gpaEditIndex: Int?
    @State private var gpaName = ""
    @State private var gpaCredit = ""
    @State private var gpaScore = ""
    @State private var gpaNature = "正常考试"
    @State private var gpaError = ""
    @State private var showImportConfirm = false

    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Button("‹ 返回") { mode.wrappedValue.dismiss() }.foregroundColor(palette.accent)
                Text("教务系统").font(.system(size: 19, weight: .bold)).foregroundColor(palette.fg)
                Spacer()
                if session != nil { Button("刷新") { refresh() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy) }
            }
            .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 6)
            if !status.isEmpty {
                Text(status).font(.system(size: 12)).foregroundColor(palette.accent)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.bottom, 4)
            }
            if session == nil {
                loginView
            } else {
                Picker("", selection: $tab) {
                    Text("成绩").tag(0); Text("课表").tag(1); Text("考试").tag(2); Text("GPA").tag(3)
                }.pickerStyle(SegmentedPickerStyle()).padding(.horizontal, 16).padding(.bottom, 6)
                switch tab {
                case 0: JwxtGradesPanel(grades: grades, gpa: gpa, busy: busy, palette: palette, onImport: importToGpa, onRefresh: loadGrades)
                case 1: JwxtSchedulePanel(courses: schedule, termTitle: termTitle, busy: busy, palette: palette, onImport: { showImportConfirm = true }, onRefresh: loadSchedule)
                case 2: JwxtExamsPanel(exams: exams, busy: busy, palette: palette, onRefresh: loadExams)
                default: JwxtGpaPanel(courses: gpaCourses, canImport: !grades.isEmpty, palette: palette, onImport: importToGpa, onAdd: { openGpaEdit(nil) }, onEdit: { openGpaEdit($0) }, onDelete: { i in if i < gpaCourses.count { gpaCourses.remove(at: i) } }, onClear: { gpaCourses = [] })
                }
            }
        }
        .background(palette.bg.ignoresSafeArea())
        .onAppear {
            if username.isEmpty, let saved = JwxtStore.loadCredentials() { username = saved.account; password = saved.password; saveCreds = true }
            if session != nil && !loadedGrades { loadGrades() }
        }
        .onChange(of: tab) { newTab in
            guard session != nil else { return }
            if newTab == 1 && !loadedSchedule { loadSchedule() }
            if newTab == 2 && !loadedExams { loadExams() }
        }
        .sheet(isPresented: Binding(get: { captchaImage != nil }, set: { if !$0 { captchaImage = nil; loginFlow = nil; busy = false } })) {
            JwxtCaptchaSheet(imageBase64: captchaImage ?? "", code: $captchaCode, busy: busy, palette: palette,
                             onCancel: { captchaImage = nil; loginFlow = nil; busy = false }, onSubmit: submitCaptcha)
        }
        .sheet(isPresented: $showGpaEdit) {
            JwxtGpaEditSheet(name: $gpaName, credit: $gpaCredit, score: $gpaScore, nature: $gpaNature,
                             error: gpaError, isEdit: gpaEditIndex != nil, palette: palette,
                             onCancel: { showGpaEdit = false }, onSave: saveGpaEdit)
        }
        .alert(isPresented: $showImportConfirm) {
            Alert(title: Text("导入课表"),
                  message: Text("将用当前教务课表覆盖本地当前学期的课程，是否继续？"),
                  primaryButton: .default(Text("覆盖导入")) { importSchedule() },
                  secondaryButton: .cancel())
        }
    }

    private var loginView: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("教务系统").font(.system(size: 20, weight: .bold)).foregroundColor(palette.fg)
                Text("直接查询正方教务成绩、课表、考试并计算 GPA。账号密码仅用于本机 RSA 加密登录。")
                    .font(.system(size: 12)).foregroundColor(palette.secondary)
                TextField("学号", text: $username).textFieldStyle(RoundedBorderTextFieldStyle()).disabled(busy)
                    .autocapitalization(.none).disableAutocorrection(true)
                SecureField("教务密码", text: $password).textFieldStyle(RoundedBorderTextFieldStyle()).disabled(busy)
                Toggle("登录成功后保存教务账密（本机加密）", isOn: $saveCreds).font(.system(size: 12)).disabled(busy)
                Button(busy ? "正在登录…" : "登录教务系统") { startLogin() }
                    .font(.system(size: 15, weight: .medium)).foregroundColor(palette.accent)
                    .disabled(busy || username.trimmingCharacters(in: .whitespaces).isEmpty || password.isEmpty)
                Text("如学校要求验证码，登录时会显示验证码图片。登录态 cookie 使用 Keychain 加密保存。")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
            }
            .padding(.horizontal, 18).padding(.top, 8)
        }
    }

    private func startLogin() {
        let u = username.trimmingCharacters(in: .whitespaces)
        guard !u.isEmpty, !password.isEmpty else { status = "请输入教务账号和密码"; return }
        if busy { return }
        busy = true; status = "正在登录教务系统…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let flow = JwxtDirectApi.LoginFlow()
                if let image = try flow.prepare() {
                    DispatchQueue.main.async { self.loginFlow = flow; self.captchaImage = image; self.captchaCode = ""; self.busy = false; self.status = "请输入验证码" }
                } else {
                    let outcome = try flow.submit(username: u, password: password, captcha: nil)
                    DispatchQueue.main.async { self.finishLogin(outcome, flow: flow) }
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, "登录失败") } }
        }
    }
    private func submitCaptcha() {
        guard let flow = loginFlow, !captchaCode.trimmingCharacters(in: .whitespaces).isEmpty else { status = "请输入验证码"; return }
        busy = true; status = "正在验证登录…"; let code = captchaCode
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let outcome = try flow.submit(username: username.trimmingCharacters(in: .whitespaces), password: password, captcha: code)
                DispatchQueue.main.async { self.finishLogin(outcome, flow: flow) }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, "登录失败") } }
        }
    }
    private func finishLogin(_ outcome: JwxtLoginOutcome, flow: JwxtDirectApi.LoginFlow) {
        switch outcome {
        case .success(let s):
            if saveCreds { _ = JwxtStore.saveCredentials(account: username, password: password) }
            var sessionToSave = s; if sessionToSave.name.isEmpty { sessionToSave.name = username }
            guard JwxtDirectStore.save(sessionToSave) else { busy = false; status = "登录成功但保存会话失败"; return }
            session = sessionToSave; loginFlow = nil; captchaImage = nil; captchaCode = ""; busy = false; status = "登录成功"; tab = 0
            loadedGrades = false; loadedSchedule = false; loadedExams = false; loadGrades()
        case .challenge(let image):
            loginFlow = flow; captchaImage = image; captchaCode = ""; busy = false; status = "请输入验证码"
        case .failure(let message):
            loginFlow = nil; captchaImage = nil; busy = false; status = message
        }
    }
    private func loadGrades() {
        guard let s = session else { return }
        busy = true; status = "正在读取成绩…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let list = try api.grades(s); let result = JwxtGpa.compute(list)
                DispatchQueue.main.async { self.grades = list; self.gpa = result; self.loadedGrades = true; self.status = list.isEmpty ? "暂无成绩" : ""; self.busy = false }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, "读取成绩失败") } }
        }
    }
    private func loadSchedule() {
        guard let s = session else { return }
        let term = JwxtDirectParser.currentTerm(); termTitle = term.title
        busy = true; status = "正在读取课表…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let list = try api.schedule(s, term: term)
                DispatchQueue.main.async { self.schedule = list; self.loadedSchedule = true; self.status = list.isEmpty ? "当前学期暂无课表" : ""; self.busy = false }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, "读取课表失败") } }
        }
    }
    private func loadExams() {
        guard let s = session else { return }
        let term = JwxtDirectParser.currentTerm(); termTitle = term.title
        busy = true; status = "正在读取考试…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let list = try api.exams(s, term: term)
                DispatchQueue.main.async { self.exams = list; self.loadedExams = true; self.status = list.isEmpty ? "当前学期暂无考试安排" : ""; self.busy = false }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, "读取考试失败") } }
        }
    }
    private func refresh() {
        if tab == 0 { loadGrades() } else if tab == 1 { loadSchedule() } else if tab == 2 { loadExams() }
    }
    private func handleError(_ error: Error, _ prefix: String) {
        if error is JwxtAuthError {
            JwxtDirectStore.clear(); session = nil; grades = []; schedule = []; exams = []; gpa = nil
            loadedGrades = false; loadedSchedule = false; loadedExams = false; status = "教务会话已过期，请重新登录"
        } else { status = "\(prefix)：\(error.localizedDescription)" }
    }
    private func importToGpa() {
        let rows = JwxtGpa.bestCourses(grades).filter { $0.credit > 0 }
        if rows.isEmpty { status = "暂无可导入的成绩"; return }
        gpaCourses = rows.map { JwxtGpaCourse(name: $0.name, credit: $0.credit, score: $0.scoreNumber ?? 0, nature: $0.gradeNature) }
        tab = 3; status = "已导入 \(gpaCourses.count) 门课程到 GPA 计算"
    }
    private func importSchedule() {
        let list = JwxtImport.parse(JwxtDirectParser.scheduleRaw(schedule))
        if list.isEmpty { status = "课表为空"; return }
        let term = store.plan.currentTerm(HubDate.today)
        let merged = JwxtSyncIOS.updateSchedule(plan: store.plan, termTitle: term.title, incoming: list, alreadyMigrated: JwxtSyncIOS.manualMigrated)
        store.replace(merged)
        JwxtSyncIOS.setManualMigrated()
        JwxtSyncIOS.record("手动导课：\(list.count) 门课程")
        showImportConfirm = false; status = "已导入 \(list.count) 门课程到「\(term.title)」"
    }
    private func openGpaEdit(_ index: Int?) {
        gpaEditIndex = index
        if let index = index, index >= 0, index < gpaCourses.count {
            let c = gpaCourses[index]; gpaName = c.name; gpaCredit = formatNumber(c.credit); gpaScore = formatNumber(c.score); gpaNature = c.nature
        } else { gpaName = ""; gpaCredit = ""; gpaScore = ""; gpaNature = "正常考试" }
        gpaError = ""; showGpaEdit = true
    }
    private func saveGpaEdit() {
        let name = gpaName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { gpaError = "请输入课程名称"; return }
        guard let credit = Double(gpaCredit.trimmingCharacters(in: .whitespacesAndNewlines)), credit > 0 else { gpaError = "请输入有效学分"; return }
        guard let score = Double(gpaScore.trimmingCharacters(in: .whitespacesAndNewlines)), score >= 0, score <= 100 else { gpaError = "请输入 0-100 的成绩"; return }
        let item = JwxtGpaCourse(name: name, credit: credit, score: score, nature: gpaNature)
        if let idx = gpaEditIndex, idx >= 0, idx < gpaCourses.count { gpaCourses[idx] = item } else { gpaCourses.append(item) }
        showGpaEdit = false
    }
}

private func formatNumber(_ v: Double) -> String {
    v.truncatingRemainder(dividingBy: 1) == 0 ? String(Int(v)) : String(format: "%.1f", v)
}

private struct JwxtGradesPanel: View {
    let grades: [JwxtGrade]; let gpa: JwxtGpaResult?; let busy: Bool; let palette: HubPalette
    let onImport: () -> Void; let onRefresh: () -> Void
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    JwxtMetric(label: "教务 GPA", value: gpa?.official.map { String(format: "%.2f", $0) } ?? "—", palette: palette)
                    JwxtMetric(label: "湖理规则 GPA", value: gpa?.rule.map { String(format: "%.2f", $0) } ?? "—", palette: palette)
                }
                HStack(spacing: 8) {
                    JwxtMetric(label: "百分制加权", value: gpa?.percent.map { String(format: "%.2f", $0) } ?? "—", palette: palette)
                    JwxtMetric(label: "学分", value: gpa.map { String(format: "%.1f", $0.credits) } ?? "—", palette: palette)
                }
                HStack(spacing: 8) {
                    Button("导入 GPA 计算") { onImport() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy || grades.isEmpty)
                    Button("刷新成绩") { onRefresh() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                }
                Text("共 \(grades.count) 条成绩；同名课程按最高成绩计算；“教务 GPA”使用教务返回的学分绩点。")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
                ForEach(Array(grades.enumerated()), id: \.offset) { _, g in
                    VStack(alignment: .leading, spacing: 2) {
                        HStack {
                            Text(g.name).font(.system(size: 14, weight: .medium)).foregroundColor(palette.fg)
                            Spacer()
                            Text(g.scoreText.isEmpty ? "—" : g.scoreText).font(.system(size: 15, weight: .bold)).foregroundColor(Color(hex: 0x3355AA))
                        }
                        Text([String(format: "%.1f 学分", g.credit), g.gradeNature, g.teacher].filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.system(size: 11)).foregroundColor(palette.secondary)
                        Text([g.term, g.officialPoint.map { String(format: "绩点 %.1f", $0) } ?? "", g.courseNature].filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.system(size: 11)).foregroundColor(palette.secondary)
                    }
                    .padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
                }
            }
            .padding(.horizontal, 16).padding(.bottom, 24)
        }
    }
}

private struct JwxtSchedulePanel: View {
    let courses: [JwxtScheduleCourse]; let termTitle: String; let busy: Bool; let palette: HubPalette
    let onImport: () -> Void; let onRefresh: () -> Void
    var body: some View {
        let sorted = courses.sorted { if $0.day != $1.day { return $0.day < $1.day }; return $0.first < $1.first }
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 8) {
                Text(termTitle).font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                HStack(spacing: 8) {
                    Button("导入到当前课表") { onImport() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy || courses.isEmpty)
                    Button("刷新课表") { onRefresh() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                }
                ForEach(Array(sorted.enumerated()), id: \.offset) { _, c in
                    VStack(alignment: .leading, spacing: 2) {
                        Text(c.name).font(.system(size: 14, weight: .medium)).foregroundColor(palette.fg)
                        Text("周\(["一","二","三","四","五","六","日"][max(0, min(6, c.day - 1))]) 第\(c.first)-\(c.last)节 · \(c.weeks)")
                            .font(.system(size: 11)).foregroundColor(palette.secondary)
                        Text([c.room, c.teacher].filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.system(size: 11)).foregroundColor(palette.secondary)
                    }
                    .padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
                }
            }
            .padding(.horizontal, 16).padding(.bottom, 24)
        }
    }
}

private struct JwxtExamsPanel: View {
    let exams: [JwxtExam]; let busy: Bool; let palette: HubPalette
    let onRefresh: () -> Void
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 8) {
                Button("刷新考试") { onRefresh() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                ForEach(Array(exams.enumerated()), id: \.offset) { _, e in
                    VStack(alignment: .leading, spacing: 2) {
                        Text(e.name).font(.system(size: 14, weight: .medium)).foregroundColor(palette.fg)
                        if !e.time.isEmpty { Text(e.time).font(.system(size: 12)).foregroundColor(Color(hex: 0x3355AA)) }
                        Text([e.type, e.campus, e.room, e.seat, e.credit].filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.system(size: 11)).foregroundColor(palette.secondary)
                        if !e.teacher.isEmpty { Text(e.teacher).font(.system(size: 11)).foregroundColor(palette.secondary) }
                    }
                    .padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
                }
            }
            .padding(.horizontal, 16).padding(.bottom, 24)
        }
    }
}

private struct JwxtGpaPanel: View {
    let courses: [JwxtGpaCourse]; let canImport: Bool; let palette: HubPalette
    let onImport: () -> Void; let onAdd: () -> Void; let onEdit: (Int) -> Void
    let onDelete: (Int) -> Void; let onClear: () -> Void
    var body: some View {
        let result = JwxtGpa.manual(courses)
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    JwxtMetric(label: "湖理规则 GPA", value: result.rule.map { String(format: "%.2f", $0) } ?? "—", palette: palette)
                    JwxtMetric(label: "学分", value: String(format: "%.1f", result.credits), palette: palette)
                }
                HStack(spacing: 8) {
                    Button("从成绩导入") { onImport() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(!canImport)
                    Button("添加课程") { onAdd() }.font(.system(size: 13)).foregroundColor(palette.accent)
                    if !courses.isEmpty { Button("清空") { onClear() }.font(.system(size: 13)).foregroundColor(.red) }
                }
                Text("规则：正常 90+ 4.5 / 80+ 3.5 / 70+ 2.5 / 60+ 1.5；补考合格 1.0；重修 90+ 4.0 / 80+ 3.0 / 70+ 2.0 / 60+ 1.0。")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
                ForEach(Array(courses.enumerated()), id: \.offset) { i, c in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(c.name).font(.system(size: 14, weight: .medium)).foregroundColor(palette.fg)
                            Text("\(formatNumber(c.credit)) 学分 · \(formatNumber(c.score)) 分 · \(c.nature) · 绩点 \(String(format: "%.1f", JwxtGpa.gradePoint(c.score, c.nature)))")
                                .font(.system(size: 11)).foregroundColor(palette.secondary)
                        }
                        Spacer()
                        Button("删除") { onDelete(i) }.font(.system(size: 12)).foregroundColor(.red)
                    }
                    .padding(12).background(palette.surface).cornerRadius(14).onTapGesture { onEdit(i) }
                }
            }
            .padding(.horizontal, 16).padding(.bottom, 24)
        }
    }
}

private struct JwxtMetric: View {
    let label: String; let value: String; let palette: HubPalette
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.system(size: 18, weight: .bold)).foregroundColor(Color(hex: 0x3355AA))
            Text(label).font(.system(size: 11)).foregroundColor(Color(hex: 0x667699))
        }
        .padding(10).frame(maxWidth: .infinity, alignment: .leading).background(Color(hex: 0xEEF3FF)).cornerRadius(14)
    }
}

private struct JwxtCaptchaSheet: View {
    let imageBase64: String
    @Binding var code: String
    let busy: Bool
    let palette: HubPalette
    let onCancel: () -> Void
    let onSubmit: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("教务验证码").font(.system(size: 18, weight: .semibold))
            if let data = Data(base64Encoded: imageBase64), let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFit().frame(maxWidth: .infinity).frame(height: 90)
            }
            TextField("验证码", text: $code).textFieldStyle(RoundedBorderTextFieldStyle()).autocapitalization(.none).disableAutocorrection(true)
            HStack {
                Button("取消") { onCancel() }.foregroundColor(palette.secondary)
                Spacer()
                Button("登录") { onSubmit() }.font(.system(size: 15, weight: .medium)).foregroundColor(palette.accent).disabled(busy || code.isEmpty)
            }
        }
        .padding(18)
    }
}

private struct JwxtGpaEditSheet: View {
    @Binding var name: String; @Binding var credit: String; @Binding var score: String; @Binding var nature: String
    let error: String; let isEdit: Bool; let palette: HubPalette
    let onCancel: () -> Void; let onSave: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(isEdit ? "编辑 GPA 课程" : "添加 GPA 课程").font(.system(size: 18, weight: .semibold))
            TextField("课程名称", text: $name).textFieldStyle(RoundedBorderTextFieldStyle())
            TextField("学分", text: $credit).textFieldStyle(RoundedBorderTextFieldStyle())
            TextField("成绩（0-100）", text: $score).textFieldStyle(RoundedBorderTextFieldStyle())
            Text("成绩性质").font(.system(size: 12)).foregroundColor(palette.secondary)
            Picker("成绩性质", selection: $nature) {
                Text("正常考试").tag("正常考试"); Text("补考").tag("补考"); Text("重修").tag("重修")
            }.pickerStyle(SegmentedPickerStyle())
            if !error.isEmpty { Text(error).font(.system(size: 12)).foregroundColor(.red) }
            HStack {
                Button("取消") { onCancel() }.foregroundColor(palette.secondary)
                Spacer()
                Button("保存") { onSave() }.font(.system(size: 15, weight: .medium)).foregroundColor(palette.accent)
            }
        }
        .padding(18)
    }
}
