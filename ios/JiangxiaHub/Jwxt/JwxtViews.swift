import SwiftUI
import WebKit

let jwxtLoginURL = URL(string: "https://cas.hbpu.edu.cn/lyuapServer/login?service=https://portal.hbpu.edu.cn:4106/shiro-cas")!
let jwxtMenuURL = URL(string: "https://cas.hbpu.edu.cn/lyuapServer/login?service=https://portal.hbpu.edu.cn:4106/shiro-cas")!
let ehallURL = URL(string: "https://ehall.hbpu.edu.cn/new/index.html")!
let schoolURL = URL(string: "https://www.hbpu.edu.cn")!

func jwxtToolURL(_ name: String) -> URL {
    switch name {
    case "教务系统": return jwxtMenuURL
    case "网上办事大厅": return ehallURL
    case "学校官网": return schoolURL
    default: return jwxtMenuURL
    }
}

final class WebHolder: NSObject, ObservableObject, WKNavigationDelegate, WKUIDelegate {
    @Published var pageTitle: String = ""
    weak var webView: WKWebView?
    var titleResolver: ((String) -> String)?
    var onFinished: (() -> Void)?

    /// 正方教务的菜单项（href="javascript:void(0);"）点击后走 window.open / target=_blank。
    /// WKWebView 默认不处理新窗口，这里把新窗口的请求改到当前 WebView 打开。
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if navigationAction.targetFrame == nil, let url = navigationAction.request.url {
            webView.load(URLRequest(url: url))
        }
        return nil
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if navigationAction.targetFrame == nil, let url = navigationAction.request.url {
            webView.load(URLRequest(url: url))
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, didReceive challenge: URLAuthenticationChallenge,
                 completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        let host = challenge.protectionSpace.host.lowercased()
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
           host.hasSuffix("hbpu.edu.cn"), let trust = challenge.protectionSpace.serverTrust {
            completionHandler(.useCredential, URLCredential(trust: trust))
        } else {
            completionHandler(.performDefaultHandling, nil)
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        let url = webView.url?.absoluteString ?? ""
        DispatchQueue.main.async {
            if let resolver = self.titleResolver { self.pageTitle = resolver(url) }
            self.onFinished?()
        }
    }

    func reload() { webView?.reload() }
    func goBack() { webView?.goBack() }
    func goForward() { webView?.goForward() }

    func evaluate(_ js: String, completion: @escaping (Any?) -> Void) {
        guard let wv = webView else { completion(nil); return }
        wv.evaluateJavaScript(js) { result, _ in completion(result) }
    }
}

struct HubWebView: UIViewRepresentable {
    let holder: WebHolder
    let url: URL
    var prepare: ((@escaping () -> Void) -> Void)? = nil

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = WKWebsiteDataStore.default()
        config.defaultWebpagePreferences.allowsContentJavaScript = true
        config.preferences.javaScriptCanOpenWindowsAutomatically = true
        let wv = WKWebView(frame: .zero, configuration: config)
        wv.navigationDelegate = holder
        wv.uiDelegate = holder
        holder.webView = wv
        if let prepare = prepare {
            prepare { wv.load(URLRequest(url: url)) }
        } else {
            wv.load(URLRequest(url: url))
        }
        return wv
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

struct KeyFAB: View {
    let palette: HubPalette
    let onTap: () -> Void
    let onLongPress: () -> Void

    var body: some View {
        ZStack {
            Circle()
                .fill(palette.accent)
                .frame(width: 56, height: 56)
                .shadow(color: Color.black.opacity(0.25), radius: 6, x: 0, y: 2)
            Image(systemName: "key.fill")
                .font(.system(size: 22))
                .foregroundColor(.white)
        }
        .contentShape(Circle())
        .onTapGesture(perform: onTap)
        .simultaneousGesture(LongPressGesture(minimumDuration: 0.5).onEnded { _ in onLongPress() })
    }
}

struct JwxtCredentialSheet: View {
    @Environment(\.presentationMode) private var mode
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    let onSaved: (String, String) -> Void

