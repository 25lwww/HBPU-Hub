import Foundation
import UserNotifications

struct DormRoomNode: Identifiable {
    let id: String
    let name: String
}

struct DormReading {
    let roomName: String
    let roomVerify: String
    let odd: Double
    let at: Double
}

enum DormPowerError: Error {
    case message(String)
}

final class DormPowerAPI {
    static let shared = DormPowerAPI()
    private let gateway = "https://cloudpaygateway.17wanxiao.com/paygateway/smallpaygateway/trade"
    private let school = "2515"
    private let paypro = "807"
    private let businesstype = "2"
    private let ua = "Mozilla/5.0 (Linux; Android 12; 24031PN0DC Build/V417IR; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/110.0.5481.154 Safari/537.36 Wanxiao/5.8.9 Wmxy/5.8.27"

    private func post(_ method: String, biz: [String: Any], completion: @escaping (Result<[String: Any], Error>) -> Void) {
        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "yy-MM-dd HH:mm:ss"
        let payload: [String: Any] = [
            "method": method,
            "bizcontent": (try? JSONSerialization.data(withJSONObject: biz)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}",
            "timestamp": df.string(from: Date()),
            "sourceId": 2
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: payload) else {
            completion(.failure(DormPowerError.message("请求构造失败"))); return
        }
        var request = URLRequest(url: URL(string: gateway)!)
        request.httpMethod = "POST"
        request.httpBody = data
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("https://cloudpaygateway.17wanxiao.com", forHTTPHeaderField: "Origin")
        request.setValue("https://cloudpaygateway.17wanxiao.com/pay/index.html", forHTTPHeaderField: "Referer")
        request.setValue(ua, forHTTPHeaderField: "User-Agent")
        URLSession.shared.dataTask(with: request) { body, _, error in
            if let error = error {
                DispatchQueue.main.async { completion(.failure(error)) }; return
            }
            guard let body = body,
                  let raw = try? JSONSerialization.jsonObject(with: body),
                  let top = raw as? [String: Any] else {
                DispatchQueue.main.async { completion(.failure(DormPowerError.message("云缴费响应无法解析"))) }; return
            }
            let code = top["returncode"] as? String ?? ""
            if code != "SUCCESS" {
                let msg = top["returnmsg"] as? String ?? top["subMsg"] as? String ?? "云缴费请求失败"
                DispatchQueue.main.async { completion(.failure(DormPowerError.message(msg))) }; return
            }
            DispatchQueue.main.async { completion(.success(top)) }
        }.resume()
    }

    private func nodes(_ top: [String: Any]) -> [DormRoomNode] {
        let arr = top["businessData"] as? [[String: Any]] ?? []
        return arr.compactMap { o in
            guard let id = o["id"] as? String, let name = o["name"] as? String, !id.isEmpty, !name.isEmpty else { return nil }
            return DormRoomNode(id: id, name: name)
        }
    }

    private func roomBiz(_ optype: Int, area: String = "0", build: String = "0", unit: String = "0") -> [String: Any] {
        ["schoolno": school, "optype": String(optype), "payproid": paypro,
         "areaid": area, "buildid": build, "unitid": unit, "levelid": unit, "businesstype": businesstype, "idserial": ""]
    }

    func fetchAreas(completion: @escaping (Result<[DormRoomNode], Error>) -> Void) {
        post("samllProgramGetRoom", biz: roomBiz(1)) { [weak self] result in
            switch result {
            case .failure(let e): completion(.failure(e))
            case .success(let top): completion(.success(self?.nodes(top) ?? []))
            }
        }
    }
    func fetchBuildings(area: String, completion: @escaping (Result<[DormRoomNode], Error>) -> Void) {
        post("samllProgramGetRoom", biz: roomBiz(2, area: area)) { [weak self] result in
            switch result { case .failure(let e): completion(.failure(e)); case .success(let top): completion(.success(self?.nodes(top) ?? [])) }
        }
    }
    func fetchUnits(area: String, build: String, completion: @escaping (Result<[DormRoomNode], Error>) -> Void) {
        post("samllProgramGetRoom", biz: roomBiz(3, area: area, build: build)) { [weak self] result in
            switch result { case .failure(let e): completion(.failure(e)); case .success(let top): completion(.success(self?.nodes(top) ?? [])) }
        }
    }
    func fetchRooms(area: String, build: String, unit: String, completion: @escaping (Result<[DormRoomNode], Error>) -> Void) {
        post("samllProgramGetRoom", biz: roomBiz(4, area: area, build: build, unit: unit)) { [weak self] result in
            switch result { case .failure(let e): completion(.failure(e)); case .success(let top): completion(.success(self?.nodes(top) ?? [])) }
        }
    }

