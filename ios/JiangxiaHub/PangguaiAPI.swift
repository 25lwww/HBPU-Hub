import Foundation
import CryptoKit
import Security
import UIKit

struct PgSession: Codable, Equatable { let token: String; let phone: String }
struct PgScan: Equatable {
    let id: String; let categoryCode: String; let categoryName: String; let type: String
    let shopId: String; let shopCanReserve: Bool
}
struct PgGoods: Equatable {
    let goodsId: String; let name: String; let categoryCode: String; let brandName: String; let orgName: String
    let shopId: String; let machineId: String; let goodsType: String; let payTypes: [Int]
    let isBluetooth: Int; let isReserve: Int; let remainTime: Int
    let deviceErrorCode: String; let deviceErrorMsg: String; let announcementContent: String
    let serviceTelephone: String; let soldState: Int
}
struct PgAttach: Equatable {
    let name: String; let price: String; let description: String; let categoryName: String; let tags: String
}
struct PgReserve: Equatable {
    let functionName: String; let functionDescribe: String; let shopName: String
    let deviceName: String; let price: String; let needMinutes: String
}
struct PgHealth: Equatable { let healthy: Bool; let faultDesc: String; let msgId: String }
struct PgLastOrder: Equatable { let orderNo: String; let goodsId: String; let goodsName: String }
struct PgSku: Equatable {
    let skuId: String; let name: String; let categoryName: String; let price: String
    let originPrice: String; let unit: String; let description: String; let canUse: Bool
}
struct PgBundle: Equatable {
    let scan: PgScan; let goods: PgGoods; let health: PgHealth?; let attachments: [PgAttach]
    let reserves: [PgReserve]; let skus: [PgSku]; let lastOrder: PgLastOrder?
    let machineUrl: String?; let params: [String: String]
}
struct PgFavorite: Codable, Equatable {
    let key: String; let value: String; let machineUrl: String; let goodsId: String; let name: String
}
struct PgException: LocalizedError {
    let message: String; let code: Int?
    var errorDescription: String? { message }
}
struct PgQr {
    let provider: String; let key: String; let value: String
    let params: [String: String]; let machineUrl: String
}

enum PangguaiCrypto {
    private static let secret = "nFU9pbG8YQoAe1kFh+E7eyrdlSLglwEJeA0wwHB1j5o="
    static let appVersion = "1.153.0"
    static let appBuild = "405"
    static func sha256Hex(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }
    static func sign(path: String, timestamp: Int64, token: String) -> String {
        sha256Hex("appSecret=\(secret)&channel=android_app&timestamp=\(timestamp)&token=\(token)&version=\(appVersion)&\(path)")
    }
}

