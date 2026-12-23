import SwiftUI
import WebKit

struct SportWorldCaptchaSheetView: View {
    @Environment(\.presentationMode) private var mode
    let onPayload: ([String: String]) -> Void
    @State private var status = "正在加载验证，请稍候…"

    var body: some View {
        NavigationView {
            VStack(spacing: 8) {
                Text("运动世界安全验证").font(.system(size: 16, weight: .semibold))
                Text(status).font(.system(size: 12)).foregroundColor(.gray)
                SportWorldGeetestWebView(status: $status) { payload in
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

struct SportWorldGeetestWebView: UIViewRepresentable {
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
        ucc.add(context.coordinator, name: "swCaptcha")
        let shim = "window.AndroidCaptcha={onCaptcha:function(s){window.webkit.messageHandlers.swCaptcha.postMessage(s);},onStatus:function(s){window.webkit.messageHandlers.swCaptcha.postMessage(JSON.stringify({status:String(s)}));}};"
        ucc.addUserScript(WKUserScript(source: shim, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        cfg.userContentController = ucc
        cfg.preferences.javaScriptEnabled = true
        if #available(iOS 14.0, *) { cfg.defaultWebpagePreferences.allowsContentJavaScript = true }
        let w = WKWebView(frame: .zero, configuration: cfg)
        w.customUserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"
        if let url = Bundle.main.url(forResource: "sw_geetest", withExtension: "html"),
           let html = try? String(contentsOf: url, encoding: .utf8) {
            w.loadHTMLString(html, baseURL: URL(string: "https://appassets.androidplatform.net/"))
        } else {
            DispatchQueue.main.async { status = "找不到验证页面资源" }
        }
        return w
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

struct SportWorldView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var mode
    @StateObject private var tracker = SportWorldRunTracker.shared
    @StateObject private var locator = SwLocationFetcher()

    @State private var session: SwSession? = SportWorldStore.loadSession()
    @State private var client: SwClient?
    @State private var account = ""
    @State private var password = ""
    @State private var busy = false
    @State private var status = ""
    @State private var policy: SwPolicy?
    @State private var points: [SwPoint] = []
    @State private var records: [[String: Any]] = []
    @State private var tab = 0
    @State private var showCaptcha = false
    @State private var captchaClient: SwClient?
    @State private var captchaUuid = ""
    @State private var loadedUid: Int?

    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button("‹ 返回") { mode.wrappedValue.dismiss() }.foregroundColor(palette.accent)
                    Text("运动世界").font(.system(size: 19, weight: .bold)).foregroundColor(palette.fg)
                    Spacer()
                    if session != nil {
                        Button("刷新") { refreshAll() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                    }
                }
                if !status.isEmpty {
                    Text(status).font(.system(size: 12)).foregroundColor(palette.accent).fixedSize(horizontal: false, vertical: true)
                }
                if session == nil {
                    loginCard
                } else {
                    Picker("", selection: $tab) {
                        Text("跑步").tag(0)
                        Text("记录").tag(1)
                    }
                    .pickerStyle(SegmentedPickerStyle())
                    if tab == 0 { runTab } else { recordsTab }
                }
                Spacer(minLength: 20)
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 24)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("运动世界")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if let s = session {
                if client == nil { client = SportWorldStore.client(for: s) }
                account = s.username
                if loadedUid != s.uid { refreshAll() }
            }
        }
        .sheet(isPresented: $showCaptcha) {
            SportWorldCaptchaSheetView { payload in
                showCaptcha = false
                if let c = captchaClient { completeLogin(c, uuid: captchaUuid, payload: payload) }
                captchaClient = nil
            }
        }
    }

    private var loginCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("运动世界登录").font(.system(size: 20, weight: .bold)).foregroundColor(palette.fg)
            Text("使用运动世界校园账号登录。登录会按本机机型建立设备会话；如官方 App 在线可能顶号，换设备登录可能触发 1 小时登录限制。")
                .font(.system(size: 12)).foregroundColor(palette.secondary)
            TextField("账号", text: $account)
                .textFieldStyle(RoundedBorderTextFieldStyle()).disabled(busy)
                .autocapitalization(.none).disableAutocorrection(true)
            SecureField("密码", text: $password)
                .textFieldStyle(RoundedBorderTextFieldStyle()).disabled(busy)
            Button(busy ? "正在登录…" : "登录运动世界") { doLogin() }
                .font(.system(size: 15, weight: .medium)).foregroundColor(palette.accent)
                .disabled(busy || account.isEmpty || password.isEmpty)
            Text("登录成功后会在本机加密保存会话；退出登录会同时通知服务端退出。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
        }
        .padding(15).frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface).cornerRadius(20)
    }

    private var runTab: some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionBox("跑步规则") {
                if let p = policy {
                    Text(p.open ? "阳光跑已开放" : "当前不可跑\(p.closeMsg.isEmpty ? "" : "：\(p.closeMsg)")")
                        .font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                    if p.dayGoal > 0 { Text("每日目标：\(Int(p.dayGoal))").font(.system(size: 12)).foregroundColor(palette.fg) }
                    if p.minM > 0 || p.maxM > 0 { Text("距离范围：\(p.minM)–\(p.maxM) 米").font(.system(size: 12)).foregroundColor(palette.fg) }
                    if p.speedTop > 0 || p.speedBottom > 0 { Text(String(format: "速度限制：%.1f–%.1f", p.speedBottom, p.speedTop)).font(.system(size: 12)).foregroundColor(palette.fg) }
                    if !p.validTime.isEmpty { Text("有效时间：\(p.validTime.joined(separator: "、"))").font(.system(size: 12)).foregroundColor(palette.fg) }
                    if !p.runAreas.isEmpty { Text("运行区域：\(p.runAreas.joined(separator: "、"))").font(.system(size: 12)).foregroundColor(palette.fg) }
                    if p.face { Text("该学校启用人脸抽查，请按官方要求完成核验。").font(.system(size: 12)).foregroundColor(.orange) }
                } else {
                    Text("正在读取跑步规则…").font(.system(size: 13)).foregroundColor(palette.secondary)
                }
            }
            sectionBox("打卡点（\(passedCount)/\(points.count)）") {
                if points.isEmpty {
                    Text("尚未同步打卡点。开始跑步前会按当前位置自动同步。").font(.system(size: 13)).foregroundColor(palette.secondary)
                } else {
                    ForEach(Array(points.enumerated()), id: \.offset) { i, p in
                        HStack {
                            Text(i < passedCount ? "✓" : "\(i + 1)").font(.system(size: 13)).foregroundColor(i < passedCount ? .green : palette.secondary).frame(width: 24, alignment: .leading)
                            Text(p.name.isEmpty ? "打卡点 \(i + 1)" : p.name).font(.system(size: 13)).foregroundColor(palette.fg)
                            Spacer()
                            Text("\(Int(p.radius))m").font(.system(size: 11)).foregroundColor(palette.secondary)
                        }
                    }
                    Button("重新定位并同步打卡点") { syncPoints() }.font(.system(size: 12)).foregroundColor(palette.accent).disabled(busy)
                }
            }
            sectionBox("本次跑步") {
                if let run = tracker.state {
                    let sec = run.elapsedMs / 1000
                    HStack(spacing: 8) {
                        metricBox("距离", String(format: "%.2f km", run.distance / 1000.0))
                        metricBox("时间", String(format: "%02d:%02d", sec / 60, sec % 60))
                        metricBox("步数", "\(run.steps)")
                    }
                    Text("打卡点进度：\(passedCount)/\(points.count)\(run.stepAvailable ? "" : " · 计步传感器不可用")").font(.system(size: 13)).foregroundColor(palette.fg)
                    let nextPoint: SwPoint? = points.indices.contains(passedCount) ? points[passedCount] : nil
                    if let next = nextPoint, let lat = run.lastLat, let lng = run.lastLng {
                        let d = SportWorldCrypto.haversineMeters(lat, lng, next.lat, next.lng)
                        Text("下一打卡点：\(next.name.isEmpty ? "打卡点" : next.name) · 约 \(Int(d)) 米").font(.system(size: 12)).foregroundColor(palette.secondary)
                    }
                    if run.active {
                        HStack(spacing: 8) {
                            if run.paused { Button("继续") { tracker.resume() }.foregroundColor(palette.accent) }
                            else { Button("暂停") { tracker.pause() }.foregroundColor(palette.accent) }
                            Spacer()
                            Button("结束跑步") { tracker.finish() }.foregroundColor(palette.accent)
                        }
                        Text(run.paused ? "已暂停" : "跑步中，可切到后台；定位会持续记录").font(.system(size: 11)).foregroundColor(palette.secondary)
                    } else {
                        Text("已结束，待上传").font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                        HStack(spacing: 8) {
                            Button("上传到运动世界") { uploadRun() }.font(.system(size: 14, weight: .medium)).foregroundColor(palette.accent).disabled(busy)
                            Button("丢弃") { tracker.discard(); status = "已丢弃本次跑步记录" }.font(.system(size: 14)).foregroundColor(.red).disabled(busy)
                        }
                    }
                } else {
                    Text("真实 GPS + 硬件计步；不生成模拟轨迹。请按顺序跑过全部打卡点后结束上传。").font(.system(size: 12)).foregroundColor(palette.secondary)
                    HStack(spacing: 8) {
                        Button("开始跑步") { startRun() }.font(.system(size: 14, weight: .medium)).foregroundColor(palette.accent).disabled(busy)
                        Button("同步点位") { syncPoints() }.font(.system(size: 14)).foregroundColor(palette.accent).disabled(busy)
                    }
                }
            }
            sectionBox("账号与设备") {
                if let s = session {
                    Text("\(s.name.isEmpty ? s.username : s.name) · uid \(s.uid)").font(.system(size: 13)).foregroundColor(palette.fg)
                    let dev = SportWorldStore.iosDevice()
                    Text("设备：\(dev.deviceName) · \(dev.osVersion)").font(.system(size: 11)).foregroundColor(palette.secondary)
                }
                Button("退出登录") { logout() }.font(.system(size: 14)).foregroundColor(.red).disabled(busy || tracker.state?.active == true)
            }
        }
    }