    func fetchReading(roomName: String, roomVerify: String, completion: @escaping (Result<DormReading, Error>) -> Void) {
        let biz: [String: Any] = ["payproid": paypro, "schoolcode": school, "roomverify": roomVerify, "businesstype": businesstype]
        post("samllProgramGetRoomState", biz: biz) { result in
            switch result {
            case .failure(let e): completion(.failure(e))
            case .success(let top):
                guard let data = top["businessData"] as? [String: Any] else {
                    completion(.failure(DormPowerError.message("云缴费未返回电量数据"))); return
                }
                let qty: Double? = {
                    if let n = data["quantity"] as? NSNumber { return n.doubleValue }
                    if let s = data["quantity"] as? String { return Double(s) }
                    return nil
                }()
                guard let odd = qty else {
                    completion(.failure(DormPowerError.message("云缴费未返回剩余电量"))); return
                }
                completion(.success(DormReading(roomName: roomName, roomVerify: roomVerify, odd: odd, at: Date().timeIntervalSince1970)))
            }
        }
    }
}

enum DormPowerStoreIOS {
    private static let d = UserDefaults.standard
    static var roomName: String { d.string(forKey: "dorm_room_name") ?? "" }
    static var roomVerify: String { d.string(forKey: "dorm_room_verify") ?? "" }
    static var enabled: Bool { d.bool(forKey: "dorm_enabled") }
    static var intervalHours: Int { min(max(d.integer(forKey: "dorm_interval") == 0 ? 4 : d.integer(forKey: "dorm_interval"), 1), 24) }
    static var threshold: Double { d.object(forKey: "dorm_threshold") as? Double ?? 10.0 }
    static var odd: Double? {
        guard d.object(forKey: "dorm_odd") != nil else { return nil }
        return d.double(forKey: "dorm_odd")
    }
    static var at: Double { d.double(forKey: "dorm_at") }
    static var lastAlert: Double { d.double(forKey: "dorm_last_alert") }
    static func save(roomName: String, roomVerify: String) {
        let old = DormPowerStoreIOS.roomVerify
        d.set(roomName, forKey: "dorm_room_name"); d.set(roomVerify, forKey: "dorm_room_verify")
        if old != roomVerify {
            d.removeObject(forKey: "dorm_odd"); d.removeObject(forKey: "dorm_at"); d.removeObject(forKey: "dorm_history"); d.removeObject(forKey: "dorm_last_alert")
        }
    }
    static func clearRoom() {
        d.removeObject(forKey: "dorm_room_name"); d.removeObject(forKey: "dorm_room_verify")
        d.removeObject(forKey: "dorm_odd"); d.removeObject(forKey: "dorm_at"); d.removeObject(forKey: "dorm_history"); d.removeObject(forKey: "dorm_last_alert")
    }
    static func saveSettings(enabled: Bool, hours: Int, threshold: Double) {
        d.set(enabled, forKey: "dorm_enabled")
        d.set(min(max(hours, 1), 24), forKey: "dorm_interval")
        d.set(threshold, forKey: "dorm_threshold")
    }
    static func record(_ r: DormReading) {
        d.set(r.odd, forKey: "dorm_odd"); d.set(r.at, forKey: "dorm_at")
        var hist = history()
        hist.append((r.at, r.odd))
        if hist.count > 60 { hist.removeFirst(hist.count - 60) }
        let arr = hist.map { ["at": $0.0, "odd": $0.1] }
        d.set(arr, forKey: "dorm_history")
    }
    static func history() -> [(Double, Double)] {
        let arr = d.array(forKey: "dorm_history") as? [[String: Any]] ?? []
        return arr.compactMap { item in
            guard let t = item["at"] as? NSNumber, let o = item["odd"] as? NSNumber else { return nil }
            return (t.doubleValue, o.doubleValue)
        }
    }
    static func cached() -> DormReading? {
        guard let odd = odd, !roomVerify.isEmpty else { return nil }
        return DormReading(roomName: roomName, roomVerify: roomVerify, odd: odd, at: at)
    }
    static func exportBackup() -> [String: Any] {
        var o: [String: Any] = ["roomName": roomName, "roomVerify": roomVerify, "enabled": enabled,
                                "intervalHours": intervalHours, "threshold": threshold,
                                "lastAlert": lastAlert, "history": history().map { ["at": $0.0, "odd": $0.1] as [String: Any] }]
        if let odd = odd, at > 0 { o["reading"] = ["roomName": roomName, "roomVerify": roomVerify, "odd": odd, "at": at] as [String: Any] }
        return o
    }
    static func importBackup(_ o: [String: Any], overwrite: Bool) {
        if overwrite {
            ["dorm_room_name", "dorm_room_verify", "dorm_odd", "dorm_at", "dorm_history", "dorm_last_alert", "dorm_enabled", "dorm_interval", "dorm_threshold"].forEach { d.removeObject(forKey: $0) }
        }
        if let v = o["roomName"] as? String { d.set(v, forKey: "dorm_room_name") }
        if let v = o["roomVerify"] as? String { d.set(v, forKey: "dorm_room_verify") }
        if let v = o["enabled"] as? Bool { d.set(v, forKey: "dorm_enabled") }
        if let v = o["intervalHours"] as? Int { d.set(min(max(v, 1), 24), forKey: "dorm_interval") }
        if let v = o["threshold"] as? Double { d.set(v, forKey: "dorm_threshold") }
        if let v = o["lastAlert"] as? Double { d.set(v, forKey: "dorm_last_alert") }
        if let r = o["reading"] as? [String: Any], let odd = r["odd"] as? Double {
            d.set(odd, forKey: "dorm_odd"); d.set((r["at"] as? Double) ?? 0, forKey: "dorm_at")
        }
        if let h = o["history"] as? [[String: Any]] {
            let arr = h.compactMap { x -> [String: Any]? in
                guard let at = x["at"] as? Double, let odd = x["odd"] as? Double else { return nil }
                return ["at": at, "odd": odd]
            }
            d.set(arr, forKey: "dorm_history")
        }
    }
}