    @State private var account: String
    @State private var password: String
    @State private var error = ""

    init(onSaved: @escaping (String, String) -> Void) {
        self.onSaved = onSaved
        let saved = JwxtStore.loadCredentials()
        _account = State(initialValue: saved?.account ?? "")
        _password = State(initialValue: saved?.password ?? "")
    }

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        NavigationView {
            Form {
                Section(header: Text("仅保存在本机（iOS Keychain 加密），用于填充教务登录页。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.secondary)) {
                    TextField("学号/用户名", text: $account)
                        .autocapitalization(.none)
                        .disableAutocorrection(true)
                    SecureField("密码", text: $password)
                }
                if !error.isEmpty {
                    Section { Text(error).foregroundColor(.red).font(.system(size: 12)) }
                }
                Section {
                    Button("清除已保存的账密") {
                        JwxtStore.clear()
                        account = ""
                        password = ""
                        mode.wrappedValue.dismiss()
                    }
                    .foregroundColor(.red)
                }
            }
            .navigationTitle("教务账密")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(
                leading: Button("取消") { mode.wrappedValue.dismiss() },
                trailing: Button("保存") {
                    if account.trimmed.isEmpty || password.isEmpty {
                        error = "请填写账号和密码"
                    } else if JwxtStore.saveCredentials(account: account.trimmed, password: password) {
                        onSaved(account.trimmed, password)
                        mode.wrappedValue.dismiss()
                    } else {
                        error = "保存失败，请重试"
                    }
                }
            )
        }
    }
}

enum JwxtModal: Identifiable {
    case help
    case creds
    case importConfirm([Lesson], String)
    case termStart(Term)

    var id: String {
        switch self {
        case .help: return "help"
        case .creds: return "creds"
        case .importConfirm: return "importConfirm"
        case .termStart: return "termStart"
        }
    }
}

struct JwxtLoginView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.presentationMode) private var mode
    @Environment(\.colorScheme) private var scheme

    @StateObject private var holder = WebHolder()
    @State private var status = ""
    @State private var working = false
    @State private var modal: JwxtModal?
    @State private var fillMessageByCred = ""
    @State private var autoArmed = false
    @State private var autoTried = false

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        VStack(spacing: 0) {
            HStack {
                Button("返回") { mode.wrappedValue.dismiss() }
                    .font(.system(size: 15))
                    .foregroundColor(palette.accent)
                Spacer()
                Text(holder.pageTitle.isEmpty ? "统一身份认证" : holder.pageTitle)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(palette.fg)
                    .lineLimit(1)
                Spacer()
                Button("刷新") { holder.reload() }
                    .font(.system(size: 15))
                    .foregroundColor(palette.accent)
            }
            .padding(.horizontal, 10)
            .frame(height: 44)

            if !status.isEmpty {
                Text(status)
                    .font(.system(size: 12))
                    .foregroundColor(palette.accent)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 2)
                    .lineLimit(2)
            }

            ZStack(alignment: .bottomTrailing) {
                HubWebView(holder: holder, url: jwxtLoginURL, prepare: { done in JwxtSessionIOS.restore { done() } })
                KeyFAB(palette: palette, onTap: { quickFill() }, onLongPress: { modal = .creds })
                    .padding(16)
            }

            HStack(spacing: 2) {
                Button("帮助教程") { modal = .help }
                    .font(.system(size: 13))
                    .foregroundColor(palette.accent)
                    .frame(maxWidth: .infinity)
                Button("识别导课") { extract() }
                    .font(.system(size: 13))
                    .foregroundColor(palette.accent)
                    .frame(maxWidth: .infinity)
                    .disabled(working)
            }
            .padding(.horizontal, 4)

