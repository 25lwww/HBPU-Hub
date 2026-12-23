import SwiftUI
import WebKit

struct LibraryLoginSheet: View {
    let onLogin: (String, String) -> Void
    let onClose: () -> Void
    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("图书馆统一身份认证").font(.system(size: 17, weight: .semibold))
                Spacer()
                Button("关闭") { onClose() }.font(.system(size: 14))
            }
            .padding(.horizontal, 16).padding(.vertical, 12)
            Text("登录成功后自动返回；本页只负责学校统一身份认证。")
                .font(.system(size: 11)).foregroundColor(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16).padding(.bottom, 8)
            Divider()
            LibraryLoginWebView(onLogin: onLogin, onClose: onClose)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(Color(.systemBackground))
    }
}

struct LibraryLoginWebView: UIViewRepresentable {
    let onLogin: (String, String) -> Void
    let onClose: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onLogin: onLogin, onClose: onClose) }
    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .default()
        let web = WKWebView(frame: .zero, configuration: config)
        web.navigationDelegate = context.coordinator
        web.allowsBackForwardNavigationGestures = true
        web.load(URLRequest(url: URL(string: "http://zwyd.hbpu.edu.cn/")!))
        context.coordinator.webView = web
        return web
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate {
        let onLogin: (String, String) -> Void
        let onClose: () -> Void
        weak var webView: WKWebView?
        private var done = false
        init(onLogin: @escaping (String, String) -> Void, onClose: @escaping () -> Void) {
            self.onLogin = onLogin; self.onClose = onClose
        }
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            guard !done, let host = webView.url?.host, host == "zwyd.hbpu.edu.cn" else { return }
            poll(webView, 0)
        }
        private func poll(_ webView: WKWebView, _ attempt: Int) {
            guard !done else { return }
            webView.evaluateJavaScript("(function(){try{return sessionStorage.getItem('userInfo')||'';}catch(e){return '';}})()") { [weak self] result, _ in
                guard let self = self, !self.done else { return }
                let raw = (result as? String) ?? ""
                if !raw.isEmpty {
                    self.done = true
                    self.readCookies { header in
                        self.onLogin(raw, header)
                    }
                    return
                }
                if attempt < 60 { DispatchQueue.main.asyncAfter(deadline: .now() + 1) { self.poll(webView, attempt + 1) } }
            }
        }
        private func readCookies(_ completion: @escaping (String) -> Void) {
            WKWebsiteDataStore.default().httpCookieStore.getAllCookies { cookies in
                let header = cookies.filter { $0.domain.contains("zwyd.hbpu.edu.cn") }
                    .map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
                DispatchQueue.main.async { completion(header) }
            }
        }
    }
}
