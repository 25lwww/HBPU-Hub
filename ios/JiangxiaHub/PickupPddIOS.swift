import Foundation
import CoreFoundation
import CryptoKit
import WebKit

// MARK: - 拼多多取件模型（PDD 前缀，避免与其它平台文件冲突）

enum PDDSource: String, Codable, Equatable {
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
        switch self {
        case .pdd, .taobao, .jd, .sf: return true
        default: return false
        }
    }

    var isLocalExtract: Bool {
        self == .sms || self == .notification
    }
}

enum PDDLoginMode: String, Codable, Equatable {
    case smsCode = "SMS_CODE"
    case smsAndCaptcha = "SMS_AND_CAPTCHA"
}

enum PDDUiStatus: String, Codable, Equatable {
    case waitPickup = "WAIT_PICKUP"
    case inTransit = "IN_TRANSIT"
    case unshipped = "UNSHIPPED"
    case picked = "PICKED"
}

struct PDDTrackPoint: Codable, Equatable {
    var time: String = ""
    var opName: String = ""
    var description: String = ""
}

struct PDDDetail: Codable, Equatable {
    var courier: String? = ""
    var fromTo: String? = ""
    var goodsName: String? = ""
    var sender: String? = ""
    var receiver: String? = ""
    var statusDesc: String? = ""
    var trackingNo: String? = ""
    var tracks: [PDDTrackPoint] = []
    var pickupCode: String? = nil
    var station: String? = nil
}

struct PDDStationLookup: Codable, Equatable {
    var code: String? = nil
    var station: String? = nil
    var picked: Bool = false
}

struct PDDIdentityCode: Codable, Equatable {
    var source: PDDSource
    var type: String
    var content: String
    var expireAt: Int64? = nil
}

struct PDDCredential: Codable, Equatable {
    var source: PDDSource
    var token: String
    var extra: [String: String] = [:]
    var capturedAt: Int64 = 0
}

struct PDDPackage: Codable, Equatable {
    var id: String
    var source: PDDSource
    var code: String = ""
    var qrContent: String? = nil
    var station: String = ""
    var stationAddress: String? = nil
    var summary: String? = nil
    var trackingNo: String? = nil
    var orderNo: String? = nil
    var courier: String? = nil
    var arrivedAt: Int64
    var status: PDDUiStatus = .waitPickup
    var pickedAt: Int64? = nil
    var raw: String? = nil
    var updatedAt: Int64
    var detail: PDDDetail? = nil
    var codeCheckedAt: Int64? = nil

    init(
        id: String,
        source: PDDSource,
        code: String = "",
        qrContent: String? = nil,
        station: String = "",
        stationAddress: String? = nil,
        summary: String? = nil,
        trackingNo: String? = nil,
        orderNo: String? = nil,
        courier: String? = nil,
        arrivedAt: Int64,
        status: PDDUiStatus = .waitPickup,
        pickedAt: Int64? = nil,
        raw: String? = nil,
        updatedAt: Int64? = nil,
        detail: PDDDetail? = nil,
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

struct PDDLoginPayload {
    let errorCode: String
    let errorMessage: String
    let success: Bool?
    let accessToken: String?
    let uid: String?
    let uin: String?
}

enum PDDError: Error, LocalizedError {
    case needsRelogin(PDDSource)
    case needActivate(PDDSource, String)
    case rateLimited(PDDSource)
    case network(PDDSource, String)
    case parse(PDDSource, String)
    case unsupported(PDDSource)
    case loginFailed(String)
    case needsVerification(PDDSource, verificationURL: String, cookies: [String: String])
    case phoneTailRequired(PDDSource)

    var errorDescription: String? {
        switch self {
        case .needsRelogin:
            return "登录已失效"
        case let .needActivate(_, detail):
            return detail
        case .rateLimited:
            return "请求过于频繁"
        case let .network(_, detail):
            return "网络错误：\(detail)"
        case let .parse(_, detail):
            return "解析失败：\(detail)"
        case .unsupported:
            return "不支持"
        case let .loginFailed(reason):
            return reason
        case .needsVerification:
            return "需要完成安全验证"
        case .phoneTailRequired:
            return "需要验证收件手机后 4 位"
        }
    }
}

// MARK: - 基础工具（文件私有，避免与其它平台文件冲突）

private func pddNowMs() -> Int64 {
    Int64(Date().timeIntervalSince1970 * 1000)
}

private func pddIsBlank(_ text: String) -> Bool {
    text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
}

private func pddNonBlank(_ text: String?) -> String? {
    guard let text = text, !pddIsBlank(text) else { return nil }
    return text
}

private func pddTrim(_ text: String, characters: Set<Character>) -> String {
    let chars = Array(text)
    var start = 0
    var end = chars.count
    while start < end && characters.contains(chars[start]) { start += 1 }
    while end > start && characters.contains(chars[end - 1]) { end -= 1 }
    if start >= end { return "" }
    return String(chars[start..<end])
}

private func pddSubstringBefore(_ text: String, _ delimiter: String) -> String {
    if let range = text.range(of: delimiter) {
        return String(text[..<range.lowerBound])
    }
    return text
}

private func pddStringValue(_ value: Any?) -> String? {
    guard let value = value, !(value is NSNull) else { return nil }
    if let text = value as? String {
        return text.isEmpty ? nil : text
    }
    if let number = value as? NSNumber {
        if CFGetTypeID(number as CFTypeRef) == CFBooleanGetTypeID() {
            return number.boolValue ? "true" : "false"
        }
        let text = number.stringValue
        return text.isEmpty ? nil : text
    }
    return nil
}

private func pddStr(_ object: [String: Any]?, _ key: String) -> String? {
    guard let object = object else { return nil }
    return pddStringValue(object[key])
}

private func pddObj(_ object: [String: Any]?, _ key: String) -> [String: Any]? {
    guard let object = object else { return nil }
    return object[key] as? [String: Any]
}

private func pddArr(_ object: [String: Any]?, _ key: String) -> [Any]? {
    guard let object = object else { return nil }
    return object[key] as? [Any]
}

private func pddBoolValue(_ value: Any?) -> Bool? {
    guard let value = value, !(value is NSNull) else { return nil }
    if let number = value as? NSNumber {
        if CFGetTypeID(number as CFTypeRef) == CFBooleanGetTypeID() {
            return number.boolValue
        }
        return nil
    }
    if let text = value as? String {
        if text == "true" { return true }
        if text == "false" { return false }
    }
    return nil
}

private func pddBool(_ object: [String: Any]?, _ key: String) -> Bool? {
    guard let object = object else { return nil }
    return pddBoolValue(object[key])
}

private func pddDeepString(_ root: Any?, _ name: String) -> String? {
    guard let root = root else { return nil }
    var queue: [Any] = [root]
    var head = 0
    while head < queue.count {
        let node = queue[head]
        head += 1
        if let object = node as? [String: Any] {
            if let direct = pddStringValue(object[name]) { return direct }
            for (_, value) in object { queue.append(value) }
        } else if let array = node as? [Any] {
            queue.append(contentsOf: array)
        }
    }
    return nil
}

private func pddDeepBool(_ root: Any?, _ name: String) -> Bool? {
    guard let root = root else { return nil }
    var queue: [Any] = [root]
    var head = 0
    while head < queue.count {
        let node = queue[head]
        head += 1
        if let object = node as? [String: Any] {
            if let direct = object[name], !(direct is NSNull) {
                if let value = pddBoolValue(direct) { return value }
                if let text = direct as? String {
                    if text == "true" || text == "1" { return true }
                    if text == "false" || text == "0" { return false }
                }
            }
            for (_, value) in object { queue.append(value) }
        } else if let array = node as? [Any] {
            queue.append(contentsOf: array)
        }
    }
    return nil
}

private func pddParseJSONObject(_ text: String) -> [String: Any]? {
    guard let data = text.data(using: .utf8) else { return nil }
    guard let root = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]) else { return nil }
    return root as? [String: Any]
}

