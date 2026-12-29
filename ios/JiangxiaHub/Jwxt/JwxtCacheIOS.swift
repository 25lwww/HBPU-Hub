import Foundation
import Combine

/// 成绩 / 考试 / 学分本地缓存。进入页面只读缓存，点刷新才联网。
final class JwxtCacheIOS: ObservableObject {
    static let shared = JwxtCacheIOS()
    static let ALL_TERMS = "全部学期"
    @Published var version = 0
    private let d = UserDefaults.standard

    struct Snapshot<T> { let items: [T]; let updatedAt: Double }

    private func key(_ kind: String, _ term: String) -> String { "jwxt_cache_\(kind)_\(term.replacingOccurrences(of: " ", with: "_"))" }
    private func bump() { DispatchQueue.main.async { self.version += 1 } }
    private func arr(_ key: String) -> [[String: Any]] { d.array(forKey: key) as? [[String: Any]] ?? [] }

    func grades(_ term: String) -> Snapshot<JwxtApiIOS.Grade> {
        let rows = arr(key("grades", term))
        return Snapshot(items: rows.map { g in
            JwxtApiIOS.Grade(title: s(g["title"]), teacher: s(g["teacher"]), credit: s(g["credit"]), score: s(g["score"]),
                             gpa: s(g["gpa"]), time: s(g["time"]), submitter: s(g["submitter"]), percentage: s(g["percentage"]),
                             classId: s(g["classId"]), xfjd: s(g["xfjd"]), courseGroup: s(g["courseGroup"]),
                             courseCode: s(g["courseCode"]), courseNature: s(g["courseNature"]))
        }, updatedAt: d.double(forKey: key("grades_at", term)))
    }
    func saveGrades(_ term: String, _ list: [JwxtApiIOS.Grade]) {
        let rows = list.map { ["title": $0.title, "teacher": $0.teacher, "credit": $0.credit, "score": $0.score, "gpa": $0.gpa,
                               "time": $0.time, "submitter": $0.submitter, "percentage": $0.percentage, "classId": $0.classId,
                               "xfjd": $0.xfjd, "courseGroup": $0.courseGroup, "courseCode": $0.courseCode, "courseNature": $0.courseNature] as [String: Any] }
        d.set(rows, forKey: key("grades", term)); d.set(Date().timeIntervalSince1970, forKey: key("grades_at", term)); bump()
    }
    func unpublished(_ term: String) -> [JwxtApiIOS.SelectedCourse] {
        arr(key("unpub", term)).map { JwxtApiIOS.SelectedCourse(title: s($0["title"]), teacher: s($0["teacher"]), className: s($0["className"]), classId: s($0["classId"])) }
    }
    func saveUnpublished(_ term: String, _ list: [JwxtApiIOS.SelectedCourse]) {
        d.set(list.map { ["title": $0.title, "teacher": $0.teacher, "className": $0.className, "classId": $0.classId] as [String: Any] }, forKey: key("unpub", term))
    }
    func exams(_ term: String) -> Snapshot<JwxtApiIOS.Exam> {
        Snapshot(items: arr(key("exams", term)).map(exam), updatedAt: d.double(forKey: key("exams_at", term)))
    }
    func saveExams(_ term: String, _ list: [JwxtApiIOS.Exam]) {
        d.set(list.map { ["title": $0.title, "time": $0.time, "location": $0.location, "seat": $0.seat, "examName": $0.examName, "teacher": $0.teacher, "note": $0.note] as [String: Any] }, forKey: key("exams", term))
        d.set(Date().timeIntervalSince1970, forKey: key("exams_at", term)); bump()
    }
    func manualExams(_ term: String) -> [JwxtApiIOS.Exam] { arr(key("manual", term)).map(exam) }
    func addManualExam(_ term: String, _ exam: JwxtApiIOS.Exam) {
        var list = manualExams(term); list.append(exam)
        d.set(list.map { ["title": $0.title, "time": $0.time, "location": $0.location, "seat": $0.seat, "examName": $0.examName, "teacher": $0.teacher, "note": $0.note] as [String: Any] }, forKey: key("manual", term)); bump()
    }
    func updateManualExam(_ term: String, index: Int, exam: JwxtApiIOS.Exam) {
        var list = manualExams(term); if list.indices.contains(index) { list[index] = exam }
        d.set(list.map { ["title": $0.title, "time": $0.time, "location": $0.location, "seat": $0.seat, "examName": $0.examName, "teacher": $0.teacher, "note": $0.note] as [String: Any] }, forKey: key("manual", term)); bump()
    }
    func removeManualExam(_ term: String, index: Int) {
        var list = manualExams(term); if list.indices.contains(index) { list.remove(at: index) }
        d.set(list.map { ["title": $0.title, "time": $0.time, "location": $0.location, "seat": $0.seat, "examName": $0.examName, "teacher": $0.teacher, "note": $0.note] as [String: Any] }, forKey: key("manual", term)); bump()
    }
    func removeAutoExam(_ term: String, index: Int) {
        var list = exams(term).items; if list.indices.contains(index) { list.remove(at: index) }
        saveExams(term, list)
    }
    func replaceAutoWithManual(_ term: String, index: Int, exam: JwxtApiIOS.Exam) {
        var list = exams(term).items; if list.indices.contains(index) { list.remove(at: index) }
        saveExams(term, list); addManualExam(term, exam)
    }
    func allExams(_ term: String) -> [JwxtApiIOS.Exam] { exams(term).items + manualExams(term) }
    func creditCourses() -> Snapshot<JwxtApiIOS.CreditCourse> {
        let rows = arr("jwxt_cache_credit_courses")
        return Snapshot(items: rows.map { JwxtApiIOS.CreditCourse(title: s($0["title"]), code: s($0["code"]), group: s($0["group"]), credit: s($0["credit"]), nature: s($0["nature"]), term: s($0["term"])) },
                        updatedAt: d.double(forKey: "jwxt_cache_credit_courses_at"))
    }
    func saveCreditCourses(_ list: [JwxtApiIOS.CreditCourse]) {
        d.set(list.map { ["title": $0.title, "code": $0.code, "group": $0.group, "credit": $0.credit, "nature": $0.nature, "term": $0.term] as [String: Any] }, forKey: "jwxt_cache_credit_courses")
        d.set(Date().timeIntervalSince1970, forKey: "jwxt_cache_credit_courses_at"); bump()
    }
    func updatedText(_ at: Double) -> String {
        guard at > 0 else { return "暂无更新记录" }
        let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd HH:mm"; f.locale = Locale(identifier: "zh_CN")
        return f.string(from: Date(timeIntervalSince1970: at))
    }

