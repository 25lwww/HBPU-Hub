import Foundation
import CryptoKit
import CommonCrypto

// MARK: - 顺丰取件模型（SF 前缀，避免与其它 iOS 文件冲突）

/// 快递取件来源（对应 Android domain/pickup/PickupModels.kt 的 PickupSource）。
enum SFPickupSource: String, Codable, Equatable {
    case sms = "SMS"
    case notification = "NOTIFICATION"
    case manual = "MANUAL"
    case pdd = "PDD"
    case taobao = "TAOBAO"
    case jd = "JD"
    case sf = "SF"

    var displayName: String {
        switch self {
        case .sms: return "短信"
        case .notification: return "通知"
        case .manual: return "自定义包裹"
        case .pdd: return "拼多多"
        case .taobao: return "淘宝"
        case .jd: return "京东"
        case .sf: return "顺丰"
        }
    }

    var isPlatform: Bool { self == .pdd || self == .taobao || self == .jd || self == .sf }
    var isLocalExtract: Bool { self == .sms || self == .notification }
}

/// 界面归并后的四态（对应 PickupUiStatus）。
enum SFPickupUiStatus: String, Codable, Equatable {
    case waitPickup = "WAIT_PICKUP"
    case inTransit = "IN_TRANSIT"
    case unshipped = "UNSHIPPED"
    case picked = "PICKED"
}

/// 平台登录方式（对应 PickupLoginMode）。
enum SFPickupLoginMode: String, Codable, Equatable {
    case smsCode = "SMS_CODE"
    case smsAndCaptcha = "SMS_AND_CAPTCHA"
}

/// 物流轨迹点（对应 TrackPoint）。
struct SFTrackPoint: Codable, Equatable {
    var time: String
    var opName: String
    var description: String

    init(time: String = "", opName: String = "", description: String = "") {
        self.time = time
        self.opName = opName
        self.description = description
    }
}

/// 物流详情（对应 PickupDetail）。
struct SFPickupDetail: Codable, Equatable {
    var courier: String?
    var fromTo: String?
    var goodsName: String?
    var sender: String?
    var receiver: String?
    var statusDesc: String?
    var trackingNo: String?
    var tracks: [SFTrackPoint]
    var pickupCode: String?
    var station: String?

    init(
        courier: String? = "",
        fromTo: String? = "",
        goodsName: String? = "",
        sender: String? = "",
        receiver: String? = "",
        statusDesc: String? = "",
        trackingNo: String? = "",
        tracks: [SFTrackPoint] = [],
        pickupCode: String? = nil,
        station: String? = nil
    ) {
        self.courier = courier
        self.fromTo = fromTo
        self.goodsName = goodsName
        self.sender = sender
        self.receiver = receiver
        self.statusDesc = statusDesc
        self.trackingNo = trackingNo
        self.tracks = tracks
        self.pickupCode = pickupCode
        self.station = station
    }
}

/// 一个包裹（对应 PickupPackage）。
struct SFPickupPackage: Codable, Equatable {
    var id: String
    var source: SFPickupSource
    var code: String
    var qrContent: String?
    var station: String
    var stationAddress: String?
    var summary: String?
    var trackingNo: String?
    var orderNo: String?
    var courier: String?
    var arrivedAt: Int64
    var status: SFPickupUiStatus
    var pickedAt: Int64?
    var raw: String?
    var updatedAt: Int64
    var detail: SFPickupDetail?
    var codeCheckedAt: Int64?

    init(
        id: String,
        source: SFPickupSource,
        code: String = "",
        qrContent: String? = nil,
        station: String = "",
        stationAddress: String? = nil,
        summary: String? = nil,
        trackingNo: String? = nil,
        orderNo: String? = nil,
        courier: String? = nil,
        arrivedAt: Int64,
        status: SFPickupUiStatus = .waitPickup,
        pickedAt: Int64? = nil,
        raw: String? = nil,
        updatedAt: Int64? = nil,
        detail: SFPickupDetail? = nil,
        codeCheckedAt: Int64? = nil
    ) {
        self.id = id
        self.source = source
        self.code = code
        self.qrContent = qrContent
        self.station = station
        self.stationAddress = stationAddress
        self.summary = summary
        self.trackingNo = trackingNo
        self.orderNo = orderNo
        self.courier = courier
        self.arrivedAt = arrivedAt
        self.status = status
        self.pickedAt = pickedAt
        self.raw = raw
        self.updatedAt = updatedAt ?? arrivedAt
        self.detail = detail
        self.codeCheckedAt = codeCheckedAt
    }
}

/// 按运单号查驿站的结果（对应 StationLookup）。
struct SFStationLookup: Codable, Equatable {
    var code: String?
    var station: String?
    var picked: Bool

    init(code: String? = nil, station: String? = nil, picked: Bool = false) {
        self.code = code
        self.station = station
        self.picked = picked
    }
}

/// 取件身份码（对应 IdentityCode）。
struct SFIdentityCode: Codable, Equatable {
    var source: SFPickupSource
    var type: String
    var content: String
    var expireAt: Int64?

    init(source: SFPickupSource, type: String, content: String, expireAt: Int64? = nil) {
        self.source = source
        self.type = type
        self.content = content
        self.expireAt = expireAt
    }
}

/// 平台会话凭证（对应 PickupCredential）。
struct SFPickupCredential: Codable, Equatable {
    var source: SFPickupSource
    var token: String
    var extra: [String: String]
    var capturedAt: Int64

    init(
        source: SFPickupSource,
        token: String,
        extra: [String: String] = [:],
        capturedAt: Int64 = 0
    ) {
        self.source = source
        self.token = token
        self.extra = extra
        self.capturedAt = capturedAt
    }
}

