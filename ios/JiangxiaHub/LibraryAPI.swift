import Foundation
import Security

struct LibSession: Codable, Equatable {
    var token: String; var cookie: String; var accNo: String; var name: String; var logonName: String
}
struct LibRoom: Identifiable, Equatable {
    let id: Int64; let name: String; let path: String; let total: Int; let remain: Int
}
struct LibTimeRange: Equatable { let start: String; let end: String }
struct LibOccupied: Equatable { let start: String; let end: String; let status: Int }
struct LibRule: Equatable { let minMinutes: Int; let maxMinutes: Int; let interval: Int }
struct LibSeat: Identifiable, Equatable {
    let devId: Int64
    var id: Int64 { devId }
    let devName: String; let labName: String; let roomName: String
    let openStart: String; let openEnd: String; let openTimes: [LibTimeRange]
    let rule: LibRule; let occupied: [LibOccupied]; let devProp: Int
}
struct LibException: LocalizedError {
    let message: String; let code: Int?
    var errorDescription: String? { message }
}

enum LibTime {
    static func parseClock(_ value: String) -> Int? {
        let parts = value.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: ":")
        guard parts.count >= 2, let h = Int(parts[0]), let m = Int(parts[1]), (0..<24).contains(h), (0..<60).contains(m) else { return nil }
        return h * 60 + m
    }
    static func formatClock(_ minutes: Int) -> String { String(format: "%02d:%02d", minutes / 60, minutes % 60) }
    static func parseDateTime(_ value: String) -> Date? {
        let text = value.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "/", with: "-")
        for pattern in ["yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm"] {
            let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .current; f.dateFormat = pattern
            if let d = f.date(from: text) { return d }
        }
        return nil
    }
    static func overlap(_ aStart: Int, _ aEnd: Int, _ bStart: Int, _ bEnd: Int) -> Bool { aStart < bEnd && aEnd > bStart }
}

enum LibraryAPI {
    private static let base = "http://zwyd.hbpu.edu.cn/ic-web"
    private static let staticToken = "ad338b8180c549099d855002f3a78e16"
    private static let ua = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    private static func enc(_ s: String) -> String {
        var cs = CharacterSet.urlQueryAllowed; cs.remove(charactersIn: "&+=?%")
        return s.addingPercentEncoding(withAllowedCharacters: cs) ?? s
    }
    private static func query(_ q: [(String, String)]) -> String { q.map { "\(enc($0.0))=\(enc($0.1))" }.joined(separator: "&") }
    private static func request(_ method: String, _ path: String, _ params: [(String, String)] = [], body: [String: Any]? = nil, session: LibSession?, useStatic: Bool = false) throws -> [String: Any] {
        let urlText = base + path + (params.isEmpty ? "" : "?" + query(params))
        guard let url = URL(string: urlText) else { throw LibException(message: "地址无效", code: nil) }
        var req = URLRequest(url: url); req.httpMethod = method; req.timeoutInterval = 25
        let token = (session?.token ?? "").isEmpty ? (useStatic ? staticToken : "") : (session?.token ?? "")
        let headers: [String: String] = [
            "token": token, "lan": "1", "Accept": "application/json, text/plain, */*",
            "Origin": "http://zwyd.hbpu.edu.cn", "Referer": "http://zwyd.hbpu.edu.cn/", "User-Agent": ua
        ]
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        if let c = session?.cookie, !c.isEmpty { req.setValue(c, forHTTPHeaderField: "Cookie") }
        if let body = body {
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
            req.setValue("application/json;charset=UTF-8", forHTTPHeaderField: "Content-Type")
        }
        let sem = DispatchSemaphore(value: 0); var status = 0, text = ""; var error: Error?
        URLSession.shared.dataTask(with: req) { data, response, err in
            status = (response as? HTTPURLResponse)?.statusCode ?? 0
            text = data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
            error = err; sem.signal()
        }.resume()
        sem.wait()
        if let error = error { throw LibException(message: "网络异常：\(error.localizedDescription)", code: nil) }
        guard let json = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] else {
            throw LibException(message: "图书馆系统返回异常（HTTP \(status)）", code: nil)
        }
        let code = (json["code"] as? NSNumber)?.intValue ?? Int("\(json["code"] ?? "")") ?? -1
        if code != 0 {
            let msg = ((json["message"] as? String) ?? "").isEmpty ? "图书馆系统请求失败（\(code)）" : (json["message"] as? String)!
            throw LibException(message: msg, code: code)
        }
        return json
    }
    static func seatMenu(_ session: LibSession?, useStatic: Bool = false) throws -> [String: Any] {
        try request("GET", "/seatMenu", session: session, useStatic: useStatic)
    }
    static func area(_ session: LibSession, roomId: Int64, date: String) throws -> [String: Any] {
        try request("GET", "/reserve/areaInfo", [("roomIds", "\(roomId)"), ("resvDates", date), ("sysKind", "8")], session: session)
    }
    static func seatDetail(_ session: LibSession, devId: Int64, date: String) throws -> [String: Any] {
        try request("GET", "/reserve/areaInfo", [("devIds", "\(devId)"), ("resvDates", date), ("sysKind", "8")], session: session)
    }
    static func userInfo(_ cookie: String) throws -> [String: Any] {
        try request("GET", "/auth/userInfo", session: LibSession(token: "", cookie: cookie, accNo: "", name: "", logonName: ""))
    }
    static func reserve(_ session: LibSession, devId: Int64, date: String, start: String, end: String) throws -> String {
        let body: [String: Any] = ["sysKind": 8, "appAccNo": session.accNo, "memberKind": 1,
                                  "resvMember": [session.accNo], "resvBeginTime": "\(date) \(start):00",
                                  "resvEndTime": "\(date) \(end):00", "testName": "", "captcha": "",
                                  "resvProperty": 0, "resvDev": [NSNumber(value: devId)], "memo": ""]
        let json = try request("POST", "/reserve", body: body, session: session)
        let msg = (json["message"] as? String) ?? ""
        return msg.isEmpty ? "预约成功" : msg
    }
}

