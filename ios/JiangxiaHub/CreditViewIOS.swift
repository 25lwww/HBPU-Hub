import SwiftUI

private enum CreditProfileIOS {
    static func grade() -> String { UserDefaults.standard.string(forKey: "credit_grade") ?? "2026" }
    static func category() -> String { UserDefaults.standard.string(forKey: "credit_category") ?? "理工类" }
    static func save(grade: String, category: String) {
        UserDefaults.standard.set(grade, forKey: "credit_grade")
        UserDefaults.standard.set(category, forKey: "credit_category")
    }
}

private struct ModuleCredit {
    let name: String
    let earned: Double
    let required: Double
}

private struct PassedCredit {
    let title: String
    let group: String
    let credit: Double
    let score: String
}

private struct CreditSummary {
    let modules: [ModuleCredit]
    let total: Double
    let passed: [PassedCredit]
    let other: Double
}

private func creditNormalize(_ s: String) -> String {
    courseTitleKey(s).replacingOccurrences(of: "\\s+", with: "", options: .regularExpression)
        .replacingOccurrences(of: "（", with: "(").replacingOccurrences(of: "）", with: ")")
}
private func creditModule(_ group: String) -> String? {
    let g = group.replacingOccurrences(of: " ", with: "")
    if g.contains("自然科学") { return "自然科学" }
    if g.contains("社会科学") { return "社会科学" }
    if g.contains("美育") { return "美育教育" }
    if g.contains("安全") || g.contains("健康") { return "安全健康教育" }
    if g.contains("创新创业") || g.contains("职业素养") { return "创新创业与职业素养类" }
    if !g.isEmpty && g != "未标注" { return group.trimmingCharacters(in: .whitespacesAndNewlines) }
    return nil
}
private func creditPassed(_ g: JwxtApiIOS.Grade) -> Bool {
    if let p = Double(g.percentage) { return p >= 60 }
    if let s = Double(g.score) { return s >= 60 }
    let t = g.score.trimmingCharacters(in: .whitespacesAndNewlines)
    if t.isEmpty || t.contains("不及格") || t.contains("不合格") || t.contains("缺考") || t.contains("缓考") { return false }
    return ["优秀", "良好", "中等", "及格", "合格", "通过"].contains { t.contains($0) }
}
private func creditRequirements(_ grade: String, _ category: String) -> [String: Double] {
    let science = category == "理工类"
    return ["自然科学": science ? 0 : 2,
            "社会科学": science ? 2 : 0,
            "美育教育": (grade != "2026" && category == "艺术类") ? 0 : 1,
            "安全健康教育": 1,
            "创新创业与职业素养类": 0]
}
private func buildCreditSummary(_ grades: [JwxtApiIOS.Grade], _ courses: [JwxtApiIOS.CreditCourse], grade: String, category: String) -> CreditSummary {
    var byCode: [String: JwxtApiIOS.CreditCourse] = [:]
    var byTitle: [String: JwxtApiIOS.CreditCourse] = [:]
    for c in courses {
        if !c.code.isEmpty { byCode[c.code] = c }
        byTitle[creditNormalize(c.title)] = c
    }
    var earned: [String: Double] = [:]
    var seen = Set<String>()
    var passed: [PassedCredit] = []
    for g in grades where creditPassed(g) {
        let title = creditNormalize(g.title)
        let mapped = (!g.courseCode.isEmpty ? byCode[g.courseCode] : nil) ?? byTitle[title]
        let code = g.courseCode.isEmpty ? (mapped?.code ?? "") : g.courseCode
        let key = code.isEmpty ? "t:\(title)" : "c:\(code)"
        if !seen.insert(key).inserted { continue }
        let group = g.courseGroup.isEmpty ? (mapped?.group ?? "") : g.courseGroup
        let nature = g.courseNature.isEmpty ? (mapped?.nature ?? "") : g.courseNature
        let mod = creditModule(group)
        if mapped == nil && mod == nil && !nature.contains("任选") && !nature.contains("公选") { continue }
        let credit = Double(g.credit) ?? Double(mapped?.credit ?? "") ?? 0
        passed.append(PassedCredit(title: g.title, group: group.isEmpty ? "未标注" : group, credit: credit, score: g.score))
        if let mod = mod { earned[mod, default: 0] += credit }
    }
    let req = creditRequirements(grade, category)
    var names = ["自然科学", "社会科学", "美育教育", "安全健康教育", "创新创业与职业素养类"]
    for p in passed { if let mod = creditModule(p.group), !names.contains(mod) { names.append(mod) } }
    let modules = names.map { ModuleCredit(name: $0, earned: earned[$0] ?? 0, required: req[$0] ?? 0) }
    let total = passed.reduce(0) { $0 + $1.credit }
    return CreditSummary(modules: modules, total: total, passed: passed, other: total - modules.reduce(0) { $0 + $1.earned })
}

