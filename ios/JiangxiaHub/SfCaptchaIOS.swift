import SwiftUI
import WebKit

struct SfCaptchaSheetView: View {
    @Environment(\.presentationMode) private var mode
    let onPayload: ([String: String]) -> Void
    @State private var status = "正在加载验证，请稍候…"
    var body: some View {
        NavigationView {
            VStack(spacing: 8) {
                Text("顺丰安全验证").font(.system(size: 16, weight: .semibold))
                Text(status).font(.system(size: 12)).foregroundColor(.gray)
                SfGeetestWebView(status: $status) { payload in
                    onPayload(payload)
                    mode.wrappedValue.dismiss()
                }
            }
            .padding(.horizontal, 12)
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(leading: Button("取消") { mode.wrappedValue.dismiss() })
        }
    }
}

struct SfGeetestWebView: UIViewRepresentable {
    @Binding var status: String
    let onPayload: ([String: String]) -> Void

    final class Coordinator: NSObject, WKScriptMessageHandler {
        let onPayload: ([String: String]) -> Void
        let onStatus: (String) -> Void
        init(onPayload: @escaping ([String: String]) -> Void, onStatus: @escaping (String) -> Void) {
            self.onPayload = onPayload; self.onStatus = onStatus
        }
        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            guard let s = message.body as? String, let d = s.data(using: .utf8),
                  let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return }
            if let st = o["status"] as? String { onStatus(st); return }
            if let err = o["error"] as? String { onStatus("验证失败：\(err)"); return }
            var payload: [String: String] = [:]
            for k in ["lot_number", "captcha_output", "pass_token", "gen_time"] {
                if let v = o[k] as? String, !v.isEmpty { payload[k] = v }
            }
            if payload.count == 4 { onPayload(payload) } else { onStatus("验证结果缺失，请重试") }
        }
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(onPayload: onPayload, onStatus: { msg in DispatchQueue.main.async { status = msg } })
    }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        let ucc = WKUserContentController()
        ucc.add(context.coordinator, name: "sfCaptcha")
        let shim = "window.AndroidCaptcha={onCaptcha:function(s){window.webkit.messageHandlers.sfCaptcha.postMessage(s);},onStatus:function(s){window.webkit.messageHandlers.sfCaptcha.postMessage(JSON.stringify({status:String(s)}));}};"
        ucc.addUserScript(WKUserScript(source: shim, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        cfg.userContentController = ucc
        cfg.preferences.javaScriptEnabled = true
        if #available(iOS 14.0, *) { cfg.defaultWebpagePreferences.allowsContentJavaScript = true }
        let w = WKWebView(frame: .zero, configuration: cfg)
        w.customUserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"
        // file:// 页面下极验 gt4.js 会按 location.protocol 拼出 file:// 的接口地址，必然加载失败；
        // 用 https 作 baseURL 给页面一个正常的 origin（HTML 内也强制 https: true）。
        if let url = Bundle.main.url(forResource: "sf_geetest", withExtension: "html"),
           let html = try? String(contentsOf: url, encoding: .utf8) {
            w.loadHTMLString(html, baseURL: URL(string: "https://appassets.androidplatform.net/"))
        } else {
            DispatchQueue.main.async { status = "找不到验证页面资源" }
        }
        return w
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
