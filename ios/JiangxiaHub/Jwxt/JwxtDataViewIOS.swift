import SwiftUI

enum JwxtDataMode: String, Identifiable {
    case grades, exams
    var id: String { rawValue }
    var title: String { self == .exams ? "考试安排" : "成绩查询" }
}

private struct GpaSummaryData {
    let gpa: String
    let percentage: String
    let credits: Double
    let count: Int
}

private func normalizeGradeTitle(_ s: String) -> String {
    courseTitleKey(s).replacingOccurrences(of: "\\s+", with: "", options: .regularExpression)
        .replacingOccurrences(of: "（", with: "(").replacingOccurrences(of: "）", with: ")")
}

private func gradePassed(_ g: JwxtApiIOS.Grade) -> Bool {
    if let p = Double(g.percentage) { return p >= 60 }
    if let s = Double(g.score) { return s >= 60 }
    let t = g.score.trimmingCharacters(in: .whitespacesAndNewlines)
    if t.isEmpty { return false }
    if t.contains("不及格") || t.contains("不合格") || t.contains("缺考") || t.contains("缓考") { return false }
    return ["优秀", "良好", "中等", "及格", "合格", "通过"].contains(where: { t.contains($0) })
}

private func gpaSummary(_ grades: [JwxtApiIOS.Grade]) -> GpaSummaryData {
    var totalCredit = 0.0
    var totalXfjd = 0.0
    var totalPct = 0.0
    var count = 0
    var seen = Set<String>()
    for g in grades where gradePassed(g) {
        let key = g.courseCode.isEmpty ? normalizeGradeTitle(g.title) : g.courseCode
        if !seen.insert(key).inserted { continue }
        guard let credit = Double(g.credit), credit > 0 else { continue }
        let pct = Double(g.percentage) ?? Double(g.score) ?? 0
        guard pct >= 60 else { continue }
        let point = Double(g.gpa) ?? 0
        let xfjd = (Double(g.xfjd) ?? 0) > 0 ? (Double(g.xfjd) ?? 0) : point * credit
        totalCredit += credit; totalXfjd += xfjd; totalPct += pct * credit; count += 1
    }
    if totalCredit <= 0 { return GpaSummaryData(gpa: "--", percentage: "--", credits: 0, count: 0) }
    return GpaSummaryData(gpa: String(format: "%.2f", totalXfjd / totalCredit),
                          percentage: String(format: "%.2f", totalPct / totalCredit),
                          credits: totalCredit, count: count)
}

private func unpublishedCourses(_ grades: [JwxtApiIOS.Grade], _ selected: [JwxtApiIOS.SelectedCourse]) -> [JwxtApiIOS.SelectedCourse] {
    let ids = Set(grades.map { $0.classId }.filter { !$0.isEmpty })
    let titles = Set(grades.map { normalizeGradeTitle($0.title) })
    let useIds = !ids.isEmpty
    var seen = Set<String>()
    return selected.filter { sc in
        let missing = (useIds && !sc.classId.isEmpty) ? !ids.contains(sc.classId) : !titles.contains(normalizeGradeTitle(sc.title))
        guard missing else { return false }
        let key = sc.classId.isEmpty ? normalizeGradeTitle(sc.title) : sc.classId
        return seen.insert(key).inserted
    }
}

private struct JwxtExamRow: Identifiable {
    let id = UUID()
    let exam: JwxtApiIOS.Exam
    let manual: Bool
    let index: Int
}
private struct JwxtExamEditTarget: Identifiable {
    let id = UUID()
    let exam: JwxtApiIOS.Exam
    let manual: Bool
    let index: Int
}