enum DormPowerMathIOS {
    static func averageDaily(_ r: DormReading, _ history: [(Double, Double)]) -> Double? {
        let sorted = history.sorted { $0.0 < $1.0 }
        guard sorted.count >= 2, let a = sorted.first, let b = sorted.last else { return nil }
        let hours = (b.0 - a.0) / 3600
        let used = a.1 - b.1
        guard hours >= 1, used > 0 else { return nil }
        return used / (hours / 24)
    }
    static func remainingHours(_ odd: Double, _ avg: Double?) -> Double? {
        guard let avg = avg, avg > 0 else { return nil }
        return odd / (avg / 24)
    }
    static func nextMorning(_ now: Double) -> Double {
        let cal = Calendar.current
        let date = Date(timeIntervalSince1970: now)
        let day = cal.startOfDay(for: date)
        var target = day.addingTimeInterval(8 * 3600)
        if target.timeIntervalSince1970 <= now { target = target.addingTimeInterval(86400) }
        return target.timeIntervalSince1970
    }
    static func forecast(_ now: Double, _ odd: Double, _ avg: Double?) -> Double? {
        guard let h = remainingHours(odd, avg) else { return nil }
        return now + h * 3600
    }
    static func dateText(_ ts: Double?) -> String {
        guard let ts = ts else { return "数据不足" }
        let f = DateFormatter(); f.locale = Locale(identifier: "zh_CN"); f.dateFormat = "MM月dd日 HH:mm"
        return f.string(from: Date(timeIntervalSince1970: ts))
    }
    static func durationText(_ hours: Double?) -> String {
        guard let h = hours else { return "数据不足" }
        let hh = max(0, h)
        if hh >= 24 { return "\(Int(hh / 24))天\(Int(hh.truncatingRemainder(dividingBy: 24)))小时" }
        return "\(Int(hh))小时\(Int((hh - floor(hh)) * 60))分钟"
    }
    static func alert(_ r: DormReading, _ avg: Double?, threshold: Double, now: Double) -> String? {
        let target = nextMorning(now)
        let hours = (target - now) / 3600
        let need = (avg ?? 0) * (hours / 24) * 1.2
        guard r.odd <= max(threshold, need) else { return nil }
        let price = r.odd * 0.533
        let forecast = dateText(self.forecast(now, r.odd, avg))
        let needText = need > 0 ? String(format: "撑到次日08:00约需 %.1f 度", need) : "请留意夜间用电"
        return String(format: "剩余 %.1f 度（约 ¥%.2f），预计 %@ 用完；%@。学校每日 00:00–00:30 为结算时段，请尽快充值，避免夜间断电。", r.odd, price, forecast, needText)
    }
}

enum DormPowerIOS {
    private static var running = false
    static func requestNotificationPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }
    static func runIfDue(force: Bool = false, completion: ((Bool) -> Void)? = nil) {
        if running { completion?(false); return }
        guard DormPowerStoreIOS.enabled else { completion?(false); return }
        guard !DormPowerStoreIOS.roomVerify.isEmpty else { completion?(false); return }
        let last = DormPowerStoreIOS.at
        if !force && last > 0 && Date().timeIntervalSince1970 - last < Double(DormPowerStoreIOS.intervalHours) * 3600 {
            completion?(false); return
        }
        running = true
        DormPowerAPI.shared.fetchReading(roomName: DormPowerStoreIOS.roomName, roomVerify: DormPowerStoreIOS.roomVerify) { result in
            running = false
            if case .success(let r) = result {
                DormPowerStoreIOS.record(r)
                let avg = DormPowerMathIOS.averageDaily(r, DormPowerStoreIOS.history())
                let now = Date().timeIntervalSince1970
                if let msg = DormPowerMathIOS.alert(r, avg, threshold: DormPowerStoreIOS.threshold, now: now),
                   now - DormPowerStoreIOS.lastAlert > 6 * 3600 {
                    UserDefaults.standard.set(now, forKey: "dorm_last_alert")
                    let content = UNMutableNotificationContent()
                    content.title = "宿舍电量不足"
                    content.body = msg
                    content.sound = .default
                    let req = UNNotificationRequest(identifier: "dorm-power-alert", content: content, trigger: nil)
                    UNUserNotificationCenter.current().add(req)
                }
                completion?(true)
            } else {
                completion?(false)
            }
        }
    }
}
