import SwiftUI
import Foundation
import WebKit

struct PickupVerifySheetIOS: Identifiable {
    let id = UUID()
    let platform: String
    let url: String
    let cookies: [String: String]
}

struct PickupVerifyWebViewIOS: UIViewRepresentable {
    let url: String
    let cookies: [String: String]
    let platform: String

    func makeUIView(context: Context) -> WKWebView {
        let w = WKWebView()
        w.customUserAgent = "Mozilla/5.0 (Linux; Android 6.0; Nexus 5 Build/MRA58N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
        let store = WKWebsiteDataStore.default().httpCookieStore
        let isPdd = platform == "pdd"
        let names: Set<String> = isPdd ? ["PDDAccessToken", "pdd_user_id", "pdd_user_uin"]
            : ["unb", "cookie2", "_nk_", "tracknick", "_m_h5_tk", "_m_h5_tk_enc"]
        store.getAllCookies { existing in
            let group = DispatchGroup()
            for c in existing where names.contains(c.name) &&
                (c.domain.contains("taobao") || c.domain.contains("tmall") || c.domain.contains("yangkeduo")) {
                group.enter()
                store.delete(c) { group.leave() }
            }
            group.notify(queue: .main) {
                let setGroup = DispatchGroup()
                let domains = isPdd ? [".yangkeduo.com"] : [".taobao.com", ".tmall.com"]
                for (k, v) in cookies where !k.isEmpty && !v.isEmpty {
                    for domain in domains {
                        let props: [HTTPCookiePropertyKey: Any] = [
                            .name: k, .value: v, .path: "/", .domain: domain, .secure: "TRUE"
                        ]
                        if let c = HTTPCookie(properties: props) {
                            setGroup.enter()
                            store.setCookie(c) { setGroup.leave() }
                        }
                    }
                }
                setGroup.notify(queue: .main) {
                    if let u = URL(string: url) { w.load(URLRequest(url: u)) }
                }
            }
        }
        return w
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

struct PickupVerifySheetView: View {
    @Environment(\.presentationMode) private var mode
    let request: PickupVerifySheetIOS
    let onComplete: ([String: String]) -> Void
    @State private var busy = false
    var body: some View {
        NavigationView {
            VStack(spacing: 0) {
                Text("请在下方官方页面完成安全验证，完成后点右上角“我已完成”").font(.system(size: 12)).foregroundColor(.gray).padding(8)
                PickupVerifyWebViewIOS(url: request.url, cookies: request.cookies, platform: request.platform)
            }
            .navigationTitle("安全验证")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(leading: Button("取消") { mode.wrappedValue.dismiss() }, trailing: Button("我已完成") {
                if busy { return }
                busy = true
                WKWebsiteDataStore.default().httpCookieStore.getAllCookies { cookies in
                    var out = request.cookies
                    for c in cookies where c.domain.contains("taobao") || c.domain.contains("cainiao") || c.domain.contains("pinduoduo") || c.domain.contains("yangkeduo") || c.domain.contains("sf-express") || c.domain.contains("yshoufa") {
                        out[c.name] = c.value
                    }
                    DispatchQueue.main.async { busy = false; onComplete(out); mode.wrappedValue.dismiss() }
                }
            })
        }
    }
}