/// 适配器统一错误（对应 Android 的 PickupError，仅保留顺丰相关语义）。
enum SFPickupError: Error, LocalizedError, Equatable {
    case needsRelogin
    case needActivate(detail: String)
    case rateLimited
    case network(String)
    case parse(String)
    case unsupported
    case loginFailed(String)
    case needsVerification(verificationUrl: String, cookies: [String: String])
    case phoneTailRequired

    var errorDescription: String? {
        switch self {
        case .needsRelogin: return "登录已失效"
        case .needActivate(let detail): return detail
        case .rateLimited: return "请求过于频繁"
        case .network(let detail): return "网络错误：\(detail)"
        case .parse(let detail): return "解析失败：\(detail)"
        case .unsupported: return "不支持"
        case .loginFailed(let reason): return reason
        case .needsVerification: return "需要完成安全验证"
        case .phoneTailRequired: return "需要验证收件手机后 4 位"
        }
    }
}

// MARK: - 小工具（对应 PickupPlatformSupport.kt 中顺丰用到的部分）

enum SFPickupSupport {
    static func nowMillis() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }

    /// Kotlin isBlank 等价：空串或全为空白字符。
    static func isBlank(_ text: String?) -> Bool {
        guard let text = text else { return true }
        return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    static func hex(_ bytes: [UInt8]) -> String {
        let digits = Array("0123456789abcdef".utf8)
        var out = [UInt8]()
        out.reserveCapacity(bytes.count * 2)
        for byte in bytes {
            out.append(digits[Int(byte >> 4)])
            out.append(digits[Int(byte & 0x0F)])
        }
        return String(decoding: out, as: UTF8.self)
    }

    static func md5Hex(_ text: String) -> String {
        let digest = Insecure.MD5.hash(data: Data(text.utf8))
        return hex(Array(digest))
    }

    static func sha1Bytes(_ text: String) -> [UInt8] {
        let digest = Insecure.SHA1.hash(data: Data(text.utf8))
        return Array(digest)
    }

    static func parseJSONObject(_ text: String) -> [String: Any]? {
        guard let data = text.data(using: .utf8) else { return nil }
        guard let parsed = try? JSONSerialization.jsonObject(with: data, options: []),
              let object = parsed as? [String: Any] else { return nil }
        return object
    }

    /// 把 JSON 容器序列化为紧凑 JSON 字符串（对应 Kotlin JsonObject.toString()）。
    static func jsonString(_ value: Any) -> String {
        if JSONSerialization.isValidJSONObject(value),
           let data = try? JSONSerialization.data(withJSONObject: value, options: [.withoutEscapingSlashes]),
           let text = String(data: data, encoding: .utf8) {
            return text
        }
        return String(describing: value)
    }

    /// 请求体序列化；使用与发送内容一致的字符串参与签名。
    static func jsonBody(_ object: [String: Any]) -> String {
        guard JSONSerialization.isValidJSONObject(object),
              let data = try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys, .withoutEscapingSlashes]),
              let text = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return text
    }

    static func isJSONBool(_ value: Any) -> Bool {
        guard let number = value as? NSNumber else { return false }
        return CFGetTypeID(number) == CFBooleanGetTypeID()
    }

    /// 数字转字符串：整数原样，浮点保留小数形式（贴近 kotlinx JsonPrimitive.content）。
    static func numberString(_ number: NSNumber) -> String {
        if CFNumberIsFloatType(number) {
            return String(describing: number)
        }
        return number.stringValue
    }

    /// 对应 Kotlin JsonObject.str(key)：非空原始值转字符串，空串 / null / 容器返回 nil。
    static func str(_ object: [String: Any], _ key: String) -> String? {
        guard let value = object[key], !(value is NSNull) else { return nil }
        let text: String
        if let string = value as? String {
            text = string
        } else if let number = value as? NSNumber {
            if isJSONBool(number) {
                text = number.boolValue ? "true" : "false"
            } else {
                text = numberString(number)
            }
        } else {
            return nil
        }
        return text.isEmpty ? nil : text
    }

    /// 对应 Kotlin JsonObject.bool(key)。
    static func bool(_ object: [String: Any], _ key: String) -> Bool? {
        guard let value = object[key], !(value is NSNull) else { return nil }
        if let number = value as? NSNumber, isJSONBool(number) {
            return number.boolValue
        }
        if let string = value as? String {
            if string == "true" { return true }
            if string == "false" { return false }
        }
        return nil
    }

    static func arr(_ object: [String: Any], _ key: String) -> [Any]? {
        object[key] as? [Any]
    }

    static func obj(_ object: [String: Any], _ key: String) -> [String: Any]? {
        object[key] as? [String: Any]
    }

    /// 同时拆开多行与合并后的 Set-Cookie 头（URLSession 的 allHeaderFields 可能把多条 Cookie 用逗号拼接）。
    static func splitSetCookieHeader(_ value: String) -> [String] {
        if value.contains("\n") || value.contains("\r") {
            return value
                .split(whereSeparator: { $0 == "\n" || $0 == "\r" })
                .map { String($0).trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty }
        }
        guard let regex = try? NSRegularExpression(pattern: ",\\s*(?=[^;,=\\s]+=)", options: []) else {
            return [value]
        }
        let ns = value as NSString
        let matches = regex.matches(in: value, options: [], range: NSRange(location: 0, length: ns.length))
        if matches.isEmpty { return [value] }
        var parts: [String] = []
        var start = 0
        for match in matches {
            parts.append(ns.substring(with: NSRange(location: start, length: match.range.location - start)))
            start = match.range.location + match.range.length
        }
        parts.append(ns.substring(from: start))
        return parts
    }
}