struct JwxtDataView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    let mode: JwxtDataMode
    @Environment(\.presentationMode) private var presentation
    @ObservedObject private var cache = JwxtCacheIOS.shared

    @State private var loading = false
    @State private var message = ""
    @State private var grades: [JwxtApiIOS.Grade] = []
    @State private var unpublished: [JwxtApiIOS.SelectedCourse] = []
    @State private var autoExams: [JwxtApiIOS.Exam] = []
    @State private var manualExams: [JwxtApiIOS.Exam] = []
    @State private var updatedAt = 0.0
    @State private var termTitle = PlanStore.shared.plan.currentTerm().title
    @State private var showSettings = false
    @State private var showManual = false
    @State private var manualTitle = ""
    @State private var manualTime = ""
    @State private var manualLocation = ""
    @State private var manualNote = ""
    @State private var editTarget: JwxtExamEditTarget?

    private var termList: [String] {
        let terms = store.plan.terms.map { $0.title }
        return mode == .grades ? terms + [JwxtCacheIOS.ALL_TERMS] : terms
    }
    private func selectedTerm() -> Term {
        if termTitle == JwxtCacheIOS.ALL_TERMS { return store.plan.currentTerm() }
        return store.plan.terms.first { $0.title == termTitle } ?? store.plan.currentTerm()
    }

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button("返回") { presentation.wrappedValue.dismiss() }.font(.system(size: 15)).foregroundColor(palette.accent)
                    Spacer()
                    Text(mode.title).font(.system(size: 18, weight: .semibold)).foregroundColor(palette.fg)
                    Spacer()
                    Button("设置") { showSettings = true }.font(.system(size: 14)).foregroundColor(palette.accent)
                    Button("刷新") { refresh() }.font(.system(size: 14)).foregroundColor(palette.accent).disabled(loading)
                }
                Text("当前学期：\(termTitle) · 更新时间：\(cache.updatedText(updatedAt))")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
                if loading { ProgressView().frame(maxWidth: .infinity) }
                if !message.isEmpty {
                    Text(message).font(.system(size: 12))
                        .foregroundColor(message.contains("失败") || message.contains("失效") ? Color(hex: 0xD64545) : palette.secondary)
                }
                if mode == .exams {
                    Button("一键识别考试安排") { refresh() }.font(.system(size: 14, weight: .semibold))
                        .frame(maxWidth: .infinity).padding(.vertical, 10)
                        .background(palette.accent).foregroundColor(.white).cornerRadius(12).disabled(loading)
                    HStack { Spacer(); Button("手动添加考试") { showManual = true }.font(.system(size: 13)).foregroundColor(palette.accent) }
                    let autoRows = autoExams.enumerated().map { JwxtExamRow(exam: $1, manual: false, index: $0) }
                    let manualRows = manualExams.enumerated().map { JwxtExamRow(exam: $1, manual: true, index: $0) }
                    let all = (autoRows + manualRows).sorted { (cache.examDate($0.exam.time) ?? .distantFuture) < (cache.examDate($1.exam.time) ?? .distantFuture) }
                    let upcoming = all.filter { !cache.isEnded($0.exam.time) }
                    let ended = all.filter { cache.isEnded($0.exam.time) }
                    if !upcoming.isEmpty {
                        Text("待考").font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                        ForEach(upcoming) { row in
                            Button { beginEdit(row) } label: { examCard(row.exam, palette: palette, ended: false) }.buttonStyle(PlainButtonStyle())
                        }
                    }
                    if !ended.isEmpty {
                        Text("已结束").font(.system(size: 14, weight: .semibold)).foregroundColor(palette.secondary)
                        ForEach(ended) { row in
                            Button { beginEdit(row) } label: { examCard(row.exam, palette: palette, ended: true) }.buttonStyle(PlainButtonStyle())
                        }
                    }
                    if all.isEmpty && !loading {
                        Text("暂无考试安排").font(.system(size: 13)).foregroundColor(palette.secondary).padding(.vertical, 18)
                    }
                } else {
                    if !grades.isEmpty {
                        let s = gpaSummary(grades)
                        VStack(alignment: .leading, spacing: 6) {
                            Text("GPA 统计").font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                            HStack {
                                VStack(alignment: .leading) { Text(s.gpa).font(.system(size: 22, weight: .bold)).foregroundColor(palette.accent); Text("GPA（计入 \(s.count) 门）").font(.system(size: 11)).foregroundColor(palette.secondary) }
                                Spacer()
                                VStack(alignment: .leading) { Text(s.percentage).font(.system(size: 22, weight: .bold)).foregroundColor(palette.accent); Text("百分制 GPA").font(.system(size: 11)).foregroundColor(palette.secondary) }
                                Spacer()
                                VStack(alignment: .leading) { Text(String(format: "%.1f", s.credits)).font(.system(size: 22, weight: .bold)).foregroundColor(palette.accent); Text("计入学分").font(.system(size: 11)).foregroundColor(palette.secondary) }
                            }
                            Text("仅统计百分制成绩 ≥60 的课程；按课程代码去重。").font(.system(size: 11)).foregroundColor(palette.secondary)
                        }.padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
                    }
                    if updatedAt > 0 && !loading {
                        VStack(alignment: .leading, spacing: 5) {
                            Text(unpublished.isEmpty ? "未公布成绩" : "未公布成绩（\(unpublished.count)）")
                                .font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                            if unpublished.isEmpty { Text("暂无未公布成绩").font(.system(size: 12)).foregroundColor(palette.secondary) }
                            else { ForEach(unpublished) { sc in
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(sc.title).font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                                    Text([sc.teacher, sc.className].filter { !$0.isEmpty }.joined(separator: " · "))
                                        .font(.system(size: 11)).foregroundColor(palette.secondary)
                                }
                            } }
                        }.padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
                    }
                    ForEach(grades) { g in gradeCard(g, palette: palette) }
                }
            }.padding(.horizontal, 16).padding(.vertical, 10)
        }
        .background(palette.bg.ignoresSafeArea())
        .onAppear { termTitle = store.plan.currentTerm().title; loadCache() }
        .onChange(of: termTitle) { _ in loadCache() }
        .sheet(isPresented: $showSettings) {
            NavigationView {
                List {
                    ForEach(termList, id: \.self) { name in
                        Button { termTitle = name; showSettings = false } label: {
                            HStack {
                                Text(name).foregroundColor(palette.fg)
                                Spacer()
                                if termTitle == name { Image(systemName: "checkmark").foregroundColor(palette.accent) }
                            }
                        }
                    }
                }.navigationTitle("切换学期").navigationBarTitleDisplayMode(.inline)
                .navigationBarItems(trailing: Button("关闭") { showSettings = false })
            }
        }
        .sheet(isPresented: $showManual) {
            NavigationView {
                Form {
                    Section(header: Text("手动添加考试（刷新自动识别不会覆盖）")) {
                        TextField("科目名称", text: $manualTitle)
                        TextField("日期时间，如 2026-12-30 09:00", text: $manualTime)
                        TextField("考试地点", text: $manualLocation)
                        TextField("其他说明", text: $manualNote)
                    }
                    Button("保存") {
                        if !manualTitle.trimmingCharacters(in: .whitespaces).isEmpty && !manualTime.trimmingCharacters(in: .whitespaces).isEmpty {
                            cache.addManualExam(termTitle, JwxtApiIOS.Exam(title: manualTitle.trimmingCharacters(in: .whitespaces), time: manualTime.trimmingCharacters(in: .whitespaces), location: manualLocation, seat: "", examName: "", teacher: "", note: manualNote))
                            manualTitle = ""; manualTime = ""; manualLocation = ""; manualNote = ""
                            showManual = false; loadCache(); message = "已手动添加考试"
                        }
                    }
                }.navigationTitle("手动添加考试").navigationBarTitleDisplayMode(.inline)
                .navigationBarItems(leading: Button("取消") { showManual = false })
            }
        }
        .sheet(item: $editTarget) { target in
            NavigationView {
                Form {
                    Section(header: Text(target.manual ? "编辑手动考试" : "编辑自动识别考试（保存后转为手动）")) {
                        TextField("科目名称", text: $manualTitle)
                        TextField("日期时间", text: $manualTime)
                        TextField("考试地点", text: $manualLocation)
                        TextField("其他说明", text: $manualNote)
                    }
                    Button("保存") {
                        if !manualTitle.trimmingCharacters(in: .whitespaces).isEmpty && !manualTime.trimmingCharacters(in: .whitespaces).isEmpty {
                            let e = JwxtApiIOS.Exam(title: manualTitle.trimmingCharacters(in: .whitespaces), time: manualTime.trimmingCharacters(in: .whitespaces), location: manualLocation, seat: "", examName: "", teacher: "", note: manualNote)
                            if target.manual { cache.updateManualExam(termTitle, index: target.index, exam: e) }
                            else { cache.replaceAutoWithManual(termTitle, index: target.index, exam: e) }
                            editTarget = nil; loadCache(); message = "已保存考试修改"
                        }
                    }
                    Button("删除") {
                        if target.manual { cache.removeManualExam(termTitle, index: target.index) }
                        else { cache.removeAutoExam(termTitle, index: target.index) }
                        editTarget = nil; loadCache(); message = "已删除考试"
                    }.foregroundColor(.red)
                }.navigationTitle("编辑考试").navigationBarTitleDisplayMode(.inline)
                .navigationBarItems(leading: Button("取消") { editTarget = nil })
            }
        }
    }

    private func beginEdit(_ row: JwxtExamRow) {
        manualTitle = row.exam.title; manualTime = row.exam.time; manualLocation = row.exam.location; manualNote = row.exam.note
        editTarget = JwxtExamEditTarget(exam: row.exam, manual: row.manual, index: row.index)
    }

    private func loadCache() {
        if mode == .exams {
            let s = cache.exams(termTitle); autoExams = s.items; updatedAt = s.updatedAt; manualExams = cache.manualExams(termTitle)
            message = (s.items.isEmpty && manualExams.isEmpty && s.updatedAt <= 0) ? "暂无缓存，点击「一键识别考试安排」" : ""
        } else {
            let s = cache.grades(termTitle); grades = s.items; updatedAt = s.updatedAt; unpublished = cache.unpublished(termTitle)
            message = s.updatedAt <= 0 ? "暂无缓存，点击刷新" : (s.items.isEmpty && unpublished.isEmpty ? "暂无成绩" : "")
        }
    }

    private func gradeCard(_ g: JwxtApiIOS.Grade, palette: HubPalette) -> some View {
        let displayScore: String = {
            if g.score.isEmpty { return "--" }
            if Double(g.score) == nil && !g.percentage.isEmpty { return "\(g.score)（\(g.percentage)）" }
            return g.score
        }()
        return VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top) {
                Text(g.title).font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                Spacer()
                Text(displayScore).font(.system(size: 20, weight: .bold)).foregroundColor(palette.accent).lineLimit(1)
            }
            let meta1 = ["学分 \(g.credit.isEmpty ? "--" : g.credit)", "绩点 \(g.gpa.isEmpty ? "--" : g.gpa)", g.teacher.isEmpty ? "" : "教师 \(g.teacher)"].filter { !$0.isEmpty }.joined(separator: " · ")
            if !meta1.isEmpty { Text(meta1).font(.system(size: 11)).foregroundColor(palette.secondary) }
            let meta2 = [g.time.isEmpty ? "" : "提交时间 \(g.time)", g.submitter.isEmpty ? "" : "提交人 \(g.submitter)"].filter { !$0.isEmpty }.joined(separator: " · ")
            if !meta2.isEmpty { Text(meta2).font(.system(size: 11)).foregroundColor(palette.secondary) }
        }.padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
    }

    private func examCard(_ e: JwxtApiIOS.Exam, palette: HubPalette, ended: Bool) -> some View {
        let fg = ended ? palette.secondary : palette.fg
        let days = cache.daysUntil(e.time)
        let badge = ended ? "已结束" : (days == nil ? "" : (days == 0 ? "今天" : "\(days!)天后"))
        return VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top) {
                Text(e.title).font(.system(size: 15, weight: .semibold)).foregroundColor(fg)
                Spacer()
                if !badge.isEmpty { Text(badge).font(.system(size: 12, weight: .semibold)).foregroundColor(ended ? palette.secondary : palette.accent) }
            }
            if !e.time.isEmpty { Text("时间：\(e.time)").font(.system(size: 12)).foregroundColor(fg) }
            let place = [e.location.isEmpty ? "" : "地点 \(e.location)", e.seat.isEmpty ? "" : "座位 \(e.seat)"].filter { !$0.isEmpty }.joined(separator: " · ")
            if !place.isEmpty { Text(place).font(.system(size: 12)).foregroundColor(fg) }
            let meta = [e.examName, e.teacher.isEmpty ? "" : "教师 \(e.teacher)", e.note].filter { !$0.isEmpty }.joined(separator: " · ")
            if !meta.isEmpty { Text(meta).font(.system(size: 11)).foregroundColor(palette.secondary) }
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .background(ended ? palette.surface.opacity(0.55) : palette.surface).cornerRadius(16)
    }

    private func refresh() {
        guard !loading else { return }
        loading = true; message = "正在查询…"
        let t = selectedTerm()
        if mode == .exams {
            JwxtApiIOS.fetchExams(term: t) { result in
                loading = false
                switch result {
                case .success(let list):
                    cache.saveExams(termTitle, list); updatedAt = Date().timeIntervalSince1970; autoExams = list; manualExams = cache.manualExams(termTitle)
                    message = (list.isEmpty && manualExams.isEmpty) ? "暂无考试安排" : "已更新考试安排（自动识别部分已覆盖，手动添加保留）"
                case .failure(.expired): message = "教务登录已失效，自动登录未成功，请先在教务系统重新登录"
                case .failure(.message(let msg)): message = "查询失败：\(msg)"
                }
            }
        } else {
            JwxtApiIOS.fetchGrades(term: t, allTerms: termTitle == JwxtCacheIOS.ALL_TERMS) { result in
                switch result {
                case .success(let list):
                    let sorted = list.sorted { ($0.time.isEmpty ? "1970-01-01 00:00:00" : $0.time) > ($1.time.isEmpty ? "1970-01-01 00:00:00" : $1.time) }
                    grades = sorted; cache.saveGrades(termTitle, sorted); updatedAt = Date().timeIntervalSince1970
                    message = sorted.isEmpty ? "暂无成绩" : ""
                    JwxtApiIOS.fetchSelectedCourses(term: t) { sr in
                        loading = false
                        if case .success(let selected) = sr { unpublished = unpublishedCourses(sorted, selected); cache.saveUnpublished(termTitle, unpublished) }
                        else if !sorted.isEmpty { message = "未公布成绩列表读取失败" }
                    }
                case .failure(.expired):
                    loading = false; message = "教务登录已失效，自动登录未成功，请先在教务系统重新登录"
                case .failure(.message(let msg)):
                    loading = false; message = "查询失败：\(msg)"
                }
            }
        }
    }
}
