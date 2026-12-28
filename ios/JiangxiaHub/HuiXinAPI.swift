import Foundation
import Security

struct HxSession: Codable, Equatable {
    let accessToken: String
    let tokenType: String
    let refreshToken: String
    let sno: String
    let name: String
    let expiresAt: Int
    let username: String
}
struct HxRoom: Codable, Equatable {
    let feeitemid: String
    let campusId: String
    let campusName: String
    let buildingId: String
    let buildingName: String
    let roomId: String
    let roomName: String
    let pricePerKwh: Double
    let sno: String
}
struct HxOption: Identifiable, Equatable {
    let name: String
    let value: String
    var id: String { value }
}
struct HxReading: Codable, Equatable {
    let surplusKwh: Double
    let totalKwh: Double?
    let balanceRmb: Double
    let roomLabel: String
    let campusLabel: String
    let buildingLabel: String
    let roomLabelRaw: String
    let timestamp: Int
}
struct HxQueryResult { let reading: HxReading; let session: HxSession }
struct HxSelectResult { let options: [HxOption]; let session: HxSession }
struct HxException: LocalizedError {
    let message: String
    let sessionExpired: Bool
    var errorDescription: String? { message }
}

enum HuiXinParser {
    struct SceneEntry { let id: String; let label: String }
    static func parseSceneInfo(_ raw: String) -> [String: SceneEntry] {
        var out: [String: SceneEntry] = [:]
        for part in raw.split(separator: ";") {
            let seg = String(part).trimmingCharacters(in: .whitespacesAndNewlines)
            guard let colon = seg.firstIndex(of: ":") else { continue }
            let key = String(seg[..<colon]).trimmingCharacters(in: .whitespacesAndNewlines)
            let val = String(seg[seg.index(after: colon)...])
            let id = val.components(separatedBy: "#$#").first?.trimmingCharacters(in: .whitespacesAndNewlines) ?? val
            let label = val.contains("#$#") ? val.components(separatedBy: "#$#").last!.trimmingCharacters(in: .whitespacesAndNewlines) : id
            if !key.isEmpty && !id.isEmpty { out[key] = SceneEntry(id: id, label: label) }
        }
        return out
    }
    static func parsePrice(_ remark: String, fallback: Double = 0.55) -> Double {
        let patterns = ["([0-9]+(?:\\.[0-9]+)?)\\s*元\\s*/\\s*度", "([0-9]+(?:\\.[0-9]+)?)\\s*元/度"]
        for p in patterns {
            if let re = try? NSRegularExpression(pattern: p),
               let m = re.firstMatch(in: remark, range: NSRange(remark.startIndex..., in: remark)),
               let r = Range(m.range(at: 1), in: remark), let v = Double(remark[r]), v > 0 { return v }
        }
        return fallback
    }
    static func optDouble(_ v: Any?) -> Double? {
        if let n = v as? NSNumber { return n.doubleValue }
        guard let s = v as? String else { return nil }
        let cleaned = s.replacingOccurrences(of: ",", with: "")
        guard let re = try? NSRegularExpression(pattern: "-?[0-9]+(?:\\.[0-9]+)?"),
              let m = re.firstMatch(in: cleaned, range: NSRange(cleaned.startIndex..., in: cleaned)),
              let r = Range(m.range, in: cleaned) else { return nil }
        return Double(cleaned[r])
    }
    static func parseOptions(_ j: [String: Any]) -> [HxOption] {
        var arr: [[String: Any]] = []
        if let map = j["map"] as? [String: Any] {
            if let d = map["data"] as? [[String: Any]] { arr = d }
            else if let d = map["data"] as? [String: Any] {
                arr = (d["list"] as? [[String: Any]]) ?? (d["data"] as? [[String: Any]]) ?? []
            }
        } else if let d = j["data"] as? [[String: Any]] { arr = d }
        var out: [HxOption] = []
        for o in arr {
            let name = (o["name"] as? String) ?? (o["label"] as? String) ?? ""
            let value: String
            if let v = o["value"] as? String { value = v }
            else if let v = o["value"] as? NSNumber { value = v.stringValue }
            else { value = "" }
            if !name.isEmpty && !value.isEmpty { out.append(HxOption(name: name, value: value)) }
        }
        return out
    }
    static func parseReading(_ j: [String: Any], room: HxRoom, now: Int = Int(Date().timeIntervalSince1970 * 1000)) throws -> HxReading {
        guard let map = j["map"] as? [String: Any] else {
            throw HxException(message: "电费响应缺少 map", sessionExpired: false)
        }
        let show = map["showData"] as? [String: Any] ?? [:]
        guard let surplus = optDouble(show["当前剩余电量"] ?? map["surplusCharge"]) else {
            throw HxException(message: "响应缺少剩余电量", sessionExpired: false)
        }
        let total = optDouble(show["电表总用电量"] ?? map["totalCharge"])
        let info = map["data"] as? [String: Any] ?? [:]
        let campus = ((info["campus"] as? String) ?? "").isEmpty ? room.campusName : (info["campus"] as! String)
        let building = ((info["building"] as? String) ?? "").isEmpty ? room.buildingName : (info["building"] as! String)
        let roomRaw = ((info["room"] as? String) ?? "").isEmpty ? room.roomName : (info["room"] as! String)
        let label = [building, roomRaw].filter { !$0.isEmpty }.joined(separator: " ")
        return HxReading(surplusKwh: surplus, totalKwh: total, balanceRmb: surplus * room.pricePerKwh,
                         roomLabel: label.isEmpty ? room.roomName : label, campusLabel: campus,
                         buildingLabel: building, roomLabelRaw: roomRaw, timestamp: now)
    }
}

