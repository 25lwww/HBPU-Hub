import Foundation
import UserNotifications
import BackgroundTasks

struct ReminderItem: Equatable {
    let id: String
    let fire: Date
    let title: String
    let body: String
    let silent: Bool
}

private func reminderCnNum(_ n: Int) -> String {
    let names = ["零", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二", "十三"]
    return (n >= 0 && n < names.count) ? names[n] : String(n)
}

enum ReminderPlanner {
    static let maxPending = 64
    static let windowDays = 21

    static func build(plan: Plan, now: Date) -> [ReminderItem] {
        var items: [ReminderItem] = []
        let today = HubDate.cal.startOfDay(for: now)
        let minFire = now.addingTimeInterval(5)
        let silent = plan.sound == 2

        for offset in 0...windowDays {
            let d = HubDate.add(today, days: offset)
            let ds = HubDate.string(d)
            let term = plan.terms.first { t in
                let s = t.firstMonday
                let e = HubDate.add(s, days: t.count * 7)
                return d >= s && d < e
            }
            if let term = term {
                for l in term.on(d) {
                    let sMin = HubTimes.minutes(HubTimes.start(l.first))
                    let eMin = HubTimes.minutes(HubTimes.end(l.last))
                    let courseText = "\(l.name)·\(l.room)·\(HubTimes.start(l.first))-\(HubTimes.end(l.last))"
                    // 上课提前提醒：minutes 为提前分钟数，0 表示“立即”（准点上课提醒）
                    if plan.enabled && plan.start {
                        let lead = max(0, plan.minutes)
                        let title = lead > 0
                            ? "上课提醒：距离第\(reminderCnNum(l.first))节上课还有\(lead)分钟"
                            : "上课提醒：第\(reminderCnNum(l.first))节开始上课"
                        items.append(ReminderItem(
                            id: "\(l.id)|\(ds)|start",
                            fire: HubDate.at(d, minutes: sMin - lead),
                            title: title,
                            body: courseText,
                            silent: silent))
                    }
                    // 下课提醒：endMinutes 为提前分钟数，0 表示“立即”（准点下课提醒）
                    if plan.enabled && plan.end {
                        let lead = max(0, plan.endMinutes)
                        let title = lead > 0
                            ? "下课提醒：距离第\(reminderCnNum(l.last))节下课还有\(lead)分钟"
                            : "下课提醒：第\(reminderCnNum(l.last))节已下课，放松下眼睛吧"
                        items.append(ReminderItem(
                            id: "\(l.id)|\(ds)|end",
                            fire: HubDate.at(d, minutes: eMin - lead),
                            title: title,
                            body: courseText,
                            silent: silent))
                    }
                }
            }

            // 前晚汇总：今天(或更早)的这个时刻，提醒明天的课
            if plan.summary {
                let next = HubDate.add(d, days: 1)
                let sm = HubTimes.minutes(plan.summaryTime)
                let fire = HubDate.at(d, minutes: sm)
                if fire >= minFire {
                    let lessons = plan.on(next)
                    if !lessons.isEmpty {
                        let lines = lessons.prefix(4).map { l in
                            "\(HubTimes.start(l.first)) \(l.name)\(l.room.isEmpty ? "" : " · \(l.room)")"
                        }
                        var body = lines.joined(separator: "\n")
                        if lessons.count > 4 { body += "\n等 \(lessons.count) 门课" }
                        items.append(ReminderItem(
                            id: "summary|\(HubDate.string(d))",
                            fire: fire,
                            title: "明天有 \(lessons.count) 门课",
                            body: body,
                            silent: silent))
                    }
                }
            }
        }

        let future = items.filter { $0.fire >= minFire }.sorted { $0.fire < $1.fire }
        // 同 id 只保留最早的一条
        var seen = Set<String>()
        var unique: [ReminderItem] = []
        for it in future {
            if seen.insert(it.id).inserted { unique.append(it) }
        }
        return Array(unique.prefix(maxPending))
    }
}

final class ReminderCenter {
    static let shared = ReminderCenter()
    private let center = UNUserNotificationCenter.current()
    private let queue = DispatchQueue(label: "edu.fjjxu.hub.reminders")

    func requestAuthorization(_ completion: @escaping (Bool) -> Void) {
        center.requestAuthorization(options: [.alert, .sound]) { ok, _ in
            DispatchQueue.main.async { completion(ok) }
        }
    }

    func authorizationStatus(_ completion: @escaping (UNAuthorizationStatus) -> Void) {
        center.getNotificationSettings { s in
            DispatchQueue.main.async { completion(s.authorizationStatus) }
        }
    }

    func reschedule(plan: Plan) {
        let items = ReminderPlanner.build(plan: plan, now: Date())
        queue.async {
            self.center.removeAllPendingNotificationRequests()
            for it in items {
                let content = UNMutableNotificationContent()
                content.title = it.title
                content.body = it.body
                if !it.silent { content.sound = .default }
                let interval = max(1, it.fire.timeIntervalSinceNow)
                let trigger = UNTimeIntervalNotificationTrigger(timeInterval: interval, repeats: false)
                self.center.add(UNNotificationRequest(identifier: it.id, content: content, trigger: trigger))
            }
        }
    }

    /// 设置页展示：已排多少条、覆盖到什么时候
    func pendingSummary(_ completion: @escaping (Int, Date?) -> Void) {
        center.getPendingNotificationRequests { reqs in
            let times = reqs.compactMap { ($0.trigger as? UNTimeIntervalNotificationTrigger) }
            var latest: Date?
            for t in times {
                let d = Date().addingTimeInterval(t.timeInterval)
                if latest == nil || d > latest! { latest = d }
            }
            DispatchQueue.main.async { completion(reqs.count, latest) }
        }
    }
}

private final class BackgroundTaskLatch {
    var done = false
}

enum HubBackground {
    static let refreshID = "edu.fjjxu.hub.refresh"

    static func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshID, using: nil) { task in
            guard let t = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            let plan = PlanStore.shared.plan
            ReminderCenter.shared.reschedule(plan: plan)
            HubBackground.scheduleNextRefresh()
            let latch = BackgroundTaskLatch()
            func finish() {
                DispatchQueue.main.async {
                    guard !latch.done else { return }
                    latch.done = true
                    t.setTaskCompleted(success: true)
                }
            }
            DormPowerIOS.runIfDue(force: false)
            JwxtSyncIOS.runIfDue(force: false) { _ in
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { finish() }
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 22) { finish() }
        }
    }

    static func scheduleNextRefresh() {
        let req = BGAppRefreshTaskRequest(identifier: refreshID)
        var hours = 6.0
        if DormPowerStoreIOS.enabled { hours = min(hours, Double(DormPowerStoreIOS.intervalHours)) }
        req.earliestBeginDate = Date(timeIntervalSinceNow: hours * 3600)
        try? BGTaskScheduler.shared.submit(req)
    }
}
