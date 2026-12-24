import XCTest
@testable import JiangxiaHub

final class JwxtDirectTests: XCTestCase {
    func testGradePointRules() {
        XCTAssertEqual(JwxtGpa.gradePoint(95, "正常考试"), 4.5, accuracy: 0.0001)
        XCTAssertEqual(JwxtGpa.gradePoint(85, "正常考试"), 3.5, accuracy: 0.0001)
        XCTAssertEqual(JwxtGpa.gradePoint(75, "正常考试"), 2.5, accuracy: 0.0001)
        XCTAssertEqual(JwxtGpa.gradePoint(65, "正常考试"), 1.5, accuracy: 0.0001)
        XCTAssertEqual(JwxtGpa.gradePoint(62, "补考一"), 1.0, accuracy: 0.0001)
        XCTAssertEqual(JwxtGpa.gradePoint(92, "重修"), 4.0, accuracy: 0.0001)
        XCTAssertEqual(JwxtGpa.gradePoint(50, "正常考试"), 0.0, accuracy: 0.0001)
    }
    func testComputeAndBest() {
        let grades = [
            JwxtGrade(name: "高数", courseId: "c1", teacher: "", className: "", credit: 4, scoreText: "85", scoreNumber: 85, officialPoint: 3.5, creditPoint: 14, gradeNature: "正常考试", courseNature: "", category: "", term: "", submitTime: ""),
            JwxtGrade(name: "高数", courseId: "c1", teacher: "", className: "", credit: 4, scoreText: "92", scoreNumber: 92, officialPoint: 4.5, creditPoint: 18, gradeNature: "正常考试", courseNature: "", category: "", term: "", submitTime: ""),
            JwxtGrade(name: "英语", courseId: "c2", teacher: "", className: "", credit: 2, scoreText: "75", scoreNumber: 75, officialPoint: 2.5, creditPoint: 5, gradeNature: "正常考试", courseNature: "", category: "", term: "", submitTime: "")
        ]
        let r = JwxtGpa.compute(grades)
        XCTAssertEqual(r.credits, 6, accuracy: 0.0001)
        XCTAssertEqual(r.official ?? 0, (18 + 5) / 6, accuracy: 0.0001)
        XCTAssertEqual(r.rule ?? 0, (4.5 * 4 + 2.5 * 2) / 6, accuracy: 0.0001)
    }
    func testTermAndParsing() {
        let t = JwxtDirectParser.currentTerm(Calendar.current.date(from: DateComponents(year: 2026, month: 12, day: 24))!)
        XCTAssertEqual(t.xnm, "2026")
        XCTAssertEqual(t.xqm, "3")
        let doc: [String: Any] = ["items": [[
            "kcmc": "高等数学", "xf": "4", "cj": "优秀", "jd": "4.5", "xfjd": "18", "ksxz": "正常考试"
        ]]]
        let grades = JwxtDirectParser.parseGrades(doc)
        XCTAssertEqual(grades.first?.name, "高等数学")
        XCTAssertEqual(grades.first?.scoreNumber, 92)
        let scheduleDoc: [String: Any] = ["kbList": [[
            "kcmc": "大学英语", "xqj": "1", "jc": "1-2节", "zcd": "1-16周", "cdmc": "J1-101", "xm": "张老师"
        ]]]
        let schedule = JwxtDirectParser.parseSchedule(scheduleDoc)
        XCTAssertEqual(schedule.first?.day, 1)
        XCTAssertEqual(schedule.first?.first, 1)
        XCTAssertEqual(schedule.first?.last, 2)
    }
}
