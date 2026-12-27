import Foundation
import WebKit
import Security

/// 教务统一认证/正方 v9 Cookie 快照（Keychain 加密保存）。
/// WKWebView 的会话 Cookie 在进程被杀后可能丢失，这里显式保存并在打开页面前回填。
enum JwxtSessionIOS {
    struct SavedCookie: Codable {
        let name: String
        let value: String
        let domain: String
        let path: String
        let secure: Bool
        let expires: Double?
    }
    private struct Snapshot: Codable {
        let savedAt: Double
        let cookies: [SavedCookie]
    }
    private static let service = "edu.fjjxu.hub.jwxt.session"
    private static let account = "cookies"

    private static var baseQuery: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }

    private static func isTargetDomain(_ domain: String) -> Bool {
        domain.contains("fjjxu.edu.cn")
    }

    private static func loadSnapshot() -> Snapshot? {
        var q = baseQuery
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        guard SecItemCopyMatching(q as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return try? JSONDecoder().decode(Snapshot.self, from: data)
    }

    private static func saveSnapshot(_ snapshot: Snapshot) {
        guard let data = try? JSONEncoder().encode(snapshot) else { return }
        SecItemDelete(baseQuery as CFDictionary)
        var add = baseQuery
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(add as CFDictionary, nil)
    }

    static func savedAt() -> Double { loadSnapshot()?.savedAt ?? 0 }

    static func captureAndSave(completion: (() -> Void)? = nil) {
        DispatchQueue.main.async {
        let store = WKWebsiteDataStore.default().httpCookieStore
        store.getAllCookies { cookies in
            let filtered = cookies.filter { isTargetDomain($0.domain) && !$0.value.isEmpty }
            if !filtered.isEmpty {
                let list = filtered.map {
                    SavedCookie(name: $0.name, value: $0.value, domain: $0.domain, path: $0.path.isEmpty ? "/" : $0.path,
                                secure: $0.isSecure, expires: $0.expiresDate?.timeIntervalSince1970)
                }
                saveSnapshot(Snapshot(savedAt: Date().timeIntervalSince1970, cookies: list))
            }
            DispatchQueue.main.async { completion?() }
        }
        }
    }

    private static func makeCookie(_ c: SavedCookie) -> HTTPCookie? {
        var props: [HTTPCookiePropertyKey: Any] = [
            .name: c.name, .value: c.value, .domain: c.domain, .path: c.path
        ]
        if c.secure { props[.secure] = "TRUE" }
        if let e = c.expires { props[.expires] = Date(timeIntervalSince1970: e) }
        return HTTPCookie(properties: props)
    }

    /// 在加载教务页面前把快照 Cookie 写回 WKWebView，完成后调用 completion。
    static func restore(completion: @escaping () -> Void) {
        let snap = loadSnapshot()?.cookies ?? []
        guard !snap.isEmpty else { DispatchQueue.main.async { completion() }; return }
        let store = WKWebsiteDataStore.default().httpCookieStore
        let group = DispatchGroup()
        for c in snap {
            guard let cookie = makeCookie(c) else { continue }
            group.enter()
            store.setCookie(cookie) { group.leave() }
        }
        group.notify(queue: .main) { completion() }
    }

    /// 用快照填充 URLSession 的 HTTPCookieStorage（原生课表/成绩/考试接口使用）。
    static func seedHTTPCookies() {
        let storage = HTTPCookieStorage.shared
        for c in (storage.cookies ?? []) where isTargetDomain(c.domain) { storage.deleteCookie(c) }
        for c in loadSnapshot()?.cookies ?? [] {
            if let cookie = makeCookie(c) { storage.setCookie(cookie) }
        }
    }

    /// 原生请求结束后把 HTTPCookieStorage 里最新的教务 Cookie 保存并同步回 WKWebView。
    static func captureFromHTTPAndSave() {
        let cookies = (HTTPCookieStorage.shared.cookies ?? []).filter { isTargetDomain($0.domain) }
        guard !cookies.isEmpty else { return }
        let list = cookies.map {
            SavedCookie(name: $0.name, value: $0.value, domain: $0.domain, path: $0.path.isEmpty ? "/" : $0.path,
                        secure: $0.isSecure, expires: $0.expiresDate?.timeIntervalSince1970)
        }
        saveSnapshot(Snapshot(savedAt: Date().timeIntervalSince1970, cookies: list))
    }

    static func syncToWebKit(completion: (() -> Void)? = nil) {
        DispatchQueue.main.async {
            let cookies = (HTTPCookieStorage.shared.cookies ?? []).filter { isTargetDomain($0.domain) }
            let store = WKWebsiteDataStore.default().httpCookieStore
            let group = DispatchGroup()
            for c in cookies {
                group.enter()
                store.setCookie(c) { group.leave() }
            }
            group.notify(queue: .main) { completion?() }
        }
    }
}
