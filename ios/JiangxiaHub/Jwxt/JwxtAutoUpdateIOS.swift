import Foundation

/// iOS 教务课表自动更新设置与执行（后台刷新尽力而为，前台回到 App 时也会补一次）。
enum JwxtSyncIOS {
    private static let d = UserDefaults.standard
    private static let kEnabled = "jwxt_auto_enabled"
    private static let kDays = "jwxt_auto_days"
    private static let kMigrated = "jwxt_manual_migrated_v1"
    private static let kLastHash = "jwxt_last_online_hash"
    private static let kLastResult = "jwxt_last_result"
    private static let kLastTime = "jwxt_last_time"
    private static var running = false

    static var enabled: Bool { d.bool(forKey: kEnabled) }
    static var intervalDays: Int {
        let v = d.integer(forKey: kDays)
        return v == 0 ? 1 : min(max(v, 1), 30)
    }
    static var manualMigrated: Bool { d.bool(forKey: kMigrated) }
    static func setManualMigrated() { d.set(true, forKey: kMigrated) }
    static var lastResult: String { d.string(forKey: kLastResult) ?? "" }
    static var lastTime: Double { d.double(forKey: kLastTime) }
    static var lastHash: String { d.string(forKey: kLastHash) ?? "" }

    static func record(_ msg: String) {
        d.set(msg, forKey: kLastResult)
        d.set(Date().timeIntervalSince1970, forKey: kLastTime)
    }

    static func statusLine() -> String {
        let t = lastTime
        if t <= 0 { return "上次课表更新：暂无记录" }
        let f = DateFormatter()
        f.locale = Locale(identifier: "zh_CN")
        f.dateFormat = "MM-dd HH:mm"
        let p = lastResult
        return "上次课表更新：\(f.string(from: Date(timeIntervalSince1970: t)))" + (p.isEmpty ? "" : " · \(p)")
    }

    static func setAuto(enabled: Bool, days: Int) {
        d.set(enabled, forKey: kEnabled)
        d.set(min(max(days, 1), 30), forKey: kDays)
        HubBackground.scheduleNextRefresh()
    }
    static func exportBackup() -> [String: Any] {
        return ["autoEnabled": enabled, "intervalDays": intervalDays, "manualMigrated": manualMigrated,
                "lastHash": lastHash, "lastResult": lastResult, "lastTime": lastTime]
    }
    static func importBackup(_ o: [String: Any]) {
        setAuto(enabled: (o["autoEnabled"] as? Bool) ?? enabled, days: (o["intervalDays"] as? Int) ?? intervalDays)
        if let v = o["manualMigrated"] as? Bool { d.set(v, forKey: kMigrated) }
        if let v = o["lastHash"] as? String { d.set(v, forKey: kLastHash) }
        if let v = o["lastResult"] as? String { d.set(v, forKey: kLastResult) }
        if let v = o["lastTime"] as? Double { d.set(v, forKey: kLastTime) }
    }

    private static func hash(_ lessons: [Lesson]) -> String {
        let text = lessons.sorted { a, b in
            a.day != b.day ? a.day < b.day : a.first < b.first
        }.map { "\($0.name)|\($0.day)|\($0.first)|\($0.last)|\($0.weeks)|\($0.room)|\($0.teacher)|\($0.parity)" }.joined(separator: "\n")
        var h: UInt64 = 1469598103934665603
        for u in text.unicodeScalars { h = (h ^ UInt64(u.value)) &* 1099511628211 }
        return String(h)
    }

    /// force=true 手动刷新；force=false 只有开关开启且到期才刷新。
    static func runIfDue(force: Bool, completion: ((Bool) -> Void)? = nil) {
        if running { completion?(false); return }
        if !force {
            guard enabled else { completion?(false); return }
            let last = lastTime
            if last > 0, Date().timeIntervalSince1970 - last < Double(intervalDays) * 86400 {
                completion?(false); return
            }
        }
        let plan = PlanStore.shared.plan
        let term = plan.currentTerm()
        if term.lessons.isEmpty {
            record("更新失败：当前课表为空，请先手动导课")
            completion?(false)
            return
        }
        running = true
        JwxtApiIOS.fetchSchedule(term: term) { result in
            running = false
            switch result {
            case .success(let lessons):
                if lessons.isEmpty {
                    record("更新失败：教务返回空课表")
                } else {
                    let h = hash(lessons)
                    if h != lastHash {
                        let migrated = manualMigrated
                        PlanStore.shared.update { p in
                            p = JwxtApiIOS.updateSchedule(plan: p, termTitle: term.title, incoming: lessons, alreadyMigrated: migrated)
                        }
                        setManualMigrated()
                        d.set(h, forKey: kLastHash)
                        record("更新成功：\(lessons.count) 门课程")
                    } else {
                        record("自动更新：教务课表无变化")
                    }
                }
                completion?(true)
            case .failure(.expired):
                record("更新失败：教务登录已失效，自动登录未成功")
                completion?(false)
            case .failure(.message(let msg)):
                record("更新失败：\(msg)")
                completion?(false)
            }
        }
    }
}