enum PangguaiAPI {
    private static let base = "https://userapi.qiekj.com"
    private static let channel = "android_app"
    private static func enc(_ s: String) -> String {
        var cs = CharacterSet.urlQueryAllowed
        cs.remove(charactersIn: "&+=?%")
        return s.addingPercentEncoding(withAllowedCharacters: cs) ?? s
    }
    private static func form(_ fields: [(String, String)]) -> String {
        fields.map { "\(enc($0.0))=\(enc($0.1))" }.joined(separator: "&")
    }
    private static func deviceId() -> String { PangguaiStore.deviceId() }
    private static func userAgent() -> String {
        "QEUser/\(PangguaiCrypto.appVersion) (com.qiekj.user; build:\(PangguaiCrypto.appBuild); Android 17; userChannel:android_app; version:\(PangguaiCrypto.appVersion)) OkHttp/4.12.0"
    }
    private static func request(_ path: String, _ fields: [(String, String)], token: String) throws -> Any? {
        guard let url = URL(string: base + path) else { throw PgException(message: "地址无效", code: nil) }
        let ts = Int64(Date().timeIntervalSince1970 * 1000)
        var bodyFields = fields
        if !token.isEmpty { bodyFields.append(("token", token)) }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"; req.timeoutInterval = 25
        let headers: [String: String] = [
            "Authorization": token, "Version": PangguaiCrypto.appVersion, "channel": channel,
            "phoneBrand": "OnePlus", "deviceId": deviceId(), "timestamp": "\(ts)",
            "sign": PangguaiCrypto.sign(path: path, timestamp: ts, token: token),
            "User-Agent": userAgent(), "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8"
        ]
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        req.httpBody = Data(form(bodyFields).utf8)
        let sem = DispatchSemaphore(value: 0)
        var status = 0, text = "", error: Error?
        URLSession.shared.dataTask(with: req) { data, response, err in
            status = (response as? HTTPURLResponse)?.statusCode ?? 0
            text = data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
            error = err
            sem.signal()
        }.resume()
        sem.wait()
        if let error = error { throw PgException(message: "网络异常：\(error.localizedDescription)", code: nil) }
        guard let json = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] else {
            if text.contains("令牌") || text.contains("登录") { throw PgException(message: "登录已失效，请重新登录", code: 2) }
            throw PgException(message: "胖乖后台返回异常（HTTP \(status)）", code: nil)
        }
        let code = (json["code"] as? NSNumber)?.intValue ?? Int("\(json["code"] ?? "")") ?? -1
        if code != 0 {
            let msg = ((json["msg"] as? String) ?? (json["message"] as? String) ?? "").isEmpty
                ? "胖乖后台请求失败（\(code)）" : ((json["msg"] as? String) ?? (json["message"] as? String) ?? "")
            throw PgException(message: msg, code: code)
        }
        return json["data"]
    }
    private static func loginParams(_ phone: String) -> [(String, String)] {
        [("phone", phone), ("businessType", "ACCOUNT_AUTHORIZATION"), ("authorizationClientType", "401")]
    }
    static func needCaptcha(_ phone: String) throws -> Bool {
        let d = try request("/captcha/isNeedCaptcha", loginParams(phone), token: "") as? [String: Any]
        return (d?["needCaptcha"] as? Bool) ?? (d?["needCaptcha"] as? NSNumber)?.boolValue ?? false
    }
    static func checkCaptcha(_ phone: String, verifyParam: String) throws -> Bool {
        let d = try request("/captcha/checkCaptchaValid", loginParams(phone) + [("captchaVerifyParam", verifyParam)], token: "")
        if let b = d as? Bool { return b }
        return ((d as? [String: Any])?["result"] as? Bool) ?? (((d as? [String: Any])?["result"] as? NSNumber)?.boolValue ?? false)
    }
    static func sendSmsCode(_ phone: String) throws {
        _ = try request("/common/sms/sendCode/captcha", loginParams(phone), token: "")
    }
    static func login(phone: String, code: String) throws -> (PgSession, Bool) {
        let d = try request("/user/reg", [("channel", channel), ("phone", phone), ("verify", code)], token: "") as? [String: Any]
        guard let token = d?["token"] as? String, !token.isEmpty else { throw PgException(message: "登录未返回有效凭据", code: nil) }
        let forced = (d?["forcedBind"] as? Bool) ?? ((d?["forcedBind"] as? NSNumber)?.boolValue ?? false)
        return (PgSession(token: token, phone: phone), forced)
    }
    private static func scan(_ key: String, _ value: String, token: String) throws -> PgScan {
        let d = try request("/goods/scan/v2", [(key, value)], token: token) as? [String: Any]
        guard let id = d?["id"] as? String, !id.isEmpty else { throw PgException(message: "设备二维码解析失败", code: nil) }
        return PgScan(id: id, categoryCode: d?["categoryCode"] as? String ?? "",
                      categoryName: d?["categoryName"] as? String ?? "", type: d?["type"] as? String ?? "",
                      shopId: d?["shopId"] as? String ?? "",
                      shopCanReserve: (d?["shopCanReserve"] as? Bool) ?? ((d?["shopCanReserve"] as? NSNumber)?.boolValue ?? false))
    }
    private static func text(_ d: [String: Any]?, _ key: String) -> String {
        guard let v = d?[key], !(v is NSNull) else { return "" }
        if let s = v as? String { return s.trimmingCharacters(in: .whitespacesAndNewlines) }
        if let n = v as? NSNumber { return n.stringValue }
        return ""
    }
    private static func details(_ goodsId: String, token: String) throws -> PgGoods {
        guard let d = try request("/goods/normal/details", [("goodsId", goodsId)], token: token) as? [String: Any] else {
            throw PgException(message: "设备详情为空", code: nil)
        }
        let pays = (d["payTypes"] as? [Any] ?? []).compactMap { v in
            if let n = v as? NSNumber { return n.intValue }
            return Int("\(v)")
        }
        let name = text(d, "name").isEmpty ? "未命名设备" : text(d, "name")
        let id = text(d, "goodsId").isEmpty ? goodsId : text(d, "goodsId")
        return PgGoods(goodsId: id, name: name, categoryCode: text(d, "categoryCode"), brandName: text(d, "brandName"),
                       orgName: text(d, "orgName"), shopId: text(d, "shopId"), machineId: text(d, "machineId"),
                       goodsType: text(d, "goodsType"), payTypes: pays, isBluetooth: (d["isBluetooth"] as? NSNumber)?.intValue ?? 0,
                       isReserve: (d["isReserve"] as? NSNumber)?.intValue ?? 0, remainTime: (d["remainTime"] as? NSNumber)?.intValue ?? 0,
                       deviceErrorCode: text(d, "deviceErrorCode"), deviceErrorMsg: text(d, "deviceErrorMsg"),
                       announcementContent: text(d, "announcementContent"), serviceTelephone: text(d, "serviceTelephone"),
                       soldState: (d["soldState"] as? NSNumber)?.intValue ?? 0)
    }
    private static func attachments(_ goodsId: String, token: String) throws -> [PgAttach] {
        guard let arr = try request("/goods/attachList/v3", [("goodsId", goodsId)], token: token) as? [[String: Any]] else { return [] }
        return arr.compactMap { o in
            let name = text(o, "name"); if name.isEmpty { return nil }
            return PgAttach(name: name, price: text(o, "price"), description: text(o, "description"),
                            categoryName: text(o, "categoryName"), tags: text(o, "tags"))
        }
    }
    private static func reserves(_ goodsId: String, token: String) throws -> [PgReserve] {
        guard let d = try request("/appointNew/canUseList", [("goodsId", goodsId)], token: token) as? [String: Any],
              let arr = d["items"] as? [[String: Any]] else { return [] }
        return arr.compactMap { o in
            let name = text(o, "functionName"); if name.isEmpty { return nil }
            return PgReserve(functionName: name, functionDescribe: text(o, "functionDescribe"),
                             shopName: text(o, "shopName"), deviceName: text(o, "deviceName"),
                             price: text(o, "price"), needMinutes: text(o, "needMinutes"))
        }
    }
    private static func health(_ goodsId: String, token: String) throws -> PgHealth? {
        guard let d = try request("/trade/check_device_status", [("goodsId", goodsId)], token: token) as? [String: Any] else { return nil }
        let healthy: Bool
        if let b = d["health"] as? Bool { healthy = b }
        else if let n = d["health"] as? NSNumber { healthy = n.boolValue } else { healthy = true }
        return PgHealth(healthy: healthy, faultDesc: text(d, "faultDesc"), msgId: text(d, "msgId"))
    }
    private static func lastOrder(_ goodsId: String, token: String) throws -> PgLastOrder? {
        guard let d = try request("/shower/goods/lastOrder", [("goodsId", goodsId)], token: token) as? [String: Any] else { return nil }
        return PgLastOrder(orderNo: text(d, "lastOrderNo"), goodsId: text(d, "lastGoodsId"), goodsName: text(d, "lastGoodsName"))
    }
    private static func skus(_ goodsId: String, token: String) throws -> [PgSku] {
        let data = try request("/goods/normal/skus", [("goodsId", goodsId)], token: token)
        var arr: [[String: Any]] = []
        if let a = data as? [[String: Any]] { arr = a }
        else if let o = data as? [String: Any] {
            arr = (o["skus"] as? [[String: Any]]) ?? (o["items"] as? [[String: Any]]) ?? (o["list"] as? [[String: Any]]) ?? (o["records"] as? [[String: Any]]) ?? (o["data"] as? [[String: Any]]) ?? []
        }
        return arr.compactMap { o in
            let id = text(o, "skuId").isEmpty ? text(o, "id") : text(o, "skuId")
            if id.isEmpty { return nil }
            let canUse = (o["canUse"] as? Bool) ?? ((o["canUse"] as? NSNumber)?.boolValue ?? true)
            return PgSku(skuId: id, name: text(o, "name"), categoryName: text(o, "categoryName"), price: text(o, "price"),
                         originPrice: text(o, "originPrice"), unit: text(o, "unit"), description: text(o, "description"), canUse: canUse)
        }
    }
    static func queryDevice(key: String, value: String, token: String, machineUrl: String?, params: [String: String]) throws -> PgBundle {
        let scanned: PgScan
        if key == "goodsId" {
            scanned = PgScan(id: value, categoryCode: "", categoryName: "", type: "", shopId: "", shopCanReserve: false)
        } else { scanned = try scan(key, value, token: token) }
        let goods = try details(scanned.id, token: token)
        let h: PgHealth? = (try? health(scanned.id, token: token)) ?? nil
        let att = (try? attachments(scanned.id, token: token)) ?? []
        let res = (try? reserves(scanned.id, token: token)) ?? []
        let s = (try? skus(scanned.id, token: token)) ?? []
        let last: PgLastOrder? = (try? lastOrder(scanned.id, token: token)) ?? nil
        return PgBundle(scan: scanned, goods: goods, health: h, attachments: att, reserves: res, skus: s,
                        lastOrder: last, machineUrl: machineUrl, params: params)
    }
}