struct CreditView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var presentation
    @State private var loading = false
    @State private var message = ""
    @State private var grades: [JwxtApiIOS.Grade] = []
    @State private var courses: [JwxtApiIOS.CreditCourse] = []
    @State private var summary: CreditSummary?
    @State private var grade = CreditProfileIOS.grade()
    @State private var category = CreditProfileIOS.category()
    @State private var showSettings = false
    @State private var term = PlanStore.shared.plan.currentTerm()

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button("返回") { presentation.wrappedValue.dismiss() }.font(.system(size: 15)).foregroundColor(palette.accent)
                    Spacer()
                    Text("查看学分").font(.system(size: 18, weight: .semibold)).foregroundColor(palette.fg)
                    Spacer()
                    Button("设置") { showSettings = true }.font(.system(size: 14)).foregroundColor(palette.accent)
                    Button("刷新") { load() }.font(.system(size: 14)).foregroundColor(palette.accent).disabled(loading)
                }
                Text("\(grade)级\(category)学生 · 依据学校公共选修课学分要求")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
                if loading { ProgressView().frame(maxWidth: .infinity) }
                if !message.isEmpty { Text(message).font(.system(size: 12)).foregroundColor(message.contains("失败") ? Color(hex: 0xD64545) : palette.secondary) }
                if let s = summary {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("学分进度").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
                        let left = max(0.0, 8.0 - s.total)
                        HStack(alignment: .bottom) {
                            Text(String(format: "%.1f", s.total)).font(.system(size: 28, weight: .bold)).foregroundColor(palette.accent)
                            Text(" / 8 总学分").font(.system(size: 13)).foregroundColor(palette.secondary)
                            Spacer()
                            Text(left <= 0 ? "已修满" : String(format: "还差 %.1f", left))
                                .font(.system(size: 12)).foregroundColor(left <= 0 ? Color(hex: 0x4C9875) : Color(hex: 0xD64545))
                        }
                        ForEach(s.modules, id: \.name) { m in
                            HStack {
                                Text(m.name).font(.system(size: 13)).foregroundColor(palette.fg)
                                Spacer()
                                if m.required <= 0 { Text("不限").font(.system(size: 12)).foregroundColor(palette.secondary) }
                                else {
                                    let diff = max(0.0, m.required - m.earned)
                                    Text(String(format: "%.1f / %.1f", m.earned, m.required)).font(.system(size: 12)).foregroundColor(diff <= 0 ? Color(hex: 0x4C9875) : Color(hex: 0xD64545))
                                    Text(diff <= 0 ? "已满" : String(format: "差 %.1f", diff)).font(.system(size: 11)).foregroundColor(palette.secondary)
                                }
                            }
                        }
                        Text("规则：总学分至少 8；模块要求以选课时的「课程归属」为准。").font(.system(size: 11)).foregroundColor(palette.secondary)
                    }.padding(14).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(16)
                    Text("已修公选课（\(s.passed.count)）").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
                    if s.passed.isEmpty { Text("暂无可统计的已修公选课").font(.system(size: 12)).foregroundColor(palette.secondary) }
                    ForEach(Array(s.passed.enumerated()), id: \.offset) { item in
                        let p = item.element
                        HStack { VStack(alignment: .leading) { Text(p.title).font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg); Text("\(p.group)\(p.score.isEmpty ? "" : " · \(p.score)")").font(.system(size: 11)).foregroundColor(palette.secondary) }; Spacer(); Text(String(format: "%.1f 学分", p.credit)).font(.system(size: 12)).foregroundColor(palette.accent) }.padding(12).background(palette.surface).cornerRadius(12)
                    }
                    Text("任选课课程库（\(courses.count)）").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
                    if courses.isEmpty { Text("暂无任选课课程数据").font(.system(size: 12)).foregroundColor(palette.secondary) }
                    ForEach(courses) { c in
                        HStack { VStack(alignment: .leading) { Text(c.title).font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg); Text([c.group.isEmpty ? "未标注归属" : c.group, c.nature, c.term].filter { !$0.isEmpty }.joined(separator: " · ")).font(.system(size: 11)).foregroundColor(palette.secondary) }; Spacer(); Text("\(c.credit.isEmpty ? "--" : c.credit) 学分").font(.system(size: 12)).foregroundColor(palette.accent) }.padding(12).background(palette.surface).cornerRadius(12)
                    }
                }
                Spacer()
            }.padding(.horizontal, 16).padding(.vertical, 10)
        }
        .background(palette.bg.ignoresSafeArea())
        .onAppear { term = store.plan.currentTerm(); loadCache() }
        .sheet(isPresented: $showSettings) {
            CreditSettingsView(grade: $grade, category: $category, palette: palette) {
                CreditProfileIOS.save(grade: grade, category: category)
                recompute(); showSettings = false
            }
        }
    }

    private func loadCache() {
        let g = JwxtCacheIOS.shared.grades(JwxtCacheIOS.ALL_TERMS)
        let c = JwxtCacheIOS.shared.creditCourses()
        grades = g.items; courses = c.items
        recompute()
        message = (g.updatedAt <= 0 && c.items.isEmpty) ? "暂无缓存，点击刷新" : ""
    }

    private func load() {
        guard !loading else { return }
        loading = true; message = "正在查询成绩与任选课课程库…"
        let t = term
        JwxtApiIOS.fetchGrades(term: t, allTerms: true) { result in
            switch result {
            case .success(let list):
                grades = list
                JwxtCacheIOS.shared.saveGrades(JwxtCacheIOS.ALL_TERMS, list)
                JwxtApiIOS.fetchCreditCourses { cr in
                    loading = false
                    if case .success(let cs) = cr {
                        courses = cs
                        JwxtCacheIOS.shared.saveCreditCourses(cs)
                    }
                    recompute()
                    if message.hasPrefix("正在查询") { message = "" }
                }
            case .failure(.expired):
                loading = false; message = "教务登录已失效，自动登录未成功，请先在教务系统重新登录"
            case .failure(.message(let msg)):
                loading = false; message = "查询失败：\(msg)"
            }
        }
    }
    private func recompute() { summary = buildCreditSummary(grades, courses, grade: grade, category: category) }
}