private func pddRawJSON(_ object: [String: Any]) -> String {
    if let data = try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]),
       let text = String(data: data, encoding: .utf8) {
        return text
    }
    return "{}"
}

private func pddJSONQuote(_ text: String) -> String {
    if let data = try? JSONSerialization.data(withJSONObject: [text], options: []),
       let encoded = String(data: data, encoding: .utf8),
       encoded.count >= 2 {
        return String(encoded.dropFirst().dropLast())
    }
    var out = "\""
    for scalar in text.unicodeScalars {
        switch scalar {
        case "\"": out += "\\\""
        case "\\": out += "\\\\"
        case "\n": out += "\\n"
        case "\r": out += "\\r"
        case "\t": out += "\\t"
        default:
            if scalar.value < 0x20 {
                out += String(format: "\\u%04x", scalar.value)
            } else {
                out.unicodeScalars.append(scalar)
            }
        }
    }
    out += "\""
    return out
}

private func pddRegexGroups(_ pattern: String, _ text: String) -> [String]? {
    guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
    let ns = text as NSString
    let range = NSRange(location: 0, length: ns.length)
    guard let match = regex.firstMatch(in: text, options: [], range: range) else { return nil }
    var groups: [String] = []
    for index in 0..<match.numberOfRanges {
        let groupRange = match.range(at: index)
        if groupRange.location == NSNotFound {
            groups.append("")
        } else {
            groups.append(ns.substring(with: groupRange))
        }
    }
    return groups
}

private func pddRegexFirstGroup(_ pattern: String, _ text: String) -> String? {
    guard let groups = pddRegexGroups(pattern, text), groups.count > 1 else { return nil }
    return groups[1]
}

private func pddRegexMatches(_ pattern: String, _ text: String) -> Bool {
    guard let regex = try? NSRegularExpression(pattern: pattern) else { return false }
    let range = NSRange(location: 0, length: (text as NSString).length)
    return regex.firstMatch(in: text, options: [], range: range) != nil
}

private func pddRegexFullMatch(_ pattern: String, _ text: String) -> Bool {
    guard let regex = try? NSRegularExpression(pattern: pattern) else { return false }
    let range = NSRange(location: 0, length: (text as NSString).length)
    guard let match = regex.firstMatch(in: text, options: [], range: range) else { return false }
    return match.range.location == 0 && match.range.length == range.length
}

private func pddLoadData(session: URLSession, request: URLRequest) async throws -> (Data, URLResponse) {
    if #available(iOS 15.0, *) {
        return try await session.data(for: request)
    }
    return try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<(Data, URLResponse), Error>) in
        let task = session.dataTask(with: request) { data, response, error in
            if let error = error {
                continuation.resume(throwing: error)
                return
            }
            guard let data = data, let response = response else {
                continuation.resume(throwing: URLError(.badServerResponse))
                return
            }
            continuation.resume(returning: (data, response))
        }
        task.resume()
    }
}

private struct PDDHttpResponse {
    let code: Int
    let body: String
    let setCookies: [String]
}

/// 保持插入顺序的包裹表（等价 Kotlin LinkedHashMap）。
private struct PDDOrderedPackages {
    private var keys: [String] = []
    private var storage: [String: PDDPackage] = [:]

    var isEmpty: Bool { keys.isEmpty }
    var values: [PDDPackage] { keys.compactMap { storage[$0] } }

    func get(_ key: String) -> PDDPackage? {
        storage[key]
    }

    mutating func set(_ key: String, _ value: PDDPackage) {
        if storage[key] == nil {
            keys.append(key)
        }
        storage[key] = value
    }
}

private func pddSplitCombinedSetCookie(_ raw: String) -> [String] {
    let pattern = #",(?=\s*[A-Za-z0-9!#$%&'*+.^_`|~\-]+=)"#
    guard let regex = try? NSRegularExpression(pattern: pattern) else { return [raw] }
    let ns = raw as NSString
    let fullRange = NSRange(location: 0, length: ns.length)
    var parts: [String] = []
    var last = 0
    regex.enumerateMatches(in: raw, options: [], range: fullRange) { match, _, _ in
        guard let match = match else { return }
        let length = match.range.location - last
        if length >= 0 {
            parts.append(ns.substring(with: NSRange(location: last, length: length)))
        }
        last = match.range.location + match.range.length
    }
    if last <= ns.length {
        parts.append(ns.substring(from: last))
    }
    return parts
}

private func pddSetCookieLines(from response: HTTPURLResponse) -> [String] {
    var combined: [String] = []
    for (key, value) in response.allHeaderFields {
        let name = (key as? String) ?? String(describing: key)
        if name.caseInsensitiveCompare("Set-Cookie") == .orderedSame {
            if let text = value as? String {
                combined.append(text)
            } else {
                combined.append(String(describing: value))
            }
        }
    }
    var lines: [String] = []
    for value in combined {
        lines.append(contentsOf: pddSplitCombinedSetCookie(value))
    }
    return lines
}

private func pddHTTP(
    session: URLSession,
    url: String,
    method: String = "GET",
    headers: [String: String] = [:],
    body: String? = nil
) async throws -> PDDHttpResponse {
    guard let requestURL = URL(string: url) else {
        throw PDDError.network(.pdd, "无效的 URL")
    }
    var request = URLRequest(url: requestURL)
    let upperMethod = method.uppercased()
    request.httpMethod = upperMethod
    for (key, value) in headers {
        request.setValue(value, forHTTPHeaderField: key)
    }
    if upperMethod != "GET" {
        request.httpBody = Data((body ?? "").utf8)
    }
    let data: Data
    let response: URLResponse
    do {
        (data, response) = try await pddLoadData(session: session, request: request)
    } catch {
        if error is CancellationError { throw error }
        if Task.isCancelled { throw CancellationError() }
        let detail = (error as? URLError)?.localizedDescription ?? error.localizedDescription
        throw PDDError.network(.pdd, detail)
    }
    guard let http = response as? HTTPURLResponse else {
        throw PDDError.network(.pdd, "响应格式异常")
    }
    let text = String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
    return PDDHttpResponse(code: http.statusCode, body: text, setCookies: pddSetCookieLines(from: http))
}

// MARK: - 拼多多登录响应解析（等价 PddLoginParsing.kt）

/// 解析 `_stm`：兼容纯数字、JSON 对象与 `"server_time":"..."` 字符串形态。
func pddParseServerTimeMs(_ body: String, fallback: Int64) -> Int64 {
    let trimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
    let text = pddTrim(trimmed, characters: ["\""])
    let raw: Int64
    if let direct = Int64(text) {
        raw = direct
    } else if let group = pddRegexFirstGroup(#""server_time"\s*:\s*"?(\d+)?""#, body), let value = Int64(group) {
        raw = value
    } else {
        return fallback
    }
    let ms = (raw >= 1_000_000_000 && raw <= 9_999_999_999) ? raw * 1000 : raw
    if ms >= 946_684_800_000 && ms <= 4_102_444_800_000 {
        return ms
    }
    return fallback
}

