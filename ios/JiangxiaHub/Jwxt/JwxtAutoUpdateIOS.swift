import Foundation

/// iOS 教务课表自动更新设置与执行（后台刷新尽力而为，前台回到 App 时也会补一次）。
enum JwxtSyncIOS {
    private static let d = UserDefaults.standard
    private static let kEnabled = "jwxt_auto_enabled"
    private static let kDays = "jwxt_auto_days"
    private static let kMigrated = "jwxt_manual_migrated_v1"
    private static let kLastResult = "jwxt_last_result"
    private static let kLastTime = "jwxt_last_time"
    private static var running = false
    private static let api = JwxtDirectApi()

    static var enabled: Bool { d.bool(forKey: kEnabled) }
    static var intervalDays: Int {
        let v = d.integer(forKey: kDays)
        return v == 0 ? 1 : min(max(v, 1), 30)
    }
    static var manualMigrated: Bool { d.bool(forKey: kMigrated) }
    static func setManualMigrated() { d.set(true, forKey: kMigrated) }
    static var lastResult: String { d.string(forKey: kLastResult) ?? "" }
    static var lastTime: Double { d.double(forKey: kLastTime) }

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

    private static func termParams(_ term: Term) -> JwxtTerm {
        let pattern = "(\\d{4})-(\\d{4})\\s*第?([12])"
        if let regex = try? NSRegularExpression(pattern: pattern),
           let m = regex.firstMatch(in: term.title, range: NSRange(term.title.startIndex..., in: term.title)),
           let y1 = Range(m.range(at: 1), in: term.title),
           let xq = Range(m.range(at: 3), in: term.title) {
            let year = String(term.title[y1])
            return JwxtTerm(xnm: year, xqm: String(term.title[xq]) == "1" ? "3" : "12", title: term.title)
        }
        return JwxtDirectParser.currentTerm()
    }

    private static func autoLogin() -> JwxtDirectSession? {
        guard let cred = JwxtStore.loadCredentials() else { return nil }
        let flow = JwxtDirectApi.LoginFlow()
        do {
            if try flow.prepare() != nil { return nil }
            let out = try flow.submit(username: cred.account, password: cred.password, captcha: nil)
            if case .success(let s) = out {
                _ = JwxtDirectStore.save(s)
                return s
            }
        } catch {}
        return nil
    }

    private static func fetch(_ term: Term, retry: Bool) -> Result<[Lesson], Error> {
        var session = JwxtDirectStore.load()
        if session == nil { session = autoLogin() }
        guard let session = session else { return .failure(JwxtAuthError(message: "教务登录已失效，自动登录未成功")) }
        do {
            let courses = try api.schedule(session, term: termParams(term))
            return .success(JwxtImport.parse(JwxtDirectParser.scheduleRaw(courses)))
        } catch is JwxtAuthError {
            if retry, let next = autoLogin() {
                do {
                    let courses = try api.schedule(next, term: termParams(term))
                    return .success(JwxtImport.parse(JwxtDirectParser.scheduleRaw(courses)))
                } catch {
                    return .failure(error)
                }
            }
            return .failure(JwxtAuthError(message: "教务登录已失效，自动登录未成功"))
        } catch {
            return .failure(error)
        }
    }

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
        DispatchQueue.global(qos: .utility).async {
            let result = fetch(term, retry: true)
            DispatchQueue.main.async {
                running = false
                switch result {
                case .success(let lessons):
                    if lessons.isEmpty {
                        record("更新失败：教务返回空课表")
                    } else {
                        let migrated = manualMigrated
                        PlanStore.shared.update { p in
                            p = JwxtSyncIOS.updateSchedule(plan: p, termTitle: term.title, incoming: lessons, alreadyMigrated: migrated)
                        }
                        JwxtSyncIOS.setManualMigrated()
                        record("更新成功：\(lessons.count) 门课程")
                    }
                    completion?(true)
                case .failure(let e):
                    let msg = (e as? JwxtAuthError)?.message ?? (e.localizedDescription.isEmpty ? "未知错误" : e.localizedDescription)
                    record("更新失败：\(msg)")
                    completion?(false)
                }
            }
        }
    }

    private static func lessonKey(_ l: Lesson) -> String {
        "\(courseTitleKey(l.name))|\(l.day)|\(l.first)|\(l.last)"
    }

    /// 在线课表刷新：覆盖以前识别的课程，保留手动添加的课程。
    static func updateSchedule(plan: Plan, termTitle: String, incoming: [Lesson], alreadyMigrated: Bool) -> Plan {
        guard !incoming.isEmpty, let idx = plan.terms.firstIndex(where: { $0.title == termTitle }) else { return plan }
        let onlineKeys = Set(incoming.map { lessonKey($0) })
        var manual = plan.terms[idx].lessons.filter { $0.manual }
        if !alreadyMigrated {
            for old in plan.terms[idx].lessons where !old.manual {
                if !onlineKeys.contains(lessonKey(old)) {
                    var promoted = old
                    promoted.manual = true
                    manual.append(promoted)
                }
            }
        }
        let manualKeys = Set(manual.map { lessonKey($0) })
        let online = incoming.filter { !manualKeys.contains(lessonKey($0)) }.map { l -> Lesson in
            var copy = l
            copy.manual = false
            return copy
        }
        var next = plan
        next.terms[idx].lessons = manual + online
        return next
    }
}
