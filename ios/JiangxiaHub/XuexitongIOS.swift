import Foundation
import SwiftUI
import WebKit
import CryptoKit
import Security

struct XtNoticeIOS: Codable, Identifiable, Equatable {
    var id: String
    var title: String
    var content: String
    var sender: String
    var time: String
    var category: String
    var url: String
    var exam: Bool
}

final class XtStoreIOS: ObservableObject {
    static let shared = XtStoreIOS()
    @Published var cookies: String = ""
    @Published var notices: [XtNoticeIOS] = []
    @Published var readIds: Set<String> = []
    @Published var archivedIds: Set<String> = []
    @Published var lastSync: Double = 0
    private let key = "xuexitong_local_ios"

    private func cryptoKey() -> SymmetricKey {
        let tag = "edu.fjjxu.hub.xt.key"
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: tag, kSecReturnData as String: true]
        var out: CFTypeRef?
        if SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data { return SymmetricKey(data: d) }
        let k = SymmetricKey(size: .bits256); let raw = k.withUnsafeBytes { Data($0) }
        let add: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: tag, kSecValueData as String: raw]
        SecItemDelete(add as CFDictionary); SecItemAdd(add as CFDictionary, nil); return k
    }
    private struct Snapshot: Codable { var cookies: String; var notices: [XtNoticeIOS]; var read: [String]; var archived: [String]; var lastSync: Double }
    func load() {
        guard let raw = UserDefaults.standard.data(forKey: key), let box = try? AES.GCM.SealedBox(combined: raw), let plain = try? AES.GCM.open(box, using: cryptoKey()), let s = try? JSONDecoder().decode(Snapshot.self, from: plain) else { return }
        cookies = s.cookies; notices = s.notices; readIds = Set(s.read); archivedIds = Set(s.archived); lastSync = s.lastSync
    }
    func save() {
        let s = Snapshot(cookies: cookies, notices: notices, read: Array(readIds), archived: Array(archivedIds), lastSync: lastSync)
        if let plain = try? JSONEncoder().encode(s), let sealed = try? AES.GCM.seal(plain, using: cryptoKey()), let combined = sealed.combined { UserDefaults.standard.set(combined, forKey: key) }
    }
    func clearAll() {
        cookies = ""; notices = []; readIds = []; archivedIds = []; lastSync = 0
        UserDefaults.standard.removeObject(forKey: key)
    }
    var loggedIn: Bool { !cookies.isEmpty }
    func exportBackup() -> [String: Any] {
        let arr: [[String: Any]] = notices.compactMap { n in
            guard let d = try? JSONEncoder().encode(n), let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return nil }
            return o
        }
        return ["notices": arr, "readIds": Array(readIds), "archivedIds": Array(archivedIds), "lastSync": lastSync]
    }
    func importBackup(_ o: [String: Any], overwrite: Bool) {
        var incoming: [XtNoticeIOS] = []
        // Android 导出的是 JSON 字符串，iOS 导出的是数组，两种都接。
        var arr = o["notices"] as? [[String: Any]]
        if arr == nil, let s = o["notices"] as? String, let d = s.data(using: .utf8) {
            arr = try? JSONSerialization.jsonObject(with: d) as? [[String: Any]]
        }
        if let arr = arr {
            for item in arr {
                if let d = try? JSONSerialization.data(withJSONObject: item), let n = try? JSONDecoder().decode(XtNoticeIOS.self, from: d) { incoming.append(n) }
            }
        }
        notices = overwrite ? incoming : (notices + incoming).reduce(into: [XtNoticeIOS]()) { acc, n in if !acc.contains(where: { $0.id == n.id }) { acc.append(n) } }
        let rd = Set((o["readIds"] as? [String]) ?? [])
        let ad = Set((o["archivedIds"] as? [String]) ?? [])
        if overwrite { readIds = rd; archivedIds = ad; lastSync = (o["lastSync"] as? NSNumber)?.doubleValue ?? 0 }
        else { readIds.formUnion(rd); archivedIds.formUnion(ad) }
        save()
    }
    var uid: String {
        for part in cookies.split(separator: ";") {
            let kv = part.trimmingCharacters(in: .whitespaces).split(separator: "=", maxSplits: 1)
            if kv.count == 2 && (kv[0] == "_uid" || kv[0] == "UID") { return String(kv[1]) }
        }
        return ""
    }

    func refresh() async -> String {
        if cookies.isEmpty { return "未登录" }
        guard let url = URL(string: "https://notice.chaoxing.com/pc/notice/getNoticeList") else { return "地址错误" }
        var req = URLRequest(url: url); req.httpMethod = "POST"; req.timeoutInterval = 20
        req.setValue(cookies, forHTTPHeaderField: "Cookie")
        req.setValue("application/json, text/javascript, */*; q=0.01", forHTTPHeaderField: "Accept")
        req.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With")
        req.setValue("https://notice.chaoxing.com/pc/notice/myNotice", forHTTPHeaderField: "Referer")
        req.setValue("application/x-www-form-urlencoded; charset=UTF-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = "type=2&notice_type=&lastValue=&sort=&folderUUID=&kw=&startTime=&endTime=&gKw=&gName=&year=&tag=&fidsCode=&queryFolderNoticePrevYear=0&filterSenderPuids=&filterTags=".data(using: .utf8)
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            if let http = resp as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
                if http.statusCode == 401 || http.statusCode == 403 { return "登录已失效，请重新登录" }
                return "网络错误 HTTP \(http.statusCode)"
            }
            let list = XtStoreIOS.parse(data)
            let old = Set(notices.map { $0.id })
            notices = list; lastSync = Date().timeIntervalSince1970; save()
            _ = old
            return "已同步 \(list.count) 条"
        } catch { return "网络错误：\(error.localizedDescription)" }
    }

    static func strip(_ s: String) -> String {
        return s.replacingOccurrences(of: "<[^>]+>", with: " ", options: .regularExpression)
            .replacingOccurrences(of: "&nbsp;", with: " ").replacingOccurrences(of: "&amp;", with: "&")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
    static func parse(_ data: Data) -> [XtNoticeIOS] {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
        var arr: [[String: Any]] = []
        if let n = root["notices"] as? [String: Any], let l = n["list"] as? [[String: Any]] { arr = l }
        else if let l = root["notices"] as? [[String: Any]] { arr = l }
        else if let l = root["list"] as? [[String: Any]] { arr = l }
        var out: [XtNoticeIOS] = []
        for o in arr {
            let title = strip((o["title"] as? String) ?? "")
            let content = strip((o["content"] as? String) ?? ((o["text"] as? String) ?? ""))
            let id = (o["id"] as? String) ?? ((o["noticeId"] as? String) ?? ((o["notice_id"] as? String) ?? String(title.hashValue)))
            let sender = (o["sender"] as? String) ?? ((o["senderName"] as? String) ?? "")
            let time = (o["time"] as? String) ?? ((o["noticeTime"] as? String) ?? ((o["createTime"] as? String) ?? ""))
            var url = ""; var exam = false
            if let att = o["attachment"] as? String, let d = att.data(using: .utf8), let a = try? JSONSerialization.jsonObject(with: d) as? [[String: Any]], let first = a.first, let aw = first["att_web"] as? [String: Any] {
                url = (aw["url"] as? String) ?? ""; exam = (aw["examOrWork"] as? String) == "exam"
            }
            let cat: String
            if title.contains("签到") || content.contains("签到") { cat = "签到" }
            else if title.contains("作业") || content.contains("作业") || url.contains("work") { cat = "作业" }
            else if exam || title.contains("考试") { cat = "考试" }
            else { cat = "通知" }
            out.append(XtNoticeIOS(id: id, title: title.isEmpty ? "（无标题通知）" : title, content: content, sender: sender, time: time, category: cat, url: url, exam: exam))
        }
        var seen = Set<String>(); return out.filter { seen.insert($0.id).inserted }
    }
}