            Text("登录页面由学校系统处理；识别导课为辅助解析，导入后请手动核对课程。")
                .font(.system(size: 11))
                .foregroundColor(palette.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14)
                .padding(.vertical, 4)
        }
        .background(palette.bg.ignoresSafeArea())
        .onAppear {
            holder.titleResolver = { url in
                if url.contains("authserver") || url.contains("cas.hbpu.edu.cn") { return "统一身份认证" }
                if url.contains("jwxt") || url.contains("jwglnew.hbpu.edu.cn") { return "教务系统" }
                return "教务页面"
            }
            holder.onFinished = { handleFinished() }
            autoArmed = JwxtStore.loadCredentials() != nil
        }
        .sheet(item: $modal) { item in
            switch item {
            case .help:
                JwxtHelpView(palette: palette,
                             onManageCreds: { modal = .creds },
                             onClose: { modal = nil })
            case .creds:
                JwxtCredentialSheet { acc, pwd in
                    modal = nil
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { fillLogin(acc, pwd) }
                }
                .environmentObject(store)
            case .importConfirm(let lessons, let termTitle):
                JwxtImportConfirmView(lessons: lessons, termTitle: termTitle, palette: palette,
                                      onClear: { importLessons(lessons, clear: true, termTitle: termTitle) },
                                      onOverwrite: { importLessons(lessons, clear: false, termTitle: termTitle) },
                                      onCancel: { modal = nil })
            case .termStart(let term):
                ZStack {
                    Color.black.opacity(0.35).ignoresSafeArea()
                    TermStartDialogView(term: term, palette: palette, onApply: { newStart in
                        store.update { p in
                            if let idx = p.terms.firstIndex(where: { $0.title == term.title }) {
                                p.terms[idx].start = HubDate.string(newStart)
                            }
                        }
                        modal = nil
                        mode.wrappedValue.dismiss()
                    }, onDismiss: { modal = nil })
                }
                .background(Color.black.opacity(0.001))
            }
        }
    }

    private func handleFinished() {
        guard let wv = holder.webView else { return }
        let url = wv.url?.absoluteString ?? ""
        if url.contains("login_slogin.html") {
            autoArmed = true
            autoTried = false
            status = "教务登录已失效，正在尝试自动登录…"
            wv.load(URLRequest(url: jwxtLoginURL))
            return
        }
        if url.contains("jwglnew.hbpu.edu.cn/") && !url.contains("login_slogin") {
            autoArmed = false
            autoTried = false
            JwxtSessionIOS.captureAndSave()
            return
        }
        if url.contains("cas.hbpu.edu.cn"), autoArmed {
            if autoTried {
                autoArmed = false
                status = "自动登录未成功（可能需要验证码），请手动登录"
            } else {
                autoTried = true
                status = "正在自动重新登录…"
                if let saved = JwxtStore.loadCredentials() {
                    autoFill(saved.account, saved.password)
                } else {
                    autoArmed = false
                    status = "教务登录已失效，未保存账密，请手动登录"
                }
            }
        }
    }

    private func autoFill(_ account: String, _ password: String) {
        holder.evaluate(JwxtImport.fillJS(account: account, password: password)) { result in
            let res = (result as? String) ?? ""
            guard res.hasPrefix("11") else {
                autoArmed = false
                status = "自动登录未成功，请手动登录"
                return
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
                let clickJS = "(function(){var b=document.getElementById('load')||document.querySelector('button[type=submit]');if(b){b.click();return 'clicked';}var f=document.getElementById('casLoginForm')||document.querySelector('form');if(f){f.submit();return 'submitted';}return 'nofields';})()"
                holder.evaluate(clickJS) { r in
                    let rr = (r as? String) ?? ""
                    if rr.isEmpty || rr == "nofields" {
                        autoArmed = false
                        status = "自动登录未成功，请手动登录"
                    } else {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 5) {
                            let u = holder.webView?.url?.absoluteString ?? ""
                            if autoArmed && u.contains("cas.hbpu.edu.cn") {
                                autoArmed = false
                                status = "自动登录未成功（可能需要验证码），请手动登录"
                            }
                        }
                    }
                }
            }
        }
    }

    private func fillLogin(_ account: String, _ password: String) {
        holder.evaluate(JwxtImport.fillJS(account: account, password: password)) { result in
            let res = (result as? String) ?? ""
            if res.hasPrefix("11") {
                status = "已填充账号和密码，请点击登录并完成验证"
            } else if res.hasPrefix("01") {
                status = "已填充密码，未找到账号输入框，请确认在登录页"
            } else if res.hasPrefix("1") {
                status = "已填充账号，未找到密码输入框，请确认在登录页"
            } else {
                status = "未找到登录输入框，请确认当前页面是统一身份认证登录页"
            }
        }
    }

    private func quickFill() {
        if let saved = JwxtStore.loadCredentials() {
            fillLogin(saved.account, saved.password)
        } else {
            status = "请先设置教务账密（长按右下角钥匙）"
            modal = .creds
        }
    }

    private func extract() {
        working = true
        status = "正在识别课表…"
        holder.evaluate(JwxtImport.gridJS) { result in
            working = false
            let raw = (result as? String) ?? ""
            let lessons = JwxtImport.parse(raw)
            if lessons.isEmpty {
                status = "未识别到课表：请先进入 信息查询 → 个人课表查询 并等课表加载完成"
                return
            }
            holder.evaluate(JwxtImport.termJS) { termResult in
                let termRaw = (termResult as? String) ?? ""
                let title = JwxtImport.normalizeTermTitle(termRaw)
                status = "识别到 \(title.isEmpty ? "课表" : title) · \(lessons.count) 门课程，请确认导入"
                modal = .importConfirm(lessons, title)
            }
        }
    }

    private func importLessons(_ lessons: [Lesson], clear: Bool, termTitle: String) {
        var targetTitle = ""
        var createdTerm: Term?
        store.update { p in
            let active = p.terms.first(where: { $0.title == p.activeTerm }) ?? p.currentTerm(HubDate.today)
            let desired = termTitle.isEmpty ? active.title : termTitle
            var terms = p.terms
            var target = terms.first(where: { $0.title == desired })
            if target == nil {
                let nt = Term(title: desired, start: HubDate.string(HubDate.monday(HubDate.today)), count: active.count)
                terms.append(nt)
                target = nt
            }
            guard let target = target, let idx = terms.firstIndex(where: { $0.title == target.title }) else { return }
            let newLessons: [Lesson]
            if clear {
                newLessons = lessons.map { l in var c = l; c.manual = false; return c }
            } else {
                let kept = terms[idx].lessons.filter { e in
                    !lessons.contains { i in
                        courseTitleKey(i.name) == courseTitleKey(e.name) && i.day == e.day && i.first == e.first && i.last == e.last
                    }
                }
                newLessons = kept + lessons.map { l in var c = l; c.manual = false; return c }
            }
            terms[idx].lessons = newLessons
            p.terms = terms
            p.activeTerm = target.title
            targetTitle = target.title
            createdTerm = terms[idx]
        }
        JwxtSyncIOS.record("手动导课：\(lessons.count) 门课程")
        modal = nil
        status = "已导入 \(lessons.count) 门课程到「\(targetTitle)」，请设定开学日期"
        if let created = createdTerm {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                modal = .termStart(created)
            }
        }
    }

}

