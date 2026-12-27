import Foundation

// MARK: - 作息时间（与 Android 版一致）

enum HubTimes {
    static let all: [String] = [
        "08:00-08:45", "08:55-09:40", "10:10-10:55", "11:05-11:50",
        "12:00-12:45", "12:55-13:40", "14:30-15:15", "15:25-16:10",
        "16:40-17:25", "17:35-18:20", "18:30-19:15", "19:25-20:10",
        "20:20-21:05"
    ]
    static let weekNames = ["一", "二", "三", "四", "五", "六", "日"]
    static let colorNames = ["薰衣草", "雾蓝", "暖黄", "薄荷", "莓粉", "杏橙", "湖青", "雾灰", "可可棕", "青柠", "珊瑚粉", "樱花粉", "榛果棕"]

    static func index(_ period: Int) -> Int { max(0, min(all.count - 1, period - 1)) }

    static func start(_ period: Int) -> String {
        all[index(period)].components(separatedBy: "-").first ?? all[index(period)]
    }

    static func end(_ period: Int) -> String {
        all[index(period)].components(separatedBy: "-").last ?? all[index(period)]
    }

    /// "08:20" -> 500
    static func minutes(_ hhmm: String) -> Int {
        let p = hhmm.components(separatedBy: ":")
        guard p.count == 2, let h = Int(p[0]), let m = Int(p[1]) else { return 0 }
        return h * 60 + m
    }

    static func text(_ minutes: Int) -> String {
        let m = ((minutes % 1440) + 1440) % 1440
        return String(format: "%02d:%02d", m / 60, m % 60)
    }
}

// MARK: - 日期（全部按本地时区、周一起始）

enum HubDate {
    static let cal: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.locale = Locale(identifier: "en_US_POSIX")
        c.timeZone = .current
        c.firstWeekday = 2
        return c
    }()

    static let fmt: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = .current
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    static var today: Date { cal.startOfDay(for: Date()) }
    static func parse(_ s: String) -> Date? { fmt.date(from: s) }
    static func string(_ d: Date) -> String { fmt.string(from: d) }
    static func add(_ d: Date, days: Int) -> Date { cal.date(byAdding: .day, value: days, to: d) ?? d }

    /// 周一 = 1 ... 周日 = 7
    static func weekday(_ d: Date) -> Int { (cal.component(.weekday, from: d) + 5) % 7 + 1 }

    static func monday(_ d: Date) -> Date { add(cal.startOfDay(for: d), days: -(weekday(d) - 1)) }

    static func dayDiff(_ a: Date, _ b: Date) -> Int {
        cal.dateComponents([.day], from: cal.startOfDay(for: a), to: cal.startOfDay(for: b)).day ?? 0
    }

    /// 与 Kotlin Math.floorDiv 一致
    static func floorDiv(_ a: Int, _ b: Int) -> Int {
        let q = a / b
        return (a % b != 0 && ((a < 0) != (b < 0))) ? q - 1 : q
    }

    static func monthStart(_ d: Date) -> Date {
        var comps = cal.dateComponents([.year, .month], from: d)
        comps.day = 1
        return cal.date(from: comps) ?? d
    }

    static func daysInMonth(_ d: Date) -> Int {
        cal.range(of: .day, in: .month, for: d)?.count ?? 30
    }

    /// 当天某一时刻（相对当天 0 点的分钟数）
    static func at(_ d: Date, minutes: Int) -> Date {
        cal.startOfDay(for: d).addingTimeInterval(TimeInterval(minutes * 60))
    }
}

// MARK: - Java 字符串哈希（配色与 Android 一致）

func javaHash(_ s: String) -> Int32 {
    var h: Int32 = 0
    for u in s.unicodeScalars {
        h = h &* 31 &+ Int32(truncatingIfNeeded: u.value)
    }
    return h
}

func stableColor(_ name: String) -> Int {
    Int(javaHash(name) & 0x7FFF_FFFF) % 11
}

/// 教务调课课程名前的「【调】」/「[调]」只是标记，同一门课按去掉前缀后的名称匹配。
func courseTitleKey(_ name: String) -> String {
    var t = name.trimmingCharacters(in: .whitespacesAndNewlines)
    while true {
        if t.hasPrefix("【调】") {
            t = String(t.dropFirst(3)).trimmingCharacters(in: .whitespacesAndNewlines)
        } else if t.hasPrefix("[调]") {
            t = String(t.dropFirst(3)).trimmingCharacters(in: .whitespacesAndNewlines)
        } else {
            break
        }
    }
    return t
}

// MARK: - 课程

struct Lesson: Codable, Equatable, Hashable, Identifiable {
    var id: String
    var name: String
    var room: String
    var teacher: String
    var weeks: String
    var first: Int
    var last: Int
    var day: Int
    var color: Int
    var note: String
    var parity: Int
    var date: String
    var skip: [String]
    var manual: Bool