// MARK: - 顺丰 kv 信封解密（对应 SfCrypto.kt）

/// 顺丰 kv 信封解密：key = SHA1("iYsM5rKhgq2NNoMX" + k) 前 16 字节，AES/ECB/PKCS7Padding。
enum SFCrypto {
    private static let kPrefix = "iYsM5rKhgq2NNoMX"

    static func decryptKv(k: String, v: String) throws -> String {
        let digest = SFPickupSupport.sha1Bytes(kPrefix + k)
        let key = Array(digest.prefix(16))
        guard key.count == 16 else {
            throw SFPickupError.parse("响应 AES 解密失败")
        }
        guard let cipherData = Data(base64Encoded: v) else {
            throw SFPickupError.parse("响应 AES 解密失败")
        }
        let cipherBytes = [UInt8](cipherData)
        guard !cipherBytes.isEmpty else {
            throw SFPickupError.parse("响应 AES 解密失败")
        }
        var output = [UInt8](repeating: 0, count: cipherBytes.count + kCCBlockSizeAES128)
        var outputLength = 0
        let status = CCCrypt(
            CCOperation(kCCDecrypt),
            CCAlgorithm(kCCAlgorithmAES),
            CCOptions(kCCOptionECBMode | kCCOptionPKCS7Padding),
            key,
            kCCKeySizeAES128,
            nil,
            cipherBytes,
            cipherBytes.count,
            &output,
            output.count,
            &outputLength
        )
        guard status == kCCSuccess else {
            throw SFPickupError.parse("响应 AES 解密失败")
        }
        let plain = Data(output.prefix(outputLength))
        guard let text = String(data: plain, encoding: .utf8) else {
            throw SFPickupError.parse("响应 AES 解密失败")
        }
        return text
    }
}

// MARK: - 顺丰 e-mini 请求签名（对应 SfSigner.kt）

enum SFSigner {
    private static let secretKey = "VMnINXNTHW9ij3Il"

    static func signedHeaders(
        method: String,
        token: String,
        body: String?,
        query: [(String, String)] = [],
        now: Int64 = SFPickupSupport.nowMillis(),
        nonce: String = UUID().uuidString.lowercased()
    ) -> [String: String] {
        var tree: [String: String] = [:]
        tree["METHOD"] = method.uppercased()
        tree["X-Ca-Sign-Type"] = "MD5"
        tree["X-Ca-Nonce"] = nonce
        tree["X-Ca-Timestamp"] = String(now)
        tree["YJY-Auth"] = token
        for (key, value) in query {
            tree[key] = value
        }
        if let body = body, !body.isEmpty {
            tree["BODY"] = SFPickupSupport.md5Hex(body)
        }
        let sortedKeys = tree.keys.sorted { $0.utf16.lexicographicallyPrecedes($1.utf16) }
        var builder = ""
        for key in sortedKeys {
            let value = tree[key] ?? ""
            if !value.isEmpty {
                builder += key
                builder += "="
                builder += value
                builder += "&"
            }
        }
        builder += "key="
        builder += secretKey
        return [
            "X-Ca-Sign-Type": "MD5",
            "X-Ca-Nonce": nonce,
            "X-Ca-Timestamp": String(now),
            "X-Ca-Signature": SFPickupSupport.md5Hex(builder),
            "YJY-Auth": token,
        ]
    }

    /// e-mini 时间片参数（`(now - 1640010000) + "ACS" + str`）。
    static func timeSlice(nowMs: Int64, str: String) -> String {
        "\(nowMs - 1640010000)ACS\(str)"
    }
}

// MARK: - HTTP 层（URLSession，async/await，禁止自动跟随重定向以匹配 OkHttp 配置）

struct SFHttpResponse {
    let code: Int
    let body: String
    let headers: [String: String]
    let setCookies: [String]

    var location: String? {
        for (key, value) in headers where key.lowercased() == "location" {
            return value
        }
        return nil
    }
}

private final class SFNoRedirectDelegate: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}

final class SFPickupHTTP {
    static let shared = SFPickupHTTP()

    private let session: URLSession
    private let redirectDelegate: SFNoRedirectDelegate

    private init() {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieAcceptPolicy = .never
        configuration.httpCookieStorage = nil
        configuration.urlCache = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 20
        configuration.timeoutIntervalForResource = 60
        let delegate = SFNoRedirectDelegate()
        redirectDelegate = delegate
        session = URLSession(configuration: configuration, delegate: delegate, delegateQueue: nil)
    }

    func request(
        url: String,
        method: String = "GET",
        headers: [String: String] = [:],
        body: String? = nil
    ) async throws -> SFHttpResponse {
        guard let urlObject = URL(string: url) else {
            throw SFPickupError.network("无效的 URL")
        }
        let methodUpper = method.uppercased()
        var request = URLRequest(url: urlObject)
        request.httpMethod = methodUpper
        request.timeoutInterval = 20
        for (key, value) in headers {
            request.setValue(value, forHTTPHeaderField: key)
        }
        if methodUpper != "GET" {
            request.httpBody = Data((body ?? "").utf8)
        }
        let targetSession = session
        return try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<SFHttpResponse, Error>) in
            let task = targetSession.dataTask(with: request) { data, response, error in
                if let error = error {
                    continuation.resume(throwing: SFPickupError.network(error.localizedDescription))
                    return
                }
                guard let http = response as? HTTPURLResponse else {
                    continuation.resume(throwing: SFPickupError.network("无 HTTP 响应"))
                    return
                }
                let bodyText = data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
                var responseHeaders: [String: String] = [:]
                var setCookies: [String] = []
                for (key, value) in http.allHeaderFields {
                    let keyText = String(describing: key)
                    let valueText = String(describing: value)
                    responseHeaders[keyText] = valueText
                    if keyText.lowercased() == "set-cookie" {
                        setCookies.append(contentsOf: SFPickupSupport.splitSetCookieHeader(valueText))
                    }
                }
                continuation.resume(
                    returning: SFHttpResponse(
                        code: http.statusCode,
                        body: bodyText,
                        headers: responseHeaders,
                        setCookies: setCookies
                    )
                )
            }
            task.resume()
        }
    }
}