func pddParseSetCookies(_ setCookies: [String]) -> [String: String] {
    var out: [String: String] = [:]
    for line in setCookies {
        let beforeSemicolon: String
        if let index = line.firstIndex(of: ";") {
            beforeSemicolon = String(line[..<index])
        } else {
            beforeSemicolon = line
        }
        let first = beforeSemicolon.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let eqIndex = first.firstIndex(of: "="), eqIndex != first.startIndex else { continue }
        let key = String(first[..<eqIndex]).trimmingCharacters(in: .whitespacesAndNewlines)
        let value = String(first[first.index(after: eqIndex)...]).trimmingCharacters(in: .whitespacesAndNewlines)
        if !key.isEmpty && !value.isEmpty && value != "deleted" {
            out[key] = value
        }
    }
    return out
}

func pddParseLoginPayload(_ json: [String: Any], setCookies: [String]) -> PDDLoginPayload {
    let cookieMap = pddParseSetCookies(setCookies)
    let errorCode = pddStr(json, "error_code") ?? pddDeepString(json, "error_code") ?? ""
    let errorMessage = pddStr(json, "error_msg") ?? pddDeepString(json, "error_msg") ?? ""
    let success = pddBool(json, "success") ?? pddDeepBool(json, "success")
    let accessToken = pddStr(json, "access_token")
        ?? pddDeepString(json, "access_token")
        ?? pddDeepString(json, "accessToken")
        ?? cookieMap["PDDAccessToken"]
        ?? cookieMap["pdd_access_token"]
        ?? cookieMap["access_token"]
    let uid = pddStr(json, "uid")
        ?? pddDeepString(json, "uid")
        ?? cookieMap["pdd_user_id"]
    let uin = pddStr(json, "uin")
        ?? pddStr(json, "pdd_uin")
        ?? pddDeepString(json, "uin")
        ?? pddDeepString(json, "pdd_uin")
        ?? cookieMap["pdd_user_uin"]
    return PDDLoginPayload(
        errorCode: errorCode,
        errorMessage: errorMessage,
        success: success,
        accessToken: accessToken,
        uid: uid,
        uin: uin
    )
}

// MARK: - anti-content 生成器（WKWebView，等价 PddAntiContent.kt）

final class PDDAntiContent: @unchecked Sendable {
    private let bundle: Bundle
    private let module8oxBOverride: String?
    private let moduleFbeZOverride: String?
    private let session: URLSession
    private var webView: WKWebView?
    private var navigationWaiter: PDDNavigationWaiter?
    private var readyContinuation: CheckedContinuation<Void, Error>?
    private var pageReadyTask: Task<Void, Error>?

    init(
        bundle: Bundle = .main,
        module8oxB: String? = nil,
        moduleFbeZ: String? = nil,
        session: URLSession = .shared
    ) {
        self.bundle = bundle
        self.module8oxBOverride = module8oxB
        self.moduleFbeZOverride = moduleFbeZ
        self.session = session
    }

    /// 生成一次 anti-content；总超时 20 秒。
    func generate() async throws -> String {
        try await withThrowingTaskGroup(of: String.self) { group in
            group.addTask { try await self.generateInternal() }
            group.addTask {
                try await Task.sleep(nanoseconds: 20_000_000_000)
                throw PDDError.parse(.pdd, "anti-content 生成超时（20s）")
            }
            do {
                guard let result = try await group.next() else {
                    throw PDDError.parse(.pdd, "anti-content 生成超时")
                }
                group.cancelAll()
                return result
            } catch {
                group.cancelAll()
                throw error
            }
        }
    }

    private func generateInternal() async throws -> String {
        try await ensureWebView()
        let serverTime = await fetchServerTime()
        await startAnti(serverTime)
        var lastError = ""
        for _ in 0..<100 {
            try Task.checkCancellation()
            try await Task.sleep(nanoseconds: 100_000_000)
            let raw = await evaluate("window.__ac+'|'+(window.__acErr||'')") ?? ""
            let ac: String
            let err: String
            if let separator = raw.lastIndex(of: "|") {
                ac = String(raw[raw.startIndex..<separator])
                err = String(raw[raw.index(after: separator)...])
            } else {
                ac = raw
                err = ""
            }
            if !pddIsBlank(ac) && ac != "null" { return ac }
            if !pddIsBlank(err) && err != "null" { lastError = err }
        }
        if !pddIsBlank(lastError) {
            throw PDDError.parse(.pdd, "anti-content 生成失败：\(lastError)")
        }
        throw PDDError.parse(.pdd, "anti-content 生成超时")
    }

    private func fetchServerTime() async -> Int64 {
        let fallback = pddNowMs()
        guard let url = URL(string: "https://api.pinduoduo.com/api/server/_stm") else { return fallback }
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.timeoutInterval = 5.0
        do {
            let (data, _) = try await pddLoadData(session: session, request: request)
            let text = String(data: data, encoding: .utf8) ?? ""
            return pddParseServerTimeMs(text, fallback: fallback)
        } catch {
            return fallback
        }
    }

    @MainActor
    private func ensureWebView() async throws {
        if webView != nil { return }
        let task: Task<Void, Error>
        if let existing = pageReadyTask {
            task = existing
        } else {
            let created = Task { @MainActor [weak self] in
                guard let self = self else {
                    throw PDDError.parse(.pdd, "anti-content 初始化失败")
                }
                try await self.createWebView()
            }
            pageReadyTask = created
            task = created
        }
        try await task.value
    }

