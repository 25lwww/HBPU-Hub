import XCTest
@testable import JiangxiaHub

final class ScheduleTests: XCTestCase {
    private func day(_ s: String) -> Date {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f.date(from: s)!
    }

    func testWeekAndWeekday() {
        // 2026-02-23 是周一
        let monday = day("2026-02-23")
        XCTAssertEqual(HubDate.weekday(monday), 1)
        XCTAssertEqual(HubDate.weekday(day("2026-03-01")), 7)
        XCTAssertEqual(HubDate.string(HubDate.monday(day("2026-03-04"))), "2026-03-02")

        let term = Term(title: "测试", start: "2026-02-23", count: 25, lessons: [])
        XCTAssertEqual(term.week(monday), 1)
        XCTAssertEqual(term.week(day("2026-03-01")), 1)
        XCTAssertEqual(term.week(day("2026-03-02")), 2)
        XCTAssertEqual(term.week(day("2026-02-16")), 0)
        XCTAssertEqual(term.week(day("2026-02-22")), 0)
    }

    func testLessonMatchingParityAndWeeks() {
        let l = Lesson(name: "高等数学A（上）", room: "12#319", weeks: "1-21", first: 1, last: 2, day: 1, parity: 0)
        XCTAssertTrue(l.matches(day("2026-02-23"), week: 1))
        XCTAssertTrue(l.matches(day("2026-05-04"), week: 11))
        XCTAssertFalse(l.matches(day("2026-08-03"), week: 24))
        XCTAssertFalse(l.matches(day("2026-02-24"), week: 1)) // 周二

        let odd = Lesson(name: "单周课", weeks: "1-16", day: 2, parity: 1)
        XCTAssertTrue(odd.matches(day("2026-02-24"), week: 1))
        XCTAssertFalse(odd.matches(day("2026-03-03"), week: 2))

        let even = Lesson(name: "双周课", weeks: "1-16", day: 2, parity: 2)
        XCTAssertFalse(even.matches(day("2026-02-24"), week: 1))
        XCTAssertTrue(even.matches(day("2026-03-03"), week: 2))
    }

    func testImportKeepsMixedParityAndNormalWeekRanges() {
        let sep = "\u{1F}"
        let raw = [
            ["4","3","4","人工智能导论","2-4周(双),8-10周(双),14-16周(双),17-18周","12#416","熊浩"].joined(separator: sep),
            ["3","11","12","大学生心理健康教育","2-6周,9-11周(单),12-19周","11#210","方慧兰"].joined(separator: sep),
            ["2","9","10","物联网工程导论","2-6周(双),10-14周(双),15-16周","4B209","王剑峰"].joined(separator: sep)
        ].joined(separator: "\u{1E}")
        let lessons = JwxtImport.parse(raw)
        let ai = lessons.first { $0.name == "人工智能导论" }
        XCTAssertEqual(ai?.weeks, "2,4,8,10,14,16,17-18")
        XCTAssertEqual(ai?.parity, 0)
        XCTAssertTrue(ai?.matches(day("2026-12-24"), week: 17) ?? false)
        let mental = lessons.first { $0.name == "大学生心理健康教育" }
        XCTAssertEqual(mental?.weeks, "2-6,9,11,12-19")
        XCTAssertEqual(mental?.parity, 0)
        let iot = lessons.first { $0.name == "物联网工程导论" }
        XCTAssertEqual(iot?.weeks, "2,4,6,10,12,14,15-16")
        XCTAssertEqual(iot?.parity, 0)
    }

    func testSingleDateAndSkip() {
        let single = Lesson(name: "实验", date: "2026-03-10")
        XCTAssertTrue(single.matches(day("2026-03-10"), week: 3))
        XCTAssertFalse(single.matches(day("2026-03-11"), week: 3))

        let skipped = Lesson(name: "停课", weeks: "1-21", day: 1, skip: ["2026-03-02"])
        XCTAssertFalse(skipped.matches(day("2026-03-02"), week: 2))
        XCTAssertTrue(skipped.matches(day("2026-03-09"), week: 3))
    }

    func testOnAndOnWithStatus() {
        let a = Lesson(name: "A", weeks: "1-21", first: 3, last: 4, day: 1)
        let b = Lesson(name: "B", weeks: "1-15", first: 1, last: 2, day: 1)
        let c = Lesson(name: "C", weeks: "1-5", first: 2, last: 3, day: 1)
        let term = Term(title: "测试", start: "2026-02-23", count: 25, lessons: [a, b, c])
        let d = day("2026-02-23")
        let on = term.on(d)
        XCTAssertEqual(on.map { $0.name }, ["B", "C", "A"])

        // 第 10 周：C 不在本周，但仍应出现在 onWithStatus 里，且排在本周课程之后
        let d10 = day("2026-04-27")
        XCTAssertEqual(term.week(d10), 10)
        let status = term.onWithStatus(d10)
        XCTAssertEqual(status.map { $0.lesson.name }, ["B", "A", "C"])
        XCTAssertEqual(status.map { $0.current }, [true, true, false])
    }

    func testStableColorMatchesAndroid() {
        XCTAssertEqual(javaHash("高等数学A（上）"), -208783603)
        XCTAssertEqual(stableColor("高等数学A（上）"), 7)
        XCTAssertEqual(stableColor("大学英语"), 6)
        XCTAssertEqual(stableColor("数据结构"), 2)
    }

