import Foundation
import CryptoKit

// ============================================================================
// 淘宝 / 菜鸟驿站取件适配器（iOS 移植）
//
// 源文件（Android，Kotlin）：
//   - android/.../data/pickup/platform/taobao/TaobaoAdapter.kt
//   - android/.../data/pickup/platform/taobao/TaobaoClients.kt
//   - android/.../data/pickup/platform/PickupPlatformSupport.kt（所需辅助函数）
//   - android/.../domain/pickup/PickupModels.kt
//   - android/.../domain/pickup/PickupCodeRules.kt
//   - android/.../domain/pickup/PickupStationRules.kt
//
// 依赖：仅 Foundation / CryptoKit（MD5 用 CryptoKit.Insecure.MD5），
//       无第三方库。所有类型与辅助函数加 TB 前缀，避免与其它取件平台移植文件冲突。
//
// 并发：对外方法均为 async/await，网络层用 URLSession 的 completionHandler
//       API + withCheckedThrowingContinuation 封装（URLSession.data(for:) 需要
//       iOS 15+，本封装保证 iOS 14 可编译运行），并用 URLSessionTaskDelegate
//       手动截停 3xx 跳转、手动读写 Cookie（与 Kotlin 的 httpGetFollowing 等价）。
//
// WKWebView 安全校验：与 Kotlin 版一致，短信登录后若需要 login_check / 验证码，
//       login 抛出 TBPickupError.needsVerification(source:verificationUrl:cookies:)。
//       宿主可用 WKWebView 打开该 URL 完成校验并拿到 Cookie，然后调用
//       completeVerification(cookies:)；也可以在 adapter.webVerificationHandler
//       注入一个 async 闭包（入参 url+cookies，返回 WebView 中的 Cookie），
//       loginWithSmsCode 会自动调用它并完成收尾。WKWebView 本身不在本文件依赖内。
// ============================================================================

// MARK: - 来源 / 状态 / 登录方式（对应 PickupModels.kt）

enum TBPickupSource: String, Codable {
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

    var isPlatform: Bool {
        self == .pdd || self == .taobao || self == .jd || self == .sf
    }

    var isLocalExtract: Bool {
        self == .sms || self == .notification
    }
}

enum TBPickupUiStatus: String, Codable {
    case waitPickup = "WAIT_PICKUP"
    case inTransit = "IN_TRANSIT"
    case unshipped = "UNSHIPPED"
    case picked = "PICKED"
}

enum TBPickupLoginMode: String, Codable {
    case smsCode = "SMS_CODE"
    case smsAndCaptcha = "SMS_AND_CAPTCHA"
}

// MARK: - 模型（对应 PickupModels.kt，类型名加 TB 前缀）

struct TBTrackPoint: Codable, Hashable {
    var time: String = ""
    var opName: String = ""
    var description: String = ""
}

/// 物流详情（平台拉取或单号查询结果）。
struct TBPickupDetail: Codable, Equatable {
    var courier: String?
    var fromTo: String?
    var goodsName: String?
    var sender: String?
    var receiver: String?
    var statusDesc: String?
    var trackingNo: String?
    var tracks: [TBTrackPoint]
    /// 驿站取件码（淘宝/菜鸟单号查询或回查可得）
    var pickupCode: String?
    /// 驿站名称
    var station: String?

    init(
        courier: String? = "",
        fromTo: String? = "",
        goodsName: String? = "",
        sender: String? = "",
        receiver: String? = "",
        statusDesc: String? = "",
        trackingNo: String? = "",
        tracks: [TBTrackPoint] = [],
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

    enum CodingKeys: String, CodingKey {
        case courier, fromTo, goodsName, sender, receiver, statusDesc, trackingNo, tracks, pickupCode, station
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        courier = try TBJSON.decodeOptionalString(c, .courier, fallback: "")
        fromTo = try TBJSON.decodeOptionalString(c, .fromTo, fallback: "")
        goodsName = try TBJSON.decodeOptionalString(c, .goodsName, fallback: "")
        sender = try TBJSON.decodeOptionalString(c, .sender, fallback: "")
        receiver = try TBJSON.decodeOptionalString(c, .receiver, fallback: "")
        statusDesc = try TBJSON.decodeOptionalString(c, .statusDesc, fallback: "")
        trackingNo = try TBJSON.decodeOptionalString(c, .trackingNo, fallback: "")
        tracks = try c.decodeIfPresent([TBTrackPoint].self, forKey: .tracks) ?? []
        pickupCode = try c.decodeIfPresent(String.self, forKey: .pickupCode)
        station = try c.decodeIfPresent(String.self, forKey: .station)
    }
}

/// 一个包裹（取件码 + 上下文）。
struct TBPickupPackage: Codable, Identifiable, Equatable {
    var id: String
    var source: TBPickupSource
    var code: String
    var qrContent: String?
    var station: String
    var stationAddress: String?
    var summary: String?
    var trackingNo: String?
    /// 平台订单号（淘宝 / 拼多多订单同步用）
    var orderNo: String?
    var courier: String?
    var arrivedAt: Int64
    var status: TBPickupUiStatus
    var pickedAt: Int64?
    /// 本地提取摘要（≤120 字）
    var raw: String?
    var updatedAt: Int64
    var detail: TBPickupDetail?
    var codeCheckedAt: Int64?

    init(
        id: String,
        source: TBPickupSource,
        code: String = "",
        qrContent: String? = nil,
        station: String = "",
        stationAddress: String? = nil,
        summary: String? = nil,
        trackingNo: String? = nil,
        orderNo: String? = nil,
        courier: String? = nil,
        arrivedAt: Int64,
        status: TBPickupUiStatus = .waitPickup,
        pickedAt: Int64? = nil,
        raw: String? = nil,
        updatedAt: Int64? = nil,
        detail: TBPickupDetail? = nil,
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

    enum CodingKeys: String, CodingKey {
        case id, source, code, qrContent, station, stationAddress, summary, trackingNo, orderNo
        case courier, arrivedAt, status, pickedAt, raw, updatedAt, detail, codeCheckedAt
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        source = try c.decode(TBPickupSource.self, forKey: .source)
        code = try c.decodeIfPresent(String.self, forKey: .code) ?? ""
        qrContent = try c.decodeIfPresent(String.self, forKey: .qrContent)
        station = try c.decodeIfPresent(String.self, forKey: .station) ?? ""
        stationAddress = try c.decodeIfPresent(String.self, forKey: .stationAddress)
        summary = try c.decodeIfPresent(String.self, forKey: .summary)
        trackingNo = try c.decodeIfPresent(String.self, forKey: .trackingNo)
        orderNo = try c.decodeIfPresent(String.self, forKey: .orderNo)
        courier = try c.decodeIfPresent(String.self, forKey: .courier)
        arrivedAt = try c.decode(Int64.self, forKey: .arrivedAt)
        status = try c.decodeIfPresent(TBPickupUiStatus.self, forKey: .status) ?? .waitPickup
        pickedAt = try c.decodeIfPresent(Int64.self, forKey: .pickedAt)
        raw = try c.decodeIfPresent(String.self, forKey: .raw)
        updatedAt = try c.decodeIfPresent(Int64.self, forKey: .updatedAt) ?? arrivedAt
        detail = try c.decodeIfPresent(TBPickupDetail.self, forKey: .detail)
        codeCheckedAt = try c.decodeIfPresent(Int64.self, forKey: .codeCheckedAt)
    }
}

/// 按运单号查驿站的结果（菜鸟等）：取件码 / 驿站 / 是否已取件。
struct TBStationLookup: Equatable {
    var code: String?
    var station: String?
    var picked: Bool

    init(code: String? = nil, station: String? = nil, picked: Bool = false) {
        self.code = code
        self.station = station
        self.picked = picked
    }
}

/// 取件身份码（只做淘宝渠道的菜鸟驿站身份码）；type = QR / BARCODE / IMAGE_URL。
struct TBIdentityCode: Codable, Equatable {
    var source: TBPickupSource
    var type: String
    var content: String
    var expireAt: Int64?

    init(source: TBPickupSource, type: String, content: String, expireAt: Int64? = nil) {
        self.source = source
        self.type = type
        self.content = content
        self.expireAt = expireAt
    }

    enum CodingKeys: String, CodingKey {
        case source, type, content, expireAt
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        source = try c.decode(TBPickupSource.self, forKey: .source)
        type = try c.decode(String.self, forKey: .type)
        content = try c.decode(String.self, forKey: .content)
        expireAt = try c.decodeIfPresent(Int64.self, forKey: .expireAt)
    }
}

/// 平台会话凭证（只存令牌；不存密码）。extra 放 unb/nick/ck_* 等辅料。
struct TBPickupCredential: Codable, Equatable {
    var source: TBPickupSource
    var token: String
    var extra: [String: String]
    var capturedAt: Int64

    init(
        source: TBPickupSource,
        token: String,
        extra: [String: String] = [:],
        capturedAt: Int64 = 0
    ) {
        self.source = source
        self.token = token
        self.extra = extra
        self.capturedAt = capturedAt
    }

    enum CodingKeys: String, CodingKey {
        case source, token, extra, capturedAt
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        source = try c.decode(TBPickupSource.self, forKey: .source)
        token = try c.decode(String.self, forKey: .token)
        extra = try c.decodeIfPresent([String: String].self, forKey: .extra) ?? [:]
        capturedAt = try c.decodeIfPresent(Int64.self, forKey: .capturedAt) ?? 0
    }
}

/// 适配器统一抛出的错误（对应 PickupModels.kt 的 PickupError 密封类）。
enum TBPickupError: Error, LocalizedError {
    case needsRelogin(TBPickupSource)
    case needActivate(TBPickupSource, String)
    case rateLimited(TBPickupSource)
    /// Kotlin 版携带 Throwable；Swift 版携带错误类型名，消息仍为「网络错误：…」。
    case network(TBPickupSource, String)
    case parse(TBPickupSource, String)
    case unsupported(TBPickupSource)
    case loginFailed(String)
    /// 短信验证已通过，但平台要求继续在官方页面完成一次安全校验（淘宝 login_check）。
    case needsVerification(TBPickupSource, String, [String: String])
    /// 顺丰单号查询需要收件手机后 4 位（与淘宝无关，为模型完整性保留）。
    case phoneTailRequired(TBPickupSource)

