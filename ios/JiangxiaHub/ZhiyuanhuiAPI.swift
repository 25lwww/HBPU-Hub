import Foundation
import Security

struct ZyhSession: Codable, Equatable {
    var authorization: String
    var userId: String
    var platformId: String
    var username: String
}

struct ZyhProfile {
    let name: String
    let nickname: String
    let mobile: String
    let region: String
    let hoursTotal: Double
    let hoursSystem: Double
    let hoursHistory: Double
    let training: Double
    let points: Double
    let ranking: String
}

struct ZyhActivity: Identifiable {
    let id: String
    let title: String
    let dept: String
    let address: String
    let startMillis: Double?
    let endMillis: Double?
    let hours: Double
    let status: String
}

struct ZyhRecord: Identifiable {
    let id: String
    let title: String
    let dept: String
    let hours: Double
    let dateMillis: Double?
}

struct ZyhSignState: Equatable {
    let operation: String
    let cardActivityId: String
    let signTime: String
}

struct ZyhPosition {
    let lat: Double
    let lng: Double
    let radius: Double
    let address: String
}

struct ZyhSignActivity {
    let id: String
    let title: String
    let status: Int
    let faceRequired: Bool
    let positions: [ZyhPosition]
    let startMillis: Double?
    let endMillis: Double?
    let address: String
}

struct ZyhApiError: LocalizedError {
    let message: String
    let sessionExpired: Bool
    var errorDescription: String? { message }
}

/// 志愿汇本地直连客户端；账号只保存在本机，不经过第三方服务器。
enum ZhiyuanhuiAPI {
    private static let mapi = "https://mapi.zyh365.com/ogapi/"
    private static let ogapi = "https://ogmapi.zyh365.com/api/"
    private static let h5 = "https://appapi.zyh365.com/common/api-public?app_id=h5"
    private static let accessKey = "92ae62f25d4d4ac8a58d58e2476a4e5b"
    private static let ua = "okhttp/3.12.0"

    private struct Resp {
        let status: Int
        let headers: [String: String]
        let json: [String: Any]?
    }