    private func exam(_ o: [String: Any]) -> JwxtApiIOS.Exam {
        JwxtApiIOS.Exam(title: s(o["title"]), time: s(o["time"]), location: s(o["location"]), seat: s(o["seat"]), examName: s(o["examName"]), teacher: s(o["teacher"]), note: s(o["note"]))
    }
    private func s(_ v: Any?) -> String { (v as? String) ?? "" }

    func examDate(_ time: String) -> Date? {
        guard let r = time.range(of: "(\\d{4})[-/年](\\d{1,2})[-/月](\\d{1,2})", options: .regularExpression) else { return nil }
        let t = String(time[r]).replacingOccurrences(of: "年", with: "-").replacingOccurrences(of: "月", with: "-").replacingOccurrences(of: "/", with: "-")
        let p = t.split(separator: "-").compactMap { Int($0) }
        guard p.count == 3 else { return nil }
        return Calendar.current.date(from: DateComponents(year: p[0], month: p[1], day: p[2]))
    }
    func isEnded(_ time: String) -> Bool {
        guard let date = examDate(time) else { return false }
        return date < Calendar.current.startOfDay(for: Date())
    }
    func daysUntil(_ time: String) -> Int? {
        guard let date = examDate(time) else { return nil }
        return Calendar.current.dateComponents([.day], from: Calendar.current.startOfDay(for: Date()), to: date).day
    }
    func nextExam(term: Term?) -> JwxtApiIOS.Exam? {
        guard let title = term?.title else { return nil }
        let today = Calendar.current.startOfDay(for: Date())
        return allExams(title).filter { e in
            if let d = examDate(e.time) { return d >= today }
            return false
        }.min { (examDate($0.time) ?? .distantFuture) < (examDate($1.time) ?? .distantFuture) }
    }
}
