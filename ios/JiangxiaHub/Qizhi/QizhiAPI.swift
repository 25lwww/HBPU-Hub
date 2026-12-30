import Foundation
import Security

struct QzSession: Codable, Equatable {
    var telephone: String
    var loginCode: String
    var userId: String
    var accountId: String
    var projectId: String
    var userName: String

    func forProject(_ projectId: String, accountId: String) -> QzSession {
        var next = self
        next.projectId = projectId
        next.accountId = accountId
        return next
    }
}

struct QzDeviceInfo {
    let id: String
    let name: String
    let sn: String
    let mac: String
    let withhold: String
    let online: Int
    let bigTypeId: Int
    let smallTypeId: Int
    let projectId: String
    let isBle: Bool?
    var bigTypeName: String = ""
    var smallTypeName: String = ""
    var realMac: String = ""
}

struct QzApiResult {
    let ok: Bool
    let message: String
    let data: [String: Any]?
    let code: Int
}

struct QzOrderQuery {
    let apiOk: Bool
    let orderNo: String
    let isOwner: Bool
    let errorCode: Int
}

struct QzBill {
    let orderId: String
    let date: String
    let money: String
    let description: String
    var orderNo: String = ""
    var deviceTypeName: String = ""
    var deviceDescription: String = ""

    var isDrinkingWater: Bool {
        qzBillIsDrinkingWater(description: description, deviceTypeName: deviceTypeName, deviceDescription: deviceDescription)
    }
}

struct QzBleRate {
    let downData: String
    let consumeDate: String
    let orderNo: String
}

enum QizhiError: LocalizedError {
    case message(String)

    var errorDescription: String? {
        switch self {
        case .message(let m): return m
        }
    }
}

enum QizhiAPI {
    static let base = "https://v3-api.china-qzxy.cn"
    static let version = "6.5.28"
    private static let configKeys = "module_list,advertise_type,question_list,service_phone_list,banner_list_app,activity_list_app,aliCard_popup_config"

    // MARK: 会话存储（Keychain）

    private static let keychainService = "edu.hbpu.hub.qizhi"
    private static let keychainAccount = "session"

    private static let fallbackKey = "qz.session.fallback"