enum LibParser {
    private static func text(_ o: [String: Any], _ key: String) -> String {
        guard let v = o[key], !(v is NSNull) else { return "" }
        if let s = v as? String { return s.trimmingCharacters(in: .whitespacesAndNewlines) }
        if let n = v as? NSNumber { return n.stringValue }
        return ""
    }
    private static func intValue(_ v: Any?) -> Int {
        if let n = v as? NSNumber { return n.intValue }
        if let s = v as? String { return Int(s) ?? 0 }
        return 0
    }
    private static func int64Value(_ v: Any?) -> Int64 {
        if let n = v as? NSNumber { return n.int64Value }
        if let s = v as? String { return Int64(s) ?? 0 }
        return 0
    }
    static func parseUserInfo(_ raw: String, cookie: String) -> LibSession? {
        guard let obj = (try? JSONSerialization.jsonObject(with: Data(raw.utf8))) as? [String: Any] else { return nil }
        let d = (obj["data"] as? [String: Any]) ?? obj
        return LibSession(token: text(d, "token"), cookie: cookie, accNo: text(d, "accNo").isEmpty ? text(d, "accno") : text(d, "accNo"),
                          name: text(d, "trueName").isEmpty ? text(d, "name") : text(d, "trueName"),
                          logonName: text(d, "logonName").isEmpty ? text(d, "loginName") : text(d, "logonName"))
    }
    static func parseUserInfoResponse(_ session: LibSession, _ envelope: [String: Any]) -> LibSession {
        guard let d = envelope["data"] as? [String: Any] else { return session }
        return LibSession(token: text(d, "token").isEmpty ? session.token : text(d, "token"), cookie: session.cookie,
                          accNo: text(d, "accNo").isEmpty ? session.accNo : text(d, "accNo"),
                          name: text(d, "trueName").isEmpty ? session.name : text(d, "trueName"),
                          logonName: text(d, "logonName").isEmpty ? session.logonName : text(d, "logonName"))
    }
    private static func walkRooms(_ node: [String: Any], _ parents: [String], _ out: inout [LibRoom]) {
        let name = text(node, "name").isEmpty ? "未命名" : text(node, "name")
        let children = node["children"] as? [[String: Any]] ?? []
        let total = intValue(node["totalCount"])
        if !children.isEmpty {
            for c in children { walkRooms(c, parents + [name], &out) }
        } else if total > 0 {
            var id = int64Value(node["id"]); if id == 0 { id = int64Value(node["kindId"]) }
            if id != 0 { out.append(LibRoom(id: id, name: name, path: (parents + [name]).joined(separator: " / "), total: total, remain: intValue(node["remainCount"]))) }
        }
    }
    static func parseRooms(_ envelope: [String: Any]) -> [LibRoom] {
        var out: [LibRoom] = []
        if let arr = envelope["data"] as? [[String: Any]] { for n in arr { walkRooms(n, [], &out) } }
        else if let obj = envelope["data"] as? [String: Any] { walkRooms(obj, [], &out) }
        return out
    }
    private static func parseRule(_ o: [String: Any]?) -> LibRule {
        guard let o = o else { return LibRule(minMinutes: 30, maxMinutes: 240, interval: 30) }
        let minV = intValue(o["minResvTime"]); let maxV = intValue(o["maxResvTime"]); let iv = intValue(o["timeInterval"])
        return LibRule(minMinutes: minV > 0 ? minV : 30, maxMinutes: maxV > 0 ? maxV : 240, interval: iv > 0 ? iv : 30)
    }
    private static func parseSeat(_ o: [String: Any]) -> LibSeat? {
        var id = int64Value(o["devId"]); if id == 0 { id = int64Value(o["id"]) }
        if id == 0 { return nil }
        var times: [LibTimeRange] = []
        if let arr = o["openTimes"] as? [[String: Any]] {
            for x in arr {
                let s = text(x, "openStartTime").isEmpty ? text(x, "startTime") : text(x, "openStartTime")
                let e = text(x, "openEndTime").isEmpty ? text(x, "endTime") : text(x, "openEndTime")
                if !s.isEmpty && !e.isEmpty { times.append(LibTimeRange(start: s, end: e)) }
            }
        }
        var occ: [LibOccupied] = []
        if let arr = o["resvInfo"] as? [[String: Any]] {
            for x in arr {
                let s = text(x, "startTime"); let e = text(x, "endTime")
                if !s.isEmpty && !e.isEmpty { occ.append(LibOccupied(start: s, end: e, status: intValue(x["resvStatus"]))) }
            }
        }
        let openStart = text(o, "openStart").isEmpty ? (times.first?.start ?? "07:00") : text(o, "openStart")
        let openEnd = text(o, "openEnd").isEmpty ? (times.last?.end ?? "22:00") : text(o, "openEnd")
        return LibSeat(devId: id, devName: text(o, "devName").isEmpty ? "座位 \(id)" : text(o, "devName"),
                       labName: text(o, "labName").isEmpty ? text(o, "lab") : text(o, "labName"),
                       roomName: text(o, "roomName").isEmpty ? text(o, "room") : text(o, "roomName"),
                       openStart: openStart, openEnd: openEnd, openTimes: times,
                       rule: parseRule(o["resvRule"] as? [String: Any]), occupied: occ, devProp: intValue(o["devProp"]))
    }
    static func parseSeats(_ envelope: [String: Any]) -> [LibSeat] {
        var arr: [[String: Any]] = []
        if let a = envelope["data"] as? [[String: Any]] { arr = a }
        else if let o = envelope["data"] as? [String: Any] {
            arr = (o["items"] as? [[String: Any]]) ?? (o["data"] as? [[String: Any]]) ?? []
        }
        return arr.compactMap { parseSeat($0) }
    }
    static func parseSeatDetail(_ envelope: [String: Any]) -> LibSeat? { parseSeats(envelope).first }
}

enum LibraryStore {
    private static let service = "edu.hbpu.hub.lib"
    private static let account = "session"
    private static let fallbackKey = "lib.session.fallback"
    static func saveSession(_ s: LibSession) -> Bool {
        guard let data = try? JSONEncoder().encode(s) else { return false }
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
        SecItemDelete(base as CFDictionary)
        var add = base; add[kSecValueData as String] = data; add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        if SecItemAdd(add as CFDictionary, nil) == errSecSuccess { UserDefaults.standard.removeObject(forKey: fallbackKey); return true }
        UserDefaults.standard.set(data, forKey: fallbackKey); return true
    }
    static func loadSession() -> LibSession? {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                    kSecAttrAccount as String: account, kSecReturnData as String: true, kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess, let data = out as? Data,
           let s = try? JSONDecoder().decode(LibSession.self, from: data) { return s }
        if let data = UserDefaults.standard.data(forKey: fallbackKey), let s = try? JSONDecoder().decode(LibSession.self, from: data) { return s }
        return nil
    }
    static func clearSession() {
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
        SecItemDelete(base as CFDictionary); UserDefaults.standard.removeObject(forKey: fallbackKey)
    }
}