struct JwxtHelpView: View {
    let palette: HubPalette
    let onManageCreds: () -> Void
    let onClose: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("课表导入教程")
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(palette.fg)
            ScrollView {
                Text("1. 在本页完成学校统一身份认证登录（账号密码由你手动输入）。\n2. 登录成功后点击右上角三条杠菜单 → 信息查询 → 个人课表查询。\n3. 选好对应学期后等待完整课表页面加载完成。\n4. 点击底部「识别导课」，确认后替换当前学期本地课表。\n5. 识别结果为辅助解析，导入后请在课表中核对，必要时手动修改。\n6. 右下角钥匙按钮可快速填充账密，长按可修改保存的学号/密码；账密用 iOS Keychain 加密保存在本机，不会上传云端。")
                    .font(.system(size: 13))
                    .foregroundColor(palette.fg)
                    .lineSpacing(4)
            }
            HStack {
                Button("管理保存的账密") { onManageCreds() }
                    .font(.system(size: 13))
                    .foregroundColor(palette.accent)
                Spacer()
                Button("知道了") { onClose() }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(palette.accent)
            }
        }
        .padding(20)
        .background(palette.bg.ignoresSafeArea())
    }
}

struct JwxtImportConfirmView: View {
    let lessons: [Lesson]
    let termTitle: String
    let palette: HubPalette
    let onClear: () -> Void
    let onOverwrite: () -> Void
    let onCancel: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("导入课表")
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(palette.fg)
            Text("识别到 \(termTitle.isEmpty ? "当前学期" : termTitle) · \(lessons.count) 门课程。\n清空并导入：清空当前学期的课程后导入。\n覆盖：保留当前学期其他课程，只覆盖名称、星期、节次相同的课程。")
                .font(.system(size: 13))
                .foregroundColor(palette.fg)
                .lineSpacing(4)
            HStack(spacing: 16) {
                Button("清空并导入") { onClear() }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(palette.accent)
                Button("覆盖") { onOverwrite() }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(palette.accent)
                Spacer()
                Button("取消") { onCancel() }
                    .font(.system(size: 14))
                    .foregroundColor(palette.secondary)
            }
        }
        .padding(20)
        .background(palette.bg.ignoresSafeArea())
    }
}