    func testSpecialVersionOrdersBetween072And073() {
        XCTAssertTrue(GitHubUpdate.isNewer("0.7.21", "0.7.2"))
        XCTAssertTrue(GitHubUpdate.isNewer("0.7.3", "0.7.21"))
        XCTAssertFalse(GitHubUpdate.isNewer("0.7.2", "0.7.21"))
        XCTAssertFalse(GitHubUpdate.isNewer("0.7.21", "0.7.3"))
    }

    func testEditorValidation() {
        XCTAssertTrue(Lesson.valid(weeks: "1-6,9-21", date: "", first: 1, last: 2))
        XCTAssertTrue(Lesson.valid(weeks: "1-21", date: "2026-03-10", first: 1, last: 8))
        XCTAssertFalse(Lesson.valid(weeks: "1-21", date: "", first: 1, last: 9))
        XCTAssertFalse(Lesson.valid(weeks: "1-60", date: "", first: 1, last: 2))
        XCTAssertFalse(Lesson.valid(weeks: "abc", date: "", first: 1, last: 2))
        XCTAssertFalse(Lesson.valid(weeks: "1-21", date: "2026-3-1", first: 1, last: 2))
        XCTAssertFalse(Lesson.valid(weeks: "1-21", date: "", first: 2, last: 1))
    }

    func testExportImportRoundTrip() throws {
        var p = Plan.fresh()
        p.terms = [Term(title: "2026-2027 第1学期", start: "2026-02-23", count: 25,
                        lessons: [Lesson(name: "高等数学A（上）", room: "12#319", teacher: "张老师", weeks: "1-21", first: 1, last: 2, day: 1, color: 7)])]
        p.activeTerm = "2026-2027 第1学期"
        let s = Plan.export(p)
        let q = try Plan.parse(s)
        XCTAssertEqual(p, q)
        XCTAssertEqual(q.on(day("2026-02-23")).first?.name, "高等数学A（上）")
    }

    func testDecodeToleratesMissingFields() throws {
        let json = "{\"terms\":[{\"title\":\"旧学期\",\"start\":\"2026-02-23\",\"count\":25,\"lessons\":[{\"name\":\"课\"}]}],\"unknownKey\":1}"
        let p = try Plan.parse(json)
        XCTAssertEqual(p.terms.count, 1)
        XCTAssertEqual(p.terms[0].lessons[0].name, "课")
        XCTAssertEqual(p.terms[0].lessons[0].weeks, "1-21")
        XCTAssertEqual(p.terms[0].lessons[0].last, 2)
        XCTAssertTrue(p.enabled)
        XCTAssertEqual(p.minutes, 10)
    }

    func testMigrationForces25Weeks() {
        var p = Plan()
        p.terms[0].count = 18
        XCTAssertEqual(Plan.migrated(p).terms[0].count, 25)
    }

    func testReminderPlannerWindowAndCap() {
        var p = Plan.fresh()
        var lessons: [Lesson] = []
        for d in 1...5 {
            for (i, pair) in [(1, 2), (3, 4), (5, 6), (7, 8)].enumerated() {
                lessons.append(Lesson(name: "课\(d)-\(i)", room: "1\(d)", weeks: "1-25", first: pair.0, last: pair.1, day: d))
            }
        }
        p.terms = [Term(title: "测试", start: "2026-02-23", count: 25, lessons: lessons)]
        p.activeTerm = "测试"
        p.summary = false
        p.start = true
        p.minutes = 15
        let now = day("2026-02-23").addingTimeInterval(7 * 3600)
        let items = ReminderPlanner.build(plan: p, now: now)
        XCTAssertLessThanOrEqual(items.count, ReminderPlanner.maxPending)
        XCTAssertEqual(items.count, 64)
        // 按时间升序
        XCTAssertEqual(items.map { $0.fire }, items.map { $0.fire }.sorted())
        // 全部晚于 now
        XCTAssertTrue(items.allSatisfy { $0.fire > now })
        // 第一条是当天第一节课的上课提前提醒
        XCTAssertEqual(items.first?.id.hasSuffix("|start"), true)
        XCTAssertEqual(items.first?.title, "上课提醒：距离第一节上课还有15分钟")
    }

    func testSummaryReminder() {
        var p = Plan.fresh()
        p.terms = [Term(title: "测试", start: "2026-02-23", count: 25,
                        lessons: [Lesson(name: "高数", room: "12#319", weeks: "1-25", first: 1, last: 2, day: 2)])]
        p.activeTerm = "测试"
        p.enabled = false
        p.summary = true
        p.summaryTime = "21:00"
        let now = day("2026-02-23").addingTimeInterval(20 * 3600)
        let items = ReminderPlanner.build(plan: p, now: now)
        // 窗口内每周二都有课，所以会排多个前晚汇总；第一条必须是今晚 21:00
        XCTAssertGreaterThanOrEqual(items.count, 1)
        XCTAssertTrue(items.allSatisfy { $0.title == "明天有 1 门课" })
        XCTAssertEqual(items[0].body, "08:00 高数 · 12#319")
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd HH:mm"
        XCTAssertEqual(f.string(from: items[0].fire), "2026-02-23 21:00")
    }
}