// MARK: - 异步互斥（对应 Kotlin Mutex.withLock）

actor SFAsyncMutex {
    private var locked = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    func lock() async {
        if !locked {
            locked = true
            return
        }
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            waiters.append(continuation)
        }
    }

    func unlock() {
        if waiters.isEmpty {
            locked = false
        } else {
            let next = waiters.removeFirst()
            next.resume()
        }
    }
}

// MARK: - 顺丰 MIMP H5 登录链路（对应 SfMimpClient.kt）

final class SFMimpClient {
    private let base = "https://mcs-mimp-web.sf-express.com"

    private let authExpiredCodes: Set<String> = [
        "401", "10001", "10002", "100111", "NOT_LOGIN", "USER_NOT_LOGIN", "SESSION_EXPIRED", "S0001",
    ]

    private let authExpiredKeywords: [String] = [
        "未登录", "请登录", "请先登录", "登录失效", "登录已失效", "登录过期", "登录超时",
        "重新登录", "会话失效", "会话已失效", "会话过期", "未认证",
        "not login", "session expired", "session invalid", "login required",
    ]

    private static let ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36"

    /// 只有明确的登录/会话失效才判掉线；普通的「超时/失效/token」业务错误不误判为掉线。
    private func isAuthExpired(code: String, msg: String) -> Bool {
        if !SFPickupSupport.isBlank(code) && code != "null" && authExpiredCodes.contains(code.uppercased()) {
            return true
        }
        let text = msg.lowercased()
        return authExpiredKeywords.contains { text.contains($0) }
    }

    private func mimpHeaders(timestamp: Int64, cookie: String? = nil) -> [String: String] {
        let signature = SFPickupSupport.md5Hex(
            "token=wwesldfs29aniversaryvdld29&timestamp=\(timestamp)&sysCode=MCS-MIMP-CORE"
        )
        var headers: [String: String] = [
            "User-Agent": SFMimpClient.ua,
            "Accept": "application/json, text/plain, */*",
            "Content-Type": "application/json;charset=UTF-8",
            "timestamp": String(timestamp),
            "signature": signature,
            "sysCode": "MCS-MIMP-CORE",
            "channel": "weixin",
            "platform": "OTHER",
            "Origin": base,
            "Referer": base + "/login",
        ]
        if let cookie = cookie, !SFPickupSupport.isBlank(cookie) {
            headers["Cookie"] = cookie
        }
        return headers
    }

    private func checkHttp(_ resp: SFHttpResponse) throws -> String {
        if resp.code == 401 {
            throw SFPickupError.needsRelogin
        }
        if (300...399).contains(resp.code),
           let location = resp.location,
           location.lowercased().contains("login") {
            throw SFPickupError.needsRelogin
        }
        if !(200...299).contains(resp.code) {
            throw SFPickupError.network("HTTP \(resp.code)")
        }
        return resp.body
    }

    /// 对应 Kotlin parseMap：布尔原始值转 Bool，数字转字符串，字符串原样，容器转 JSON 串。
    private func normalizedMap(_ object: [String: Any]) -> [String: Any] {
        var out: [String: Any] = [:]
        for (key, value) in object {
            if value is NSNull {
                out[key] = "null"
            } else if let string = value as? String {
                out[key] = string
            } else if let number = value as? NSNumber {
                if SFPickupSupport.isJSONBool(number) {
                    out[key] = number.boolValue
                } else {
                    out[key] = SFPickupSupport.numberString(number)
                }
            } else {
                out[key] = SFPickupSupport.jsonString(value)
            }
        }
        return out
    }

    private func bizCheck(_ json: [String: Any], label: String) throws {
        let object = normalizedMap(json)
        let code = (object["errorCode"] as? String) ?? ""
        if !code.isEmpty && code != "null" {
            let msg = (object["errorMessage"] as? String)
                ?? (object["message"] as? String)
                ?? code
            if isAuthExpired(code: code, msg: msg) {
                throw SFPickupError.needsRelogin
            }
            throw SFPickupError.parse("\(label)：\(msg)")
        }
        if let success = object["success"] as? Bool, success == false {
            let msg = (object["errorMessage"] as? String)
                ?? (object["message"] as? String)
                ?? "未知错误"
            throw SFPickupError.parse("\(label)：\(msg)")
        }
    }

    private func parseOrThrow(_ body: String) throws -> [String: Any] {
        guard let object = SFPickupSupport.parseJSONObject(body) else {
            throw SFPickupError.parse("响应非 JSON 对象")
        }
        return object
    }

    func sendValidCode(phone: String, gt: [String: String]) async throws {
        let payload = SFPickupSupport.jsonBody([
            "sendMobile": phone,
            "captcha_args": [
                "lot_number": gt["lot_number"] ?? "",
                "captcha_output": gt["captcha_output"] ?? "",
                "pass_token": gt["pass_token"] ?? "",
                "gen_time": gt["gen_time"] ?? "",
            ],
        ])
        let resp = try await SFPickupHTTP.shared.request(
            url: base + "/mcs-mimp/sendValidCode",
            method: "POST",
            headers: mimpHeaders(timestamp: SFPickupSupport.nowMillis()),
            body: payload
        )
        let body = try checkHttp(resp)
        let json = try parseOrThrow(body)
        try bizCheck(json, label: "发送验证码失败")
    }

