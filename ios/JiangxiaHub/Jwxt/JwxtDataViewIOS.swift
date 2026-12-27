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

struct JwxtDataView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    let mode: JwxtDataMode
    @Environment(\.presentationMode) private var presentation

    @State private var loading = false
    @State private var message = ""
    @State private var grades: [JwxtApiIOS.Grade] = []
    @State private var exams: [JwxtApiIOS.Exam] = []
    @State private var unpublished: [JwxtApiIOS.SelectedCourse] = []
    @State private var unpublishedStatus = ""
    @State private var term: Term = PlanStore.shared.plan.currentTerm()

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button("返回") { presentation.wrappedValue.dismiss() }
                        .font(.system(size: 15))
                        .foregroundColor(palette.accent)
                    Spacer()
                    Text(mode.title).font(.system(size: 18, weight: .semibold)).foregroundColor(palette.fg)
                    Spacer()
                    Button("刷新") { load() }.font(.system(size: 15)).foregroundColor(palette.accent).disabled(loading)
                }
                Text(mode == .exams ? "\(term.title) · 数据来自正方教务" : "全部学期 · 数据来自正方教务")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
                if loading { ProgressView().frame(maxWidth: .infinity) }
                if !message.isEmpty {
                    Text(message).font(.system(size: 12))
                        .foregroundColor(message.contains("失败") || message.contains("失效") ? Color(hex: 0xD64545) : palette.secondary)
                }
                if mode == .grades {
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
                    if !loading {
                        VStack(alignment: .leading, spacing: 5) {
                            Text(unpublished.isEmpty ? "未公布成绩" : "未公布成绩（\(unpublished.count)）")
                                .font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                            if !unpublishedStatus.isEmpty {
                                Text(unpublishedStatus).font(.system(size: 12)).foregroundColor(Color(hex: 0xD64545))
                            } else if unpublished.isEmpty {
                                Text("暂无未公布成绩").font(.system(size: 12)).foregroundColor(palette.secondary)
                            } else {
                                ForEach(unpublished) { sc in
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(sc.title).font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                                        Text([sc.teacher, sc.className].filter { !$0.isEmpty }.joined(separator: " · "))
                                            .font(.system(size: 11)).foregroundColor(palette.secondary)
                                    }
                                }
                            }
                        }.padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
                    }
                    ForEach(grades) { g in gradeCard(g, palette: palette) }
                } else {
                    ForEach(exams) { e in examCard(e, palette: palette) }
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
        }
        .background(palette.bg.ignoresSafeArea())
        .onAppear { term = store.plan.currentTerm(); load() }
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
            let meta1 = ["学分 \(g.credit.isEmpty ? "--" : g.credit)", "绩点 \(g.gpa.isEmpty ? "--" : g.gpa)", g.teacher.isEmpty ? "" : "教师 \(g.teacher)"]
                .filter { !$0.isEmpty }.joined(separator: " · ")
            if !meta1.isEmpty { Text(meta1).font(.system(size: 11)).foregroundColor(palette.secondary) }
            let meta2 = [g.time.isEmpty ? "" : "提交时间 \(g.time)", g.submitter.isEmpty ? "" : "提交人 \(g.submitter)"]
                .filter { !$0.isEmpty }.joined(separator: " · ")
            if !meta2.isEmpty { Text(meta2).font(.system(size: 11)).foregroundColor(palette.secondary) }
        }.padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
    }

    private func examCard(_ e: JwxtApiIOS.Exam, palette: HubPalette) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(e.title).font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
            if !e.time.isEmpty { Text("时间：\(e.time)").font(.system(size: 12)).foregroundColor(palette.fg) }
            let place = [e.location.isEmpty ? "" : "地点 \(e.location)", e.seat.isEmpty ? "" : "座位 \(e.seat)"]
                .filter { !$0.isEmpty }.joined(separator: " · ")
            if !place.isEmpty { Text(place).font(.system(size: 12)).foregroundColor(palette.fg) }
            let meta = [e.examName, e.teacher.isEmpty ? "" : "教师 \(e.teacher)", e.note].filter { !$0.isEmpty }.joined(separator: " · ")
            if !meta.isEmpty { Text(meta).font(.system(size: 11)).foregroundColor(palette.secondary) }
        }.padding(12).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(14)
    }

    private func load() {
        guard !loading else { return }
        loading = true; message = "正在查询…"; unpublishedStatus = ""
        let t = term
        if mode == .exams {
            JwxtApiIOS.fetchExams(term: t) { result in
                loading = false
                switch result {
                case .success(let list): exams = list; message = list.isEmpty ? "暂无考试安排" : ""
                case .failure(.expired): message = "教务登录已失效，自动登录未成功，请先在教务系统重新登录"
                case .failure(.message(let msg)): message = "查询失败：\(msg)"
                }
            }
        } else {
            JwxtApiIOS.fetchGrades(term: t, allTerms: true) { result in
                switch result {
                case .success(let list):
                    grades = list.sorted { ($0.time.isEmpty ? "1970-01-01 00:00:00" : $0.time) > ($1.time.isEmpty ? "1970-01-01 00:00:00" : $1.time) }
                    message = list.isEmpty ? "暂无成绩" : ""
                    JwxtApiIOS.fetchSelectedCourses(term: t) { sr in
                        loading = false
                        if case .success(let selected) = sr { unpublished = unpublishedCourses(grades, selected) }
                        else if !grades.isEmpty { unpublishedStatus = "未公布成绩列表读取失败" }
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
