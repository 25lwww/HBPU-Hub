import SwiftUI
import UIKit
import UserNotifications

struct HuiXinView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var mode

    @State private var session: HxSession? = HuiXinStore.loadSession()
    @State private var username = ""
    @State private var password = ""
    @State private var busy = false
    @State private var status = ""
    @State private var room: HxRoom?
    @State private var reading: HxReading?
    @State private var history: [HxReading] = []
    @State private var alertEnabled = false
    @State private var thresholdText = "10"
    @State private var loadedSno: String?
    @State private var showPicker = false
    @State private var pickerLevel = 0
    @State private var pickerOptions: [HxOption] = []
    @State private var pickerBusy = false
    @State private var pickerStatus = ""
    @State private var selectedCampus: HxOption?
    @State private var selectedBuilding: HxOption?
    @State private var manualCampus = ""
    @State private var manualBuilding = ""
    @State private var manualRoom = ""

    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button("‹ 返回") { mode.wrappedValue.dismiss() }.foregroundColor(palette.accent)
                    Text("慧新易校").font(.system(size: 19, weight: .bold)).foregroundColor(palette.fg)
                    Spacer()
                    if session != nil {
                        Button("刷新") { syncAll() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                    }
                }
                if !status.isEmpty {
                    Text(status).font(.system(size: 12)).foregroundColor(palette.accent).fixedSize(horizontal: false, vertical: true)
                }
                if session == nil { loginCard } else { content }
                Spacer(minLength: 20)
            }
            .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 24)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("慧新易校")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if let s = session {
                username = s.username
                configure(s)
                syncAll()
            }
        }
        .sheet(isPresented: $showPicker) { roomPickerSheet }
    }

    private var loginCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("慧新易校登录").font(.system(size: 20, weight: .bold)).foregroundColor(palette.fg)
            Text("账号一般为学号，密码一般为身份证后六位；由学校慧新e校系统校验，无需验证码。")
                .font(.system(size: 12)).foregroundColor(palette.secondary)
            TextField("学号", text: $username).textFieldStyle(RoundedBorderTextFieldStyle())
                .disabled(busy).autocapitalization(.none).disableAutocorrection(true)
            SecureField("密码", text: $password).textFieldStyle(RoundedBorderTextFieldStyle()).disabled(busy)
            Button(busy ? "正在登录…" : "登录慧新易校") { doLogin() }
                .font(.system(size: 15, weight: .medium)).foregroundColor(palette.accent)
                .disabled(busy || username.trimmingCharacters(in: .whitespaces).isEmpty || password.isEmpty)
            Text("令牌在本机加密保存；电费接口直连 ecard.hbpu.edu.cn，不经过第三方服务器。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
        }
        .padding(15).frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface).cornerRadius(20)
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionBox("宿舍与账号") {
                if let s = session {
                    Text("\(s.name.isEmpty ? "同学" : s.name) · \(s.sno)").font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                }
                if let r = room {
                    Text("当前宿舍：\(r.campusName) · \(r.buildingName) · \(r.roomName)").font(.system(size: 12)).foregroundColor(palette.secondary)
                } else {
                    Text("尚未选择宿舍").font(.system(size: 12)).foregroundColor(palette.secondary)
                }
                HStack(spacing: 8) {
                    Button("识别当前宿舍") { autoDetect() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                    Button("选择宿舍") { openPicker() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                }
                Button("打开官方电费/充值页") { openOfficial() }.font(.system(size: 13)).foregroundColor(palette.accent)
            }
            sectionBox("电费余额") {
                if let r = reading {
                    HStack(spacing: 8) {
                        metricBox("剩余电量", String(format: "%.2f 度", r.surplusKwh))
                        metricBox("估算余额", String(format: "¥%.2f", r.balanceRmb))
                    }
                    if let total = r.totalKwh {
                        Text(String(format: "电表总用电量：%.2f 度", total)).font(.system(size: 12)).foregroundColor(palette.secondary)
                    }
                    Text("查询时间：\(formatTime(r.timestamp))\(room == nil ? "" : String(format: " · 按 %.2f 元/度估算", room!.pricePerKwh))")
                        .font(.system(size: 11)).foregroundColor(palette.secondary)
                    if alertEnabled, let th = Double(thresholdText), r.surplusKwh <= th {
                        Text(String(format: "余额偏低：已低于提醒阈值 %.1f 度", th)).font(.system(size: 13, weight: .medium)).foregroundColor(.red)
                    }
                    Button(busy ? "查询中…" : "刷新电费") { queryNow() }.font(.system(size: 14, weight: .medium)).foregroundColor(palette.accent).disabled(busy)
                } else {
                    Text("暂无数据，点右上角刷新或选择宿舍后查询。").font(.system(size: 13)).foregroundColor(palette.secondary)
                }
            }
            sectionBox("低电量提醒") {
                Toggle("低于阈值时本地通知", isOn: Binding(get: { alertEnabled }, set: { v in
                    alertEnabled = v
                    if let s = session { HuiXinStore.saveAlert(sno: s.sno, enabled: v, threshold: Double(thresholdText) ?? 10) }
                })).disabled(busy)
                TextField("提醒阈值（度）", text: Binding(get: { thresholdText }, set: { v in
                    thresholdText = String(v.filter { $0.isNumber || $0 == "." || $0 == "-" }.prefix(8))
                    if let s = session, let th = Double(thresholdText) { HuiXinStore.saveAlert(sno: s.sno, enabled: alertEnabled, threshold: th) }
                })).textFieldStyle(RoundedBorderTextFieldStyle()).disabled(busy)
                Text("提醒在刷新判断后发送，同一账号 12 小时内不重复提醒；未授予系统通知权限时只在本页提示。")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
            }
            sectionBox("最近读数（\(history.count)）") {
                if history.isEmpty {
                    Text("暂无历史读数").font(.system(size: 13)).foregroundColor(palette.secondary)
                } else {
                    ForEach(Array(history.prefix(12).enumerated()), id: \.offset) { _, h in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(String(format: "%.2f 度", h.surplusKwh)).font(.system(size: 13)).foregroundColor(palette.fg)
                                Text(formatTime(h.timestamp)).font(.system(size: 11)).foregroundColor(palette.secondary)
                            }
                            Spacer()
                            Text(String(format: "¥%.2f", h.balanceRmb)).font(.system(size: 12)).foregroundColor(palette.accent)
                        }
                        .padding(.vertical, 2)
                    }
                }
            }
            Button("退出登录") { logout() }.font(.system(size: 14)).foregroundColor(.red).disabled(busy)
        }
    }

    private var roomPickerSheet: some View {
        NavigationView {
            VStack(alignment: .leading, spacing: 10) {
                Text(pickerTitle).font(.system(size: 17, weight: .bold))
                if !pickerStatus.isEmpty { Text(pickerStatus).font(.system(size: 12)).foregroundColor(.gray) }
                if pickerBusy { Text("正在加载…").font(.system(size: 12)).foregroundColor(.gray) }
                ScrollView {
                    VStack(alignment: .leading, spacing: 2) {
                        ForEach(pickerOptions) { o in
                            Button(o.name) { choose(o) }
                                .font(.system(size: 14)).foregroundColor(.blue)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.vertical, 7)
                        }
                    }
                }
                if pickerLevel > 0 { Button("返回选择校区") { openPicker() }.font(.system(size: 13)).foregroundColor(.blue) }
                Text("手填参数（备用）").font(.system(size: 12, weight: .medium))
                TextField("校区ID", text: $manualCampus).textFieldStyle(RoundedBorderTextFieldStyle())
                TextField("楼栋ID", text: $manualBuilding).textFieldStyle(RoundedBorderTextFieldStyle())
                TextField("房间ID", text: $manualRoom).textFieldStyle(RoundedBorderTextFieldStyle())
                HStack {
                    Button("使用手填") { useManual() }.font(.system(size: 14, weight: .medium)).foregroundColor(.blue)
                    Spacer()
                    Button("取消") { showPicker = false }.font(.system(size: 14)).foregroundColor(.gray)
                }
            }
            .padding(16)
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarTitle("选择宿舍")
        }
    }

    private var pickerTitle: String {
        pickerLevel == 0 ? "选择校区" : (pickerLevel == 1 ? "选择楼栋" : "选择宿舍")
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
    private func formatTime(_ ms: Int) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "zh_CN"); f.dateFormat = "MM-dd HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    private func configure(_ s: HxSession) {
        room = HuiXinStore.loadRoom(sno: s.sno)
        history = HuiXinStore.history(sno: s.sno)
        alertEnabled = HuiXinStore.alertEnabled(sno: s.sno)
        thresholdText = String(format: "%.1f", HuiXinStore.alertThreshold(sno: s.sno))
        loadedSno = s.sno
    }
    private func saveSession(_ s: HxSession) { session = s; _ = HuiXinStore.saveSession(s) }
    private func handleError(_ error: Error, prefix: String) {
        if let e = error as? HxException, e.sessionExpired {
            HuiXinStore.clearSession(); session = nil; room = nil; reading = nil; history = []; loadedSno = nil
            status = "登录已失效，请重新登录"
        } else { status = "\(prefix)：\(error.localizedDescription)" }
    }
    private func maybeNotify(_ r: HxReading) {
        guard alertEnabled, let s = session, let th = Double(thresholdText), r.surplusKwh <= th else { return }
        guard Int(Date().timeIntervalSince1970 * 1000) - HuiXinStore.lastAlertAt(sno: s.sno) >= 12 * 3600 * 1000 else { return }
        let content = UNMutableNotificationContent()
        content.title = "慧新易校 · 电费余额偏低"
        content.body = String(format: "剩余 %.2f 度，低于设定的 %.1f 度", r.surplusKwh, th)
        content.sound = .default
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "hx_alert_\(s.sno)", content: content, trigger: nil))
        HuiXinStore.markAlert(sno: s.sno)
    }
    private func syncAll() {
        guard let s = session else { return }
        busy = true; status = "正在同步慧新易校…"
        let currentRoom = room
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                var cur = s
                var r = currentRoom
                if r == nil {
                    let (found, ns) = try HuiXinAPI.discoverRoom(cur)
                    cur = ns
                    if let found = found { r = found; DispatchQueue.main.async { self.room = found; HuiXinStore.saveRoom(found) } }
                }
                guard let target = r else {
                    DispatchQueue.main.async { self.busy = false; self.status = "请选择宿舍房间" }
                    return
                }
                let q = try HuiXinAPI.query(cur, room: target)
                let hist = HuiXinStore.appendHistory(sno: s.sno, reading: q.reading)
                DispatchQueue.main.async {
                    self.session = q.session; _ = HuiXinStore.saveSession(q.session)
                    self.reading = q.reading; self.history = hist; self.status = ""; self.busy = false
                    self.maybeNotify(q.reading)
                }
            } catch {
                DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "读取失败") }
            }
        }
    }
    private func queryNow() {
        guard let s = session, let r = room else { status = "请先登录并选择宿舍"; return }
        busy = true; status = "正在查询电费…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let q = try HuiXinAPI.query(s, room: r)
                let hist = HuiXinStore.appendHistory(sno: s.sno, reading: q.reading)
                DispatchQueue.main.async {
                    self.session = q.session; _ = HuiXinStore.saveSession(q.session)
                    self.reading = q.reading; self.history = hist; self.status = ""; self.busy = false
                    self.maybeNotify(q.reading)
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "查询失败") } }
        }
    }
    private func autoDetect() {
        guard let s = session else { return }
        busy = true; status = "正在识别当前宿舍…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let (found, ns) = try HuiXinAPI.discoverRoom(s)
                if let found = found {
                    let q = try HuiXinAPI.query(ns, room: found)
                    let hist = HuiXinStore.appendHistory(sno: s.sno, reading: q.reading)
                    DispatchQueue.main.async {
                        self.session = q.session; _ = HuiXinStore.saveSession(q.session)
                        self.room = found; HuiXinStore.saveRoom(found)
                        self.reading = q.reading; self.history = hist; self.status = ""; self.busy = false
                        self.maybeNotify(q.reading)
                    }
                } else {
                    DispatchQueue.main.async {
                        self.busy = false; self.status = "未识别到已绑定宿舍，请选择宿舍房间"; self.openPicker()
                    }
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "识别失败") } }
        }
    }
    private func loadOptions(_ level: Int, campus: HxOption?, building: HxOption?) {
        guard let s = session else { return }
        pickerBusy = true; pickerStatus = ""
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let res = try HuiXinAPI.select(s, level: level, campus: campus?.value, building: building?.value)
                DispatchQueue.main.async {
                    self.session = res.session; _ = HuiXinStore.saveSession(res.session)
                    self.pickerLevel = level; self.pickerOptions = res.options; self.pickerBusy = false
                    if res.options.isEmpty { self.pickerStatus = "没有可选项，可尝试手填参数" }
                }
            } catch { DispatchQueue.main.async { self.pickerBusy = false; self.pickerStatus = error.localizedDescription } }
        }
    }
    private func openPicker() {
        guard session != nil else { return }
        showPicker = true; pickerLevel = 0; pickerOptions = []; pickerStatus = ""; selectedCampus = nil; selectedBuilding = nil
        loadOptions(0, campus: nil, building: nil)
    }
    private func choose(_ o: HxOption) {
        guard session != nil else { return }
        if pickerLevel == 0 {
            selectedCampus = o; loadOptions(1, campus: o, building: nil)
        } else if pickerLevel == 1 {
            selectedBuilding = o; loadOptions(2, campus: selectedCampus, building: o)
        } else {
            guard let c = selectedCampus, let b = selectedBuilding, let s = session else { return }
            let r = HxRoom(feeitemid: "221", campusId: c.value, campusName: c.name, buildingId: b.value,
                           buildingName: b.name, roomId: o.value, roomName: o.name, pricePerKwh: 0.55, sno: s.sno)
            room = r; HuiXinStore.saveRoom(r); showPicker = false; queryNow()
        }
    }
    private func useManual() {
        guard let s = session else { return }
        let c = manualCampus.trimmingCharacters(in: .whitespacesAndNewlines)
        let b = manualBuilding.trimmingCharacters(in: .whitespacesAndNewlines)
        let rm = manualRoom.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !c.isEmpty, !b.isEmpty, !rm.isEmpty else { pickerStatus = "请填写校区、楼栋、房间编号"; return }
        let r = HxRoom(feeitemid: "221", campusId: c, campusName: c, buildingId: b, buildingName: b,
                       roomId: rm, roomName: rm, pricePerKwh: 0.55, sno: s.sno)
        room = r; HuiXinStore.saveRoom(r); showPicker = false; queryNow()
    }
    private func doLogin() {
        let u = username.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !u.isEmpty, !password.isEmpty else { status = "请输入学号和密码"; return }
        let pw = password
        busy = true; status = "正在登录慧新易校…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let s = try HuiXinAPI.login(username: u, password: pw)
                guard HuiXinStore.saveSession(s) else { throw HxException(message: "保存本机会话失败", sessionExpired: false) }
                DispatchQueue.main.async {
                    self.session = s; self.username = s.username; self.password = ""; self.reading = nil
                    self.configure(s); self.status = ""; self.busy = false
                    self.syncAll()
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "登录失败") } }
        }
    }
    private func logout() {
        HuiXinStore.clearSession(); session = nil; room = nil; reading = nil; history = []; loadedSno = nil
        password = ""; status = "已退出登录"
    }
    private func openOfficial() {
        guard let url = URL(string: "https://ecard.hbpu.edu.cn/charge-app/") else { return }
        UIApplication.shared.open(url)
    }
}
