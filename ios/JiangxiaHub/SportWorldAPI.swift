import Foundation
import Security
import UIKit
import Darwin

struct SwSession: Codable, Equatable {
    let uid: Int
    let token: String
    let unid: String
    let name: String
    let weight: Double
    let username: String
    let deviceId: String
    let installTime: Int
    let platform: String
}

struct SwPoint {
    let name: String
    let lat: Double
    let lng: Double
    let gcjLat: Double
    let gcjLng: Double
    let radius: Double
    let fixed: Bool
}

struct SwPolicy {
    let open: Bool
    let dayGoal: Double
    let minM: Int
    let maxM: Int
    let speedTop: Double
    let speedBottom: Double
    let stepTop: Int
    let stepBottom: Int
    let validTime: [String]
    let face: Bool
    let closeMsg: String
    let runMode: Int
    let runAreas: [String]
}

struct SwApiError: LocalizedError {
    let message: String
    let sessionExpired: Bool
    let code: String
    var errorDescription: String? { message }
}

enum SportWorldStore {
    private static let keychainService = "edu.hbpu.hub.sw"
    private static let keychainAccount = "session"
    private static let fallbackKey = "sw.session.fallback"

    static func saveSession(_ s: SwSession) -> Bool {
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
    static func loadSession() -> SwSession? {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                    kSecAttrService as String: keychainService,
                                    kSecAttrAccount as String: keychainAccount,
                                    kSecReturnData as String: true,
                                    kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
           let data = out as? Data, let s = try? JSONDecoder().decode(SwSession.self, from: data) { return s }
        if let data = UserDefaults.standard.data(forKey: fallbackKey),
           let s = try? JSONDecoder().decode(SwSession.self, from: data) { return s }
        return nil
    }
    static func clearSession() {
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                   kSecAttrService as String: keychainService,
                                   kSecAttrAccount as String: keychainAccount]
        SecItemDelete(base as CFDictionary)
        UserDefaults.standard.removeObject(forKey: fallbackKey)
    }
    static func savePoints(uid: Int, response: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: response) else { return }
        UserDefaults.standard.set(data, forKey: "sw.points.\(uid)")
        UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: "sw.points.ts.\(uid)")
    }
    static func loadPoints(uid: Int, maxAge: TimeInterval = 300) -> [String: Any]? {
        let ts = UserDefaults.standard.double(forKey: "sw.points.ts.\(uid)")
        guard Date().timeIntervalSince1970 - ts <= maxAge,
              let data = UserDefaults.standard.data(forKey: "sw.points.\(uid)"),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        return obj
    }
    private static func machineIdentifier() -> String {
        var size = 0
        sysctlbyname("hw.machine", nil, &size, nil, 0)
        var buf = [CChar](repeating: 0, count: max(size, 1))
        sysctlbyname("hw.machine", &buf, &size, nil, 0)
        return buf.withUnsafeBufferPointer { ptr in String(cString: ptr.baseAddress!) }
    }
    static func iosDevice() -> SwDevice {
        let defaults = UserDefaults.standard
        var did = defaults.string(forKey: "sw.deviceId") ?? ""
        if did.isEmpty {
            did = UUID().uuidString.uppercased()
            defaults.set(did, forKey: "sw.deviceId")
        }
        var install = defaults.integer(forKey: "sw.installTime")
        if install <= 0 {
            install = Int(Date().timeIntervalSince1970 * 1000) - 90 * 24 * 3600 * 1000
            defaults.set(install, forKey: "sw.installTime")
        }
        let bounds = UIScreen.main.bounds
        let native = UIScreen.main.nativeBounds
        let logic = "\(Int(bounds.width))x\(Int(bounds.height))"
        let physic = "\(Int(native.width))x\(Int(native.height))"
        #if targetEnvironment(simulator)
        let cpu = "x86_64"
        #else
        let cpu = "arm64"
        #endif
        return SwDevice(platform: "ios", deviceId: did, deviceName: machineIdentifier(),
                        osVersion: UIDevice.current.systemVersion, logicPixel: logic,
                        physicPixel: physic, cpuModel: cpu, appInstallTime: install)
    }
    static func client(for session: SwSession) -> SwClient {
        let dev = iosDevice()
        let d = SwDevice(platform: session.platform, deviceId: session.deviceId, deviceName: dev.deviceName,
                         osVersion: dev.osVersion, logicPixel: dev.logicPixel,
                         physicPixel: dev.physicPixel, cpuModel: dev.cpuModel,
                         appInstallTime: session.installTime)
        return SwClient(device: d, uid: session.uid, token: session.token, unid: session.unid,
                        name: session.name, weight: session.weight)
    }
}