    @MainActor
    private func createWebView() async throws {
        defer { pageReadyTask = nil }
        let modules = try loadModules()
        let html = makeHTML(js1: modules.0, js2: modules.1)
        guard let baseURL = URL(string: "https://mdkd.pinduoduo.com/weixin/package") else {
            throw PDDError.parse(.pdd, "anti-content 初始化失败：无效的页面地址")
        }
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.defaultWebpagePreferences.allowsContentJavaScript = true
        let view = WKWebView(frame: .zero, configuration: configuration)
        let waiter = PDDNavigationWaiter(owner: self)
        view.navigationDelegate = waiter
        self.navigationWaiter = waiter
        self.webView = view
        do {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                self.readyContinuation = continuation
                _ = view.loadHTMLString(html, baseURL: baseURL)
            }
        } catch {
            self.webView = nil
            self.navigationWaiter = nil
            self.readyContinuation = nil
            throw error
        }
    }

    @MainActor
    fileprivate func pageLoaded(error: Error?) {
        guard let continuation = readyContinuation else { return }
        readyContinuation = nil
        if let error = error {
            continuation.resume(throwing: PDDError.parse(.pdd, "anti-content 初始化失败：\(error.localizedDescription)"))
        } else {
            continuation.resume()
        }
    }

    @MainActor
    private func startAnti(_ serverTime: Int64) {
        webView?.evaluateJavaScript("window.startAnti('\(serverTime)')", completionHandler: nil)
    }

    @MainActor
    private func evaluate(_ javaScript: String) async -> String? {
        guard let webView = webView else { return nil }
        return await withCheckedContinuation { (continuation: CheckedContinuation<String?, Never>) in
            webView.evaluateJavaScript(javaScript) { value, _ in
                continuation.resume(returning: value as? String)
            }
        }
    }

    private func loadModules() throws -> (String, String) {
        let js1 = try loadModuleText(fileName: "module_8oxB", override: module8oxBOverride)
        var js2 = try loadModuleText(fileName: "module_fbeZ", override: moduleFbeZOverride)
        js2 = js2.trimmingCharacters(in: .whitespacesAndNewlines)
        if js2.hasPrefix("fbeZ:") { js2.removeFirst(5) }
        js2 = js2.trimmingCharacters(in: .whitespacesAndNewlines)
        if js2.hasPrefix("fbeZ:") { js2.removeFirst(5) }
        js2 = js2.trimmingCharacters(in: .whitespacesAndNewlines)
        return (js1, js2)
    }

    private func loadModuleText(fileName: String, override: String?) throws -> String {
        if let override = override { return override }
        var candidates: [URL] = []
        if let url = bundle.url(forResource: fileName, withExtension: "js", subdirectory: "pdd") {
            candidates.append(url)
        }
        if let url = bundle.url(forResource: fileName, withExtension: "js") {
            candidates.append(url)
        }
        if let url = bundle.resourceURL?.appendingPathComponent("pdd/\(fileName).js") {
            candidates.append(url)
        }
        if bundle !== Bundle.main {
            if let url = Bundle.main.url(forResource: fileName, withExtension: "js", subdirectory: "pdd") {
                candidates.append(url)
            }
            if let url = Bundle.main.url(forResource: fileName, withExtension: "js") {
                candidates.append(url)
            }
        }
        for url in candidates {
            if FileManager.default.fileExists(atPath: url.path) {
                do {
                    return try String(contentsOf: url, encoding: .utf8)
                } catch {
                    throw PDDError.parse(.pdd, "anti-content 初始化失败：\(error.localizedDescription)")
                }
            }
        }
        throw PDDError.parse(.pdd, "anti-content 初始化失败：缺少脚本资源 pdd/\(fileName).js")
    }

    private func makeHTML(js1: String, js2: String) -> String {
        let quoted1 = pddJSONQuote(js1)
        let quoted2 = pddJSONQuote(js2)
        return "<html><body><script>\n" +
            "var registry={};\n" +
            "function req(key){\n" +
            "  if(registry[key]) return registry[key].exports;\n" +
            "  var mod=registry[key]={i:key,l:false,exports:{}};\n" +
            "  if(key==='8oxB'){ new Function('e','t'," + quoted1 + ")(mod.exports,mod); }\n" +
            "  else { var make=new Function('return ('+" + quoted2 + "+');'); make()(mod,mod.exports,req); }\n" +
            "  mod.l=true; return mod.exports;\n" +
            "}\n" +
            "window.__ac=null; window.__acErr=null;\n" +
            "window.startAnti = function(serverTime){\n" +
            "  window.__ac=null; window.__acErr=null;\n" +
            "  try{ var C=req('fbeZ'); new C({serverTime:String(serverTime)}).messagePackSync()\n" +
            "    .then(function(v){window.__ac=String(v)},\n" +
            "          function(e){window.__acErr=String(e)}); }catch(e){window.__acErr=String(e)}\n" +
            "};\n" +
            "</script></body></html>"
    }
}

private final class PDDNavigationWaiter: NSObject, WKNavigationDelegate {
    private weak var owner: PDDAntiContent?

    init(owner: PDDAntiContent) {
        self.owner = owner
        super.init()
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        notify(error: nil)
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        notify(error: error)
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        notify(error: error)
    }

    private func notify(error: Error?) {
        guard let owner = owner else { return }
        Task { @MainActor in
            owner.pageLoaded(error: error)
        }
    }
}

// MARK: - 拼多多适配器（等价 PddAdapter.kt）

final class PDDAdapter {
    let source: PDDSource = .pdd
    let loginMode: PDDLoginMode = .smsCode
    let supportsDetail: Bool = true
    let supportsIdentityCode: Bool = true
    let supportsTrackingSearch: Bool = true
    let pageSize: Int = 20

    static let apiAssistantList = "/api/express_trackbox/list"
    static let apiOrderListV4 = "/api/aristotle/order_list_v4"
    static let apiOrderListV3 = "/api/aristotle/order_list_v3"
    static let apiIdentificationCode = "/api/express_trackbox/generate_identification_code"
    static let apiStationPackage = "/api/express_trackbox/station/package"
    static let apiTrackingSearch = "/api/express_trackbox/express/tracking/search"
    static let appId = "wx913449bbda3b9f9a"
    static let pickCodePrefix = "取件码"
    static let proxyBase = "https://mobile.yangkeduo.com/proxy/api"
    static let pddWebLoginURL = "https://mobile.yangkeduo.com/login.html"
    static let wxUserAgent = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/116.0.0.0 Mobile Safari/537.36 MicroMessenger/8.0.49"

    private static let loginKeywords: [String] = [
        "未登录", "请先登录", "请登录", "登录失效", "登录已失效", "登录过期",
        "登录超时", "重新登录", "token失效", "token expired", "invalid token", "access_token",
    ]

    private static let carriers: [(String, String)] = [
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
        ("宅急送", "宅急送"),
    ]

    private let anti: PDDAntiContent
    private let session: URLSession

    init(antiContent: PDDAntiContent, session: URLSession = .shared) {
        self.anti = antiContent
        self.session = session
    }

    convenience init() {
        self.init(antiContent: PDDAntiContent())
    }

    // MARK: 请求基础

    private func postApi(_ credential: PDDCredential, _ path: String, _ body: String) async throws -> [String: Any] {
        var lastError: PDDError?
        for attempt in 0..<2 {
            do {
                return try await postApiOnce(credential, path, body)
            } catch let error as PDDError {
                if case .rateLimited = error {
                    lastError = error
                    if attempt == 0 {
                        try await Task.sleep(nanoseconds: 2_800_000_000)
                    } else {
                        throw error
                    }
                } else {
                    throw error
                }
            }
        }
        throw lastError ?? PDDError.rateLimited(.pdd)
    }

    private func postApiOnce(_ credential: PDDCredential, _ path: String, _ body: String) async throws -> [String: Any] {
        let antiContent = try await anti.generate()
        let token = credential.token
        if pddIsBlank(token) { throw PDDError.needsRelogin(.pdd) }
        let extra = credential.extra
        var cookie = "PDDAccessToken=\(token)"
        if let uid = extra["pdd_user_id"], !pddIsBlank(uid) {
            cookie += "; pdd_user_id=\(uid)"
        }
        if let uin = extra["pdd_user_uin"] ?? extra["pdd_uin"], !pddIsBlank(uin) {
            cookie += "; pdd_user_uin=\(uin)"
        }
        let response = try await pddHTTP(
            session: session,
            url: "\(PDDAdapter.proxyBase)\(path)?pdduid=0",
            method: "POST",
            headers: [
                "User-Agent": PDDAdapter.wxUserAgent,
                "Cookie": cookie,
                "anti-content": antiContent,
                "Referer": "https://mobile.yangkeduo.com/",
                "Content-Type": "application/json;charset=UTF-8",
            ],
            body: body
        )
        if response.code == 401 { throw PDDError.needsRelogin(.pdd) }
        if response.code == 403 {
            throw PDDError.parse(.pdd, "拼多多接口被风控拦截（HTTP 403），请稍后重试")
        }
        if !(200...299).contains(response.code) {
            throw PDDError.network(.pdd, "HTTP \(response.code)")
        }
        guard let json = pddParseJSONObject(response.body) else {
            throw PDDError.parse(.pdd, "响应非 JSON：\(String(response.body.prefix(120)))")
        }
        let err = pddStr(json, "error_code") ?? ""
        let msg = pddStr(json, "error_msg") ?? ""
        switch err {
        case "", "0":
            break
        case "40001":
            throw PDDError.needsRelogin(.pdd)
        case "43001", "43002", "46001", "52001":
            throw PDDError.rateLimited(.pdd)
        case "54001", "54002", "56001":
            throw PDDError.parse(.pdd, "需要完成拼多多验证：\(msg) (\(err))")
        default:
            if pddStr(json, "success") == "false" || !pddIsBlank(err) {
                if isLoginError(err, msg) { throw PDDError.needsRelogin(.pdd) }
                throw PDDError.parse(.pdd, "\(msg) (\(err))")
            }
        }
        return json
    }