    static func saveSession(_ s: QzSession) -> Bool {
        guard let data = try? JSONEncoder().encode(s) else { return false }
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                   kSecAttrService as String: keychainService,
                                   kSecAttrAccount as String: keychainAccount]
        SecItemDelete(base as CFDictionary)
        var add = base
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        let ok = SecItemAdd(add as CFDictionary, nil) == errSecSuccess
        if ok {
            UserDefaults.standard.removeObject(forKey: fallbackKey)
            return true
        }
        // 自签/特殊签名环境下 Keychain 可能报错（如 errSecMissingEntitlement），退回本机 UserDefaults
        UserDefaults.standard.set(data, forKey: fallbackKey)
        return true
    }

    static func savedSession() -> QzSession? {
        var query: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                    kSecAttrService as String: keychainService,
                                    kSecAttrAccount as String: keychainAccount,
                                    kSecReturnData as String: true,
                                    kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
           let data = out as? Data,
           let s = try? JSONDecoder().decode(QzSession.self, from: data) {
            return s
        }
        _ = query
        if let data = UserDefaults.standard.data(forKey: fallbackKey),
           let s = try? JSONDecoder().decode(QzSession.self, from: data) {
            return s
        }
        return nil
    }

    static func clearSession() {
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                   kSecAttrService as String: keychainService,
                                   kSecAttrAccount as String: keychainAccount]
        SecItemDelete(base as CFDictionary)
        UserDefaults.standard.removeObject(forKey: fallbackKey)
    }

    // MARK: 校验 / 字段

    static func isValidPhone(_ phone: String) -> Bool {
        let ok = phone.count == 11 && phone.first == "1" && phone.allSatisfy { $0.isNumber }
        guard ok else { return false }
        let second = phone.dropFirst().first.map { String($0) } ?? ""
        return ["3", "4", "5", "6", "7", "8", "9"].contains(second)
    }

    static func smsSecret(for phone: String) -> String {
        qzMD5Hex(String(phone.prefix(3)) + String(phone.suffix(4)) + "klcx")
    }

    static func authFields(_ s: QzSession) -> [(String, String)] {
        [("loginCode", s.loginCode), ("userId", s.userId), ("accountId", s.accountId),
         ("projectId", s.projectId), ("telephone", s.telephone), ("telPhone", s.telephone),
         ("phoneSystem", "ios"), ("version", version)]
    }

    /// 蓝牙三个接口：服务端 2026-12 起要求 iOS 高版本标识（不参与签名），对齐 LinYu v3.2.2
    static let bleVersion = "6.5.34"
    static func bleAuthFields(_ s: QzSession) -> [(String, String)] {
        authFields(s).map { key, value in
            if key == "version" { return (key, bleVersion) }
            return (key, value)
        }
    }

    static func accountOwner(_ s: QzSession) -> String {
        "\(s.userId):\(s.projectId):\(s.accountId)"
    }

    // MARK: HTTP

    private static func enc(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? s
    }

    /// 服务端部分字段（userId/accountId/projectId/金额/单号等）有时返回 JSON 数字，
    /// 统一转成字符串；JSON null 与字面量 "null" 视为空串。对齐 Android JSONObject.optString。
    static func str(_ v: Any?) -> String {
        guard let v = v, !(v is NSNull) else { return "" }
        if let s = v as? String { return s == "null" ? "" : s }
        if let n = v as? NSNumber { return n.stringValue }
        return "\(v)"
    }

    /// 布尔字段兼容：Bool / NSNumber / "1" / "true"
    static func flag(_ v: Any?) -> Bool {
        if let b = v as? Bool { return b }
        if let n = v as? NSNumber { return n.boolValue }
        if let s = v as? String { return s == "1" || s.lowercased() == "true" }
        return false
    }

    private static func asInt(_ v: Any?) -> Int {
        if let n = v as? Int { return n }
        if let d = v as? Double { return Int(d) }
        if let b = v as? Bool { return b ? 1 : 0 }
        if let s = v as? String { return Int(s) ?? 0 }
        return 0
    }

    private static func asBool(_ v: Any?) -> Bool {
        if let b = v as? Bool { return b }
        if let n = v as? Int { return n != 0 }
        if let d = v as? Double { return d != 0 }
        if let s = v as? String { return s == "1" || s.lowercased() == "true" }
        return false
    }

    private static func request(path: String, method: String, fields: [(String, String)]) -> [String: Any] {
        var query = ""
        if method == "GET" && !fields.isEmpty {
            query = fields.map { "\(enc($0.0))=\(enc($0.1))" }.joined(separator: "&")
        }
        guard let url = URL(string: base + path + (query.isEmpty ? "" : "?\(query)")) else { return [:] }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 20
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.setValue("JiangxiaHub/0.3 iOS", forHTTPHeaderField: "User-Agent")
        if let pid = fields.first(where: { $0.0 == "projectId" })?.1, pid != "0" {
            req.setValue(pid, forHTTPHeaderField: "Config-Project")
            req.setValue(configKeys, forHTTPHeaderField: "Config-Keys")
        }
        if method == "POST" {
            req.httpBody = fields.map { "\(enc($0.0))=\(enc($0.1))" }.joined(separator: "&").data(using: .utf8)
            req.setValue("application/x-www-form-urlencoded; charset=UTF-8", forHTTPHeaderField: "Content-Type")
        }
        let sem = DispatchSemaphore(value: 0)
        var body: [String: Any] = [:]
        var statusCode = 0
        URLSession.shared.dataTask(with: req) { data, resp, _ in
            if let http = resp as? HTTPURLResponse { statusCode = http.statusCode }
            if let data = data, let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                body = obj
            }
            sem.signal()
        }.resume()
        _ = sem.wait(timeout: .now() + 25)
        body["_httpStatus"] = statusCode
        return body
    }

    private static func parseResult(_ j: [String: Any]) -> QzApiResult {
        let code = asInt(j["errorCode"])
        let ok = (j["success"] as? Bool ?? asBool(j["success"])) && code == 0
        let msg = str(j["errorMessage"])
        let message = msg.isEmpty ? (ok ? "成功" : "接口请求失败") : msg
        return QzApiResult(ok: ok, message: message, data: j["data"] as? [String: Any], code: code)
    }

    // MARK: 接口

    static func sendSms(_ phone: String) throws -> QzApiResult {
        guard isValidPhone(phone) else { throw QizhiError.message("请输入有效的手机号") }
        let j = request(path: "/user/verification/code/get", method: "GET",
                        fields: [("telephone", phone), ("typeId", "3"), ("platform", "1"), ("secret", smsSecret(for: phone))])
        return parseResult(j)
    }

    static func loginSms(phone: String, code: String) throws -> (QzSession?, String) {
        guard isValidPhone(phone) else { throw QizhiError.message("请输入有效的手机号") }
        guard code.count == 6, code.allSatisfy({ $0.isNumber }) else { throw QizhiError.message("请输入6位短信验证码") }
        let j = request(path: "/user/registerAndLogin", method: "POST",
                        fields: [("telephone", phone), ("smsCode", code), ("type", "5"), ("phoneSystem", "ios"), ("version", version)])
        guard let data = j["data"] as? [String: Any] else {
            let m = str(j["errorMessage"])
            return (nil, m.isEmpty ? "登录失败" : m)
        }
        var account = (data["userAccount"] as? [String: Any]) ?? [:]
        if account.isEmpty, let arr = data["userAccount"] as? [[String: Any]], let first = arr.first { account = first }
        let session = QzSession(telephone: phone,
                                loginCode: str(data["loginCode"]),
                                userId: str(data["userId"]),
                                accountId: str(account["accountId"]),
                                projectId: str(account["projectId"]),
                                userName: str(account["name"]))
        let success = asBool(j["success"])
        if !success || session.loginCode.isEmpty || session.userId.isEmpty || session.accountId.isEmpty || session.projectId.isEmpty {
            let m = str(j["errorMessage"])
            return (nil, (!success && !m.isEmpty) ? m : "登录响应缺少账户或项目字段，请稍后重试")
        }
        return (session, "登录成功")
    }

    static func wallet(_ s: QzSession) -> QzApiResult {
        parseResult(request(path: "/account/wallet", method: "GET", fields: authFields(s)))
    }

    static func fullDeviceByMac(_ s: QzSession, mac: String) -> (QzApiResult, QzDeviceInfo?) {
        let j = request(path: "/device/info/mac", method: "GET", fields: authFields(s) + [("macAddress", mac)])
        let api = parseResult(j)
        guard let d = api.data else { return (api, nil) }
        let isBle = d["isBle"].flatMap { v -> Bool? in
            if let b = v as? Bool { return b }
            if let n = v as? Int { return n != 0 }
            if let n = v as? Double { return n != 0 }
            if let str = v as? String { return str == "1" || str.lowercased() == "true" }
            return nil
        }
        let nameStr = str(d["deviceName"])
        let macStr = str(d["macAddress"])
        let projStr = str(d["projectId"])
        let info = QzDeviceInfo(id: str(d["deviceId"]),
                                name: nameStr.isEmpty ? "热水设备" : nameStr,
                                sn: str(d["snCode"]),
                                mac: macStr.isEmpty ? mac : macStr,
                                withhold: str(d["withholdMoney"]),
                                online: asInt(d["onlineStatusId"]),
                                bigTypeId: asInt(d["bigTypeId"]),
                smallTypeId: asInt(d["smallTypeId"]),
                projectId: projStr.isEmpty ? s.projectId : projStr,
                                isBle: isBle,
                                bigTypeName: str(d["bigTypeName"]),
                                smallTypeName: str(d["smallTypeName"]),
                                realMac: str(d["realMac"]))
        return (api, info)
    }

    /// 同一登录用户在各关联项目下的账户；不猜其他用户、无效 ID 或同项目多账户。
    /** 每个项目下的全部账户，扫码/附近设备逐账户尝试，避免同项目多账户被过滤。 */
    static func projectAccountGroups(_ s: QzSession) -> [String: [String]] {
        let j = request(path: "/user/project/list", method: "GET", fields: authFields(s))
        var grouped: [String: [String: Bool]] = [s.projectId: [s.accountId: true]]
        if let raw = j["data"] as? [[String: Any]] {
            for item in raw {
                let uid = str(item["userId"])
                if !uid.isEmpty, uid != s.userId { continue }
                let project = str(item["projectId"])
                let account = str(item["accountId"])
                guard let p = Int64(project), p > 0, let a = Int64(account), a > 0 else { continue }
                grouped[project, default: [:]][account] = true
            }
        }
        return grouped.mapValues { Array($0.keys) }
    }

    static func projectAccounts(_ s: QzSession) -> [String: String] {
        let j = request(path: "/user/project/list", method: "GET", fields: authFields(s))
        guard let raw = j["data"] as? [[String: Any]] else { return [s.projectId: s.accountId] }
        var grouped: [String: [String: Bool]] = [:]
        for item in raw {
            let uid = str(item["userId"])
            if !uid.isEmpty, uid != s.userId { continue }
            let project = str(item["projectId"])
            let account = str(item["accountId"])
            guard let p = Int64(project), p > 0, let a = Int64(account), a > 0 else { continue }
            grouped[project, default: [:]][account] = true
        }
        var out: [String: String] = [:]
        for (project, accounts) in grouped where accounts.count == 1 {
            out[project] = accounts.keys.first
        }
        out[s.projectId] = s.accountId
        return out
    }

    static func currentOrder(_ s: QzSession, sn: String) -> QzApiResult {
        parseResult(request(path: "/order/tcpDevice/query/rateOrder/using", method: "POST",
                            fields: authFields(s) + [("xfModel", "0"), ("snCode", sn)]))
    }

    static func start(_ s: QzSession, sn: String) -> QzApiResult {
        parseResult(request(path: "/order/tcpDevice/downRate/rateOrder", method: "POST",
                            fields: authFields(s) + [("xfModel", "0"), ("snCode", sn)]))
    }

    static func startResult(_ s: QzSession, sn: String) -> QzApiResult {
        parseResult(request(path: "/order/tcpDevice/query/downRateResult", method: "POST",
                            fields: authFields(s) + [("snCode", sn)]))
    }

    static func stop(_ s: QzSession, sn: String, order: String) -> QzApiResult {
        parseResult(request(path: "/order/tcpDevice/closeOrder", method: "POST",
                            fields: authFields(s) + [("snCode", sn), ("orderNo", order)]))
    }

    static func consumeResult(_ s: QzSession, sn: String, order: String) -> QzApiResult {
        parseResult(request(path: "/order/consumeOrder/result/query", method: "POST",
                            fields: authFields(s) + [("snCode", sn), ("orderNo", order)]))
    }

    static func queryUsing(_ s: QzSession, sn: String) -> QzOrderQuery {
        let j = request(path: "/order/tcpDevice/query/rateOrder/using", method: "POST",
                        fields: authFields(s) + [("xfModel", "0"), ("snCode", sn)])
        let data = j["data"] as? [String: Any]
        let code = asInt(j["errorCode"])
        let order = str(data?["orderNo"])
        let ok = (asBool(j["success"]) || code == 307) && !(code == 307 && order.isEmpty)
        return QzOrderQuery(apiOk: ok, orderNo: order,
                            isOwner: asBool(data?["isOwner"]), errorCode: code)
    }
    /** 查询订单结算结果；true=仍未结算预扣，false=已结算/其他，nil=网络或接口异常。 */
    static func unsettledPreDeduct(_ s: QzSession, sn: String, order: String) -> Bool? {
        if order.isEmpty { return false }
        let r = consumeResult(s, sn: sn, order: order)
        guard r.ok else { return nil }
        guard let d = r.data else { return false }
        guard let consume = (d["consumeMoney"] as? NSNumber)?.doubleValue,
              let pre = (d["preDeductMoney"] as? NSNumber)?.doubleValue,
              let preAfter = (d["preDeductMoneyAfter"] as? NSNumber)?.doubleValue else { return false }
        return consume == 0 && pre > 0 && preAfter == pre
    }

    static func bleRate(_ s: QzSession, deviceId: String, mac: String, macType: String,
                        bigTypeId: String, smallTypeId: String, proto: String, random: String,
                        xfModel: String, signature: String) -> (QzApiResult, QzBleRate?) {
        let fields = bleAuthFields(s) + [
            ("deviceId", deviceId), ("macAddress", mac), ("macType", macType),
            ("bigTypeId", bigTypeId), ("smallTypeId", smallTypeId), ("protocolType", proto),
            ("randomNumber", random.lowercased()), ("xfModel", xfModel), ("signature", signature)
        ]
        let j = request(path: "/order/downRate/bluetooth/rateOrder", method: "POST", fields: fields)
        let d = j["data"] as? [String: Any]
        let rate = d.map {
            QzBleRate(downData: str($0["downData"]),
                      consumeDate: str($0["consumeDate"]),
                      orderNo: str($0["orderNo"]))
        }
        return (parseResult(j), rate)
    }

    static func bleUpload(_ s: QzSession, proto: String, random: String, xfData: String, signature: String) -> QzApiResult {
        parseResult(request(path: "/order/upload/bluetooth/data", method: "POST",
                            fields: bleAuthFields(s) + [("protocolType", proto), ("randomNumber", random.lowercased()),
                                                        ("xfData", xfData.lowercased()), ("signature", signature)]))
    }

    static func bleFail(_ s: QzSession, consumeDate: String, signature: String) -> QzApiResult {
        parseResult(request(path: "/order/upload/bluetooth/fail", method: "POST",
                            fields: bleAuthFields(s) + [("consumeDate", consumeDate), ("signature", signature)]))
    }

    static func monthBills(_ s: QzSession, month: String, billRequestType: Int = 2) -> (QzApiResult, [QzBill]) {
        let j = request(path: "/order/query/account/bill/list", method: "GET",
                        fields: authFields(s) + [("month", month), ("billRequestType", String(billRequestType))])
        let api = parseResult(j)
        guard let raw = j["data"] as? [[String: Any]] else { return (api, []) }
        var rows: [QzBill] = []
        for item in raw {
            let b = (item["consumeBillDTO"] as? [String: Any]) ?? item
            rows.append(QzBill(orderId: str(b["orderId"]),
                               date: str(b["consumeDate"]),
                               money: str(b["consumeMoney"]),
                               description: str(b["description"]),
                               orderNo: str(b["orderNo"]),
                               deviceTypeName: str(b["deviceTypeName"]),
                               deviceDescription: str(b["deviceDescription"])))
        }
        return (api, rows)
    }
}