private struct CreditSettingsView: View {
    @Binding var grade: String
    @Binding var category: String
    let palette: HubPalette
    let onSave: () -> Void
    @Environment(\.presentationMode) private var presentation

    var body: some View {
        let grades = ["2024", "2025", "2026"]
        let categories = ["理工类", "人文社科类", "艺术类"]
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("学分统计设置").font(.system(size: 18, weight: .bold)).foregroundColor(palette.fg)
                Text("年级").font(.system(size: 12)).foregroundColor(palette.secondary)
                HStack { ForEach(grades, id: \.self) { g in Button("\(g)级") { grade = g }.font(.system(size: 13)).foregroundColor(grade == g ? .white : palette.fg).padding(.horizontal, 10).padding(.vertical, 6).background(grade == g ? palette.accent : palette.line.opacity(0.5)).cornerRadius(14) } }
                Text("学生类别").font(.system(size: 12)).foregroundColor(palette.secondary)
                HStack { ForEach(categories, id: \.self) { c in Button(c) { category = c }.font(.system(size: 13)).foregroundColor(category == c ? .white : palette.fg).padding(.horizontal, 10).padding(.vertical, 6).background(category == c ? palette.accent : palette.line.opacity(0.5)).cornerRadius(14) } }
                Text("规则来自《关于2026—2027学年第二学期本科生校内公共选修课网上选课的通知》：总学分至少 8；模块要求按课程归属统计。").font(.system(size: 11)).foregroundColor(palette.secondary)
                Button("保存") { onSave() }.frame(maxWidth: .infinity).padding(.vertical, 10).background(palette.accent).foregroundColor(.white).cornerRadius(12)
                Button("取消") { presentation.wrappedValue.dismiss() }.frame(maxWidth: .infinity)
            }.padding(20)
        }.background(palette.bg.ignoresSafeArea())
    }
}