enum PangguaiQr {
    private static let hosts = Set(["h5.qiekj.com", "h5user.qiekj.com"])
    private static let keys = ["NQT", "IMEI", "SN", "goodsId"]
    static func parse(_ raw: String) -> PgQr? {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, let comps = URLComponents(string: text),
              comps.scheme?.lowercased() == "https", let host = comps.host?.lowercased(),
              comps.port == nil, comps.user == nil, comps.password == nil else { return nil }
        if host == "bcw.haier.net" { return PgQr(provider: "haier", key: "", value: "", params: [:], machineUrl: "") }
        guard hosts.contains(host), let items = comps.queryItems else { return nil }
        var params: [String: String] = [:]
        for item in items where keys.contains(item.name) {
            guard let v = item.value?.trimmingCharacters(in: .whitespacesAndNewlines), !v.isEmpty else { continue }
            if params[item.name] != nil { return nil }
            params[item.name] = v
        }
        guard let key = keys.first(where: { params[$0] != nil }), let value = params[key] else { return nil }
        return PgQr(provider: "qiekj", key: key, value: value, params: params, machineUrl: miniLink(params))
    }
    static func miniLink(_ params: [String: String]) -> String {
        var q: [(String, String)] = [("masterSwitch", "0"), ("keepUsing", "1")]
        for key in params.keys.sorted() { q.append((key, params[key] ?? "")) }
        q.append(("isShowAd", "false"))
        let query = q.map { "\(enc($0.0))=\(enc($0.1))" }.joined(separator: "&")
        let page = enc("pages/skipNew/skipNew?isShowAd=false")
        let scheme = "alipays://platformapi/startapp?appId=2018072460764274&page=\(page)&query=\(enc(query))&isShowAd=false"
        return "https://ds.alipay.com/?scheme=\(enc(scheme))"
    }
    private static func enc(_ s: String) -> String {
        var cs = CharacterSet.urlQueryAllowed
        cs.remove(charactersIn: "&+=?%")
        return s.addingPercentEncoding(withAllowedCharacters: cs) ?? s
    }
}

