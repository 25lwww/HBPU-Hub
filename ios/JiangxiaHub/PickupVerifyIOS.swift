import SwiftUI
import WebKit

struct PickupVerifySheetIOS: Identifiable {
    let id = UUID()
    let platform: String
    let url: String
    let cookies: [String: String]
}

struct PickupVerifyWebViewIOS: UIViewRepresentable {
    let url: String
    func makeUIView(context: Context) -> WKWebView {
        let w = WKWebView()
        w.customUserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"
        if let u = URL(string: url) { w.load(URLRequest(url: u)) }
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
                PickupVerifyWebViewIOS(url: request.url)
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