    var errorDescription: String? {
        switch self {
        case .needsRelogin:
            return "登录已失效"
        case .needActivate(_, let detail):
            return detail
        case .rateLimited:
            return "请求过于频繁"
        case .network(_, let detail):
            return "网络错误：\(detail)"
        case .parse(_, let detail):
            return "解析失败：\(detail)"
        case .unsupported:
            return "不支持"
        case .loginFailed(let reason):
            return reason
        case .needsVerification:
            return "需要完成安全验证"
        case .phoneTailRequired:
            return "需要验证收件手机后 4 位"
        }
    }
}

/// 可注入的 WKWebView 安全校验闭包：入参为 verificationUrl 与当前 cookies，
/// 返回在 WebView 中完成校验后拿到的 cookies（至少包含 unb / cookie2）。
typealias TBWebVerificationHandler = (_ verificationUrl: String, _ cookies: [String: String]) async throws -> [String: String]

// MARK: - 基础工具：时间 / 摘要 / 文本 / JSON / 正则

enum TBTime {
    static func currentMillis() -> Int64 {
        return Int64(Date().timeIntervalSince1970 * 1000)
    }
}

enum TBCrypto {
    /// md5Hex：UTF-8 编码后取 MD5，输出小写十六进制。
    static func md5Hex(_ text: String) -> String {
        let digest = Insecure.MD5.hash(data: Data(text.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}

enum TBText {
    /// 按 UTF-16 码元截断（等价 Kotlin String.take）。
    static func prefix(_ text: String, _ count: Int) -> String {
        if count <= 0 { return "" }
        if text.utf16.count <= count { return text }
        let ns = text as NSString
        return ns.substring(to: count)
    }

    /// 等价 java.net.URLEncoder.encode(text, "UTF-8")：空格转 '+'，
    /// 不转义的字符仅 a-z A-Z 0-9 - _ . *，其余字节 %XX（大写）。
    static func urlEncode(_ text: String) -> String {
        var out = ""
        for byte in text.utf8 {
            switch byte {
            case 0x30...0x39, 0x41...0x5A, 0x61...0x7A, 0x2D, 0x5F, 0x2E, 0x2A:
                out.unicodeScalars.append(UnicodeScalar(byte))
            case 0x20:
                out.append("+")
            default:
                out += String(format: "%%%02X", byte)
            }
        }
        return out
    }

    /// 等价 Kotlin String?.equals(other, ignoreCase = true)；nil 与任何字符串都不等。
    static func equalsIgnoreCase(_ a: String?, _ b: String?) -> Bool {
        guard let a = a else { return false }
        guard let b = b else { return false }
        return a.lowercased() == b.lowercased()
    }
}

enum TBJSON {
    // MARK: 取值

    static func obj(_ value: Any?) -> [String: Any]? {
        return value as? [String: Any]
    }

    static func arr(_ value: Any?) -> [Any]? {
        return value as? [Any]
    }

    /// 任意 JSON 标量的「内容」字符串（字符串原样、数字 stringValue、布尔 "true"/"false"）；
    /// 字典/数组/NSNull 返回 nil。等价 kotlinx JsonPrimitive.content。
    static func raw(_ value: Any?) -> String? {
        guard let value = value else { return nil }
        if value is NSNull { return nil }
        if let s = value as? String { return s }
        if let n = value as? NSNumber {
            if isBooleanNumber(n) {
                return n.boolValue ? "true" : "false"
            }
            return n.stringValue
        }
        return nil
    }

    /// 等价 Kotlin JsonObject.str(key)：非空字符串才返回。
    static func string(_ value: Any?) -> String? {
        guard let s = raw(value), !s.isEmpty else { return nil }
        return s
    }

    static func intValue(_ value: Any?) -> Int? {
        guard let value = value, !(value is NSNull) else { return nil }
        if let n = value as? NSNumber {
            if isBooleanNumber(n) { return nil }
            return Int(n.intValue)
        }
        if let s = value as? String { return Int(s) }
        return nil
    }

    static func isBlank(_ value: String?) -> Bool {
        guard let v = value else { return true }
        return v.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    static func isNotBlank(_ value: String?) -> Bool {
        return !isBlank(value)
    }

    // MARK: 解析 / 编码

    static func parseObject(_ text: String) -> [String: Any]? {
        guard let data = text.data(using: .utf8) else { return nil }
        guard let any = try? JSONSerialization.jsonObject(with: data, options: []), let dict = any as? [String: Any] else {
            return nil
        }
        return dict
    }

    /// 把字典重新编码成 JSON 文本（用于 PickupPackage.raw，等价 JsonObject.toString()）。
    static func encode(_ value: Any) -> String? {
        guard JSONSerialization.isValidJSONObject(value) else { return nil }
        guard let data = try? JSONSerialization.data(withJSONObject: value, options: [.withoutEscapingSlashes]) else { return nil }
        return String(data: data, encoding: .utf8)
    }

    // MARK: 深层查找（等价 PickupPlatformSupport.kt 的 findStringFieldDeep / findBooleanFieldDeep）

    static func findStringFieldDeep(_ root: Any?, name: String) -> String? {
        guard let root = root else { return nil }
        var queue: [Any] = [root]
        var head = 0
        while head < queue.count {
            let node = queue[head]
            head += 1
            if let dict = node as? [String: Any] {
                if let direct = raw(dict[name]), !direct.isEmpty { return direct }
                for v in dict.values { queue.append(v) }
            } else if let arr = node as? [Any] {
                for v in arr { queue.append(v) }
            }
        }
        return nil
    }

    static func findBooleanFieldDeep(_ root: Any?, name: String) -> Bool? {
        guard let root = root else { return nil }
        var queue: [Any] = [root]
        var head = 0
        while head < queue.count {
            let node = queue[head]
            head += 1
            if let dict = node as? [String: Any] {
                if let direct = dict[name], !(direct is NSNull) {
                    if let b = booleanContent(direct) { return b }
                    if let s = direct as? String {
                        if s == "true" || s == "1" { return true }
                        if s == "false" || s == "0" { return false }
                    }
                }
                for v in dict.values { queue.append(v) }
            } else if let arr = node as? [Any] {
                for v in arr { queue.append(v) }
            }
        }
        return nil
    }

    /// JSONSerialization 解析出的布尔是带 "c"/"B" 的 NSNumber，数字为 "i"/"q"/"d"。
    /// 仅依赖 Foundation 的 NSNumber 接口判断布尔，避免引入 CoreFoundation 依赖。
    private static func isBooleanNumber(_ number: NSNumber) -> Bool {
        let type = String(cString: number.objCType)
        return type == "c" || type == "B"
    }

    private static func booleanContent(_ value: Any) -> Bool? {
        if let n = value as? NSNumber {
            if isBooleanNumber(n) { return n.boolValue }
            return nil
        }
        if let s = value as? String {
            if s == "true" { return true }
            if s == "false" { return false }
        }
        return nil
    }

    // MARK: Codable 辅助

    static func decodeOptionalString<K: CodingKey>(
        _ container: KeyedDecodingContainer<K>,
        _ key: K,
        fallback: String?
    ) throws -> String? {
        if container.contains(key) {
            return try container.decodeIfPresent(String.self, forKey: key)
        }
        return fallback
    }
}

extension Dictionary where Key == String, Value == Any {
    func tbObj(_ key: String) -> [String: Any]? { TBJSON.obj(self[key]) }
    func tbArr(_ key: String) -> [Any]? { TBJSON.arr(self[key]) }
    func tbStr(_ key: String) -> String? { TBJSON.string(self[key]) }
    func tbInt(_ key: String) -> Int? { TBJSON.intValue(self[key]) }
}

enum TBRegex {
    /// 整串匹配（等价 Kotlin Regex(p).matches(text)）。
    static func fullMatch(_ text: String, _ pattern: String) -> Bool {
        guard let re = try? NSRegularExpression(pattern: pattern) else { return false }
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        guard let m = re.firstMatch(in: text, options: [], range: range) else { return false }
        return m.range == range
    }

    /// 返回首个匹配的指定分组（分组缺失或为空返回 nil）。
    static func firstMatch(_ text: String, _ pattern: String, group: Int = 1) -> String? {
        guard let re = try? NSRegularExpression(pattern: pattern) else { return nil }
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        guard let m = re.firstMatch(in: text, options: [], range: range), m.numberOfRanges > group else { return nil }
        let r = m.range(at: group)
        if r.location == NSNotFound { return nil }
        return ns.substring(with: r)
    }
}

// MARK: - 紧凑 JSON 构造（等值替换 kotlinx buildJsonObject { put(...) }.toString()，保持字段顺序）

func tbJSONObject(_ pairs: [(String, Any)]) -> String {
    let body = pairs.map { "\(tbJSONQuote($0.0)):\(tbJSONValue($0.1))" }.joined(separator: ",")
    return "{" + body + "}"
}

func tbJSONValue(_ value: Any) -> String {
    if let s = value as? String { return tbJSONQuote(s) }
    if let i = value as? Int { return String(i) }
    if let i = value as? Int64 { return String(i) }
    if let d = value as? Double { return String(d) }
    if let b = value as? Bool { return b ? "true" : "false" }
    if let arr = value as? [Any] {
        return "[" + arr.map { tbJSONValue($0) }.joined(separator: ",") + "]"
    }
    return "null"
}

func tbJSONQuote(_ text: String) -> String {
    var out = "\""
    for scalar in text.unicodeScalars {
        switch scalar.value {
        case 0x22: out += "\\\""
        case 0x5C: out += "\\\\"
        case 0x0A: out += "\\n"
        case 0x0D: out += "\\r"
        case 0x09: out += "\\t"
        case 0x08: out += "\\b"
        case 0x0C: out += "\\f"
        case 0..<0x20: out += String(format: "\\u%04x", scalar.value)
        default: out.unicodeScalars.append(scalar)
        }
    }
    out += "\""
    return out
}

func tbErrorName(_ error: Error) -> String {
    return String(describing: type(of: error))
}

// MARK: - 驿站规则（对应 PickupStationRules.kt）

enum TBPickupStationRules {
    static let songyuanStation = "松园驿站"
    static let liuyuanStation = "柳园驿站"
    private static let songyuanMaxShelf = 500
    private static let codeRegex = try! NSRegularExpression(pattern: #"^\s*([0-9]{3})-([0-9]+)-([0-9]{4})\s*$"#)

    /// 解析取件码中的货架编号；格式不符返回 nil。
    static func shelfNo(_ code: String?) -> Int? {
        let text = code ?? ""
        let ns = text as NSString
        let full = NSRange(location: 0, length: ns.length)
        guard let m = codeRegex.firstMatch(in: text, options: [], range: full),
              m.range == full,
              m.numberOfRanges > 1,
              m.range(at: 1).location != NSNotFound else {
            return nil
        }
        return Int(ns.substring(with: m.range(at: 1)))
    }

    /// 由取件码推导驿站显示名；格式不符返回 nil。
    static func stationForPickupCode(_ code: String?) -> String? {
        guard let shelf = shelfNo(code) else { return nil }
        return shelf <= songyuanMaxShelf ? songyuanStation : liuyuanStation
    }

    /// 有效取件码时以解析结果覆盖驿站名，其余字段保持不变。
    static func normalize(_ pkg: TBPickupPackage) -> TBPickupPackage {
        guard let station = stationForPickupCode(pkg.code) else { return pkg }
        if pkg.station == station { return pkg }
        var copy = pkg
        copy.station = station
        return copy
    }
}

// MARK: - 取件码提取规则（对应 PickupCodeRules.kt）

struct TBExtractedPickup {
    var id: String
    var code: String
    var carrier: String
    var station: String
    var content: String
    var receivedAt: Int64

    func toPackage(source: TBPickupSource) -> TBPickupPackage {
        let courierOut: String? = TBJSON.isBlank(carrier) ? nil : carrier
        let joined = [carrier, station].filter { !TBJSON.isBlank($0) }.joined(separator: " · ")
        let summaryOut: String? = TBJSON.isBlank(joined) ? nil : joined
        return TBPickupPackage(
            id: id,
            source: source,
            code: code,
            station: station,
            summary: summaryOut,
            courier: courierOut,
            arrivedAt: receivedAt,
            raw: content,
            updatedAt: receivedAt
        )
    }
}

enum TBPickupCodeRules {
    static let maxLen = 500
    static let smsWindowDays = 3
    static let keepDays = 7
    static let maxContentLen = 120
    private static let dayMs: Int64 = 86_400_000

    /// 命任一词即视为验证码短信，丢弃。
    static let verifyWords: [String] = ["验证码", "校验码", "验证如下", "动态码"]

    /// 快递品牌 → 规范名；插入顺序 = 匹配优先级（首个命中的品牌生效）。
    static let carriers: [(brand: String, canonical: String)] = [
        ("顺丰", "顺丰速运"),
        ("圆通", "圆通速递"),
        ("中通", "中通快递"),
        ("申通", "申通快递"),
        ("韵达", "韵达快递"),
        ("百世", "百世快递"),
        ("极兔", "极兔速递"),
        ("邮政", "中国邮政"),
        ("EMS", "EMS"),
        ("京东", "京东物流"),
        ("菜鸟", "菜鸟驿站"),
        ("丰巢", "丰巢"),
        ("德邦", "德邦快递"),
        ("宅急送", "宅急送")
    ]

    static let notificationPackages: Set<String> = [
        "com.cainiao.wireless",
        "com.taobao.taobao",
        "com.xunmeng.pinduoduo",
        "com.jingdong.app.mall",
        "com.sf.activity",
        "com.fcbox.hivebox"
    ]

    static let packageFallbackName: [String: String] = [
        "com.xunmeng.pinduoduo": "多多驿站",
        "com.fcbox.hivebox": "丰巢",
        "com.cainiao.wireless": "菜鸟驿站",
        "com.taobao.taobao": "菜鸟驿站"
    ]

    // Java 默认 \b 只认 ASCII 词字符；ICU 的 \b 认 Unicode 词字符（中文算词字符），
    // 会让紧贴中文数字的取件码匹配失败，因此第 3、4 条改用 ASCII 前后断言等价替换。
    private static let codePatterns: [NSRegularExpression] = [
        try! NSRegularExpression(pattern: #"(?:取件码|提货码|凭码|出货码)[^0-9A-Za-z]{0,6}([0-9A-Za-z][0-9A-Za-z\-]{1,11})"#),
        try! NSRegularExpression(pattern: #"凭\s*([0-9A-Za-z][0-9A-Za-z\-]{1,11})\s*(?:取件|提货)"#),
        try! NSRegularExpression(pattern: #"(?<![A-Za-z0-9_])([0-9]{1,2}-[0-9]{1,3}-[0-9]{2,6})(?![A-Za-z0-9_])"#),
        try! NSRegularExpression(pattern: #"(?<![A-Za-z0-9_])([A-Z]-?[0-9]{2,3}-?[0-9]{2,6})(?![A-Za-z0-9_])"#)
    ]

    private static let stationRegex = try! NSRegularExpression(
        pattern: #"((?:菜鸟驿站|快递驿站|妈妈驿站|丰巢智能柜|[\u4e00-\u9fa5]{2,12}(?:驿站|快递点|代收点|便利店|智能柜)))"#
    )

    /// 从一段文本里提取取件码（纯函数）。
    static func extract(_ text: String, receivedAt: Int64) -> TBExtractedPickup? {
        if text.utf16.count > maxLen { return nil }
        if verifyWords.contains(where: { text.contains($0) }) { return nil }
        let normalized = text.replacingOccurrences(of: "\n", with: " ")
        let ns = normalized as NSString
        let full = NSRange(location: 0, length: ns.length)

        var found: String?
        for re in codePatterns {
            guard let m = re.firstMatch(in: normalized, options: [], range: full), m.numberOfRanges > 1 else { continue }
            let r = m.range(at: 1)
            if r.location == NSNotFound { continue }
            let candidate = ns.substring(with: r)
            if !candidate.isEmpty {
                found = candidate
                break
            }
        }
        guard let code = found else { return nil }
        let matchedPickupPattern = codePatterns[0].firstMatch(in: normalized, options: [], range: full) != nil
        if !matchedPickupPattern && !code.contains("-") { return nil }

        let carrier = carriers.first { normalized.contains($0.brand) }?.canonical ?? ""
        var station = ""
        if let m = stationRegex.firstMatch(in: normalized, options: [], range: full),
           m.numberOfRanges > 1,
           m.range(at: 1).location != NSNotFound {
            station = ns.substring(with: m.range(at: 1))
        }
        return TBExtractedPickup(
            id: "\(code)|\(station)|\(receivedAt / dayMs)",
            code: code,
            carrier: carrier,
            station: station,
            content: TBText.prefix(normalized, maxContentLen),
            receivedAt: receivedAt
        )
    }

    /// 通知栏文本提取：标题 + 正文（空串略过）拼成一段走 extract；驿站/品牌为空时按包名兜底。
    /// 注意 id 沿用提取时的原值（不含包名兜底后的驿站名），与 Kotlin 行为一致。
    static func extractFromNotification(
        packageName: String,
        title: String,
        body: String,
        receivedAt: Int64
    ) -> TBExtractedPickup? {
        let text = [title, body].filter { !TBJSON.isBlank($0) }.joined(separator: " ")
        if TBJSON.isBlank(text) { return nil }
        guard var base = extract(text, receivedAt: receivedAt) else { return nil }
        let fallback = fallbackNameFor(packageName: packageName)
        if TBJSON.isBlank(base.station) { base.station = fallback }
        if TBJSON.isBlank(base.carrier) { base.carrier = fallback }
        return base
    }

    static func fallbackNameFor(packageName: String) -> String {
        return packageFallbackName[packageName] ?? ""
    }
}

// MARK: - HTTP 层（等价 PickupPlatformSupport.kt 的 pickupHttp）

enum TBHTTPMedia {
    static let json = "application/json; charset=utf-8"
    static let form = "application/x-www-form-urlencoded; charset=utf-8"
}

struct TBHTTPResponse {
    let code: Int
    let body: String
    let headers: [String: String]
    let setCookies: [String]
    let location: String?
}

/// 手动管理 Cookie、禁用自动跳转的 URLSession 客户端。
/// iOS 14 兼容：URLSession.data(for:) 需要 iOS 15+，这里用 continuation 包装 dataTask。
final class TBHTTPClient: NSObject, URLSessionTaskDelegate {
    private var session: URLSession!

    override init() {
        super.init()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.httpCookieAcceptPolicy = .never
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 30
        configuration.timeoutIntervalForResource = 90
        self.session = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
    }

    deinit {
        session?.invalidateAndCancel()
    }

    /// 截停 3xx 跳转：由上层（httpGetFollowing）逐跳处理并做域名白名单校验。
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }

    func send(
        url: URL,
        method: String = "GET",
        headers: [String: String] = [:],
        body: String? = nil,
        mediaType: String = TBHTTPMedia.json
    ) async throws -> TBHTTPResponse {
        let upper = method.uppercased()
        var request = URLRequest(url: url)
        request.httpMethod = upper == "GET" ? "GET" : upper
        for (key, value) in headers {
            request.setValue(value, forHTTPHeaderField: key)
        }
        if upper != "GET" {
            request.httpBody = Data((body ?? "").utf8)
            request.setValue(mediaType, forHTTPHeaderField: "Content-Type")
        }
        let (data, response) = try await load(request)
        guard let http = response as? HTTPURLResponse else {
            throw URLError(.badServerResponse)
        }
        let allHeaders = http.allHeaderFields
        var headerMap: [String: String] = [:]
        for (k, v) in allHeaders {
            if let ks = k as? String, let vs = v as? String {
                headerMap[ks] = vs
            }
        }
        let bodyString = String(data: data, encoding: .utf8) ?? ""
        return TBHTTPResponse(
            code: http.statusCode,
            body: bodyString,
            headers: headerMap,
            setCookies: TBHTTPClient.setCookieLines(from: allHeaders),
            location: TBHTTPClient.headerValue(allHeaders, "Location")
        )
    }

    private func load(_ request: URLRequest) async throws -> (Data, URLResponse) {
        return try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<(Data, URLResponse), Error>) in
            self.session.dataTask(with: request) { data, response, error in
                if let error = error {
                    continuation.resume(throwing: error)
                    return
                }
                guard let response = response else {
                    continuation.resume(throwing: URLError(.badServerResponse))
                    return
                }
                continuation.resume(returning: (data ?? Data(), response))
            }.resume()
        }
    }

    // MARK: 响应头解析

    // Set-Cookie 可能被 URLSession 合并成一行，按「逗号 + 下一个 name=」切分，
    // 不会误切 Expires=Wed, 21 Oct ... 这类日期中的逗号。
    private static let setCookieSplit = try! NSRegularExpression(pattern: ",\\s*(?=[^;,=\\s]+=)")

    private static func setCookieLines(from headers: [AnyHashable: Any]) -> [String] {
        var lines: [String] = []
        for (k, v) in headers {
            guard let ks = k as? String, ks.lowercased() == "set-cookie" else { continue }
            if let s = v as? String {
                lines.append(contentsOf: splitSetCookie(s))
            } else if let arr = v as? [String] {
                for s in arr { lines.append(contentsOf: splitSetCookie(s)) }
            } else if let arr = v as? [Any] {
                for e in arr {
                    if let s = e as? String { lines.append(contentsOf: splitSetCookie(s)) }
                }
            }
        }
        return lines
    }

    private static func splitSetCookie(_ header: String) -> [String] {
        let ns = header as NSString
        let full = NSRange(location: 0, length: ns.length)
        let matches = setCookieSplit.matches(in: header, options: [], range: full)
        if matches.isEmpty {
            let t = header.trimmingCharacters(in: .whitespacesAndNewlines)
            return t.isEmpty ? [] : [t]
        }
        var result: [String] = []
        var cursor = 0
        for m in matches {
            let length = m.range.location - cursor
            if length > 0 {
                let piece = ns.substring(with: NSRange(location: cursor, length: length))
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if !piece.isEmpty { result.append(piece) }
            }
            cursor = m.range.location + m.range.length
        }
        if cursor < ns.length {
            let tail = ns.substring(from: cursor).trimmingCharacters(in: .whitespacesAndNewlines)
            if !tail.isEmpty { result.append(tail) }
        }
        return result
    }

    private static func headerValue(_ headers: [AnyHashable: Any], _ name: String) -> String? {
        let lower = name.lowercased()
        for (k, v) in headers {
            if let ks = k as? String, ks.lowercased() == lower {
                return v as? String
            }
        }
        return nil
    }
}

// MARK: - 淘宝 Cookie 容器（对应 TaobaoClients.kt 的 TaobaoCookieStore）

final class TBTaobaoCookieStore {
    private var map: [String: String] = [:]
    /// 记录插入顺序，等价 LinkedHashMap 的遍历顺序（影响 Cookie 头与凭证 token 字符串）。
    private var order: [String] = []

    init(source: TBPickupCredential? = nil) {
        guard let source = source else { return }
        for (k, v) in source.extra where k.hasPrefix("ck_") {
            put(String(k.dropFirst(3)), v)
        }
        if map.isEmpty && TBJSON.isNotBlank(source.token) {
            for part in source.token.components(separatedBy: ";") {
                if let idx = part.firstIndex(of: "=") {
                    let name = String(part[..<idx]).trimmingCharacters(in: .whitespacesAndNewlines)
                    let value = String(part[part.index(after: idx)...]).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !name.isEmpty {
                        put(name, value)
                    }
                }
            }
        }
    }

    private func put(_ name: String, _ value: String) {
        if map[name] == nil {
            order.append(name)
        }
        map[name] = value
    }

    private func remove(_ name: String) {
        if map.removeValue(forKey: name) != nil {
            order.removeAll { $0 == name }
        }
    }

    func get(_ name: String) -> String? {
        return map[name]
    }

    func set(_ name: String, _ value: String) {
        if value == "deleted" || value.isEmpty {
            remove(name)
        } else {
            put(name, value)
        }
    }

    func store(_ setCookies: [String]) {
        for line in setCookies {
            let first = line.components(separatedBy: ";").first?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if let idx = first.firstIndex(of: "="), idx > first.startIndex {
                let name = String(first[..<idx]).trimmingCharacters(in: .whitespacesAndNewlines)
                let value = String(first[first.index(after: idx)...])
                if name.isEmpty { continue }
                if value == "deleted" || value.isEmpty {
                    remove(name)
                } else {
                    put(name, value)
                }
            }
        }
    }

    func header() -> String {
        var parts: [String] = []
        for name in order {
            if let v = map[name] {
                parts.append("\(name)=\(v)")
            }
        }
        return parts.joined(separator: "; ")
    }

    func snapshot() -> [String: String] {
        return map
    }

    func merge(_ cookies: [String: String]) {
        for (k, v) in cookies where TBJSON.isNotBlank(k) {
            set(k.trimmingCharacters(in: .whitespacesAndNewlines), v.trimmingCharacters(in: .whitespacesAndNewlines))
        }
    }

    func clear() {
        map.removeAll()
        order.removeAll()
    }

    func writeTo(_ extra: inout [String: String]) {
        for name in order {
            if let v = map[name] {
                extra["ck_\(name)"] = v
            }
        }
    }

    /// 把当前内存 Cookie 合并回凭证（保留 unb/nick 等非 ck_ 字段并去掉已删除的旧 ck_*）。
    /// 没有 Cookie 变化时返回原凭证，避免无意义落盘。
    func toUpdatedCredential(base: TBPickupCredential) -> TBPickupCredential {
        var newCookies: [String: String] = [:]
        writeTo(&newCookies)
        let oldCookies = base.extra.filter { $0.key.hasPrefix("ck_") }
        if oldCookies == newCookies { return base }
        var extra: [String: String] = [:]
        for (k, v) in base.extra where !k.hasPrefix("ck_") {
            extra[k] = v
        }
        for (k, v) in newCookies {
            extra[k] = v
        }
        let token = map.isEmpty ? base.token : header()
        return TBPickupCredential(
            source: base.source,
            token: TBJSON.isBlank(token) ? base.token : token,
            extra: extra,
            capturedAt: base.capturedAt
        )
    }
}

// MARK: - MTOP H5 签名（对应 MtH5Signer）

enum TBMtH5Signer {
    static let appKey = "12574478"

    static func timestamp(now: Int64 = TBTime.currentMillis()) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.timeZone = TimeZone.current
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter.string(from: Date(timeIntervalSince1970: Double(now) / 1000.0))
    }

    /// md5(token + "&" + t + "&" + APP_KEY + "&" + data)
    static func sign(token: String, t: String, data: String) -> String {
        return TBCrypto.md5Hex("\(token)&\(t)&\(appKey)&\(data)")
    }
}

/// 等价 Java String.hashCode()，用于 session 缓存 key（与 Kotlin token.hashCode() 对齐）。
func tbJavaStringHash(_ text: String) -> Int32 {
    var h: Int32 = 0
    for unit in text.utf16 {
        h = 32 &* h &+ Int32(truncatingIfNeeded: unit)
    }
    return h
}

// MARK: - 淘宝 MTOP 客户端（对应 TaobaoMtopClient）

final class TBTaobaoMtopClient {
    private var sessions: [String: TBTaobaoCookieStore] = [:]
    private let lock = NSRecursiveLock()
    let http = TBHTTPClient()

    private func cookieKey(_ credential: TBPickupCredential) -> String {
        return (credential.extra["unb"] ?? "") + "|" + String(tbJavaStringHash(credential.token))
    }

    func storeOf(_ credential: TBPickupCredential) -> TBTaobaoCookieStore {
        lock.lock()
        defer { lock.unlock() }
        let key = cookieKey(credential)
        if let existing = sessions[key] { return existing }
        let store = TBTaobaoCookieStore(source: credential)
        sessions[key] = store
        return store
    }

    /// 返回请求后刷新过 Cookie 的凭证（Repository 负责回写存储，避免重启后旧 cookie2/token 失效）。
    func updatedCredential(_ credential: TBPickupCredential) -> TBPickupCredential {
        lock.lock()
        defer { lock.unlock() }
        let key = cookieKey(credential)
        let store = storeOf(credential)
        let updated = store.toUpdatedCredential(base: credential)
        if updated != credential {
            let newKey = cookieKey(updated)
            if newKey != key {
                sessions.removeValue(forKey: key)
                sessions[newKey] = store
            }
        }
        return updated
    }

    private func isReloginSignal(ret: String, retType: String) -> Bool {
        let raw = "\(ret) \(retType)"
        let signal = raw.uppercased()
        if signal.contains("SESSION_EXPIRED") || signal.contains("SESSION_INVALID") ||
            signal.contains("NOT_LOGIN") || signal.contains("LOGIN_REQUIRED") ||
            signal.contains("FAIL_SYS_LOGIN") || signal.contains("LOGIN_TIMEOUT") {
            return true
        }
        return raw.contains("未登录") || raw.contains("请先登录") || raw.contains("登录失效") ||
            raw.contains("登录已失效") || raw.contains("登录过期") || raw.contains("重新登录") ||
            raw.contains("会话过期") || raw.contains("会话失效")
    }

    private func extractToken(_ store: TBTaobaoCookieStore) -> String {
        let raw = store.get("_m_h5_tk") ?? ""
        if let idx = raw.firstIndex(of: "_") {
            return String(raw[..<idx])
        }
        return raw
    }

    private func unwrapJsonp(_ body: String) -> String {
        let trimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.hasPrefix("mtopjsonp") { return trimmed }
        guard let start = trimmed.firstIndex(of: "("),
              let end = trimmed.lastIndex(of: ")"),
              start < end else {
            return trimmed
        }
        return String(trimmed[trimmed.index(after: start)..<end])
    }

    private func jsonToMap(_ obj: [String: Any]) -> [String: Any] {
        var out: [String: Any] = [:]
        for (key, value) in obj {
            if value is NSNull {
                out[key] = "null"
            } else if let content = TBJSON.raw(value) {
                out[key] = content
            } else {
                out[key] = value
            }
        }
        return out
    }

    func request(
        _ credential: TBPickupCredential,
        api: String,
        version: String,
        data: String
    ) async throws -> [String: Any] {
        let store = storeOf(credential)
        var lastBody = ""
        var lastCode = 0

        for attempt in 0..<2 {
            let t = String(TBTime.currentMillis())
            let token = extractToken(store)
            let sign = TBMtH5Signer.sign(token: token, t: t, data: data)
            let urlString = "https://h5api.m.taobao.com/h5/\(api)/\(version)/?" +
                "jsv=2.6.1&appKey=\(TBMtH5Signer.appKey)&t=\(t)&sign=\(sign)&api=\(api)&v=\(version)" +
                "&type=jsonp&dataType=json&callback=mtopjsonp1&data=\(TBText.urlEncode(data))"
            guard let url = URL(string: urlString) else {
                throw TBPickupError.parse(.taobao, "MTOP 请求地址无效")
            }
            let resp: TBHTTPResponse
            do {
                resp = try await http.send(
                    url: url,
                    method: "GET",
                    headers: [
                        "User-Agent": TBTaobaoLoginClient.tbUA,
                        "Referer": "https://h5.m.taobao.com/",
                        "Accept": "application/json, text/plain, */*",
                        "Cookie": store.header()
                    ],
                    body: nil,
                    mediaType: TBHTTPMedia.json
                )
            } catch {
                throw TBPickupError.network(.taobao, tbErrorName(error))
            }
            lastCode = resp.code
            store.store(resp.setCookies)
            let body = unwrapJsonp(resp.body)
            lastBody = body
            guard let obj = TBJSON.parseObject(body) else {
                throw TBPickupError.parse(.taobao, "MTOP 响应非对象")
            }

            // MTOP 的 ret 是字符串数组，例如 ["SUCCESS::调用成功"] 或 ["FAIL_SYS_TOKEN_EMPTY::令牌为空"]。
            let ret: String
            if let arr = obj["ret"] as? [Any] {
                ret = arr.first.flatMap { TBJSON.raw($0) } ?? ""
            } else {
                ret = TBJSON.raw(obj["ret"]) ?? ""
            }
            let retType = obj.tbStr("retType") ?? ""
            let retUpper = ret.uppercased()
            let tokenEmpty = retUpper.contains("TOKEN_EMPTY") || retUpper.contains("TOKEN_EXOIRED") ||
                retUpper.contains("TOKEN_EXPIRED") || ret.contains("令牌为空") || ret.contains("令牌过期")
            if tokenEmpty && attempt == 0 { continue }
            if tokenEmpty { throw TBPickupError.needsRelogin(.taobao) }
            if resp.code == 401 || isReloginSignal(ret: ret, retType: retType) {
                throw TBPickupError.needsRelogin(.taobao)
            }
            if TBJSON.isNotBlank(ret) && !retUpper.hasPrefix("SUCCESS") {
                throw TBPickupError.parse(.taobao, "淘宝接口失败：\(ret)")
            }
            if TBJSON.isNotBlank(retType) && retType != "0" && retType.uppercased() != "SINGLE" {
                throw TBPickupError.parse(.taobao, TBText.prefix("淘宝接口失败：" + body, 160))
            }

            let dataField = obj["data"]
            if let d = dataField as? [String: Any] {
                return jsonToMap(d)
            }
            if let content = TBJSON.raw(dataField), let inner = TBJSON.parseObject(content) {
                return jsonToMap(inner)
            }
            return [:]
        }
        throw TBPickupError.parse(.taobao, "MTOP 重试后仍失败（HTTP \(lastCode)）：\(TBText.prefix(lastBody, 100))")
    }
}

// MARK: - 淘宝 SMS 登录客户端（对应 TaobaoLoginClient）

struct TBTaobaoLoginReply {
    let hasError: Bool
    let loginResult: String?
    let titleMsg: String?
    let redirect: Bool
    let redirectUrl: String?
}

/// 对应 TaobaoClients.kt 的 parseTaobaoLoginReply / normalizeTaobaoRedirectUrl / isTaobaoHostUrl。
enum TBTaobaoLoginParsing {
    static func parseReply(_ body: String) -> TBTaobaoLoginReply {
        let root = TBJSON.parseObject(body)

        func regexString(_ key: String) -> String? {
            // 等价 Kotlin：Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            let pattern = "\"\(key)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\""
            guard let group = TBRegex.firstMatch(body, pattern) else { return nil }
            return group
                .replacingOccurrences(of: "\\/", with: "/")
                .replacingOccurrences(of: "\\u002F", with: "/")
                .replacingOccurrences(of: "\\u002f", with: "/")
                .replacingOccurrences(of: "\\\"", with: "\"")
        }

        let hasError = TBJSON.findBooleanFieldDeep(root, name: "hasError")
            ?? TBRegex.firstMatch(body, "\"hasError\"\\s*:\\s*(true|false)").map { $0 == "true" }
            ?? false
        let redirect = TBJSON.findBooleanFieldDeep(root, name: "redirect")
            ?? TBRegex.firstMatch(body, "\"redirect\"\\s*:\\s*(true|false)").map { $0 == "true" }
            ?? false
        return TBTaobaoLoginReply(
            hasError: hasError,
            loginResult: TBJSON.findStringFieldDeep(root, name: "loginResult") ?? regexString("loginResult"),
            titleMsg: TBJSON.findStringFieldDeep(root, name: "titleMsg") ?? regexString("titleMsg"),
            redirect: redirect,
            redirectUrl: TBJSON.findStringFieldDeep(root, name: "redirectUrl") ?? regexString("redirectUrl")
        )
    }

    static func normalizeRedirectUrl(_ raw: String) -> String {
        var url = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\\/", with: "/")
            .replacingOccurrences(of: "\\u002F", with: "/")
            .replacingOccurrences(of: "\\u002f", with: "/")
        if url.hasPrefix("//") { url = "https:" + url }
        if !url.hasPrefix("http://") && !url.hasPrefix("https://") {
            url = url.hasPrefix("/") ? "https://login.m.taobao.com" + url : "https://login.m.taobao.com/" + url
        }
        return url
    }

    static func isTaobaoHostUrl(_ url: String) -> Bool {
        let host = (URL(string: url)?.host ?? "").lowercased()
        return host == "taobao.com" || host == "tmall.com" ||
            host.hasSuffix(".taobao.com") || host.hasSuffix(".tmall.com")
    }
}

final class TBTaobaoLoginClient {
    static let tbUA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36"
    static let loginUA = "Mozilla/5.0 (Linux; Android 6.0; Nexus 5 Build/MRA58N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

    private static let loginPage = "https://login.m.taobao.com/havanaone/login/login.htm?bizEntrance=taobao_h5&bizName=taobao&loginFrom=wap_tb"
    private static let sendSmsUrl = "https://login.m.taobao.com/havanaone/loginLegacy/sms/sendSms.do?bizEntrance=taobao_h5&bizName=taobao"
    private static let loginUrl = "https://login.m.taobao.com/havanaone/loginLegacy/sms/login.do?bizEntrance=taobao_h5&bizName=taobao"

    private let cookie = TBTaobaoCookieStore()
    private let http = TBHTTPClient()
    private var smsToken: String?
    private var smsPhone: String?
    private var csrf: String = ""

    private func commonFields() -> [(String, String)] {
        return [
            ("isIframe", "false"),
            ("banThirdPartyCookie", "false"),
            ("documentReferer", ""),
            ("defaultView", "sms"),
            ("ua", ""),
            ("umidGetStatusVal", ""),
            ("screenPixel", "399x683"),
            ("navlanguage", "zh-CN"),
            ("navUserAgent", TBTaobaoLoginClient.loginUA),
            ("navPlatform", "Linux armv8l"),
            ("hitRSA2048Gray", "true"),
            ("bizEntrance", "taobao_h5"),
            ("bizName", "taobao"),
            ("_csrf", csrf),
            ("lang", "zh_CN"),
            ("umidToken", ""),
            ("umidTag", "NOT_INIT"),
            ("weiBoMpBridge", ""),
            ("jsVersion", "0.10.37"),
            ("deviceId", cookie.get("cna") ?? ""),
            ("pageTraceId", "215046e1\(TBTime.currentMillis())a324ad")
        ]
    }

    private func openLoginPage() async throws {
        let resp = try await httpGet(TBTaobaoLoginClient.loginPage)
        let body = resp.body
        var found = TBRegex.firstMatch(body, #"\"csrfId\"\s*:\s*"([0-9a-f]+)""#)
        if found == nil {
            found = TBRegex.firstMatch(body, #"_csrf["'=:\s]+([0-9a-f]{32})"#)
        }
        guard let value = found, TBJSON.isNotBlank(value) else {
            throw TBPickupError.parse(.taobao, "登录页未解析到 _csrf（会话级字段禁止写死）")
        }
        csrf = value
    }

    private func httpGet(_ url: String, referer: String? = nil) async throws -> TBHTTPResponse {
        var headers: [String: String] = ["User-Agent": TBTaobaoLoginClient.loginUA]
        if let referer = referer { headers["Referer"] = referer }
        let c = cookie.header()
        if TBJSON.isNotBlank(c) { headers["Cookie"] = c }
        guard let u = URL(string: url) else {
            throw TBPickupError.network(.taobao, "invalidURL")
        }
        do {
            let resp = try await http.send(url: u, method: "GET", headers: headers, body: nil, mediaType: TBHTTPMedia.json)
            cookie.store(resp.setCookies)
            return resp
        } catch let e as TBPickupError {
            throw e
        } catch {
            throw TBPickupError.network(.taobao, tbErrorName(error))
        }
    }

    private func httpPost(_ url: String, fields: [(String, String)], referer: String) async throws -> TBHTTPResponse {
        let body = fields.map { "\(TBText.urlEncode($0.0))=\(TBText.urlEncode($0.1))" }.joined(separator: "&")
        var headers: [String: String] = [
            "User-Agent": TBTaobaoLoginClient.loginUA,
            "Referer": referer,
            "Origin": "https://login.m.taobao.com"
        ]
        let c = cookie.header()
        if TBJSON.isNotBlank(c) { headers["Cookie"] = c }
        guard let u = URL(string: url) else {
            throw TBPickupError.network(.taobao, "invalidURL")
        }
        do {
            let resp = try await http.send(url: u, method: "POST", headers: headers, body: body, mediaType: TBHTTPMedia.form)
            cookie.store(resp.setCookies)
            return resp
        } catch let e as TBPickupError {
            throw e
        } catch {
            throw TBPickupError.network(.taobao, tbErrorName(error))
        }
    }

    private func httpGetFollowing(_ url: String, referer: String?, maxHops: Int = 5) async throws -> TBHTTPResponse {
        var current = url
        var currentReferer = referer
        var resp = try await httpGet(current, referer: currentReferer)
        var hops = 0
        while (300...399).contains(resp.code) && hops < maxHops {
            guard let location = resp.location, TBJSON.isNotBlank(location) else { break }
            guard let base = URL(string: current),
                  let next = URL(string: location, relativeTo: base)?.absoluteURL.absoluteString else { break }
            // 只跟随淘宝/天猫域，避免把登录 Cookie 带到外部域
            if !TBTaobaoLoginParsing.isTaobaoHostUrl(next) { break }
            currentReferer = current
            current = next
            resp = try await httpGet(current, referer: currentReferer)
            hops += 1
        }
        return resp
    }

    func sendSms(phone: String) async throws {
        // 新一轮登录从干净会话开始，避免上一次登录/安全校验残留的 unb 干扰
        cookie.clear()
        smsToken = nil
        smsPhone = nil
        csrf = ""
        try await openLoginPage()
        let resp = try await httpPost(
            TBTaobaoLoginClient.sendSmsUrl,
            fields: commonFields() + [
                ("phoneCode", "86"),
                ("loginId", phone),
                ("loginId2", ""),
                ("countryCode", "CN"),
                ("codeLength", "4")
            ],
            referer: TBTaobaoLoginClient.loginPage
        )
        let body = resp.body
        let json = TBJSON.parseObject(body)
        var token = json.flatMap { TBJSON.findStringFieldDeep($0, name: "smsToken") }
        if token == nil {
            token = TBRegex.firstMatch(body, #"\"smsToken\"\s*:\s*"([^"]+)""#)
        }
        guard let tok = token, TBJSON.isNotBlank(tok) else {
            var title = json.flatMap { TBJSON.findStringFieldDeep($0, name: "titleMsg") }
            if title == nil {
                title = TBRegex.firstMatch(body, #"\"titleMsg\"\s*:\s*"([^"]+)""#)
            }
            throw TBPickupError.loginFailed("发送验证码失败：\(title ?? "请稍后重试")")
        }
        smsToken = tok
        smsPhone = phone
    }

    func login(phone: String, code: String) async throws -> TBPickupCredential {
        let trimmedCode = code.trimmingCharacters(in: .whitespacesAndNewlines)
        if !TBRegex.fullMatch(trimmedCode, "^[0-9]{4}$") {
            throw TBPickupError.loginFailed("验证码须为 4 位数字（codeLength=4）")
        }
        guard let token = smsToken else {
            throw TBPickupError.loginFailed("登录会话已失效，请重新获取验证码")
        }
        if let sentPhone = smsPhone, sentPhone != phone {
            throw TBPickupError.loginFailed("手机号与发送验证码时不一致，请重新获取验证码")
        }
        let resp = try await httpPost(
            TBTaobaoLoginClient.loginUrl,
            fields: commonFields() + [
                ("loginId", phone),
                ("loginId2", ""),
                ("phoneCode", "86"),
                ("countryCode", "CN"),
                ("smsCode", trimmedCode),
                ("smsToken", token),
                ("keepLogin", "false"),
                ("contextToken", "")
            ],
            referer: TBTaobaoLoginClient.loginPage
        )
        let reply = TBTaobaoLoginParsing.parseReply(resp.body)
        if reply.loginResult != "success" && reply.hasError {
            throw TBPickupError.loginFailed("登录被拒：\(reply.titleMsg ?? "请检查验证码或稍后重试")")
        }
        let redirectUrl = reply.redirectUrl.map { TBTaobaoLoginParsing.normalizeRedirectUrl($0) }
        if let redirectUrl = redirectUrl, TBJSON.isNotBlank(redirectUrl) {
            if redirectUrl.contains("multiAccountSelect.htm") {
                throw TBPickupError.loginFailed("该手机号存在多个淘宝账号，请先在淘宝 App 选择默认账号后重试")
            }
            if !TBTaobaoLoginParsing.isTaobaoHostUrl(redirectUrl) {
                throw TBPickupError.loginFailed("淘宝登录返回了不受支持的跳转地址，请稍后重试")
            }
            // login_check 是需要浏览器执行/交互的页面，token 可能一次性有效：直接交给 WebView，避免预检消耗
            let lower = redirectUrl.lowercased()
            let needsBrowserFirst = lower.contains("login_check") ||
                lower.contains("_____tmd_____") ||
                lower.contains("captcha")
            if !needsBrowserFirst {
                // 先尝试用 HTTP 跟随跳转链（部分场景会自动下发登录 Cookie）
                _ = try? await httpGetFollowing(redirectUrl, referer: TBTaobaoLoginClient.loginPage)
            }
            if TBJSON.isBlank(cookie.get("unb")) {
                // 需要浏览器执行 JS / 用户完成安全校验：抛给上层（或注入的 webVerificationHandler）
                throw TBPickupError.needsVerification(.taobao, redirectUrl, cookie.snapshot())
            }
        } else if let title = reply.titleMsg, TBJSON.isNotBlank(title) {
            throw TBPickupError.loginFailed("登录失败：\(title)")
        }
        if TBJSON.isBlank(cookie.get("unb")) {
            _ = try? await httpGetFollowing("https://h5.m.taobao.com/mlapp/olist.html", referer: TBTaobaoLoginClient.loginPage)
        }
        let unb = cookie.get("unb") ?? ""
        let cookie2 = cookie.get("cookie2") ?? ""
        if TBJSON.isBlank(unb) || TBJSON.isBlank(cookie2) {
            throw TBPickupError.loginFailed("淘宝登录未完成：未获取到登录会话，请重试")
        }
        return buildCredential()
    }

    /// WebView 完成安全校验后回传 Cookie，校验成功即生成登录凭证。
    func completeVerification(cookies: [String: String]) async throws -> TBPickupCredential {
        cookie.merge(cookies)
        let unb = cookie.get("unb") ?? ""
        let cookie2 = cookie.get("cookie2") ?? ""
        if TBJSON.isBlank(unb) || TBJSON.isBlank(cookie2) {
            throw TBPickupError.loginFailed("淘宝安全验证未完成，请重试")
        }
        return buildCredential()
    }

    private func buildCredential() -> TBPickupCredential {
        smsToken = nil
        var extra: [String: String] = [:]
        extra["unb"] = cookie.get("unb") ?? ""
        if let nick = cookie.get("tracknick") {
            extra["nick"] = nick
        } else {
            extra["nick"] = cookie.get("_nk_") ?? ""
        }
        cookie.writeTo(&extra)
        return TBPickupCredential(
            source: .taobao,
            token: cookie.header(),
            extra: extra,
            capturedAt: TBTime.currentMillis()
        )
    }
}

// MARK: - 淘宝 / 菜鸟驿站适配器（对应 TaobaoAdapter.kt）

final class TBTaobaoAdapter {
    let source: TBPickupSource = .taobao
    let loginMode: TBPickupLoginMode = .smsCode
    let supportsDetail = true
    let supportsIdentityCode = true
    let supportsTrackingSearch = true
    let pageSize = 20

    /// 可注入的 WKWebView 安全校验闭包（详见文件头注释）。为 nil 时按 Kotlin 行为
    /// 抛出 TBPickupError.needsVerification 交给上层处理。
    var webVerificationHandler: TBWebVerificationHandler?

    private let mtop = TBTaobaoMtopClient()
    private let loginClient = TBTaobaoLoginClient()
    private let http = TBHTTPClient()
    private let stationTypes = ["XY", "YZ", "XN"]

    private struct TransitInfo {
        let expressName: String?
        let expressId: String?
        let tracks: [TBTrackPoint]
    }

    private static let apiAliveProbe = "mtop.cainiao.pickup.search.getTimeStamp"
    private static let apiIdentityMessage = "mtop.cainiao.pickup.identity.getIdentityMessage"
    private static let apiLogicDetail = "mtop.cainiao.pickup.query.logicdetail"
    private static let apiMultiOneSearch = "mtop.cainiao.pickup.search.multiOneSearch"
    private static let apiQueryMultiStationPackages = "mtop.cainiao.pickup.search.queryMultiStationPackages"
    private static let apiOrderList = "mtop.taobao.order.queryboughtlistV2"
    private static let maxTransitPerSync = 8
    private static let pickedOrderKeepMs: Int64 = 30 * 24 * 60 * 60 * 1000

    // MARK: 登录

    func sendSmsCode(phone: String, payload: [String: String] = [:]) async throws {
        let trimmed = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        if !TBRegex.fullMatch(trimmed, "^1[0-9]{10}$") {
            throw TBPickupError.loginFailed("请输入 11 位手机号")
        }
        try await loginClient.sendSms(phone: trimmed)
    }

    func loginWithSmsCode(
        phone: String,
        code: String,
        payload: [String: String] = [:]
    ) async throws -> TBPickupCredential {
        let trimmedPhone = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedCode = code.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            return try await loginClient.login(phone: trimmedPhone, code: trimmedCode)
        } catch let e as TBPickupError {
            if case let .needsVerification(_, url, cookies) = e, let handler = webVerificationHandler {
                let received = try await handler(url, cookies)
                return try await loginClient.completeVerification(cookies: received)
            }
            throw e
        }
    }

    func completeVerification(cookies: [String: String]) async throws -> TBPickupCredential {
        return try await loginClient.completeVerification(cookies: cookies)
    }

    func checkAlive(credential: TBPickupCredential) async throws -> Bool {
        do {
            if TBJSON.isBlank(credential.extra["unb"]) {
                throw TBPickupError.needsRelogin(.taobao)
            }
            let data = try await mtop.request(
                credential,
                api: TBTaobaoAdapter.apiAliveProbe,
                version: "1.0",
                data: "{}"
            )
            return !data.isEmpty
        } catch let e as TBPickupError {
            switch e {
            case .needsRelogin:
                return false
            case .parse:
                return true
            default:
                throw e
            }
        }
    }

    func updatedCredential(_ credential: TBPickupCredential) -> TBPickupCredential {
        return mtop.updatedCredential(credential)
    }

    // MARK: 时间 / 取件码辅助

    private func parseTime(_ raw: String?) -> Int64? {
        guard let raw = raw, !raw.isEmpty else { return nil }
        if let value = Int64(raw) {
            return value < 10_000_000_000 ? value * 1000 : value
        }
        let patterns = ["yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd HH:mm"]
        for pattern in patterns {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "zh_CN")
            formatter.timeZone = TimeZone.current
            formatter.dateFormat = pattern
            formatter.isLenient = true
            if let date = formatter.date(from: raw) {
                return Int64((date.timeIntervalSince1970 * 1000).rounded())
            }
        }
        return nil
    }

    private func codeOf(_ raw: String?) -> String? {
        let v = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if v.isEmpty || v == "***" || v == "******" || v.contains("*") { return nil }
        return v
    }

    // MARK: 驿站包裹映射

    private func mapStation(
        _ item: [String: Any],
        titleByTracking: [String: String],
        orderByTracking: [String: String]
    ) -> [TBPickupPackage] {
        let dto = item.tbObj("stationMessageDTO") ?? item.tbObj("stationMessage") ?? [:]
        let rawStationName = dto.tbStr("stationName") ?? dto.tbStr("name") ??
            item.tbStr("stationName") ?? item.tbStr("name") ?? "菜鸟驿站"
        let stationAddress = dto.tbStr("stationAddress") ?? dto.tbStr("address") ??
            item.tbStr("stationAddress") ?? item.tbStr("address")
        let stationType = item.tbStr("stationType") ?? dto.tbStr("stationType")
        let packages = findPackages(item)
        var out: [TBPickupPackage] = []

        for pkg in packages {
            guard let waybill = pkg.tbStr("waybillNo") ?? pkg.tbStr("mailNo") else { continue }
            let pickedFlag = TBText.equalsIgnoreCase(pkg.tbStr("pickedWaybill"), "true") ||
                TBJSON.isNotBlank(pkg.tbStr("signTime")) ||
                TBJSON.isNotBlank(pkg.tbStr("pickedTime"))
            let arrived = parseTime(pkg.tbStr("collectionTime") ?? pkg.tbStr("inStoreTime") ?? pkg.tbStr("arriveTime"))
                ?? TBTime.currentMillis()
            let cp = pkg.tbStr("upCpCode")

            var parts: [String] = []
            if let cp = cp, TBJSON.isNotBlank(cp) { parts.append("承运：\(cp)") }
            let pic = pkg.tbStr("inStorePicUrl") ?? pkg.tbStr("picUrl")
            if let pic = pic, TBJSON.isNotBlank(pic) { parts.append("有入库照片") }
            if let stationType = stationType { parts.append("站点类型 \(stationType)") }
            let extraSummary: String? = parts.isEmpty ? nil : parts.joined(separator: " · ")

            let pickupCode = codeOf(pkg.tbStr("pickupCode")) ?? ""
            let station = TBPickupStationRules.stationForPickupCode(pickupCode) ?? rawStationName
            out.append(TBPickupPackage(
                id: "taobao:\(waybill)",
                source: .taobao,
                code: pickupCode,
                station: station,
                summary: titleByTracking[waybill] ?? extraSummary ?? stationAddress,
                trackingNo: waybill,
                orderNo: orderByTracking[waybill],
                courier: cp.flatMap { TBJSON.isNotBlank($0) ? $0 : nil },
                arrivedAt: arrived,
                status: pickedFlag ? .picked : .waitPickup,
                raw: TBJSON.encode(pkg),
                updatedAt: TBTime.currentMillis()
            ))
        }
        return out
    }

    private func findPackages(_ item: [String: Any]) -> [[String: Any]] {
        var out: [[String: Any]] = []
        func visit(_ el: Any?) {
            if let dict = el as? [String: Any] {
                if dict.tbStr("waybillNo") != nil {
                    out.append(dict)
                    return
                }
                for v in dict.values { visit(v) }
            } else if let arr = el as? [Any] {
                for v in arr { visit(v) }
            }
        }
        let keys = [
            "packageList", "packageListDTO", "stationPackageList", "stationPackageDTOList",
            "packageInfoList", "packages", "waybillList", "waybillDTOList"
        ]
        for k in keys {
            if let v = item[k] { visit(v) }
        }
        if out.isEmpty {
            // 兜底：扫描除 stationMessageDTO 外的所有字段
            for (k, v) in item where k != "stationMessageDTO" {
                visit(v)
            }
        }
        var seen = Set<String>()
        var distinct: [[String: Any]] = []
        for dict in out {
            let waybill = dict.tbStr("waybillNo") ?? ""
            if seen.insert(waybill).inserted {
                distinct.append(dict)
            }
        }
        return distinct
    }

    // MARK: 列表同步

    func fetchExpressList(credential: TBPickupCredential, page: Int) async throws -> [TBPickupPackage] {
        if TBJSON.isBlank(credential.extra["unb"]) {
            throw TBPickupError.needsRelogin(.taobao)
        }
        var orderRows: [TBPickupPackage] = []
        var titleByTracking: [String: String] = [:]
        var orderByTracking: [String: String] = [:]
        var firstError: Error?

        if page == 1 {
            do {
                let orderData = try await mtop.request(
                    credential,
                    api: TBTaobaoAdapter.apiOrderList,
                    version: "1.0",
                    data: tbJSONObject([
                        ("tabCode", "all"),
                        ("page", 1),
                        ("OrderType", "OrderList"),
                        ("templateConfigVersion", "0"),
                        ("appName", "tborder"),
                        ("appVersion", "3.0"),
                        ("condition", "{\"appChannel\":\"\",\"version\":\"1.0.0\"}")
                    ])
                )
                let resultObj: [String: Any]?
                if let r = orderData["result"] as? [String: Any] {
                    resultObj = r
                } else if let r = orderData.tbStr("result") {
                    resultObj = TBJSON.parseObject(r)
                } else {
                    resultObj = nil
                }
                let mainOrders: [Any] = resultObj?.tbArr("mainOrders") ?? (orderData["mainOrders"] as? [Any]) ?? []
                let now = TBTime.currentMillis()
                let orders: [TBPickupPackage] = mainOrders
                    .compactMap { $0 as? [String: Any] }
                    .compactMap { mapOrder($0, now: now) }
                var transitBudget = TBTaobaoAdapter.maxTransitPerSync
                for order in orders {
                    var row = order
                    if row.status == .inTransit && transitBudget > 0,
                       let orderNo = row.orderNo, TBJSON.isNotBlank(orderNo) {
                        transitBudget -= 1
                        if let transit = try? await fetchTransit(credential, orderId: orderNo) {
                            row.trackingNo = (transit.expressId.flatMap { TBJSON.isNotBlank($0) ? $0 : nil }) ?? row.trackingNo
                            row.courier = (transit.expressName.flatMap { TBJSON.isNotBlank($0) ? $0 : nil }) ?? row.courier
                            let fallback: String
                            switch row.status {
                            case .picked: fallback = "已签收"
                            case .waitPickup: fallback = "待取件"
                            default: fallback = "运输中"
                            }
                            row.detail = TBPickupDetail(
                                courier: transit.expressName ?? row.courier,
                                goodsName: row.summary,
                                statusDesc: transit.tracks.first?.description ?? fallback,
                                trackingNo: transit.expressId ?? row.trackingNo,
                                tracks: transit.tracks
                            )
                            if let waybill = transit.expressId, TBJSON.isNotBlank(waybill),
                               let savedOrderNo = row.orderNo, TBJSON.isNotBlank(savedOrderNo) {
                                if let summary = row.summary, TBJSON.isNotBlank(summary) {
                                    titleByTracking[waybill] = summary
                                }
                                orderByTracking[waybill] = savedOrderNo
                            }
                        }
                    }
                    orderRows.append(row)
                }
            } catch let e as TBPickupError {
                switch e {
                case .needsRelogin:
                    throw e
                default:
                    firstError = e
                }
            } catch {
                firstError = error
            }
        }

        var stationRows: [TBPickupPackage] = []
        var stationErrors: [Error] = []
        for type in stationTypes {
            do {
                let data = try await mtop.request(
                    credential,
                    api: TBTaobaoAdapter.apiQueryMultiStationPackages,
                    version: "1.0",
                    data: tbJSONObject([
                        ("stationType", type),
                        ("pageNo", page),
                        ("pageSize", 20)
                    ])
                )
                let list = findStationAssembles(data)
                for assemble in list {
                    guard let obj = assemble as? [String: Any] else { continue }
                    stationRows.append(contentsOf: mapStation(
                        obj,
                        titleByTracking: titleByTracking,
                        orderByTracking: orderByTracking
                    ))
                }
            } catch let e as TBPickupError {
                switch e {
                case .needsRelogin:
                    throw e
                default:
                    stationErrors.append(e)
                }
            } catch {
                stationErrors.append(error)
            }
        }

        var seen = Set<String>()
        var out: [TBPickupPackage] = []
        for row in orderRows + stationRows where seen.insert(row.id).inserted {
            out.append(row)
        }
        if out.isEmpty {
            if let firstError = firstError { throw firstError }
            if stationErrors.count == stationTypes.count, let first = stationErrors.first {
                throw first
            }
        }
        return out
    }

    private func mapOrder(_ order: [String: Any], now: Int64) -> TBPickupPackage? {
        let orderInfo = order.tbObj("orderInfo")
        guard let orderId = orderInfo?.tbStr("id") ?? order.tbStr("id") ?? order.tbObj("extra")?.tbStr("id") else {
            return nil
        }
        guard let statusInfo = order.tbObj("statusInfo") else { return nil }
        let statusText = statusInfo.tbStr("text") ?? ""
        guard let status = mapOrderStatus(statusText) else { return nil }
        let created = parseTime(orderInfo?.tbStr("createTime") ?? order.tbStr("createTime"))
            ?? parseTime(orderInfo?.tbStr("createDay") ?? order.tbStr("createDay"))
            ?? now
        // 已签收只保留近 30 天的订单，避免把历史交易全部带进已签收列表
        if status == .picked && now - created > TBTaobaoAdapter.pickedOrderKeepMs { return nil }

        var titles: [String] = []
        if let subOrders = order.tbArr("subOrders") {
            for el in subOrders {
                if let sub = el as? [String: Any],
                   let title = sub.tbObj("itemInfo")?.tbStr("title"),
                   TBJSON.isNotBlank(title) {
                    titles.append(title)
                }
            }
        }
        let title: String
        if titles.isEmpty {
            title = "淘宝订单"
        } else if titles.count == 1 {
            title = titles[0]
        } else {
            title = "\(titles[0]) 等\(titles.count)件"
        }
        return TBPickupPackage(
            id: "taobao:order:\(orderId)",
            source: .taobao,
            code: "",
            station: "",
            summary: title,
            trackingNo: nil,
            orderNo: orderId,
            courier: nil,
            arrivedAt: created,
            status: status,
            raw: nil,
            updatedAt: now
        )
    }

    private func mapOrderStatus(_ text: String) -> TBPickupUiStatus? {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty { return nil }
        if t.contains("交易关闭") || t.contains("等待买家付款") || t.contains("未付款") ||
            t.contains("已取消") || t.contains("待付款") {
            return nil
        }
        if t.contains("交易成功") || t.contains("已签收") || t.contains("已完成") {
            return .picked
        }
        if t.contains("待发货") || t.contains("等待卖家发货") || t.contains("买家已付款") {
            return .unshipped
        }
        if t.contains("已发货") || t.contains("待收货") || t.contains("运输中") ||
            t.contains("派送中") || t.contains("已揽收") || t.contains("已出库") {
            return .inTransit
        }
        return .inTransit
    }

    // MARK: 物流轨迹

    private func fetchTransit(_ credential: TBPickupCredential, orderId: String) async throws -> TransitInfo? {
        let store = mtop.storeOf(credential)
        guard let url = URL(string: "https://buyertrade.taobao.com/trade/json/transit_step.do?bizOrderId=\(orderId)") else {
            return nil
        }
        let resp = try await http.send(
            url: url,
            method: "GET",
            headers: [
                "User-Agent": TBTaobaoLoginClient.tbUA,
                "Cookie": store.header(),
                "Referer": "https://buyertrade.taobao.com/trade/detail/trade_item_detail.htm?bizOrderId=\(orderId)",
                "Accept": "application/json, text/javascript, */*; q=0.01",
                "X-Requested-With": "XMLHttpRequest"
            ],
            body: nil,
            mediaType: TBHTTPMedia.json
        )
        if resp.code != 200 { return nil }
        guard let json = TBJSON.parseObject(resp.body) else { return nil }
        if json.tbStr("isSuccess") != "true" { return nil }
        var tracks: [TBTrackPoint] = []
        if let address = json.tbArr("address") {
            for el in address {
                guard let o = el as? [String: Any],
                      let place = o.tbStr("place") ?? o.tbStr("desc") else { continue }
                tracks.append(TBTrackPoint(
                    time: o.tbStr("time") ?? "",
                    opName: "",
                    description: place
                ))
            }
        }
        return TransitInfo(
            expressName: json.tbStr("expressName"),
            expressId: json.tbStr("expressId"),
            tracks: tracks
        )
    }

    private func findStationAssembles(_ data: [String: Any]) -> [Any] {
        let keys = ["stationPackageAssembleList", "stationPackageList", "stationList"]
        func find(_ el: Any?) -> [Any]? {
            if let dict = el as? [String: Any] {
                for k in keys {
                    if let arr = dict[k] as? [Any] { return arr }
                }
                for v in dict.values {
                    if let found = find(v) { return found }
                }
            } else if let arr = el as? [Any] {
                for v in arr {
                    if let found = find(v) { return found }
                }
            } else if let s = el as? String, s.hasPrefix("{") {
                if let parsed = TBJSON.parseObject(s), let found = find(parsed) {
                    return found
                }
            }
            return nil
        }
        return find(data) ?? []
    }

    // MARK: 取件码 / 驿站查询

    func fetchPickupCode(credential: TBPickupCredential, item: TBPickupPackage) async throws -> String? {
        // 已有有效码直接用；否则按运单号回查菜鸟驿站取件码（脱敏/缺失时补码）
        if let code = codeOf(item.code) { return code }
        guard let waybill = item.trackingNo, TBJSON.isNotBlank(waybill) else { return nil }
        do {
            let found = try await lookupStation(credential: credential, trackingNo: waybill)
            return found?.code
        } catch {
            return nil
        }
    }

    /// 菜鸟「单号搜索」：按运单号取取件码 / 驿站 / 是否已取件。
    /// 未登录抛 TBPickupError.needsRelogin，查不到返回 nil。
    func lookupStation(credential: TBPickupCredential, trackingNo: String) async throws -> TBStationLookup? {
        let waybill = trackingNo.trimmingCharacters(in: .whitespacesAndNewlines)
        if waybill.isEmpty { return nil }
        if TBJSON.isBlank(credential.extra["unb"]) {
            throw TBPickupError.needsRelogin(.taobao)
        }
        let body = tbJSONObject([
            ("searchValue", waybill),
            ("stationType", "XN"),
            ("source", "DEFAULT"),
            ("traceId", UUID().uuidString.lowercased()),
            ("stationCode", "POINT_0"),
            ("searchKey", "ST_\(waybill)_POINT_0_")
        ])
        let data = try await mtop.request(
            credential,
            api: TBTaobaoAdapter.apiMultiOneSearch,
            version: "1.0",
            data: body
        )
        guard let found = findWaybill(data, trackingNo: waybill) else { return nil }
        let picked = found.tbStr("status") == "3" ||
            TBText.equalsIgnoreCase(found.tbStr("pickedWaybill"), "true") ||
            TBJSON.isNotBlank(found.tbStr("signTime"))
        return TBStationLookup(
            code: codeOf(found.tbStr("pickupCode")),
            station: found.tbStr("stationName"),
            picked: picked
        )
    }

    // MARK: 身份码

    func fetchIdentityCode(credential: TBPickupCredential) async throws -> TBIdentityCode {
        if TBJSON.isBlank(credential.extra["unb"]) {
            throw TBPickupError.needsRelogin(.taobao)
        }
        let data = try await mtop.request(
            credential,
            api: TBTaobaoAdapter.apiIdentityMessage,
            version: "1.0",
            data: "{}"
        )
        // 上游响应有两层：顶层 data.data.identityCode（data.data 也可能是 JSON 字符串）
        var inner: [String: Any]?
        if let nested = data["data"] as? [String: Any] {
            inner = nested
        } else if let content = TBJSON.raw(data["data"]) {
            inner = TBJSON.parseObject(content)
        }
        let raw: Any?
        if data.keys.contains("identityCode") {
            raw = data["identityCode"]
        } else {
            raw = inner?["identityCode"]
        }
        guard let content = TBJSON.raw(raw), TBJSON.isNotBlank(content) else {
            throw TBPickupError.parse(.taobao, "身份码响应缺 identityCode 字段")
        }
        let expireKeys = ["expireTime", "expiredTime", "expireAt"]
        var expireRaw: Any?
        for key in expireKeys where data.keys.contains(key) {
            expireRaw = data[key]
            break
        }
        if expireRaw == nil {
            for key in expireKeys {
                if let v = inner?[key] {
                    expireRaw = v
                    break
                }
            }
        }
        var parsedExpire: Int64?
        if let expireRaw = expireRaw {
            parsedExpire = parseTime(TBJSON.raw(expireRaw))
        }
        let expireAt = parsedExpire ?? (TBTime.currentMillis() + 5 * 60 * 1000)
        // 淘宝真实身份码是 Code128 条码 + XNST… 明文，不再伪装成二维码
        return TBIdentityCode(
            source: .taobao,
            type: "BARCODE",
            content: content,
            expireAt: expireAt
        )
    }

    // MARK: 详情

    func fetchDetail(credential: TBPickupCredential, item: TBPickupPackage) async throws -> TBPickupDetail {
        if let orderNo = item.orderNo, TBJSON.isNotBlank(orderNo) {
            if let transit = try? await fetchTransit(credential, orderId: orderNo) {
                let fallback: String
                switch item.status {
                case .picked: fallback = "已签收"
                case .waitPickup: fallback = "待取件"
                default: fallback = "运输中"
                }
                return TBPickupDetail(
                    courier: (transit.expressName.flatMap { TBJSON.isNotBlank($0) ? $0 : nil }) ?? item.courier,
                    goodsName: item.summary,
                    statusDesc: transit.tracks.first?.description ?? fallback,
                    trackingNo: transit.expressId ?? item.trackingNo ?? "",
                    tracks: transit.tracks
                )
            }
        }
        guard let trackingNo = item.trackingNo, TBJSON.isNotBlank(trackingNo) else {
            let statusDesc: String
            switch item.status {
            case .unshipped: statusDesc = "待发货，等待商家发货"
            case .picked: statusDesc = "已签收"
            case .waitPickup: statusDesc = "待取件"
            case .inTransit: statusDesc = "暂无物流轨迹"
            }
            return TBPickupDetail(
                courier: item.courier,
                goodsName: item.summary,
                statusDesc: statusDesc,
                trackingNo: "",
                tracks: []
            )
        }
        let data = try await mtop.request(
            credential,
            api: TBTaobaoAdapter.apiLogicDetail,
            version: "1.0",
            data: tbJSONObject([
                ("waybillNo", trackingNo),
                ("cpCode", item.courier ?? "")
            ])
        )
        let tracks = findTracks(data)
        let fallback = item.status == .picked ? "已签收" : "运输中"
        return TBPickupDetail(
            courier: item.courier,
            goodsName: item.summary,
            statusDesc: tracks.first?.description ?? fallback,
            trackingNo: trackingNo,
            tracks: tracks
        )
    }

    private func findTracks(_ data: [String: Any]) -> [TBTrackPoint] {
        var out: [TBTrackPoint] = []
        func visit(_ el: Any?) {
            if let dict = el as? [String: Any] {
                let desc = dict.tbStr("desc") ?? dict.tbStr("description") ??
                    dict.tbStr("remark") ?? dict.tbStr("statusDesc")
                let time = dict.tbStr("time") ?? dict.tbStr("operTime") ??
                    dict.tbStr("acceptTime") ?? dict.tbStr("gmtCreate")
                if let t = time, TBJSON.isNotBlank(t), let d = desc, TBJSON.isNotBlank(d) {
                    out.append(TBTrackPoint(
                        time: t,
                        opName: dict.tbStr("status") ?? "",
                        description: d
                    ))
                }
                for v in dict.values { visit(v) }
            } else if let arr = el as? [Any] {
                for v in arr { visit(v) }
            }
        }
        visit(data)
        var seen = Set<TBTrackPoint>()
        var distinct: [TBTrackPoint] = []
        for p in out where seen.insert(p).inserted {
            distinct.append(p)
        }
        return distinct
    }

    // MARK: 单号搜索

    func searchByTrackingNo(
        credential: TBPickupCredential,
        trackingNo: String,
        phoneTail: String? = nil
    ) async throws -> TBPickupDetail {
        if TBJSON.isBlank(credential.extra["unb"]) {
            throw TBPickupError.needsRelogin(.taobao)
        }
        let body = tbJSONObject([
            ("searchValue", trackingNo),
            ("stationType", "XN"),
            ("source", "DEFAULT"),
            ("traceId", UUID().uuidString.lowercased()),
            ("stationCode", "POINT_0"),
            ("searchKey", "ST_\(trackingNo)_POINT_0_")
        ])
        let data = try await mtop.request(
            credential,
            api: TBTaobaoAdapter.apiMultiOneSearch,
            version: "1.0",
            data: body
        )
        guard let found = findWaybill(data, trackingNo: trackingNo) else {
            throw TBPickupError.parse(.taobao, "未查询到该运单")
        }
        let status: String
        if found.tbStr("status") == "3" || found.tbStr("pickedWaybill") == "true" {
            status = "已签收"
        } else if TBJSON.isNotBlank(found.tbStr("signTime")) {
            status = "已签收"
        } else {
            status = found.tbStr("statusDesc") ?? "运输中"
        }
        let desc = found.tbStr("stationName") ?? found.tbStr("stationAddress")
        return TBPickupDetail(
            courier: found.tbStr("upCpCode") ?? found.tbStr("cpCode"),
            receiver: found.tbStr("receiverName") ?? desc,
            statusDesc: status,
            trackingNo: trackingNo,
            tracks: findTracks(found),
            // 菜鸟单号查询自带取件码/驿站：带回供保存与合并时自动展示
            pickupCode: codeOf(found.tbStr("pickupCode")),
            station: found.tbStr("stationName")
        )
    }

    private func findWaybill(_ data: [String: Any], trackingNo: String) -> [String: Any]? {
        var exact: [String: Any]?
        var first: [String: Any]?
        func visit(_ el: Any?) {
            if let dict = el as? [String: Any] {
                if let no = dict.tbStr("waybillNo") ?? dict.tbStr("mailNo") {
                    if first == nil { first = dict }
                    if no.lowercased() == trackingNo.lowercased() { exact = dict }
                }
                for v in dict.values { visit(v) }
            } else if let arr = el as? [Any] {
                for v in arr { visit(v) }
            }
        }
        visit(data)
        return exact ?? first
    }
}