struct JwxtToolView: View {
    let title: String
    @EnvironmentObject var store: PlanStore
    @Environment(\.presentationMode) private var mode
    @Environment(\.colorScheme) private var scheme

    @StateObject private var holder = WebHolder()
    @State private var message = ""
    @State private var showCreds = false
    @State private var autoArmed = false
    @State private var autoTried = false

    private var quickFill: Bool { title == "教务系统" || title == "网上办事大厅" }

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                Button("返回") { mode.wrappedValue.dismiss() }
                    .font(.system(size: 15))
                    .foregroundColor(palette.accent)
                Spacer()
                Text(title)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(palette.fg)
                    .lineLimit(1)
                Spacer()
                Button("刷新") { holder.reload() }
                    .font(.system(size: 14))
                    .foregroundColor(palette.accent)
            }
            .padding(.horizontal, 10)
            .frame(height: 44)

            if !message.isEmpty {
                Text(message)
                    .font(.system(size: 12))
                    .foregroundColor(palette.accent)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 2)
                    .lineLimit(2)
            }

            ZStack(alignment: .bottomTrailing) {
                HubWebView(holder: holder, url: jwxtToolURL(title), prepare: { done in JwxtSessionIOS.restore { done() } })
                if quickFill {
                    KeyFAB(palette: palette, onTap: { quickFillNow() }, onLongPress: { showCreds = true })
                        .padding(16)
                }
            }

            Text(title == "学校官网" ? "湖北理工学院官网 · 内置浏览器" : "共享教务登录态 · 右下角钥匙快速填充账密，长按修改")
                .font(.system(size: 11))
                .foregroundColor(palette.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 12)
                .padding(.vertical, 4)
        }
        .background(palette.bg.ignoresSafeArea())
        .onAppear {
            holder.titleResolver = { url in
                if url.contains("authserver") || url.contains("cas.hbpu.edu.cn") { return "统一身份认证" }
                return title
            }
            holder.onFinished = { toolFinished() }
            if title == "教务系统" || title == "网上办事大厅" { autoArmed = JwxtStore.loadCredentials() != nil }
        }
        .sheet(isPresented: $showCreds) {
            JwxtCredentialSheet { acc, pwd in
                showCreds = false
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { fill(acc, pwd) }
            }
            .environmentObject(store)
        }
    }

    private func toolFinished() {
        guard let wv = holder.webView else { return }
        let url = wv.url?.absoluteString ?? ""
        if title == "网上办事大厅" {
            if url.contains("cas.hbpu.edu.cn") {
                if JwxtStore.loadCredentials() == nil {
                    message = "请完成统一认证登录（登录后会自动返回办事大厅）"
                } else if autoTried {
                    autoArmed = false
                    message = "自动登录未成功（可能需要验证码），请手动登录"
                } else {
                    autoArmed = true
                    autoTried = true
                    message = "正在自动登录…"
                    if let saved = JwxtStore.loadCredentials() {
                        autoFillTool(saved.account, saved.password)
                    }
                }
            } else if url.contains("ehall.hbpu.edu.cn") {
                autoArmed = false
                autoTried = false
                message = "网上办事大厅已打开"
            }
            return
        }
        guard title == "教务系统" else { return }
        if url.contains("login_slogin.html") {
            autoArmed = true
            autoTried = false
            message = "教务登录已失效，正在尝试自动登录…"
            wv.load(URLRequest(url: jwxtLoginURL))
            return
        }
        if url.contains("jwglnew.hbpu.edu.cn/") && !url.contains("login_slogin") {
            autoArmed = false
            autoTried = false
            JwxtSessionIOS.captureAndSave()
            message = "教务登录状态有效"
            return
        }
        if url.contains("cas.hbpu.edu.cn"), autoArmed {
            if autoTried {
                autoArmed = false
                message = "自动登录未成功（可能需要验证码），请手动登录"
            } else {
                autoTried = true
                message = "正在自动重新登录…"
                if let saved = JwxtStore.loadCredentials() {
                    autoFillTool(saved.account, saved.password)
                } else {
                    autoArmed = false
                    message = "教务登录已失效，未保存账密，请手动登录"
                }
            }
        }
    }

    private func autoFillTool(_ account: String, _ password: String) {
        holder.evaluate(JwxtImport.fillJS(account: account, password: password)) { result in
            let res = (result as? String) ?? ""
            guard res.hasPrefix("11") else {
                autoArmed = false
                message = "自动登录未成功，请手动登录"
                return
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
                let clickJS = "(function(){var b=document.getElementById('load')||document.querySelector('button[type=submit]');if(b){b.click();return 'clicked';}var f=document.getElementById('casLoginForm')||document.querySelector('form');if(f){f.submit();return 'submitted';}return 'nofields';})()"
                holder.evaluate(clickJS) { r in
                    let rr = (r as? String) ?? ""
                    if rr.isEmpty || rr == "nofields" {
                        autoArmed = false
                        message = "自动登录未成功，请手动登录"
                    } else {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 5) {
                            let u = holder.webView?.url?.absoluteString ?? ""
                            if autoArmed && u.contains("cas.hbpu.edu.cn") {
                                autoArmed = false
                                message = "自动登录未成功（可能需要验证码），请手动登录"
                            }
                        }
                    }
                }
            }
        }
    }

    private func fill(_ account: String, _ password: String) {
        holder.evaluate(JwxtImport.fillJS(account: account, password: password)) { result in
            let res = (result as? String) ?? ""
            if res.hasPrefix("11") {
                message = "已填充账号和密码，请手动完成登录"
            } else if res.hasPrefix("1") || res.hasPrefix("01") {
                message = "已填充部分登录字段"
            } else {
                message = "未找到登录输入框，请先打开登录页"
            }
        }
    }

    private func quickFillNow() {
        if let saved = JwxtStore.loadCredentials() {
            fill(saved.account, saved.password)
        } else {
            message = "请先设置教务账密（长按右下角钥匙）"
            showCreds = true
        }
    }
}