final class SwClient {
    let device: SwDevice
    var uid: Int
    var token: String
    var unid: String
    var name: String
    var weight: Double
    private let env = SportWorldCrypto.EnvelopeSession()
    private let host = "https://run.gxapp.iydsj.com"

    init(device: SwDevice, uid: Int = -1, token: String = "", unid: String = "0", name: String = "", weight: Double = 68.0) {
        self.device = device; self.uid = uid; self.token = token; self.unid = unid; self.name = name; self.weight = weight
    }

    private func request(_ path: String, body: [String: Any]?, extra: [String: String] = [:]) throws -> [String: Any] {
        let ts = SportWorldCrypto.nowMs()
        let headerPlain = SportWorldCrypto.buildHeader(device: device, uid: uid, token: token, tsMs: ts)
        guard let headerEnv = SportWorldCrypto.buildEnvelope(env, headerPlain, order: "observed", tsMs: ts) else {
            throw SwApiError(message: "运动世界信封生成失败", sessionExpired: false, code: "")
        }
        let bodyString = body.flatMap { try? JSONSerialization.data(withJSONObject: $0) }.flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        guard let bodyEnv = SportWorldCrypto.buildEnvelope(env, bodyString, order: "insert", tsMs: headerEnv.tsMs + 1) else {
            throw SwApiError(message: "运动世界信封生成失败", sessionExpired: false, code: "")
        }
        guard let url = URL(string: host + path) else { throw SwApiError(message: "接口地址无效", sessionExpired: false, code: "") }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"; req.timeoutInterval = 30
        req.httpBody = Data(bodyEnv.json.utf8)
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.setValue(device.platform == "android" ? SportWorldCrypto.uaAndroid : SportWorldCrypto.uaIos, forHTTPHeaderField: "User-Agent")
        req.setValue(device.platform == "android" ? SportWorldCrypto.androidAppVersion : SportWorldCrypto.iosAppVersion, forHTTPHeaderField: "appVersion")
        req.setValue(headerEnv.json, forHTTPHeaderField: "headerSign")
        for (k, v) in extra { req.setValue(v, forHTTPHeaderField: k) }
        let sem = DispatchSemaphore(value: 0)
        var status = 0; var raw = Data(); var error: Error?
        URLSession.shared.dataTask(with: req) { data, response, err in
            status = (response as? HTTPURLResponse)?.statusCode ?? 0
            raw = data ?? Data(); error = err
            sem.signal()
        }.resume()
        sem.wait()
        if let error = error { throw SwApiError(message: "网络异常：\(error.localizedDescription)", sessionExpired: false, code: "") }
        let key = SportWorldCrypto.derivePaesKey(bodyEnv.keyData[0], bodyEnv.keyData[1], bodyEnv.keyData[2], bodyEnv.keyData[3])
        guard let text = String(data: raw, encoding: .utf8), let json = SportWorldCrypto.decryptResponse(text, key: key) else {
            if status == 401 || status == 403 { throw SwApiError(message: "登录已失效，请重新登录", sessionExpired: true, code: "\(status)") }
            throw SwApiError(message: "运动世界响应解析失败（HTTP \(status)）", sessionExpired: false, code: "")
        }
        if status == 401 || status == 403 { throw SwApiError(message: "登录已失效，请重新登录", sessionExpired: true, code: "\(status)") }
        return json
    }
    private func rawError(_ j: [String: Any]) -> (String, String?) {
        let msg = (j["message"] as? String) ?? (j["msg"] as? String) ?? ""
        let err: String
        if let v = j["error"] as? NSNumber { err = v.stringValue } else { err = (j["error"] as? String) ?? "" }
        let n = Int(err)
        let bad: Bool
        if let n = n { bad = n != 0 && n != 10000 } else { bad = !err.isEmpty }
        return (msg, bad ? err : nil)
    }
    private func check(_ j: [String: Any]) throws -> [String: Any] {
        let (msg, err) = rawError(j)
        if let err = err {
            let expired = err == "401" || err == "403" || msg.lowercased().contains("unauthorized") || msg.contains("登录失效")
            throw SwApiError(message: msg.isEmpty ? "运动世界返回错误（\(err)）" : msg, sessionExpired: expired, code: err)
        }
        return j
    }
    private func call(_ path: String, _ body: [String: Any]?, extra: [String: String] = [:]) throws -> [String: Any] {
        try check(request(path, body: body, extra: extra))
    }
    private func callRaw(_ path: String, _ body: [String: Any]?, extra: [String: String] = [:]) throws -> [String: Any] {
        try request(path, body: body, extra: extra)
    }
    func checkGeeUse(username: String, uuid: String) throws -> Bool {
        let j = try callRaw("/api/v65/security/checkGeeUse", ["username": username.trimmingCharacters(in: .whitespacesAndNewlines), "uuid": uuid, "unid": 0, "type": 2])
        if let b = j["data"] as? Bool { return b }
        if let s = j["data"] as? String { return s == "true" }
        return false
    }
    func geeValidate(username: String, uuid: String, payload: [String: String]) throws {
        let user = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let j = try call("/api/v70270/security/geevalidate", [
            "lotNumber": payload["lot_number"] ?? "", "captchaOutput": payload["captcha_output"] ?? "",
            "passToken": payload["pass_token"] ?? "", "genTime": payload["gen_time"] ?? "",
            "isOffline": false, "osType": 0, "businessType": 0, "uuid": uuid, "username": user
        ])
        if let n = (j["error"] as? NSNumber)?.intValue, n != 10000 { throw SwApiError(message: "人机验证未通过", sessionExpired: false, code: "\(n)") }
    }
    func login(username: String, password: String, uuid: String, loginType: Int = 1) throws -> SwSession {
        let user = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let auth = Data("\(user):\(password)".utf8).base64EncodedString()
        let j = try call("/api/v70100/login", [
            "loginType": loginType, "device_model": device.deviceName, "os_version": device.osVersion, "username": user, "uuid": uuid
        ], extra: ["Authorization": "Basic \(auth)"])
        let d = j["data"] as? [String: Any] ?? [:]
        func pick(_ key: String) -> Any? {
            if let v = j[key], !(v is NSNull) { return v }
            if let v = d[key], !(v is NSNull) { return v }
            return nil
        }
        guard let uid = (pick("uid") as? NSNumber)?.intValue ?? Int((pick("uid") as? String) ?? ""), uid >= 1 else {
            throw SwApiError(message: "登录响应缺少 uid", sessionExpired: false, code: "")
        }
        guard let token = pick("token") as? String, !token.isEmpty else {
            throw SwApiError(message: "登录响应缺少 token", sessionExpired: false, code: "")
        }
        self.uid = uid; self.token = token
        self.unid = (pick("unid") as? String) ?? (pick("unid") as? NSNumber)?.stringValue ?? "0"
        self.name = (pick("name") as? String) ?? ""
        self.weight = (pick("weight") as? NSNumber)?.doubleValue ?? Double((pick("weight") as? String) ?? "") ?? 68.0
        return SwSession(uid: uid, token: token, unid: unid, name: name, weight: weight, username: user,
                         deviceId: device.deviceId, installTime: device.appInstallTime, platform: device.platform)
    }
    func logout() -> Bool {
        for path in ["/api/v6/user/logout", "/api/v61300/user/userLogout"] {
            if let j = try? callRaw(path, [:]), let n = (j["error"] as? NSNumber)?.intValue, n == 10000 { return true }
        }
        return false
    }
    func runModePolicy(_ runMode: Int = 1) throws -> [String: Any] {
        try call("/api/v70103/runModePolicy", ["runMode": runMode, "ruleUpdateTime": 0, "geoFenceUpdateTime": 0,
                                              "selectUnid": Int(unid) ?? 0, "operateType": 0])
    }
    func points(latGcj: Double, lngGcj: Double) throws -> [String: Any] {
        let url = host + "/api/v560/get/1/distance/1"
        let runecIn = "\(uid)" + String(format: "%.6f%.6f", lngGcj, latGcj) + String((SportWorldCrypto.nowMs() / 1000) * 1000)
        guard let runec = SportWorldCrypto.buildEnvelope(env, runecIn, order: "observed") else {
            throw SwApiError(message: "点位信封生成失败", sessionExpired: false, code: "")
        }
        let body: [String: Any] = ["sportType": 4, "longitude": lngGcj, "latitude": latGcj,
                                   "sign": SportWorldCrypto.md5UrlSign(url), "uuid": UUID().uuidString,
                                   "selectedUnid": unid, "runec": runec.json]
        return try call("/api/v560/get/1/distance/1", body)
    }
    func saveRecord(_ body: [String: Any], runes: String, runef: String) throws -> [String: Any] {
        try call("/api/v70260/runnings/save/record", body, extra: [
            "appVersion": device.platform == "android" ? SportWorldCrypto.androidAppVersion : SportWorldCrypto.iosAppVersion,
            "runes": runes, "runef": runef
        ])
    }
    func obsSignedUrl(key: String, method: String = "Put") throws -> String {
        let j = try call("/api/obs/temporary/url", ["bucketName": "iydsj-hbase-hot", "objectKey": key,
                                                    "method": method, "contentType": "application/json"])
        var d: Any? = j["data"]
        if let s = d as? String, let data = s.data(using: .utf8) { d = try? JSONSerialization.jsonObject(with: data) }
        if let obj = d as? [String: Any] {
            if let u = obj["signedUrl"] as? String, !u.isEmpty { return u }
            if let inner = obj["data"] as? [String: Any], let u = inner["signedUrl"] as? String, !u.isEmpty { return u }
        }
        throw SwApiError(message: "OBS 签名响应缺少 signedUrl", sessionExpired: false, code: "")
    }
    func records() throws -> [String: Any] {
        try call("/api/v70230/runnings/records", ["pageNum": 1, "pageSize": 20])
    }
    func gmtOffsetMs() -> Int {
        guard let j = try? call("/api/v3/getserver/gmttime", [:]), let d = j["data"] else { return 0 }
        var server: Int?
        if let n = d as? NSNumber { server = n.intValue }
        else if let s = d as? String { server = Int(s) }
        else if let o = d as? [String: Any] {
            for k in ["gmttime", "gmtTime", "time", "timestamp", "serverTime"] {
                if let n = o[k] as? NSNumber { server = n.intValue; break }
                if let s = o[k] as? String, let v = Int(s) { server = v; break }
            }
        }
        guard let v = server else { return 0 }
        let ms = v < 1_000_000_000_000 ? v * 1000 : v
        return ms - SportWorldCrypto.nowMs()
    }
    static func parsePolicy(_ j: [String: Any]) -> SwPolicy {
        let d = j["data"] as? [String: Any] ?? [:]
        let rr = d["runRuleModel"] as? [String: Any] ?? [:]
        let fc = d["runFaceCheckConfigDTO"] as? [String: Any] ?? [:]
        let valid = (rr["validTime"] as? [[String: Any]] ?? []).compactMap { o -> String? in
            let s = o["start"] as? String ?? "", e = o["end"] as? String ?? ""
            return s.isEmpty && e.isEmpty ? nil : "\(s)~\(e)"
        }
        let areas = (d["runAreaModels"] as? [[String: Any]] ?? []).compactMap { $0["name"] as? String }
        let open: Bool
        if let p = d["policy"] as? NSNumber { open = p.intValue == 1 }
        else if let p = d["policy"] as? String { open = p == "1" }
        else { open = d["open"] as? Bool ?? false }
        func dbl(_ k: String) -> Double { (rr[k] as? NSNumber)?.doubleValue ?? Double((rr[k] as? String) ?? "") ?? 0 }
        func intv(_ k: String) -> Int { (rr[k] as? NSNumber)?.intValue ?? Int((rr[k] as? String) ?? "") ?? 0 }
        return SwPolicy(open: open, dayGoal: (d["dayGoal"] as? NSNumber)?.doubleValue ?? 0,
                        minM: intv("minDistance"), maxM: intv("maxDistance"),
                        speedTop: dbl("speedTop"), speedBottom: dbl("speedBottom"),
                        stepTop: intv("stepTop"), stepBottom: intv("stepBottom"),
                        validTime: valid, face: fc["enable"] as? Bool ?? false,
                        closeMsg: (d["closeMsg"] as? String) ?? (d["message"] as? String) ?? "",
                        runMode: (d["runMode"] as? NSNumber)?.intValue ?? 0, runAreas: areas)
    }
    static func parsePoints(_ j: [String: Any]) -> [SwPoint] {
        var arr: [[String: Any]] = []
        if let d = j["data"] as? [[String: Any]] { arr = d }
        else if let d = j["data"] as? [String: Any] {
            arr = (d["pointsResModels"] as? [[String: Any]]) ?? (d["points"] as? [[String: Any]]) ?? (d["mustPoints"] as? [[String: Any]]) ?? []
        }
        var out: [SwPoint] = []
        for o in arr {
            let name = (o["pointName"] as? String) ?? (o["name"] as? String) ?? ""
            var glat = (o["glat"] as? NSNumber)?.doubleValue ?? 0
            var glon = (o["glon"] as? NSNumber)?.doubleValue ?? 0
            let bdLat = (o["lat"] as? NSNumber)?.doubleValue ?? (o["latitude"] as? NSNumber)?.doubleValue ?? 0
            let bdLng = (o["lon"] as? NSNumber)?.doubleValue ?? (o["lng"] as? NSNumber)?.doubleValue ?? (o["longitude"] as? NSNumber)?.doubleValue ?? 0
            if glat == 0 || glon == 0 {
                if bdLat == 0 && bdLng == 0 { continue }
                let g = SportWorldCrypto.bd09ToGcj02(bdLat, bdLng); glat = g.0; glon = g.1
            }
            let w = SportWorldCrypto.gcj02ToWgs84(glat, glon)
            let range = (o["range"] as? NSNumber)?.doubleValue ?? (o["radius"] as? NSNumber)?.doubleValue ?? 50
            out.append(SwPoint(name: name, lat: w.0, lng: w.1, gcjLat: glat, gcjLng: glon,
                               radius: range > 0 ? range : 50, fixed: o["isFixed"] as? Bool ?? false))
        }
        return out
    }
}