enum HuiXinStore {
    private static let keychainService = "edu.hbpu.hub.hx"
    private static let keychainAccount = "session"
    private static let fallbackKey = "hx.session.fallback"

    static func saveSession(_ s: HxSession) -> Bool {
        guard let data = try? JSONEncoder().encode(s) else { return false }
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                   kSecAttrService as String: keychainService,
                                   kSecAttrAccount as String: keychainAccount]
        SecItemDelete(base as CFDictionary)
        var add = base
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        if SecItemAdd(add as CFDictionary, nil) == errSecSuccess {
            UserDefaults.standard.removeObject(forKey: fallbackKey)
            return true
        }
        UserDefaults.standard.set(data, forKey: fallbackKey)
        return true
    }
    static func loadSession() -> HxSession? {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                    kSecAttrService as String: keychainService,
                                    kSecAttrAccount as String: keychainAccount,
                                    kSecReturnData as String: true,
                                    kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
           let data = out as? Data, let s = try? JSONDecoder().decode(HxSession.self, from: data) { return s }
        if let data = UserDefaults.standard.data(forKey: fallbackKey),
           let s = try? JSONDecoder().decode(HxSession.self, from: data) { return s }
        return nil
    }
    static func clearSession() {
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                   kSecAttrService as String: keychainService,
                                   kSecAttrAccount as String: keychainAccount]
        SecItemDelete(base as CFDictionary)
        UserDefaults.standard.removeObject(forKey: fallbackKey)
    }
    static func saveRoom(_ room: HxRoom) {
        if let data = try? JSONEncoder().encode(room) { UserDefaults.standard.set(data, forKey: "hx.room") }
    }
    static func loadRoom(sno: String) -> HxRoom? {
        guard let data = UserDefaults.standard.data(forKey: "hx.room"),
              let r = try? JSONDecoder().decode(HxRoom.self, from: data), r.sno == sno else { return nil }
        return r
    }
    static func alertEnabled(sno: String) -> Bool { UserDefaults.standard.bool(forKey: "hx.alert.enabled.\(sno)") }
    static func alertThreshold(sno: String) -> Double {
        let v = UserDefaults.standard.object(forKey: "hx.alert.threshold.\(sno)") as? Double
        return v ?? 10.0
    }
    static func saveAlert(sno: String, enabled: Bool, threshold: Double) {
        UserDefaults.standard.set(enabled, forKey: "hx.alert.enabled.\(sno)")
        UserDefaults.standard.set(threshold, forKey: "hx.alert.threshold.\(sno)")
    }
    static func lastAlertAt(sno: String) -> Int { UserDefaults.standard.integer(forKey: "hx.alert.at.\(sno)") }
    static func markAlert(sno: String) { UserDefaults.standard.set(Int(Date().timeIntervalSince1970 * 1000), forKey: "hx.alert.at.\(sno)") }
    static func history(sno: String) -> [HxReading] {
        guard let data = UserDefaults.standard.data(forKey: "hx.history.\(sno)"),
              let arr = try? JSONDecoder().decode([HxReading].self, from: data) else { return [] }
        return arr.sorted { $0.timestamp > $1.timestamp }
    }
    @discardableResult
    static func appendHistory(sno: String, reading: HxReading, max: Int = 30) -> [HxReading] {
        var arr = history(sno: sno)
        arr.insert(reading, at: 0)
        if arr.count > max { arr = Array(arr.prefix(max)) }
        if let data = try? JSONEncoder().encode(arr) { UserDefaults.standard.set(data, forKey: "hx.history.\(sno)") }
        return arr
    }
    static func replaceHistory(sno: String, readings: [HxReading], max: Int = 30) {
        let arr = Array(readings.prefix(max))
        if let data = try? JSONEncoder().encode(arr) { UserDefaults.standard.set(data, forKey: "hx.history.\(sno)") }
    }
}