    private func getApi(_ credential: PDDCredential, _ pathWithQuery: String) async throws -> [String: Any] {
        let token = credential.token
        if pddIsBlank(token) { throw PDDError.needsRelogin(.pdd) }
        let extra = credential.extra
        var cookie = "PDDAccessToken=\(token)"
        if let uid = extra["pdd_user_id"], !pddIsBlank(uid) {
            cookie += "; pdd_user_id=\(uid)"
        }
        if let uin = extra["pdd_user_uin"] ?? extra["pdd_uin"], !pddIsBlank(uin) {
            cookie += "; pdd_user_uin=\(uin)"
        }
        let separator = pathWithQuery.contains("?") ? "&" : "?"
        let response = try await pddHTTP(
            session: session,
            url: "\(PDDAdapter.proxyBase)\(pathWithQuery)\(separator)pdduid=0",
            method: "GET",
            headers: [
                "User-Agent": PDDAdapter.wxUserAgent,
                "Cookie": cookie,
                "Referer": "https://mobile.yangkeduo.com/",
                "Accept": "application/json",
            ]
        )
        if response.code == 401 { throw PDDError.needsRelogin(.pdd) }
        if response.code == 403 {
            throw PDDError.parse(.pdd, "拼多多接口被风控拦截（HTTP 403），请稍后重试")
        }
        if !(200...299).contains(response.code) {
            throw PDDError.network(.pdd, "HTTP \(response.code)")
        }
        guard let json = pddParseJSONObject(response.body) else {
            throw PDDError.parse(.pdd, "响应非 JSON：\(String(response.body.prefix(120)))")
        }
        let err = pddStr(json, "error_code") ?? ""
        let msg = pddStr(json, "error_msg") ?? ""
        if !err.isEmpty && err != "0" {
            if isLoginError(err, msg) { throw PDDError.needsRelogin(.pdd) }
            throw PDDError.parse(.pdd, "\(msg) (\(err))")
        }
        if pddStr(json, "success") == "false" {
            if isLoginError(err, msg) { throw PDDError.needsRelogin(.pdd) }
            throw PDDError.parse(.pdd, !pddIsBlank(msg) ? msg : "请求失败")
        }
        return json
    }

    private func isLoginError(_ code: String, _ msg: String) -> Bool {
        if code == "40001" { return true }
        let text = msg.lowercased()
        return PDDAdapter.loginKeywords.contains { text.contains($0) }
    }

    /// 只有明确的登录/token 失效才判掉线；其它错误交给调用方保留登录态。
    private func pddOptional<T>(_ operation: () async throws -> T) async throws -> T? {
        do {
            return try await operation()
        } catch let error as PDDError {
            if case .needsRelogin = error { throw error }
            return nil
        } catch {
            if error is CancellationError { throw error }
            return nil
        }
    }

    // MARK: 时间 / 取件码 / 驿站 / 状态映射