    init(id: String = UUID().uuidString, name: String = "", room: String = "", teacher: String = "",
         weeks: String = "1-21", first: Int = 1, last: Int = 2, day: Int = 1, color: Int = 0,
         note: String = "", parity: Int = 0, date: String = "", skip: [String] = [], manual: Bool = false) {
        self.id = id
        self.name = name
        self.room = room
        self.teacher = teacher
        self.weeks = weeks
        self.first = first
        self.last = last
        self.day = day
        self.color = color
        self.note = note
        self.parity = parity
        self.date = date
        self.skip = skip
        self.manual = manual
    }

    enum CodingKeys: String, CodingKey {
        case id, name, room, teacher, weeks, first, last, day, color, note, parity, date, skip, manual
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        room = try c.decodeIfPresent(String.self, forKey: .room) ?? ""
        teacher = try c.decodeIfPresent(String.self, forKey: .teacher) ?? ""
        weeks = try c.decodeIfPresent(String.self, forKey: .weeks) ?? "1-21"
        first = try c.decodeIfPresent(Int.self, forKey: .first) ?? 1
        last = try c.decodeIfPresent(Int.self, forKey: .last) ?? 2
        day = try c.decodeIfPresent(Int.self, forKey: .day) ?? 1
        color = try c.decodeIfPresent(Int.self, forKey: .color) ?? 0
        note = try c.decodeIfPresent(String.self, forKey: .note) ?? ""
        parity = try c.decodeIfPresent(Int.self, forKey: .parity) ?? 0
        date = try c.decodeIfPresent(String.self, forKey: .date) ?? ""
        skip = try c.decodeIfPresent([String].self, forKey: .skip) ?? []
        manual = try c.decodeIfPresent(Bool.self, forKey: .manual) ?? false
    }

    func matches(_ d: Date, week w: Int) -> Bool {
        let ds = HubDate.string(d)
        if skip.contains(ds) { return false }
        if !date.isEmpty { return date == ds }
        if day != HubDate.weekday(d) { return false }
        if parity != 0 {
            let wm = ((w % 2) + 2) % 2
            let pm = ((parity % 2) + 2) % 2
            if wm != pm { return false }
        }
        return weeks.components(separatedBy: ",").contains { token in
            let t = token.trimmingCharacters(in: .whitespaces)
            let parts = t.components(separatedBy: "-")
            let startText = parts.first ?? t
            let endText = parts.count > 1 ? parts.dropFirst().joined(separator: "-") : t
            guard let a = Int(startText), let b = Int(endText) else { return false }
            return w >= a && w <= b
        }
    }

    var periodText: String { "\(first)-\(last)" }
    var timeText: String { "\(HubTimes.start(first))-\(HubTimes.end(last))" }
    var timeRange: String? {
        guard first <= last else { return nil }
        return "\(HubTimes.start(first))-\(HubTimes.end(last))"
    }

    /// 与 Android Editor 的校验保持一致
    static func valid(weeks: String, date: String, first: Int, last: Int) -> Bool {
        guard first <= last, first >= 1, last <= 13 else { return false }
        let weeksOK = weeks.components(separatedBy: ",").allSatisfy { token in
            let t = token.trimmingCharacters(in: .whitespaces)
            let parts = t.components(separatedBy: "-")
            let startText = parts.first ?? t
            let endText = parts.count > 1 ? parts.dropFirst().joined(separator: "-") : t
            guard let a = Int(startText), let b = Int(endText) else { return false }
            return a >= 1 && a <= 53 && b >= a && b <= 53
        }
        let dateOK = date.isEmpty || (HubDate.parse(date).map { HubDate.string($0) == date } ?? false)
        return weeksOK && dateOK
    }
}

// MARK: - 学期

struct Term: Codable, Equatable {
    var title: String
    var start: String
    var count: Int
    var lessons: [Lesson]

    init(title: String = "当前学期",
         start: String = HubDate.string(HubDate.monday(Date())),
         count: Int = 25,
         lessons: [Lesson] = []) {
        self.title = title
        self.start = start
        self.count = count
        self.lessons = lessons
    }

    enum CodingKeys: String, CodingKey { case title, start, count, lessons }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? "当前学期"
        start = try c.decodeIfPresent(String.self, forKey: .start) ?? HubDate.string(HubDate.monday(Date()))
        count = try c.decodeIfPresent(Int.self, forKey: .count) ?? 25
        lessons = try c.decodeIfPresent([Lesson].self, forKey: .lessons) ?? []
    }

    var startDate: Date { HubDate.parse(start) ?? HubDate.today }
    var firstMonday: Date { HubDate.monday(startDate) }

    func week(_ d: Date) -> Int {
        HubDate.floorDiv(HubDate.dayDiff(firstMonday, d), 7) + 1
    }

    /// 当天要上的课（按 first 排序）
    func on(_ d: Date) -> [Lesson] {
        let w = week(d)
        return lessons.filter { ($0.date.isEmpty == false || (w >= 1 && w <= count)) && $0.matches(d, week: w) }
            .sorted { $0.first < $1.first }
    }

    /// 当天的课 + 是否本周（用于「显示非本周课程」开关）
    func onWithStatus(_ d: Date) -> [(lesson: Lesson, current: Bool)] {
        let w = week(d)
        let ds = HubDate.string(d)
        var out: [(Lesson, Bool)] = []
        for l in lessons {
            if !l.date.isEmpty {
                if l.date == ds { out.append((l, true)) }
            } else if l.day == HubDate.weekday(d) {
                if l.matches(d, week: w) {
                    out.append((l, true))
                } else if !l.skip.contains(ds) {
                    out.append((l, false))
                }
            }
        }
        out.sort { a, b in
            if a.1 != b.1 { return a.1 && !b.1 }
            return a.0.first < b.0.first
        }
        return out
    }
}