enum HuiXinAPI {
    private static let base = "https://ecard.hbpu.edu.cn"
    private static let loginPath = "/berserker-auth/oauth/token"
    private static let third = "/charge/feeitem/getThirdData"
    private static let single = "/charge/feeitem/singleFeeitem"
    private static let loginBasic = "Basic bW9iaWxlX3NlcnZpY2VfcGxhdGZvcm06bW9iaWxlX3NlcnZpY2VfcGxhdGZvcm1fc2VjcmV0"
    private static let queryBasic = "Basic Y2hhcmdlOmNoYXJnZV9zZWNyZXQ="
    private static let feeitem = "221"
    private static let ua = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"

    private struct Resp { let code: Int; let text: String; let json: [String: Any]? }
    private static func enc(_ s: String) -> String {
        var cs = CharacterSet.urlQueryAllowed
        cs.remove(charactersIn: "&+=?%")
        return s.addingPercentEncoding(withAllowedCharacters: cs) ?? s
    }
    private static func encodeForm(_ f: [String: String]) -> String {
        f.map { "\(enc($0.key))=\(enc($0.value))" }.joined(separator: "&")
    }
    private static func call(_ urlString: String, method: String, form: [String: String]?, headers: [String: String]) throws -> Resp {
        guard let url = URL(string: urlString) else { throw HxException(message: "地址无效", sessionExpired: false) }
        var req = URLRequest(url: url)
        req.httpMethod = method; req.timeoutInterval = 30
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        if let form = form {
            req.httpBody = Data(encodeForm(form).utf8)
            req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        }
        let sem = DispatchSemaphore(value: 0)
        var status = 0, text = ""; var error: Error?
        URLSession.shared.dataTask(with: req) { data, response, err in
            status = (response as? HTTPURLResponse)?.statusCode ?? 0
            text = data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
            error = err
            sem.signal()
        }.resume()
        sem.wait()
        if let error = error { throw HxException(message: "网络异常：\(error.localizedDescription)", sessionExpired: false) }
        let json = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any]
        return Resp(code: status, text: text, json: json)
    }
    private static func message(_ r: Resp) -> String {
        let msg = (r.json?["message"] as? String) ?? (r.json?["msg"] as? String) ?? ""
        return msg.isEmpty ? "请求失败（HTTP \(r.code)）" : msg
    }
    private static func isAuthError(_ r: Resp) -> Bool {
        if r.code == 401 || r.code == 403 { return true }
        guard let j = r.json else { return false }
        let code = "\(j["code"] ?? "")"
        let msg = ((j["message"] as? String) ?? "") + ((j["msg"] as? String) ?? "")
        return code == "401" || msg.contains("登录") || msg.lowercased().contains("token") || msg.contains("令牌") || msg.contains("其他设备")
    }
    private static func loginHeaders() -> [String: String] {
        ["Authorization": loginBasic, "User-Agent": ua]
    }
    private static func chargeHeaders(_ s: HxSession) -> [String: String] {
        ["Authorization": queryBasic, "synjones-auth": "\(s.tokenType) \(s.accessToken)",
         "Origin": base, "Referer": base + "/charge-app/", "User-Agent": ua]
    }
    static func login(username: String, password: String) throws -> HxSession {
        let user = username.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !user.isEmpty, !password.isEmpty else { throw HxException(message: "请输入学号和慧新易校密码", sessionExpired: false) }
        let body = ["username": user, "password": password, "grant_type": "password", "scope": "all",
                    "loginFrom": "app", "logintype": "sno", "synAccessSource": "app"]
        let r = try call(base + loginPath, method: "POST", form: body, headers: loginHeaders())
        guard let j = r.json, let token = j["access_token"] as? String, !token.isEmpty else {
            throw HxException(message: message(r), sessionExpired: false)
        }
        let expires = (j["expires_in"] as? NSNumber)?.intValue ?? Int((j["expires_in"] as? String) ?? "") ?? 864000
        let sno = (j["sno"] as? String) ?? (j["sno"] as? NSNumber)?.stringValue ?? user
        return HxSession(accessToken: token, tokenType: (j["token_type"] as? String) ?? "bearer",
                         refreshToken: (j["refresh_token"] as? String) ?? "",
                         sno: sno, name: (j["name"] as? String) ?? "",
                         expiresAt: Int(Date().timeIntervalSince1970 * 1000) + expires * 1000, username: user)
    }
    static func refresh(_ s: HxSession) -> HxSession? {
        guard !s.refreshToken.isEmpty else { return nil }
        let body = ["refresh_token": s.refreshToken, "grant_type": "refresh_token", "scope": "all",
                    "loginFrom": "app", "logintype": "sno", "synAccessSource": "app"]
        guard let r = try? call(base + loginPath, method: "POST", form: body, headers: loginHeaders()),
              let j = r.json, let token = j["access_token"] as? String, !token.isEmpty else { return nil }
        let expires = (j["expires_in"] as? NSNumber)?.intValue ?? Int((j["expires_in"] as? String) ?? "") ?? 864000
        return HxSession(accessToken: token, tokenType: (j["token_type"] as? String) ?? s.tokenType,
                         refreshToken: (j["refresh_token"] as? String) ?? s.refreshToken,
                         sno: s.sno, name: s.name,
                         expiresAt: Int(Date().timeIntervalSince1970 * 1000) + expires * 1000, username: s.username)
    }
    private static func authCall(_ session: HxSession, path: String, form: [String: String], method: String = "POST") throws -> (Resp, HxSession) {
        var cur = session
        if cur.expiresAt - Int(Date().timeIntervalSince1970 * 1000) < 60000 {
            guard let ns = refresh(cur) else { throw HxException(message: "登录已失效，请重新登录", sessionExpired: true) }
            cur = ns
        }
        var r = try call(base + path, method: method, form: method == "GET" ? nil : form, headers: chargeHeaders(cur))
        if isAuthError(r) {
            guard let ns = refresh(cur) else { throw HxException(message: "登录已失效，请重新登录", sessionExpired: true) }
            cur = ns
            r = try call(base + path, method: method, form: method == "GET" ? nil : form, headers: chargeHeaders(cur))
        }
        if isAuthError(r) { throw HxException(message: "登录已失效，请重新登录", sessionExpired: true) }
        return (r, cur)
    }
    private static func codeOk(_ r: Resp) -> Bool {
        if let c = r.json?["code"] { return ["200", "0", "0000"].contains("\(c)") }
        return (200...299).contains(r.code)
    }
    static func discoverRoom(_ s: HxSession) throws -> (HxRoom?, HxSession) {
        let r = try call(base + single + "?feeitemid=\(feeitem)", method: "GET", form: nil, headers: chargeHeaders(s))
        if isAuthError(r) {
            guard let ns = refresh(s) else { throw HxException(message: "登录已失效，请重新登录", sessionExpired: true) }
            return try discoverRoom(ns)
        }
        guard let j = r.json else { return (nil, s) }
        let scene = (j["sceneinfo"] as? String) ?? ((j["data"] as? [String: Any])?["sceneinfo"] as? String) ?? ""
        let entries = HuiXinParser.parseSceneInfo(scene)
        guard let campus = entries["campus"], let building = entries["building"], let room = entries["room"] else { return (nil, s) }
        let remark = ((j["feeitem"] as? [String: Any])?["remark"] as? String) ?? (j["remark"] as? String) ?? ""
        return (HxRoom(feeitemid: feeitem, campusId: campus.id, campusName: campus.label,
                       buildingId: building.id, buildingName: building.label, roomId: room.id,
                       roomName: room.label, pricePerKwh: HuiXinParser.parsePrice(remark), sno: s.sno), s)
    }
    static func select(_ s: HxSession, level: Int, campus: String? = nil, building: String? = nil) throws -> HxSelectResult {
        func attempt(_ fields: [String: String]) throws -> (Resp, HxSession) {
            var f = ["feeitemid": feeitem, "type": "select", "level": "\(level)"]
            f.merge(fields) { _, new in new }
            return try authCall(s, path: third, form: f)
        }
        var fields: [String: String] = [:]
        if let campus = campus { fields["campus"] = campus }
        if let building = building { fields["building"] = building }
        var (r, ns) = try attempt(fields)
        var opts = codeOk(r) ? HuiXinParser.parseOptions(r.json ?? [:]) : []
        if opts.isEmpty && (campus != nil || building != nil) {
            var alt: [String: String] = [:]
            if let campus = campus { alt["xiaoqu_id"] = campus }
            if let building = building { alt["loudong_id"] = building }
            let second = try attempt(alt)
            if codeOk(second.0) {
                let o = HuiXinParser.parseOptions(second.0.json ?? [:])
                if !o.isEmpty { opts = o; ns = second.1 }
            }
        }
        if opts.isEmpty && !codeOk(r) { throw HxException(message: message(r), sessionExpired: false) }
        return HxSelectResult(options: opts, session: ns)
    }
    static func query(_ s: HxSession, room: HxRoom) throws -> HxQueryResult {
        let f = ["feeitemid": room.feeitemid, "type": "IEC", "level": "3",
                 "campus": room.campusId, "building": room.buildingId, "room": room.roomId]
        let (r, ns) = try authCall(s, path: third, form: f)
        if !codeOk(r) {
            let msg = message(r)
            if msg.contains("其他设备") || msg.contains("登录") { throw HxException(message: "登录已失效，请重新登录", sessionExpired: true) }
            throw HxException(message: msg, sessionExpired: false)
        }
        let reading = try HuiXinParser.parseReading(r.json ?? [:], room: room)
        return HxQueryResult(reading: reading, session: ns)
    }
}