    private static let dateFormats = ["yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd", "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm", "yyyy/MM/dd", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"]

    // MARK: - 会话存储

    private static let keychainService = "edu.hbpu.hub.zyh"
    private static let keychainAccount = "session"
    private static let fallbackKey = "zyh.session.fallback"

    static func saveSession(_ s: ZyhSession) -> Bool {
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

    static func savedSession() -> ZyhSession? {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                    kSecAttrService as String: keychainService,
                                    kSecAttrAccount as String: keychainAccount,
                                    kSecReturnData as String: true,
                                    kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
           let data = out as? Data,
           let s = try? JSONDecoder().decode(ZyhSession.self, from: data) {
            return s
        }
        if let data = UserDefaults.standard.data(forKey: fallbackKey),
           let s = try? JSONDecoder().decode(ZyhSession.self, from: data) {
            return s
        }
        return nil
    }

    static func savedSignCode(userId: String) -> String {
        UserDefaults.standard.string(forKey: "zyh_sign_code_\(userId)") ?? ""
    }
    static func saveSignCode(userId: String, code: String) {
        if code.isEmpty { UserDefaults.standard.removeObject(forKey: "zyh_sign_code_\(userId)") }
        else { UserDefaults.standard.set(code, forKey: "zyh_sign_code_\(userId)") }
    }
    static func clearSignCode(userId: String) {
        UserDefaults.standard.removeObject(forKey: "zyh_sign_code_\(userId)")
    }

    static func clearSession() {
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                   kSecAttrService as String: keychainService,
                                   kSecAttrAccount as String: keychainAccount]
        SecItemDelete(base as CFDictionary)
        UserDefaults.standard.removeObject(forKey: fallbackKey)
    }

    // MARK: - 网络

    private static func enc(_ s: String) -> String {
        var cs = CharacterSet.urlQueryAllowed
        cs.remove(charactersIn: "&+=?%")
        return s.addingPercentEncoding(withAllowedCharacters: cs) ?? s
    }

    private static func form(_ fields: [String: String]) -> String {
        fields.map { "\(enc($0.key))=\(enc($0.value))" }.joined(separator: "&")
    }

    private static func post(_ urlString: String, fields: [String: String], headers: [String: String]) throws -> Resp {
        guard let url = URL(string: urlString) else { throw ZyhApiError(message: "接口地址无效", sessionExpired: false) }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 10
        req.httpBody = form(fields).data(using: .utf8)
        req.setValue("close", forHTTPHeaderField: "Connection")
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        let sem = DispatchSemaphore(value: 0)
        var result: Resp?
        var failure: Error?
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 10
        config.timeoutIntervalForResource = 15
        let session = URLSession(configuration: config)
        session.dataTask(with: req) { data, response, error in
            defer { sem.signal() }
            if let error = error { failure = error; return }
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            var hdr: [String: String] = [:]
            if let h = response as? HTTPURLResponse {
                for (k, v) in h.allHeaderFields {
                    if let ks = k as? String, let vs = v as? String { hdr[ks.lowercased()] = vs }
                }
            }
            let json = (data.flatMap { try? JSONSerialization.jsonObject(with: $0) } as? [String: Any])
            result = Resp(status: status, headers: hdr, json: json)
        }.resume()
        sem.wait()
        session.finishTasksAndInvalidate()
        if let failure = failure { throw ZyhApiError(message: "网络异常：\(failure.localizedDescription)", sessionExpired: false) }
        guard let r = result else { throw ZyhApiError(message: "网络无响应", sessionExpired: false) }
        return r
    }

    private static func authHeaders(_ s: ZyhSession, platform: String? = nil, tokenHeader: Bool = false) -> [String: String] {
        var h: [String: String] = ["User-Agent": ua, "Accept": "application/json",
                                  "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                                  "Authorization": s.authorization, "User-Id": s.userId,
                                  "Platform-Id": platform ?? s.platformId]
        if tokenHeader { h["token"] = s.authorization }
        return h
    }

    private static func str(_ v: Any?) -> String {
        guard let v = v, !(v is NSNull) else { return "" }
        if let s = v as? String { return s == "null" ? "" : s.trimmingCharacters(in: .whitespacesAndNewlines) }
        if let n = v as? NSNumber { return n.stringValue }
        return "\(v)"
    }
    private static func number(_ v: Any?) -> Double? {
        guard let v = v, !(v is NSNull) else { return nil }
        if let n = v as? NSNumber { return n.doubleValue }
        if let s = v as? String { return Double(s) }
        return nil
    }
    private static func first(_ o: [String: Any], _ keys: String...) -> String {
        for k in keys { let v = str(o[k]); if !v.isEmpty { return v } }
        return ""
    }
    private static func optDouble(_ o: [String: Any], _ keys: String...) -> Double {
        for k in keys { if let d = number(o[k]), d.isFinite { return d } }
        return 0
    }
    private static func parseDate(_ raw: Any?) -> Double? {
        guard let raw = raw, !(raw is NSNull) else { return nil }
        if let n = raw as? NSNumber {
            let v = n.doubleValue
            return v < 10_000_000_000 ? v * 1000 : v
        }
        if let s = raw as? String {
            let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
            if t.isEmpty { return nil }
            if let n = Double(t) { return n < 10_000_000_000 ? n * 1000 : n }
            let f = DateFormatter()
            f.locale = Locale(identifier: "en_US_POSIX")
            for pattern in dateFormats {
                f.dateFormat = pattern
                if let d = f.date(from: t) { return d.timeIntervalSince1970 * 1000 }
            }
        }
        return nil
    }
    private static func time(_ o: [String: Any], _ keys: String...) -> Double? {
        for k in keys { if let v = parseDate(o[k]) { return v } }
        return nil
    }
    private static func check(_ r: Resp) throws -> [String: Any] {
        guard let j = r.json else { throw ZyhApiError(message: "志愿汇响应无法解析", sessionExpired: false) }
        let code = str(j["errCode"] ?? j["code"])
        let msg = first(j, "message", "msg", "errMsg")
        if r.status == 401 || r.status == 403 || ["401", "E5000", "0602"].contains(code) {
            throw ZyhApiError(message: msg.isEmpty ? "登录态已失效，请重新登录" : msg, sessionExpired: true)
        }
        if !code.isEmpty && !["0000", "0", "200"].contains(code) {
            throw ZyhApiError(message: msg.isEmpty ? "请求失败（\(code)）" : msg, sessionExpired: false)
        }
        if let success = j["success"] as? Bool, !success {
            throw ZyhApiError(message: msg.isEmpty ? "请求失败" : msg, sessionExpired: false)
        }
        return j
    }
    private static func mapiPost(_ endpoint: String, _ fields: [String: String], session: ZyhSession? = nil) throws -> [String: Any] {
        var headers: [String: String] = ["User-Agent": ua, "Accept": "application/json",
                                         "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                                         "Origin": "https://m.zyh365.com", "Referer": "https://m.zyh365.com/",
                                         "Platform-Id": "3"]
        if let s = session { headers.merge(authHeaders(s)) { _, new in new } }
        return try check(post(mapi + endpoint, fields: fields, headers: headers))
    }
    private static func ogapiPost(_ api: String, _ fields: [String: String], session: ZyhSession, platform: String? = nil, tokenHeader: Bool = false) throws -> [String: Any] {
        var f = ["api": api, "apimode": "vmsapi"]
        f.merge(fields) { _, new in new }
        return try check(post(ogapi + api + ".do", fields: f, headers: authHeaders(session, platform: platform, tokenHeader: tokenHeader)))
    }
    private static func h5Post(_ api: String, _ fields: [String: String], session: ZyhSession) throws -> [String: Any] {
        var f = ["api": api, "apimode": "vmsapi"]
        f.merge(fields) { _, new in new }
        // 志愿汇已下线 appapi 的 common/api-public 入口，签到/签退改走 ogmapi 的 api/*.do。
        return try check(post(ogapi + api + ".do", fields: f, headers: authHeaders(session)))
    }
    private static func dataArray(_ j: [String: Any]) -> [[String: Any]] {
        if let a = j["data"] as? [[String: Any]] { return a }
        if let d = j["data"] as? [String: Any] {
            for k in ["list", "rows", "records", "items", "data"] {
                if let a = d[k] as? [[String: Any]] { return a }
            }
        }
        for k in ["list", "rows", "records", "items"] {
            if let a = j[k] as? [[String: Any]] { return a }
        }
        return []
    }
    private static func normalizeActivity(_ o: [String: Any]) -> ZyhActivity {
        let id = first(o, "id", "activityid", "activityId", "recruitid", "card_activityid", "cardActivityid")
        let title = first(o, "title", "activityName", "name", "activity_name")
        let dept = first(o, "deptname", "deptName", "departmentName", "department_name", "orgName")
        let address = first(o, "address", "actaddress", "position_name", "location", "actaddressname")
        let start = time(o, "actstarttime", "start_time", "startTime", "activity_start_time", "beginTime", "time", "activityTime", "date")
        let end = time(o, "finish_time", "finishTime", "activity_finish_time", "endTime", "actfinishtime", "finish_time_end")
        let hours = optDouble(o, "hours", "serviceHours", "hour", "creditduration")
        let status = first(o, "statusName", "status_text", "statusText", "status", "state")
        return ZyhActivity(id: id.isEmpty ? UUID().uuidString : id, title: title.isEmpty ? "未命名活动" : title,
                           dept: dept, address: address, startMillis: start, endMillis: end, hours: hours, status: status)
    }
    private static func normalizeRecord(_ o: [String: Any]) -> ZyhRecord {
        let id = first(o, "_id", "id", "activityid", "card_activityid", "cardActivityid")
        let title = first(o, "title", "activityName", "name", "activity_name")
        let dept = first(o, "deptName", "deptname", "departmentName")
        let hours = optDouble(o, "hours", "serviceHours", "hour")
        let date = time(o, "actstarttime", "startTime", "beginTime", "time", "activityTime", "createTime", "create_time", "date")
        return ZyhRecord(id: id.isEmpty ? UUID().uuidString : id, title: title.isEmpty ? "未命名活动" : title,
                         dept: dept, hours: hours, dateMillis: date)
    }

    // MARK: - 接口

    static func login(account: String, password: String) throws -> ZyhSession {
        let acc = account.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !acc.isEmpty, !password.isEmpty else { throw ZyhApiError(message: "请输入志愿汇账号和密码", sessionExpired: false) }
        let headers = ["User-Agent": ua, "Accept": "application/json",
                       "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                       "Origin": "https://m.zyh365.com", "Referer": "https://m.zyh365.com/", "Platform-Id": "3"]
        let r = try post(mapi + "userCenter/login.do",
                         fields: ["AccessKeyId": accessKey, "username": acc, "password": password],
                         headers: headers)
        let at = (r.headers["at"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let uid = ((r.headers["user-id"] ?? r.headers["userid"]) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !at.isEmpty && !uid.isEmpty {
            return ZyhSession(authorization: at, userId: uid, platformId: (r.headers["platform-id"] ?? "3").trimmingCharacters(in: .whitespacesAndNewlines), username: acc)
        }
        let msg = first(r.json ?? [:], "message", "msg")
        throw ZyhApiError(message: msg.isEmpty ? "账号或密码不正确" : msg, sessionExpired: false)
    }

    static func profile(_ s: ZyhSession) throws -> ZyhProfile {
        let j = try ogapiPost("volunteerinfo/getvolunteerbyId", ["zyzid": s.userId, "app_zyzid": s.userId], session: s)
        let info = j["info"] as? [String: Any] ?? [:]
        let name = first(info, "real_name", "name", "username")
        let nav = (j["nav"] as? [[String: Any]]) ?? []
        let navValue: (String) -> Double = { name in
            for o in nav where first(o, "name") == name { return optDouble(o, "value") }
            return 0
        }
        var system = optDouble(info, "hours_system", "creditduration")
        if system <= 0 { system = optDouble(j, "hours_system", "creditduration") }
        if system <= 0 { system = navValue("信用时数") }
        var history = optDouble(info, "hours_history")
        if history <= 0 { history = optDouble(j, "hours_history") }
        if history <= 0 { history = navValue("荣誉时数") }
        var total = optDouble(j, "hours_totalduration", "hours_total")
        if total <= 0 { total = optDouble(info, "hours_totalduration", "hours_total", "creditduration") }
        if total <= 0 { total = system + history }
        let training = optDouble(info, "trainTime", "train_time") > 0 ? optDouble(info, "trainTime", "train_time") : optDouble(j, "trainTime", "train_time")
        let points = optDouble(info, "points", "zypoint") > 0 ? optDouble(info, "points", "zypoint") : optDouble(j, "points", "zypoint")
        let region = [first(info, "province_name"), first(info, "city_name"), first(info, "county_name")].filter { !$0.isEmpty }.joined(separator: " ")
        return ZyhProfile(name: name.isEmpty ? s.username : name, nickname: first(info, "nickname"),
                          mobile: first(info, "mobile", "telephone", "phone"), region: region,
                          hoursTotal: total, hoursSystem: system, hoursHistory: history,
                          training: training, points: points,
                          ranking: first(j, "ranking").isEmpty ? first(info, "ranking") : first(j, "ranking"))
    }

    static func signState(_ s: ZyhSession) throws -> ZyhSignState? {
        do {
            let j = try h5Post("activity/isSignForApp", ["mobile_unique": s.userId, "zyzid": s.userId], session: s)
            guard let d = j["data"] as? [String: Any] else { return nil }
            let status = Int(optDouble(d, "status"))
            guard status == 1 || status == 2 else { return nil }
            let card = first(d, "card_activityid", "cardActivityid", "activityid")
            if status == 2 && card.isEmpty { return nil }
            return ZyhSignState(operation: status == 2 ? "sign_out" : "sign_in", cardActivityId: card,
                                signTime: first(d, "sign_time", "signTime", "time"))
        } catch let e as ZyhApiError where e.sessionExpired {
            throw e
        } catch {
            return nil
        }
    }

    static func signDetail(_ s: ZyhSession, operation: String, cardActivityId: String, code: String, latBd: Double, lngBd: Double) throws -> ZyhSignActivity {
        let j = try h5Post("activity/detailRevampedForApp", [
            "zyzid": s.userId, "mobile_unique": s.userId,
            "activity_code": operation == "sign_in" ? code : "",
            "card_activityid": operation == "sign_out" ? cardActivityId : "",
            "earth_lng": String(lngBd), "earth_lat": String(latBd)
        ], session: s)
        guard let d = j["data"] as? [String: Any] else { throw ZyhApiError(message: "活动详情响应为空", sessionExpired: false) }
        let rawPositions = (d["position"] as? [[String: Any]]) ?? (d["positions"] as? [[String: Any]]) ?? []
        let positions = rawPositions.compactMap { o -> ZyhPosition? in
            let lat = optDouble(o, "earth_lat", "lat", "latitude")
            let lng = optDouble(o, "earth_lng", "lng", "longitude")
            let radius = optDouble(o, "range", "radius")
            guard lat != 0, lng != 0, radius > 0 else { return nil }
            return ZyhPosition(lat: lat, lng: lng, radius: radius,
                               address: first(o, "address", "position_name", "name").isEmpty ? "活动签到点" : first(o, "address", "position_name", "name"))
        }
        let face = first(d, "isface", "isFace", "face")
        let id = first(d, "card_activityid", "cardActivityid", "activityid", "activityId", "id")
        guard !id.isEmpty else { throw ZyhApiError(message: "活动详情缺少活动 ID", sessionExpired: false) }
        return ZyhSignActivity(id: id, title: first(d, "title", "activityName", "name").isEmpty ? "志愿活动" : first(d, "title", "activityName", "name"),
                               status: Int(optDouble(d, "status")), faceRequired: face == "1" || face.lowercased() == "true",
                               positions: positions,
                               startMillis: time(d, "start_time", "startTime", "actstarttime", "activity_start_time"),
                               endMillis: time(d, "finish_time", "finishTime", "activity_finish_time"),
                               address: first(d, "address", "actaddress", "position_name").isEmpty ? (positions.first?.address ?? "") : first(d, "address", "actaddress", "position_name"))
    }

    static func submitSign(_ s: ZyhSession, operation: String, activityId: String, code: String, latBd: Double, lngBd: Double) throws -> String {
        let api = operation == "sign_in" ? "activity/signIn" : "activity/sign"
        let j = try h5Post(api, [
            "activityid": activityId, "activityCode": code, "zyzid": s.userId, "mobile_unique": s.userId,
            "type": operation == "sign_in" ? "1" : "2", "isface": "0",
            "earth_lng": String(lngBd), "earth_lat": String(latBd), "zyzjAuthorization": "2"
        ], session: s)
        let msg = first(j, "message", "msg")
        return msg.isEmpty ? (operation == "sign_in" ? "签到成功" : "签退成功") : msg
    }

    static func nearbyActivities(_ s: ZyhSession, latBd: Double, lngBd: Double, range: Int = 10000) throws -> [ZyhActivity] {
        let j = try mapiPost("activity/list.do", [
            "ordertype": "2", "category": "", "earth_lat": String(latBd), "earth_lng": String(lngBd),
            "range": String(range), "page": "1", "rows": "30", "isUnNeedTotal": "true"
        ], session: s)
        return dataArray(j).map(normalizeActivity)
    }

    static func mySignups(_ s: ZyhSession, latBd: Double?, lngBd: Double?) throws -> [ZyhActivity] {
        let j = try ogapiPost("recruit/myList", [
            "zyzid": s.userId, "showCount": "1",
            "earth_lat": latBd.map { String($0) } ?? "", "earth_lng": lngBd.map { String($0) } ?? "",
            "page": "1", "rows": "30"
        ], session: s, platform: "11", tokenHeader: true)
        return dataArray(j).map(normalizeActivity)
    }

    static func myRecords(_ s: ZyhSession, maxPages: Int = 8) throws -> [ZyhRecord] {
        var out: [ZyhRecord] = []
        let pageSize = 20
        for page in 1...maxPages {
            let j = try mapiPost("activity/myList.do", [
                "page": String(page), "pageSize": String(pageSize), "zyzid": s.userId
            ], session: s)
            let arr = dataArray(j)
            if arr.isEmpty { break }
            out.append(contentsOf: arr.map(normalizeRecord))
            if arr.count < pageSize { break }
        }
        return out
    }

    /// 手机定位为 WGS-84，志愿汇围栏为 BD-09。
    static func wgs84ToBd09(lat: Double, lng: Double) -> (Double, Double) {
        let xPi = Double.pi * 3000.0 / 180.0
        let z = sqrt(lng * lng + lat * lat) + 0.00002 * sin(lat * xPi)
        let theta = atan2(lat, lng) + 0.000003 * cos(lng * xPi)
        return (z * sin(theta) + 0.006, z * cos(theta) + 0.0065)
    }

    static func distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double) -> Double {
        let r = 6371000.0
        let dLat = (lat2 - lat1) * Double.pi / 180
        let dLng = (lng2 - lng1) * Double.pi / 180
        let a = sin(dLat / 2) * sin(dLat / 2) + cos(lat1 * Double.pi / 180) * cos(lat2 * Double.pi / 180) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}