    private func parseTime(_ raw: String?) -> Int64? {
        guard let raw = raw, !pddIsBlank(raw) else { return nil }
        if let value = Int64(raw) {
            return value < 10_000_000_000 ? value * 1000 : value
        }
        let patterns = ["yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd HH:mm"]
        for pattern in patterns {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "zh_CN")
            formatter.dateFormat = pattern
            formatter.isLenient = true
            formatter.timeZone = TimeZone.current
            if let date = formatter.date(from: raw) {
                return Int64(date.timeIntervalSince1970 * 1000)
            }
        }
        return nil
    }

    private func extractPickCode(_ object: [String: Any]) -> String? {
        guard let raw = pddStr(object, "pick_code")
            ?? pddStr(object, "pickup_code")
            ?? pddStr(object, "verify_code") else { return nil }
        var cleaned = raw
        if cleaned.hasPrefix("取件码") {
            cleaned.removeFirst("取件码".count)
        }
        cleaned = pddTrim(cleaned, characters: [":", "：", " "])
        if pddIsBlank(cleaned) { return nil }
        // 平台提示语（如“取件出示单号后五位 00371”）不是真实取件码。
        for scalar in cleaned.unicodeScalars {
            if scalar.value >= 19968 && scalar.value <= 40958 {
                return nil
            }
        }
        return cleaned
    }

    private func carrierFromDesc(_ desc: String?) -> String? {
        guard let desc = desc, !pddIsBlank(desc) else { return nil }
        for (key, value) in PDDAdapter.carriers where desc.contains(key) {
            return value
        }
        return nil
    }

    private func extractPickupCodeFromDesc(_ desc: String?) -> String? {
        guard let desc = desc, !pddIsBlank(desc) else { return nil }
        let pattern = #"(?:取件码|取货码|提货码|取件凭据)[:：\s]*([A-Za-z0-9-]{3,16})"#
        guard let group = pddRegexFirstGroup(pattern, desc) else { return nil }
        let trimmed = group.trimmingCharacters(in: .whitespacesAndNewlines)
        return pddIsBlank(trimmed) ? nil : trimmed
    }

    private func extractStation(_ desc: String?) -> String? {
        guard let desc = desc else { return nil }
        if let groups = pddRegexGroups(#"到达\[([^\]]+)\]([^，。\s]{2,25})"#, desc), groups.count >= 3 {
            return (groups[1] + groups[2]).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if pddRegexMatches(#"投递|派送|代收|驿站|放至|存放"#, desc) {
            if let group = pddRegexFirstGroup(#"【([^】]+)】"#, desc) {
                return group.trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        return nil
    }

    private func resolveStatus(
        _ code: Int64?,
        _ desc: String?,
        _ desc2: String?,
        _ station: String?
    ) -> PDDUiStatus {
        let d = desc ?? ""
        let d2 = desc2 ?? ""
        if code == 500 || code == 50 || d.contains("签收") || d.contains("已取") {
            return .picked
        }
        if !pddIsBlank(station ?? "") || code == 400 || code == 40
            || d.contains("待取") || d2.contains("待取") || d2.contains("代收") || d2.contains("驿站")
            || pddRegexMatches(#"到达\[([^\]]+)\]"#, d2) {
            return .waitPickup
        }
        if code == 200 || code == 20 || code == 300 || code == 30 {
            return .inTransit
        }
        return .inTransit
    }

    // MARK: 列表映射

    private func mapAssistantItem(_ object: [String: Any]) -> PDDPackage? {
        guard let tracking = pddNonBlank(pddStr(object, "tracking_number")) else { return nil }
        let statusCode = pddStr(object, "status_type").flatMap { Int64($0) }
        let statusDesc = pddStr(object, "status_type_desc")
        let trackDesc = pddStr(object, "track_desc")
        let station = extractStation(trackDesc) ?? extractStation(statusDesc)
        let code = extractPickupCodeFromDesc(trackDesc) ?? extractPickCode(object) ?? ""
        let arrived = parseTime(pddStr(object, "operation_time") ?? pddStr(object, "update_time")) ?? pddNowMs()
        let now = pddNowMs()
        return PDDPackage(
            id: "pdd:\(tracking)",
            source: .pdd,
            code: code,
            station: station ?? "",
            summary: pddStr(object, "goods_name") ?? pddStr(object, "shipping_name"),
            trackingNo: tracking,
            orderNo: pddNonBlank(pddStr(object, "order_sn")),
            courier: pddNonBlank(pddStr(object, "shipping_name"))
                ?? carrierFromDesc(trackDesc)
                ?? "拼多多快递",
            arrivedAt: arrived,
            status: resolveStatus(statusCode, statusDesc, trackDesc, station),
            raw: pddRawJSON(object),
            updatedAt: now
        )
    }

    private func mapStationItem(_ object: [String: Any]) -> PDDPackage? {
        guard let tracking = pddNonBlank(pddStr(object, "tracking_number")) else { return nil }
        let code = extractPickCode(object) ?? extractPickupCodeFromDesc(pddStr(object, "track_desc")) ?? ""
        let station = pddNonBlank(pddStr(object, "station_name"))
        let status = resolveStatus(
            pddStr(object, "status_type").flatMap { Int64($0) },
            pddStr(object, "status_type_desc"),
            pddStr(object, "track_desc"),
            station
        )
        let arrived = parseTime(
            pddStr(object, "operation_time")
                ?? pddStr(object, "in_time")
                ?? pddStr(object, "update_time")
        ) ?? pddNowMs()
        let now = pddNowMs()
        return PDDPackage(
            id: "pdd:\(tracking)",
            source: .pdd,
            code: code,
            station: station ?? "",
            summary: pddStr(object, "goods_name") ?? pddStr(object, "company_name") ?? pddStr(object, "address"),
            trackingNo: tracking,
            orderNo: pddNonBlank(pddStr(object, "order_sn")),
            courier: pddNonBlank(pddStr(object, "shipping_name"))
                ?? pddNonBlank(pddStr(object, "company_name"))
                ?? carrierFromDesc(pddStr(object, "track_desc")),
            arrivedAt: arrived,
            status: status,
            raw: pddRawJSON(object),
            updatedAt: now
        )
    }

    private func collectTrackingObjects(_ element: [String: Any], _ out: inout [[String: Any]]) {
        if pddStr(element, "tracking_number") != nil {
            out.append(element)
            return
        }
        for (_, value) in element {
            if let object = value as? [String: Any] {
                collectTrackingObjects(object, &out)
            } else if let array = value as? [Any] {
                for item in array {
                    if let object = item as? [String: Any] {
                        collectTrackingObjects(object, &out)
                    }
                }
            }
        }
    }

    private func collectOrderObjects(_ element: [String: Any], _ out: inout [[String: Any]]) {
        if let sn = pddStr(element, "order_sn"), !pddIsBlank(sn) {
            out.append(element)
            return
        }
        for (_, value) in element {
            if let object = value as? [String: Any] {
                collectOrderObjects(object, &out)
            } else if let array = value as? [Any] {
                for item in array {
                    if let object = item as? [String: Any] {
                        collectOrderObjects(object, &out)
                    }
                }
            }
        }
    }

    private func mapOrderListItem(_ object: [String: Any]) -> PDDPackage? {
        guard let orderSn = pddNonBlank(pddStr(object, "order_sn")) else { return nil }
        let goods = pddArr(object, "goods")?.first as? [String: Any]
        let title = pddStr(goods, "goods_name")
            ?? pddStr(goods, "goods_title")
            ?? pddStr(goods, "title")
            ?? pddStr(object, "goods_name")
            ?? pddStr(object, "goods_title")
            ?? pddStr(object, "order_title")
            ?? "拼多多订单"
        let statusText = pddStr(object, "order_status_desc")
            ?? pddStr(object, "status_desc")
            ?? (pddStr(object, "status_text") ?? "")
        let status: PDDUiStatus
        if statusText.contains("签收") || statusText.contains("完成") {
            status = .picked
        } else if statusText.contains("待收货") || statusText.contains("运输")
            || statusText.contains("派送") || statusText.contains("已发货") {
            status = .inTransit
        } else {
            status = .unshipped
        }
        let created = parseTime(
            pddStr(object, "order_time")
                ?? pddStr(object, "created_time")
                ?? pddStr(object, "create_time")
                ?? pddStr(object, "order_create_time")
                ?? pddStr(object, "pay_time")
        ) ?? pddNowMs()
        return PDDPackage(
            id: "pdd:order:\(orderSn)",
            source: .pdd,
            code: "",
            station: "",
            summary: title,
            trackingNo: nil,
            orderNo: orderSn,
            courier: nil,
            arrivedAt: created,
            status: status,
            raw: nil,
            updatedAt: pddNowMs()
        )
    }

    // MARK: 登录

    private func postLogin(_ path: String, _ phone: String, _ code: String?) async throws -> PDDLoginPayload {
        let antiContent = try await anti.generate()
        var body: [String: Any] = ["mobile": phone]
        if let code = code, !pddIsBlank(code) {
            body["code"] = code
        }
        body["anti_content"] = antiContent
        body["add_cookie"] = true
        body["support_enhance_type"] = 6
        body["login_app_id"] = 155
        body["country_id"] = 1
        body["tel_code"] = 86
        let response = try await pddHTTP(
            session: session,
            url: "\(PDDAdapter.proxyBase)\(path)?pdduid=0",
            method: "POST",
            headers: [
                "User-Agent": PDDAdapter.wxUserAgent,
                "Accept": "application/json, text/plain, */*",
                "anti-content": antiContent,
                "Referer": "https://mobile.yangkeduo.com/login.html",
                "Origin": "https://mobile.yangkeduo.com",
                "Content-Type": "application/json;charset=UTF-8",
            ],
            body: pddRawJSON(body)
        )
        guard let json = pddParseJSONObject(response.body) else {
            if response.code == 403 {
                throw PDDError.needsVerification(.pdd, verificationURL: PDDAdapter.pddWebLoginURL, cookies: [:])
            }
            if !(200...299).contains(response.code) {
                throw PDDError.network(.pdd, "HTTP \(response.code)")
            }
            throw PDDError.loginFailed("拼多多登录响应格式异常，请稍后重试")
        }
        let payload = pddParseLoginPayload(json, setCookies: response.setCookies)
        let err = payload.errorCode
        let msg = payload.errorMessage
        if !pddIsBlank(err) && err != "0" {
            switch err {
            case "43001", "43002", "46001", "52001":
                throw PDDError.rateLimited(.pdd)
            case "54001", "54002", "56001":
                throw PDDError.needsVerification(.pdd, verificationURL: PDDAdapter.pddWebLoginURL, cookies: [:])
            case "40001":
                throw PDDError.loginFailed("拼多多登录会话已失效，请重新验证")
            default:
                throw PDDError.loginFailed(!pddIsBlank(msg) ? msg : "拼多多登录失败（\(err)）")
            }
        }
        if payload.success == false {
            let text = msg.lowercased()
            if text.contains("验证") && !text.contains("验证码") {
                throw PDDError.needsVerification(.pdd, verificationURL: PDDAdapter.pddWebLoginURL, cookies: [:])
            }
            throw PDDError.loginFailed(!pddIsBlank(msg) ? msg : "拼多多登录失败，请重试")
        }
        if response.code == 403 {
            // HTTP 403 但无明确业务错误码：按风控挑战处理。
            throw PDDError.needsVerification(.pdd, verificationURL: PDDAdapter.pddWebLoginURL, cookies: [:])
        }
        if !(200...299).contains(response.code) {
            throw PDDError.network(.pdd, "HTTP \(response.code)")
        }
        return payload
    }

    func sendSmsCode(phone: String, payload: [String: String] = [:]) async throws {
        if !pddRegexFullMatch(#"^1\d{10}$"#, phone) {
            throw PDDError.loginFailed("请输入 11 位手机号")
        }
        _ = try await postLogin("/api/sigerus/mobile/code/request", phone, nil)
    }

    func loginWithSmsCode(
        phone: String,
        code: String,
        payload: [String: String] = [:]
    ) async throws -> PDDCredential {
        let result = try await postLogin(
            "/api/sigerus/login_mobile",
            phone,
            code.trimmingCharacters(in: .whitespacesAndNewlines)
        )
        guard let token = pddNonBlank(result.accessToken) else {
            throw PDDError.loginFailed("拼多多登录响应缺少登录凭证，请重试")
        }
        var extra: [String: String] = [:]
        if let uid = pddNonBlank(result.uid) {
            extra["pdd_user_id"] = uid
        }
        if let uin = pddNonBlank(result.uin) {
            extra["pdd_uin"] = uin
        }
        return PDDCredential(source: .pdd, token: token, extra: extra, capturedAt: pddNowMs())
    }

    func completeVerification(cookies: [String: String]) async throws -> PDDCredential {
        guard let token = pddNonBlank(
            cookies["PDDAccessToken"] ?? cookies["pdd_access_token"] ?? cookies["access_token"]
        ) else {
            throw PDDError.loginFailed("拼多多安全验证未完成，请重试")
        }
        var extra: [String: String] = [:]
        if let uid = pddNonBlank(cookies["pdd_user_id"] ?? cookies["uid"]) {
            extra["pdd_user_id"] = uid
        }
        if let uin = pddNonBlank(cookies["pdd_user_uin"] ?? cookies["pdd_uin"] ?? cookies["uin"]) {
            extra["pdd_uin"] = uin
        }
        return PDDCredential(source: .pdd, token: token, extra: extra, capturedAt: pddNowMs())
    }

    // MARK: 账号存活 / 列表

    func checkAlive(_ credential: PDDCredential) async -> Bool {
        do {
            let json = try await postApi(credential, PDDAdapter.apiStationPackage, "{}")
            return pddStr(json, "error_code") != "40001"
        } catch let error as PDDError {
            if case .needsRelogin = error { return false }
            // 网络/风控等非登录错误：无法判定为掉线，保留登录态。
            return true
        } catch {
            return true
        }
    }

    func fetchExpressList(_ credential: PDDCredential, page: Int) async throws -> [PDDPackage] {
        if pddIsBlank(credential.token) { throw PDDError.needsRelogin(.pdd) }
        var out = PDDOrderedPackages()
        let offset = max(page - 1, 0) * 20
        var firstError: Error?
        do {
            let listBody = "{\"offset\":\(offset),\"count\":20,\"channel\":\"express\",\"entry_source\":\"assistant_search\",\"status_type\":0,\"query_type\":0}"
            let listJson = try await postApi(credential, PDDAdapter.apiAssistantList, listBody)
            let result = pddObj(listJson, "result")
            let array = pddArr(result, "track_info_list") ?? []
            for rawItem in array {
                guard let object = rawItem as? [String: Any], let item = mapAssistantItem(object) else { continue }
                out.set(item.trackingNo ?? item.id, item)
            }
        } catch let error as PDDError {
            if case .needsRelogin = error { throw error }
            firstError = error
            // 快递助手失败继续驿站源。
        } catch {
            if error is CancellationError { throw error }
            firstError = error
        }
        if page <= 1 || out.isEmpty {
            do {
                let stationJson = try await postApi(credential, PDDAdapter.apiStationPackage, "{\"entry_source\":\"WX\"}")
                var objects: [[String: Any]] = []
                if let result = pddObj(stationJson, "result") {
                    collectTrackingObjects(result, &objects)
                }
                for object in objects {
                    guard let item = mapStationItem(object) else { continue }
                    let key = item.trackingNo ?? item.id
                    if let old = out.get(key) {
                        var merged = old
                        merged.code = !pddIsBlank(old.code) ? old.code : item.code
                        merged.station = !pddIsBlank(old.station) ? old.station : item.station
                        merged.summary = old.summary ?? item.summary
                        merged.orderNo = old.orderNo ?? item.orderNo
                        merged.courier = old.courier ?? item.courier
                        merged.arrivedAt = min(old.arrivedAt, item.arrivedAt)
                        if old.status != .picked {
                            merged.status = item.status
                        }
                        out.set(key, merged)
                    } else {
                        out.set(key, item)
                    }
                }
            } catch let error as PDDError {
                if case .needsRelogin = error { throw error }
                if firstError == nil { firstError = error }
            } catch {
                if error is CancellationError { throw error }
                if firstError == nil { firstError = error }
            }
        }
        if page <= 1 {
            do {
                let orders = try await fetchUnshippedOrders(credential)
                for order in orders {
                    let existing = out.values.first(where: { $0.orderNo == order.orderNo })
                    if existing == nil {
                        out.set(order.id, order)
                    }
                }
            } catch let error as PDDError {
                if case .needsRelogin = error { throw error }
                // 订单列表失败不影响已同步的快递轨迹。
            } catch {
                if error is CancellationError { throw error }
            }
        }
        if out.isEmpty, let error = firstError {
            throw error
        }
        return out.values
    }

    private func fetchUnshippedOrders(_ credential: PDDCredential) async throws -> [PDDPackage] {
        let body = "{\"type\":2,\"page\":1,\"size\":20,\"origin_host_name\":\"mobile.yangkeduo.com\",\"scene\":\"order_list_h5\"}"
        let json = try await fetchOrderJSON(credential, body)
        let root = pddObj(json, "result") ?? json
        var orders: [[String: Any]] = []
        let orderArray = pddArr(root, "orders") ?? pddArr(json, "orders")
        if let orderArray = orderArray {
            for rawItem in orderArray {
                if let object = rawItem as? [String: Any] {
                    orders.append(object)
                }
            }
        }
        if orders.isEmpty {
            collectOrderObjects(root, &orders)
        }
        return orders.compactMap { mapOrderListItem($0) }
    }

    private func fetchOrderJSON(_ credential: PDDCredential, _ body: String) async throws -> [String: Any] {
        do {
            return try await postApi(credential, PDDAdapter.apiOrderListV4, body)
        } catch let error as PDDError {
            if case .needsRelogin = error { throw error }
            return try await postApi(credential, PDDAdapter.apiOrderListV3, body)
        } catch {
            if error is CancellationError { throw error }
            return try await postApi(credential, PDDAdapter.apiOrderListV3, body)
        }
    }

    // MARK: 取件码 / 详情 / 身份码 / 单号查询

    func fetchPickupCode(_ credential: PDDCredential, item: PDDPackage) async throws -> String? {
        if !pddIsBlank(item.code) { return item.code }
        guard let tracking = item.trackingNo else { return nil }
        do {
            let json = try await postApi(credential, PDDAdapter.apiStationPackage, "{\"entry_source\":\"WX\"}")
            var objects: [[String: Any]] = []
            if let result = pddObj(json, "result") {
                collectTrackingObjects(result, &objects)
            }
            if let match = objects.compactMap({ mapStationItem($0) })
                .first(where: { $0.trackingNo == tracking }),
                !pddIsBlank(match.code) {
                return match.code
            }
            return extractPickupCodeFromDesc(item.raw)
        } catch {
            if error is CancellationError { throw error }
            return extractPickupCodeFromDesc(item.raw)
        }
    }

    func fetchDetail(_ credential: PDDCredential, item: PDDPackage) async throws -> PDDDetail {
        let orderNo = pddNonBlank(item.orderNo)
        let tracking = pddNonBlank(item.trackingNo)
        if tracking == nil && item.status == .unshipped {
            return PDDDetail(
                courier: item.courier,
                goodsName: item.summary,
                statusDesc: "待发货，等待商家发货",
                trackingNo: "",
                tracks: []
            )
        }
        var shipping: [String: Any]?
        if let orderNo = orderNo {
            let response = try await pddOptional {
                try await self.getApi(
                    credential,
                    "/order/\(orderNo)/shipping?query_type=2&entry_source=2&ts=\(pddNowMs())"
                )
            }
            shipping = pddObj(response, "shipping")
        }
        var traces: [PDDTrackPoint] = []
        if let parsed = parseShippingTraces(shipping) {
            traces.append(contentsOf: parsed)
        }
        var latestInfo: String?
        var latestTime: String?
        if let orderNo = orderNo, traces.isEmpty {
            let body = pddRawJSON(["orderSn": orderNo, "source": "APP"])
            let response = try await pddOptional {
                try await self.postApi(credential, "/api/express/track/latest", body)
            }
            let latest = pddObj(response, "result")
            latestInfo = pddNonBlank(pddStr(latest, "info"))
            latestTime = pddStr(latest, "time")
            if let latestInfo = latestInfo {
                traces.append(PDDTrackPoint(time: latestTime ?? "", opName: "", description: latestInfo))
            }
        }
        let resolvedTracking = pddNonBlank(pddStr(shipping, "tracking_number")) ?? tracking
        guard let resolvedTracking = resolvedTracking else {
            if item.status == .unshipped {
                return PDDDetail(
                    courier: item.courier,
                    goodsName: item.summary,
                    statusDesc: "待发货，等待商家发货",
                    trackingNo: "",
                    tracks: []
                )
            }
            throw PDDError.parse(.pdd, "缺少运单号")
        }
        let courier = pddNonBlank(pddStr(shipping, "shipping_name"))
            ?? item.courier
            ?? "拼多多快递"
        let fallbackStatus: String
        if item.status == .picked {
            fallbackStatus = "已签收"
        } else if let latestInfo = latestInfo {
            fallbackStatus = String(pddSubstringBefore(latestInfo, " | ").prefix(24))
        } else {
            fallbackStatus = "运输中"
        }
        let statusDesc = pddNonBlank(traces.first?.opName) ?? fallbackStatus
        let sender = pddStr(shipping, "sender_name") ?? pddStr(shipping, "sender")
        let receiver = pddNonBlank(pddStr(shipping, "address"))
        return PDDDetail(
            courier: courier,
            goodsName: item.summary,
            sender: sender,
            receiver: receiver,
            statusDesc: statusDesc,
            trackingNo: resolvedTracking,
            tracks: traces
        )
    }

    private func parseShippingTraces(_ shipping: [String: Any]?) -> [PDDTrackPoint]? {
        guard let array = pddArr(shipping, "traces") else { return nil }
        var points: [PDDTrackPoint] = []
        for rawItem in array {
            guard let object = rawItem as? [String: Any] else { continue }
            guard let info = pddStr(object, "info")
                ?? pddStr(object, "desc")
                ?? pddStr(object, "status_type_desc") else { continue }
            if pddIsBlank(info) { continue }
            points.append(PDDTrackPoint(
                time: pddStr(object, "display_time")
                    ?? pddStr(object, "time")
                    ?? (pddStr(object, "displayTime") ?? ""),
                opName: pddStr(object, "statusTag")
                    ?? (pddStr(object, "status_tag") ?? ""),
                description: info
            ))
        }
        return points
    }

    func fetchIdentityCode(_ credential: PDDCredential) async throws -> PDDIdentityCode {
        let json = try await postApi(credential, PDDAdapter.apiIdentificationCode, "{\"entry_source\":\"DD\"}")
        guard let result = pddObj(json, "result") else {
            throw PDDError.parse(.pdd, "身份码响应缺 result")
        }
        guard let code = pddStr(result, "identification_code") else {
            throw PDDError.parse(.pdd, "身份码响应缺 identification_code")
        }
        var expireAt: Int64?
        if let expireRaw = pddStr(result, "expire_mills").flatMap({ Int64($0) }), expireRaw > 0 {
            expireAt = expireRaw < 1_000_000_000_000 ? pddNowMs() + expireRaw : expireRaw
        }
        return PDDIdentityCode(source: .pdd, type: "BARCODE", content: code, expireAt: expireAt)
    }

    func searchByTrackingNo(
        _ credential: PDDCredential,
        trackingNo: String,
        phoneTail: String? = nil
    ) async throws -> PDDDetail {
        let escapedTracking = trackingNo.replacingOccurrences(of: "\"", with: "")
        let body = "{\"tracking_number\":\"\(escapedTracking)\",\"source_type\":6}"
        let json = try await postApi(credential, PDDAdapter.apiTrackingSearch, body)
        guard let result = pddObj(json, "result") else {
            throw PDDError.parse(.pdd, "未查询到该运单")
        }
        let desc = pddStr(result, "track_desc") ?? pddStr(result, "status_type_desc") ?? "运输中"
        let orderSn = pddStr(result, "order_sn") ?? pddStr(result, "orderSn")
        var tracks: [PDDTrackPoint] = []
        if let orderSn = orderSn {
            let response = try await pddOptional {
                try await self.getApi(
                    credential,
                    "/order/\(orderSn)/shipping?query_type=2&entry_source=2&ts=\(pddNowMs())"
                )
            }
            tracks = parseShippingTraces(pddObj(response, "shipping")) ?? []
        } else {
            tracks = parseShippingTraces(result) ?? []
        }
        return PDDDetail(
            courier: pddStr(result, "shipping_name") ?? "拼多多快递",
            statusDesc: desc,
            trackingNo: trackingNo,
            tracks: tracks
        )
    }

    func lookupStation(_ credential: PDDCredential, trackingNo: String) async throws -> PDDStationLookup? {
        // PddAdapter 未覆写 PlatformAdapter.lookupStation，保持默认返回 null。
        return nil
    }

    func updatedCredential(_ credential: PDDCredential) -> PDDCredential {
        return credential
    }
}