    private var recordsTab: some View {
        sectionBox("最近跑步记录（\(records.count)）") {
            if records.isEmpty {
                Text("暂无记录").font(.system(size: 13)).foregroundColor(palette.secondary)
            } else {
                ForEach(Array(records.enumerated()), id: \.offset) { _, o in
                    let dis = (o["totalDis"] as? NSNumber)?.doubleValue ?? (o["distance"] as? NSNumber)?.doubleValue ?? 0
                    let t = (o["totalTime"] as? NSNumber)?.doubleValue ?? 0
                    VStack(alignment: .leading, spacing: 2) {
                        Text(String(format: "%.2f km · %d 分 %d 秒", dis / 1000.0, Int(t) / 60, Int(t) % 60))
                            .font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                        Text(recordDate(o)).font(.system(size: 11)).foregroundColor(palette.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.vertical, 3)
                }
            }
        }
    }

    @ViewBuilder
    private func sectionBox<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
            content()
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface).cornerRadius(18)
    }
    private func metricBox(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.system(size: 16, weight: .bold)).foregroundColor(Color(hex: 0x3355AA))
            Text(label).font(.system(size: 10)).foregroundColor(Color(hex: 0x667699))
        }
        .padding(9).frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(hex: 0xEEF3FF)).cornerRadius(13)
    }

    private var passedCount: Int {
        guard let run = tracker.state else { return 0 }
        var idx = 0
        for p in run.points {
            while idx < points.count {
                let c = points[idx]
                let d = SportWorldCrypto.haversineMeters(p.lat, p.lng, c.lat, c.lng)
                if d <= max(30.0, c.radius) { idx += 1 } else { break }
            }
        }
        return idx
    }
    private func recordDate(_ o: [String: Any]) -> String {
        var raw: Double = 0
        for k in ["startTime", "createTime", "beginTime", "date"] {
            if let n = o[k] as? NSNumber { raw = n.doubleValue; break }
            if let s = o[k] as? String, let v = Double(s) { raw = v; break }
        }
        if raw <= 0 { return "记录编号 \(o["rrid"].map { "\($0)" } ?? "")" }
        let ms = raw < 10_000_000_000 ? raw * 1000 : raw
        let f = DateFormatter(); f.locale = Locale(identifier: "zh_CN"); f.dateFormat = "MM-dd HH:mm"
        return f.string(from: Date(timeIntervalSince1970: ms / 1000))
    }
    private func parseRecords(_ j: [String: Any]?) -> [[String: Any]] {
        guard let j = j else { return [] }
        if let arr = j["data"] as? [[String: Any]] { return arr }
        if let d = j["data"] as? [String: Any] {
            if let arr = d["records"] as? [[String: Any]] { return arr }
            if let arr = d["list"] as? [[String: Any]] { return arr }
        }
        return []
    }

    // MARK: - 登录与数据
    private func doLogin() {
        let u = account.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !u.isEmpty, !password.isEmpty else { status = "请输入运动世界账号和密码"; return }
        let c = SwClient(device: SportWorldStore.iosDevice())
        let uuid = UUID().uuidString
        busy = true; status = "正在检查登录环境…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let white = try c.checkGeeUse(username: u, uuid: uuid)
                DispatchQueue.main.async {
                    self.busy = false
                    if white { self.completeLogin(c, uuid: uuid, payload: nil) }
                    else { self.captchaClient = c; self.captchaUuid = uuid; self.status = "请完成登录滑块验证"; self.showCaptcha = true }
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "登录失败") } }
        }
    }
    private func completeLogin(_ c: SwClient, uuid: String, payload: [String: String]?) {
        let user = account, pw = password
        busy = true; status = "正在登录运动世界…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                if let payload = payload { try c.geeValidate(username: user, uuid: uuid, payload: payload) }
                let s = try c.login(username: user, password: pw, uuid: uuid)
                guard SportWorldStore.saveSession(s) else { throw SwApiError(message: "保存本机会话失败", sessionExpired: false, code: "") }
                DispatchQueue.main.async {
                    self.session = s; self.client = c; self.password = ""; self.account = s.username
                    self.policy = nil; self.points = []; self.records = []; self.loadedUid = nil
                    self.busy = false; self.status = ""; self.refreshAll()
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "登录失败") } }
        }
    }
    private func refreshAll() {
        guard let s = session, let c = client else { return }
        busy = true; status = "正在读取跑步规则…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let pol = try c.runModePolicy(1)
                let parsed = SwClient.parsePolicy(pol)
                let rec = (try? c.records()) ?? [:]
                let parsedRecords = self.parseRecords(rec)
                let cached = SportWorldStore.loadPoints(uid: s.uid)
                let cachedPoints = cached.map { SwClient.parsePoints($0) } ?? []
                DispatchQueue.main.async {
                    self.policy = parsed; self.records = parsedRecords
                    if !cachedPoints.isEmpty { self.points = cachedPoints }
                    self.loadedUid = s.uid; self.busy = false; self.status = ""
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "读取失败") } }
        }
    }
    private func ensurePoints(force: Bool, completion: @escaping (Bool) -> Void) {
        guard let s = session, let c = client else { completion(false); return }
        if !force && !points.isEmpty { completion(true); return }
        if !force, let cached = SportWorldStore.loadPoints(uid: s.uid) {
            let p = SwClient.parsePoints(cached)
            if !p.isEmpty { points = p; completion(true); return }
        }
        locator.request { loc in
            guard let loc = loc else { self.status = "未能获取当前位置，请开启系统 GPS"; completion(false); return }
            let gcj = SportWorldCrypto.wgs84ToGcj02(loc.coordinate.latitude, loc.coordinate.longitude)
            DispatchQueue.global(qos: .userInitiated).async {
                do {
                    let j = try c.points(latGcj: gcj.0, lngGcj: gcj.1)
                    SportWorldStore.savePoints(uid: s.uid, response: j)
                    let p = SwClient.parsePoints(j)
                    DispatchQueue.main.async {
                        if p.isEmpty { self.status = "没有获取到打卡点，请确认账号已加入学校阳光跑"; completion(false) }
                        else { self.points = p; self.status = "已同步 \(p.count) 个打卡点"; completion(true) }
                    }
                } catch { DispatchQueue.main.async { self.handleError(error, prefix: "同步打卡点失败"); completion(false) } }
            }
        }
    }
    private func syncPoints() { ensurePoints(force: true) { _ in } }
    private func startRun() {
        guard session != nil else { status = "请先登录运动世界"; return }
        if let st = tracker.state, !st.active, !st.points.isEmpty { status = "请先上传或丢弃上一次跑步"; return }
        ensurePoints(force: false) { ok in
            if ok {
                self.tracker.start()
                self.status = "跑步已开始，请保持 GPS 与计步权限"
            }
        }
    }
    private func uploadRun() {
        guard let s = session, let c = client, let st = tracker.state, !st.active else { status = "没有可上传的跑步记录"; return }
        guard !points.isEmpty else { status = "请先同步打卡点后再上传"; return }
        busy = true; status = "正在生成并上传运动世界记录…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let off = c.gmtOffsetMs()
                let built = try SportWorldUpload.build(state: st, checkpoints: self.points, uid: s.uid,
                                                       selectedUnid: Int(s.unid) ?? 0, weight: s.weight, gmtOffsetMs: off)
                let res = try SportWorldUpload.upload(c, built, uid: s.uid)
                let rec = (try? c.records()) ?? [:]
                let parsedRecords = self.parseRecords(rec)
                DispatchQueue.main.async {
                    self.tracker.discard(); self.records = parsedRecords; self.busy = false; self.status = res.message
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "上传失败") } }
        }
    }
    private func logout() {
        guard tracker.state?.active != true else { status = "请先结束当前跑步"; return }
        let c = client
        busy = true; status = "正在退出登录…"
        DispatchQueue.global(qos: .userInitiated).async {
            _ = c?.logout()
            DispatchQueue.main.async {
                self.tracker.discard()
                SportWorldStore.clearSession(); self.session = nil; self.client = nil
                self.policy = nil; self.points = []; self.records = []; self.loadedUid = nil
                self.password = ""; self.status = "已退出登录"; self.busy = false
            }
        }
    }
    private func handleError(_ error: Error, prefix: String) {
        if let e = error as? SwApiError, e.sessionExpired {
            SportWorldStore.clearSession(); session = nil; client = nil
            policy = nil; points = []; records = []; loadedUid = nil; status = "登录已失效，请重新登录"
        } else {
            status = "\(prefix)：\(error.localizedDescription)"
        }
    }
}