struct XuexitongLoginView: View {
    @Environment(\.presentationMode) private var mode
    let onLoggedIn: () -> Void
    var body: some View {
        NavigationView {
            XuexitongWebView { cookies in
                XtStoreIOS.shared.cookies = cookies
                XtStoreIOS.shared.save()
                onLoggedIn()
                mode.wrappedValue.dismiss()
            }
            .navigationTitle("登录学习通")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(leading: Button("关闭") { mode.wrappedValue.dismiss() })
        }
    }
}

struct XuexitongWebView: UIViewRepresentable {
    let onLoggedIn: (String) -> Void
    final class Coordinator: NSObject, WKNavigationDelegate {
        var wasLogin = false
        let onLoggedIn: (String) -> Void
        init(_ cb: @escaping (String) -> Void) { self.onLoggedIn = cb }
        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            let host = webView.url?.host ?? ""
            if host.contains("passport2.chaoxing.com") { wasLogin = true }
            if wasLogin && host.hasSuffix("chaoxing.com") && !host.contains("passport2") {
                wasLogin = false
                WKWebsiteDataStore.default().httpCookieStore.getAllCookies { cookies in
                    let pairs = cookies.filter { $0.domain.contains("chaoxing") }.map { "\($0.name)=\($0.value)" }
                    let header = pairs.joined(separator: "; ")
                    DispatchQueue.main.async { if !header.isEmpty { self.onLoggedIn(header) } }
                }
            }
        }
    }
    func makeCoordinator() -> Coordinator { Coordinator(onLoggedIn) }
    func makeUIView(context: Context) -> WKWebView {
        let w = WKWebView()
        w.navigationDelegate = context.coordinator
        if let u = URL(string: "https://i.chaoxing.com/") { w.load(URLRequest(url: u)) }
        return w
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