// MARK: - 计划（学期 + 设置）

struct Plan: Codable, Equatable {
    var terms: [Term]
    var activeTerm: String
    var enabled: Bool
    var strong: Bool
    var start: Bool
    var end: Bool
    var minutes: Int
    var endMinutes: Int
    var sound: Int
    var weekend: Bool
    var theme: Int
    var haptic: Bool
    var full: Bool
    var showOtherWeeks: Bool
    var commonServices: [String]
    var homeGuides: [String]
    // iOS 独有（Android 忽略未知字段）
    var summary: Bool
    var summaryTime: String

    init(terms: [Term] = [Term()], activeTerm: String = "", enabled: Bool = true, strong: Bool = false,
         start: Bool = true, end: Bool = true, minutes: Int = 10, endMinutes: Int = 0, sound: Int = 0, weekend: Bool = true,
         theme: Int = 0, haptic: Bool = false, full: Bool = false, showOtherWeeks: Bool = false,
         commonServices: [String] = ["趣智校园", "快递取件", "乐校通", "宿舍电量查询"],
         homeGuides: [String] = ["map_1"], summary: Bool = true, summaryTime: String = "21:00") {
        self.terms = terms
        self.activeTerm = activeTerm
        self.enabled = enabled
        self.strong = strong
        self.start = start
        self.end = end
        self.minutes = minutes
        self.endMinutes = endMinutes
        self.sound = sound
        self.weekend = weekend
        self.theme = theme
        self.haptic = haptic
        self.full = full
        self.showOtherWeeks = showOtherWeeks
        self.commonServices = commonServices
        self.homeGuides = homeGuides
        self.summary = summary
        self.summaryTime = summaryTime
    }

    /// iOS 新用户的默认提醒提前量是 15 分钟
    static func fresh() -> Plan {
        Plan(minutes: 15)
    }

    enum CodingKeys: String, CodingKey {
        case terms, activeTerm, enabled, strong, start, end, minutes, endMinutes, sound, weekend
        case theme, haptic, full, showOtherWeeks, commonServices, homeGuides, summary, summaryTime
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        var terms = try c.decodeIfPresent([Term].self, forKey: .terms) ?? []
        if terms.isEmpty { terms = [Term()] }
        self.terms = terms
        activeTerm = try c.decodeIfPresent(String.self, forKey: .activeTerm) ?? ""
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        strong = try c.decodeIfPresent(Bool.self, forKey: .strong) ?? false
        start = try c.decodeIfPresent(Bool.self, forKey: .start) ?? false
        end = try c.decodeIfPresent(Bool.self, forKey: .end) ?? false
        minutes = try c.decodeIfPresent(Int.self, forKey: .minutes) ?? 10
        endMinutes = try c.decodeIfPresent(Int.self, forKey: .endMinutes) ?? 0
        sound = try c.decodeIfPresent(Int.self, forKey: .sound) ?? 0
        weekend = try c.decodeIfPresent(Bool.self, forKey: .weekend) ?? true
        theme = try c.decodeIfPresent(Int.self, forKey: .theme) ?? 0
        haptic = try c.decodeIfPresent(Bool.self, forKey: .haptic) ?? false
        full = try c.decodeIfPresent(Bool.self, forKey: .full) ?? false
        showOtherWeeks = try c.decodeIfPresent(Bool.self, forKey: .showOtherWeeks) ?? false
        commonServices = try c.decodeIfPresent([String].self, forKey: .commonServices) ?? ["趣智校园", "快递取件", "乐校通", "宿舍电量查询"]
        homeGuides = try c.decodeIfPresent([String].self, forKey: .homeGuides) ?? ["map_1"]
        summary = try c.decodeIfPresent(Bool.self, forKey: .summary) ?? true
        summaryTime = try c.decodeIfPresent(String.self, forKey: .summaryTime) ?? "21:00"
    }

    func currentTerm(_ today: Date = HubDate.today) -> Term {
        if let t = terms.first(where: { $0.title == activeTerm }) { return t }
        if let t = terms.first(where: {
            let s = $0.firstMonday
            let e = HubDate.add(s, days: $0.count * 7)
            return today >= s && today < e
        }) { return t }
        return terms.first ?? Term()
    }

    func on(_ d: Date) -> [Lesson] { currentTerm(d).on(d) }

    var lessonCount: Int { terms.reduce(0) { $0 + $1.lessons.count } }
}