    func loginByMobile(phone: String, smsCode: String) async throws -> String {
        let payload = SFPickupSupport.jsonBody([
            "channel": "WEIXIN",
            "mobile": phone,
            "validCode": smsCode,
            "from": "weixin",
        ])
        let resp = try await SFPickupHTTP.shared.request(
            url: base + "/mcs-mimp/loginByMobile",
            method: "POST",
            headers: mimpHeaders(timestamp: SFPickupSupport.nowMillis()),
            body: payload
        )
        let body = try checkHttp(resp)
        let json = try parseOrThrow(body)
        try bizCheck(json, label: "登录失败")
        var cookies: [(String, String)] = []
        for line in resp.setCookies {
            let firstPart = (line.split(separator: ";", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            guard let index = firstPart.firstIndex(of: "="), index != firstPart.startIndex else { continue }
            let name = String(firstPart[firstPart.startIndex..<index]).trimmingCharacters(in: .whitespacesAndNewlines)
            let value = String(firstPart[firstPart.index(after: index)...]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !name.isEmpty {
                if let existing = cookies.firstIndex(where: { $0.0 == name }) {
                    cookies[existing].1 = value
                } else {
                    cookies.append((name, value))
                }
            }
        }
        let hasSession = cookies.contains { pair in
            pair.0 == "sessionId" || pair.0 == "JSESSIONID" || pair.0.contains("login_user_id_")
        }
        guard hasSession else {
            throw SFPickupError.parse("登录失败：响应未携带 MIMP 会话 Cookie")
        }
        return cookies.map { "\($0.0)=\($0.1)" }.joined(separator: "; ")
    }

    func queryStudentWaittingWaybill(cookieHeader: String) async throws -> [Any] {
        let timestamp = SFPickupSupport.nowMillis()
        let resp = try await SFPickupHTTP.shared.request(
            url: base + "/mcs-mimp/commonPost/~memberManage~studentService~queryStudentWaittingWaybill",
            method: "POST",
            headers: mimpHeaders(timestamp: timestamp, cookie: cookieHeader),
            body: "{}"
        )
        let body = try checkHttp(resp)
        let json = try parseOrThrow(body)
        if SFPickupSupport.bool(json, "success") == true {
            return SFPickupSupport.arr(json, "obj") ?? []
        }
        let code = SFPickupSupport.str(json, "errorCode") ?? ""
        let msg = SFPickupSupport.str(json, "errorMessage") ?? SFPickupSupport.str(json, "message") ?? ""
        if isAuthExpired(code: code, msg: msg) {
            throw SFPickupError.needsRelogin
        }
        let fallback = SFPickupSupport.isBlank(code) ? "未知错误" : code
        let text = SFPickupSupport.isBlank(msg) ? fallback : msg
        throw SFPickupError.parse("顺丰查询失败：\(text)")
    }
}

// MARK: - 顺丰适配器（对应 SfAdapter.kt）

/// 顺丰适配器：MIMP H5（短信 + 极验）与 e-mini 小程序两条链路。
/// 协议与字段照 PalmZZU Android 端 SfAdapter / SfMimpClient / SfSigner / SfCrypto 移植。
final class SFAdapter {
    let source: SFPickupSource = .sf
    let loginMode: SFPickupLoginMode = .smsAndCaptcha
    let supportsDetail: Bool = true
    let supportsIdentityCode: Bool = false
    let supportsTrackingSearch: Bool = true
    let pageSize: Int = 10

    private let mimp = SFMimpClient()
    private let throttleGate = SFAsyncMutex()
    private var lastCallAt: Int64 = 0

    private static let baseURL = "https://ant.yshoufa.com"
    private static let pathRouteDetail = "/e-order/order/mini/route/detail"
    private static let pathSearchWaybill = "/e-mini/mini/searchWaybill"
    private static let pathGetWaybillPickupCodeV2 = "/e-mini/warehouse/v2/getWaybillPickupCode"
    private static let pathLoginUserInfo = "/e-uc/user/v2/loginUserInfo"
    private static let minCallIntervalMs: Int64 = 3000
    private static let jitterMs: Int64 = 1000
    private static let ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36"

    private func throttle() async {
        await throttleGate.lock()
        let now = SFPickupSupport.nowMillis()
        let gap = lastCallAt + SFAdapter.minCallIntervalMs + Int64.random(in: 0...SFAdapter.jitterMs) - now
        if gap > 0 {
            try? await Task<Never, Never>.sleep(nanoseconds: UInt64(gap) * 1_000_000)
        }
        lastCallAt = SFPickupSupport.nowMillis()
        await throttleGate.unlock()
    }

    private func call(
        token: String,
        method: String,
        path: String,
        body: String? = nil,
        query: [(String, String)] = []
    ) async throws -> [String: Any] {
        await throttle()
        var headers = SFSigner.signedHeaders(method: method, token: token, body: body, query: query)
        headers["User-Agent"] = SFAdapter.ua
        headers["Accept"] = "application/json, text/plain, */*"
        if body != nil {
            headers["Content-Type"] = "application/json; charset=utf-8"
        }
        let url: String
        if query.isEmpty {
            url = SFAdapter.baseURL + path
        } else {
            let queryString = query.map { "\($0.0)=\($0.1)" }.joined(separator: "&")
            url = SFAdapter.baseURL + path + "?" + queryString
        }
        let resp = try await SFPickupHTTP.shared.request(
            url: url,
            method: method,
            headers: headers,
            body: body
        )
        if resp.code == 401 {
            throw SFPickupError.needsRelogin
        }
        if !(200...299).contains(resp.code) {
            throw SFPickupError.network("HTTP \(resp.code)")
        }
        guard let root = SFPickupSupport.parseJSONObject(resp.body) else {
            throw SFPickupError.parse("响应不是 JSON 对象")
        }
        return try decryptEnvelope(root)
    }

    private func decryptEnvelope(_ object: [String: Any]) throws -> [String: Any] {
        guard let k = SFPickupSupport.str(object, "k"),
              let v = SFPickupSupport.str(object, "v") else {
            return object
        }
        let plain: String
        do {
            plain = try SFCrypto.decryptKv(k: k, v: v)
        } catch let error as SFPickupError {
            throw error
        } catch {
            throw SFPickupError.parse("响应 AES 解密失败")
        }
        guard let decrypted = SFPickupSupport.parseJSONObject(plain) else {
            throw SFPickupError.parse("解密后响应非 JSON 对象")
        }
        return decrypted
    }

    private func requireData(_ object: [String: Any]) throws -> Any? {
        let success = SFPickupSupport.bool(object, "success")
        let code = SFPickupSupport.str(object, "code")
        let ok = success == true || (success == nil && (code ?? "200") == "200")
        if !ok {
            let codeText = SFPickupSupport.str(object, "code") ?? ""
            if codeText == "e-mini_200_B_101" {
                throw SFPickupError.needsRelogin
            }
            let msg = SFPickupSupport.str(object, "msg") ?? ""
            let detail = SFPickupSupport.isBlank(msg)
                ? "业务失败 \(codeText)"
                : "业务失败 \(codeText) \(msg)"
            throw SFPickupError.parse(detail)
        }
        guard let data = object["data"], !(data is NSNull) else { return nil }
        return data
    }

    private func searchWaybillBody(page: Int, billCode: String? = nil, mobileSuffix: String? = nil) -> String {
        var body: [String: Any] = [
            "pageNum": page,
            "pageSize": 10,
            "scanFlag": 0,
        ]
        if let billCode = billCode, !SFPickupSupport.isBlank(billCode) {
            body["billCode"] = billCode
        }
        if let mobileSuffix = mobileSuffix, !SFPickupSupport.isBlank(mobileSuffix) {
            body["mobileSuffix"] = mobileSuffix
        }
        return SFPickupSupport.jsonBody(body)
    }

    private func parseTime(_ raw: String?) -> Int64? {
        guard let raw = raw, !SFPickupSupport.isBlank(raw) else { return nil }
        if let number = Int64(raw) {
            return number < 10_000_000_000 ? number * 1000 : number
        }
        let patterns = ["yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss"]
        for pattern in patterns {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "zh_CN")
            formatter.calendar = Calendar(identifier: .gregorian)
            formatter.timeZone = TimeZone.current
            formatter.dateFormat = pattern
            formatter.isLenient = true
            if let date = formatter.date(from: raw) {
                return Int64(date.timeIntervalSince1970 * 1000)
            }
            // 对应 SimpleDateFormat.parse 接受前缀、忽略尾随字符（如 ".000"）。
            if raw.count > 19 {
                let prefix = String(raw.prefix(19))
                if let date = formatter.date(from: prefix) {
                    return Int64(date.timeIntervalSince1970 * 1000)
                }
            }
        }
        return nil
    }

    private func mapCampusExpress(_ object: [String: Any]) -> SFPickupPackage? {
        let station = SFPickupSupport.str(object, "storeName") ?? ""
        let code = SFPickupSupport.str(object, "pickUpCode") ?? ""
        let waitType = SFPickupSupport.str(object, "waitingPickType") ?? ""
        let trackingNo = SFPickupSupport.str(object, "billCode")
            ?? SFPickupSupport.str(object, "waybillNo")
            ?? SFPickupSupport.str(object, "trackingNo")
        let candidates = [station, code, trackingNo ?? ""]
        guard let idBase = candidates.first(where: { !SFPickupSupport.isBlank($0) }) else { return nil }
        let id = stableId(trackingNo: trackingNo, fallback: idBase)
        let label = waitType == "1" ? "\(station)（丰巢柜）" : station
        var contactParts: [String] = []
        if let origin = SFPickupSupport.str(object, "originateContacts") {
            contactParts.append("寄 \(origin)")
        }
        if let destination = SFPickupSupport.str(object, "destinationContacts") {
            contactParts.append("收 \(destination)")
        }
        let contacts = contactParts.joined(separator: " · ")
        let arrive = parseTime(
            SFPickupSupport.str(object, "inTime")
                ?? SFPickupSupport.str(object, "acceptTime")
                ?? SFPickupSupport.str(object, "opTime")
        ) ?? SFPickupSupport.nowMillis()
        let picked = SFPickupSupport.str(object, "state") == "already_out_warehouse"
            || SFPickupSupport.str(object, "outTime") != nil
        return SFPickupPackage(
            id: id,
            source: .sf,
            code: code,
            station: label,
            summary: SFPickupSupport.isBlank(contacts) ? nil : contacts,
            trackingNo: trackingNo,
            courier: "顺丰速运",
            arrivedAt: arrive,
            status: picked ? .picked : .waitPickup,
            raw: SFPickupSupport.jsonString(object),
            updatedAt: SFPickupSupport.nowMillis()
        )
    }

    private func mapExpress(_ object: [String: Any]) -> SFPickupPackage? {
        guard let billCode = SFPickupSupport.str(object, "billCode")
            ?? SFPickupSupport.str(object, "waybillNo") else { return nil }
        let state = SFPickupSupport.str(object, "state")
        let outTime = SFPickupSupport.str(object, "outTime")
        let status: SFPickupUiStatus
        if state == "wait_out_warehouse" {
            status = .waitPickup
        } else if state == "already_out_warehouse" || outTime != nil {
            status = .picked
        } else {
            status = .inTransit
        }
        let arrive = parseTime(
            SFPickupSupport.str(object, "inTime") ?? SFPickupSupport.str(object, "acceptTime")
        ) ?? SFPickupSupport.nowMillis()
        return SFPickupPackage(
            id: stableId(trackingNo: billCode, fallback: billCode),
            source: .sf,
            code: SFPickupSupport.str(object, "pickupCode") ?? "",
            station: SFPickupSupport.str(object, "stationName") ?? "",
            summary: SFPickupSupport.str(object, "stationAddress"),
            trackingNo: billCode,
            courier: "顺丰速运",
            arrivedAt: arrive,
            status: status,
            raw: SFPickupSupport.jsonString(object),
            updatedAt: SFPickupSupport.nowMillis()
        )
    }

    private func stableId(trackingNo: String?, fallback: String) -> String {
        let tail: String
        if let trackingNo = trackingNo, !SFPickupSupport.isBlank(trackingNo) {
            tail = trackingNo
        } else {
            tail = fallback
        }
        return "sf:\(tail)"
    }

    // MARK: 登录

    func sendSmsCode(phone: String, payload: [String: String] = [:]) async throws {
        let gt = payload.filter { !SFPickupSupport.isBlank($0.value) }
        if gt.isEmpty {
            throw SFPickupError.parse("缺少极验四件套，请先完成滑块验证")
        }
        try await mimp.sendValidCode(phone: phone, gt: gt)
    }

    func loginWithSmsCode(
        phone: String,
        code: String,
        payload: [String: String] = [:]
    ) async throws -> SFPickupCredential {
        let cookie = try await mimp.loginByMobile(phone: phone, smsCode: code)
        return SFPickupCredential(
            source: .sf,
            token: cookie,
            extra: ["mobile": phone, "mimp": "1"],
            capturedAt: SFPickupSupport.nowMillis()
        )
    }

    /// 顺丰链路不会抛出 NeedsVerification，保持与 Android 默认实现一致（抛不支持）。
    func completeVerification(cookies: [String: String]) async throws -> SFPickupCredential {
        throw SFPickupError.unsupported
    }

    // MARK: 只读数据

    func checkAlive(credential: SFPickupCredential) async -> Bool {
        do {
            if credential.extra["mimp"] == "1" {
                _ = try await mimp.queryStudentWaittingWaybill(cookieHeader: credential.token)
            } else {
                _ = try await call(token: credential.token, method: "GET", path: SFAdapter.pathLoginUserInfo)
            }
            return true
        } catch let error as SFPickupError {
            if case .needsRelogin = error { return false }
            return true
        } catch {
            return true
        }
    }

    func fetchExpressList(credential: SFPickupCredential, page: Int) async throws -> [SFPickupPackage] {
        if credential.extra["mimp"] == "1" {
            if page > 1 { return [] }
            let rows = try await mimp.queryStudentWaittingWaybill(cookieHeader: credential.token)
            return rows.compactMap { (row: Any) -> SFPickupPackage? in
                guard let dict = row as? [String: Any] else { return nil }
                return self.mapCampusExpress(dict)
            }
        }
        if page > 1 { return [] }
        let resp = try await call(
            token: credential.token,
            method: "POST",
            path: SFAdapter.pathSearchWaybill,
            body: searchWaybillBody(page: page)
        )
        let data = try requireData(resp)
        let records: [Any] = (data as? [String: Any]).flatMap { SFPickupSupport.arr($0, "records") } ?? []
        return records.compactMap { (row: Any) -> SFPickupPackage? in
            guard let dict = row as? [String: Any] else { return nil }
            return self.mapExpress(dict)
        }
    }

    func fetchPickupCode(credential: SFPickupCredential, item: SFPickupPackage) async throws -> String? {
        if !SFPickupSupport.isBlank(item.code) { return item.code }
        guard let trackingNo = item.trackingNo, !SFPickupSupport.isBlank(trackingNo) else { return nil }
        let body = SFPickupSupport.jsonBody([
            "billCode": trackingNo,
            "expressBrandCode": "SF",
        ])
        let resp = try await call(
            token: credential.token,
            method: "POST",
            path: SFAdapter.pathGetWaybillPickupCodeV2,
            body: body
        )
        let data = try requireData(resp)
        guard let object = data as? [String: Any] else { return nil }
        return SFPickupSupport.str(object, "pickupCode")
            ?? SFPickupSupport.str(object, "code")
            ?? SFPickupSupport.str(object, "pickUpCode")
    }

    func fetchDetail(credential: SFPickupCredential, item: SFPickupPackage) async throws -> SFPickupDetail {
        guard let trackingNo = item.trackingNo, !SFPickupSupport.isBlank(trackingNo) else {
            throw SFPickupError.parse("缺少运单号")
        }
        let resp = try await call(
            token: credential.token,
            method: "GET",
            path: SFAdapter.pathRouteDetail,
            query: [("billCode", trackingNo), ("expressBrandCode", "SF")]
        )
        let data = try requireData(resp)
        let tracks = findTracks(data)
        return SFPickupDetail(
            courier: "顺丰速运",
            statusDesc: tracks.first?.description,
            trackingNo: trackingNo,
            tracks: tracks
        )
    }

    private func findTracks(_ element: Any?) -> [SFTrackPoint] {
        guard let element = element, !(element is NSNull) else { return [] }
        let timeKeys = ["acceptTime", "opTime", "time", "scanTime", "operTime"]
        let descKeys = ["remark", "opDesc", "description", "content", "desc", "opName"]
        if let object = element as? [String: Any] {
            let hasTime = timeKeys.contains { SFPickupSupport.str(object, $0) != nil }
            let hasDesc = descKeys.contains { SFPickupSupport.str(object, $0) != nil }
            if hasTime && hasDesc { return [toTrackPoint(object)] }
            for value in object.values {
                let nested = findTracks(value)
                if !nested.isEmpty { return nested }
            }
            return []
        }
        if let array = element as? [Any] {
            let direct = array.compactMap { $0 as? [String: Any] }.filter { object in
                timeKeys.contains { SFPickupSupport.str(object, $0) != nil }
                    && descKeys.contains { SFPickupSupport.str(object, $0) != nil }
            }
            if !direct.isEmpty { return direct.map { toTrackPoint($0) } }
            for value in array {
                let nested = findTracks(value)
                if !nested.isEmpty { return nested }
            }
            return []
        }
        return []
    }

    private func toTrackPoint(_ object: [String: Any]) -> SFTrackPoint {
        let time = SFPickupSupport.str(object, "acceptTime")
            ?? SFPickupSupport.str(object, "opTime")
            ?? SFPickupSupport.str(object, "time")
            ?? SFPickupSupport.str(object, "scanTime")
            ?? SFPickupSupport.str(object, "operTime")
            ?? ""
        let opName = SFPickupSupport.str(object, "opName")
            ?? SFPickupSupport.str(object, "status")
            ?? ""
        let description = SFPickupSupport.str(object, "remark")
            ?? SFPickupSupport.str(object, "opDesc")
            ?? SFPickupSupport.str(object, "description")
            ?? SFPickupSupport.str(object, "content")
            ?? SFPickupSupport.str(object, "desc")
            ?? ""
        return SFTrackPoint(time: time, opName: opName, description: description)
    }

    func fetchIdentityCode(credential: SFPickupCredential) async throws -> SFIdentityCode {
        throw SFPickupError.unsupported
    }

    /// 顺丰未覆盖「按单号查驿站」；保持 Android 默认实现（返回 nil）。
    func lookupStation(credential: SFPickupCredential, trackingNo: String) async -> SFStationLookup? {
        nil
    }

    func updatedCredential(_ credential: SFPickupCredential) -> SFPickupCredential {
        credential
    }

    func searchByTrackingNo(
        credential: SFPickupCredential,
        trackingNo: String,
        phoneTail: String? = nil
    ) async throws -> SFPickupDetail {
        if credential.extra["mimp"] == "1" {
            throw SFPickupError.parse("MIMP 会话暂不支持单号查询，请使用顺丰令牌登录")
        }
        guard let tail = phoneTail, !SFPickupSupport.isBlank(tail), isFourDigits(tail) else {
            throw SFPickupError.phoneTailRequired
        }
        let resp = try await call(
            token: credential.token,
            method: "POST",
            path: SFAdapter.pathSearchWaybill,
            body: searchWaybillBody(page: 1, billCode: trackingNo, mobileSuffix: tail)
        )
        let data = try requireData(resp)
        let rawRecords: [Any] = (data as? [String: Any]).flatMap { SFPickupSupport.arr($0, "records") } ?? []
        let records = rawRecords.compactMap { $0 as? [String: Any] }
        let lowered = trackingNo.lowercased()
        let matched = records.first { record in
            let bill = SFPickupSupport.str(record, "billCode") ?? SFPickupSupport.str(record, "waybillNo")
            return bill?.lowercased() == lowered
        } ?? records.first
        guard let match = matched else {
            throw SFPickupError.parse("未查询到该运单")
        }
        let state = SFPickupSupport.str(match, "state")
        let statusText: String
        if state == "wait_out_warehouse" {
            statusText = "待取件"
        } else if state == "already_out_warehouse" {
            statusText = "已取件"
        } else {
            statusText = SFPickupSupport.str(match, "statusDesc") ?? "运输中"
        }
        let detail = try? await fetchDetail(credential: credential, item: toPackage(match))
        return SFPickupDetail(
            courier: "顺丰速运",
            sender: SFPickupSupport.str(match, "originateContacts"),
            receiver: SFPickupSupport.str(match, "destinationContacts"),
            statusDesc: statusText,
            trackingNo: trackingNo,
            tracks: detail?.tracks ?? []
        )
    }

    private func toPackage(_ match: [String: Any]) -> SFPickupPackage {
        let bill = SFPickupSupport.str(match, "billCode")
            ?? SFPickupSupport.str(match, "waybillNo")
            ?? ""
        return SFPickupPackage(
            id: stableId(trackingNo: bill, fallback: bill),
            source: .sf,
            code: SFPickupSupport.str(match, "pickupCode") ?? "",
            station: SFPickupSupport.str(match, "stationName") ?? "",
            trackingNo: bill,
            arrivedAt: parseTime(SFPickupSupport.str(match, "inTime")) ?? SFPickupSupport.nowMillis(),
            status: .waitPickup,
            raw: SFPickupSupport.jsonString(match)
        )
    }

    private func isFourDigits(_ text: String) -> Bool {
        let chars = Array(text)
        guard chars.count == 4 else { return false }
        return chars.allSatisfy { $0.isASCII && $0.isNumber }
    }
}
