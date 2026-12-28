import SwiftUI
import WebKit

struct PangguaiCaptchaSheet: View {
    let onVerify: (String) -> Void
    let onClose: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("胖乖生活安全验证").font(.system(size: 17, weight: .semibold))
                Spacer()
                Button("取消") { onClose() }.font(.system(size: 14))
            }
            .padding(.horizontal, 16).padding(.vertical, 12)
            Divider()
            PangguaiCaptchaView(onVerify: onVerify, onClose: onClose)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(Color(.systemBackground))
    }
}

struct PangguaiCaptchaView: UIViewRepresentable {
    let onVerify: (String) -> Void
    let onClose: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onVerify: onVerify, onClose: onClose) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        let userContent = WKUserContentController()
        userContent.add(context.coordinator, name: "pgCaptcha")
        let shim = """
        window.QeCaptchaBridge = {
          getCaptchaVerifyParam: function(p) { try { window.webkit.messageHandlers.pgCaptcha.postMessage({ type: 'verify', value: String(p || '') }); } catch (e) {} },
          captchaReady: function() { try { window.webkit.messageHandlers.pgCaptcha.postMessage({ type: 'ready' }); } catch (e) {} },
          captchaClose: function(p) { try { window.webkit.messageHandlers.pgCaptcha.postMessage({ type: 'close', value: String(p || '') }); } catch (e) {} },
          captchaError: function(p) { try { window.webkit.messageHandlers.pgCaptcha.postMessage({ type: 'error', value: String(p || '') }); } catch (e) {} }
        };
        """
        userContent.addUserScript(WKUserScript(source: shim, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        config.userContentController = userContent
        let webView = WKWebView(frame: .zero, configuration: config)
        webView.isOpaque = false
        webView.backgroundColor = .clear
        webView.scrollView.backgroundColor = .clear
        if let url = Bundle.main.url(forResource: "pg_captcha", withExtension: "html"),
           let html = try? String(contentsOf: url, encoding: .utf8) {
            webView.loadHTMLString(html, baseURL: URL(string: "https://appassets.androidplatform.net/"))
        }
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKScriptMessageHandler {
        let onVerify: (String) -> Void
        let onClose: () -> Void
        init(onVerify: @escaping (String) -> Void, onClose: @escaping () -> Void) {
            self.onVerify = onVerify; self.onClose = onClose
        }
        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            guard let body = message.body as? [String: Any], let type = body["type"] as? String else { return }
            let value = body["value"] as? String ?? ""
            switch type {
            case "verify": if !value.isEmpty { onVerify(value) }
            case "close": onClose()
            default: break
            }
        }
    }
}