enum PangguaiStore {
    private static let service = "edu.hbpu.hub.pg"
    private static let account = "session"
    private static let fallbackKey = "pg.session.fallback"
    static func deviceId() -> String {
        if let id = UserDefaults.standard.string(forKey: "pg.deviceId"), !id.isEmpty { return id }
        let id = UUID().uuidString.uppercased()
        UserDefaults.standard.set(id, forKey: "pg.deviceId")
        return id
    }
    static func saveSession(_ s: PgSession) -> Bool {
        guard let data = try? JSONEncoder().encode(s) else { return false }
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
        SecItemDelete(base as CFDictionary)
        var add = base; add[kSecValueData as String] = data; add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        if SecItemAdd(add as CFDictionary, nil) == errSecSuccess { UserDefaults.standard.removeObject(forKey: fallbackKey); return true }
        UserDefaults.standard.set(data, forKey: fallbackKey); return true
    }
    static func loadSession() -> PgSession? {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                    kSecAttrAccount as String: account, kSecReturnData as String: true, kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess, let data = out as? Data,
           let s = try? JSONDecoder().decode(PgSession.self, from: data) { return s }
        if let data = UserDefaults.standard.data(forKey: fallbackKey), let s = try? JSONDecoder().decode(PgSession.self, from: data) { return s }
        return nil
    }
    static func clearSession() {
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
        SecItemDelete(base as CFDictionary); UserDefaults.standard.removeObject(forKey: fallbackKey)
    }
    static func favorites(_ phone: String) -> [PgFavorite] {
        guard let data = UserDefaults.standard.data(forKey: "pg.fav.\(phone)"), let arr = try? JSONDecoder().decode([PgFavorite].self, from: data) else { return [] }
        return arr
    }
    static func saveFavorites(_ phone: String, _ list: [PgFavorite]) {
        if let data = try? JSONEncoder().encode(Array(list.prefix(50))) { UserDefaults.standard.set(data, forKey: "pg.fav.\(phone)") }
    }
    static func addFavorite(_ phone: String, _ fav: PgFavorite) -> [PgFavorite] {
        var list = favorites(phone).filter { $0.goodsId != fav.goodsId && $0.value != fav.value }
        list.insert(fav, at: 0)
        saveFavorites(phone, list)
        return Array(list.prefix(50))
    }
    static func removeFavorite(_ phone: String, goodsId: String) -> [PgFavorite] {
        let list = favorites(phone).filter { $0.goodsId != goodsId }
        saveFavorites(phone, list)
        return list
    }
}
