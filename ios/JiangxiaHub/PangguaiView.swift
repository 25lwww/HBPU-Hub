import SwiftUI
import UIKit
import Combine

struct PangguaiView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var mode

    @State private var session: PgSession? = PangguaiStore.loadSession()
    @State private var phone = ""
    @State private var smsCode = ""
    @State private var busy = false
    @State private var status = ""
    @State private var countdown = 0
    @State private var showCaptcha = false
    @State private var captchaPhone = ""
    @State private var input = ""
    @State private var showScanner = false
    @State private var keyName = "NQT"
    @State private var bundle: PgBundle?
    @State private var favorites: [PgFavorite] = []
    @State private var currentKey = "NQT"
    @State private var currentValue = ""
    @State private var currentMachineUrl: String?

    private let timer = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button("‹ 返回") { mode.wrappedValue.dismiss() }.foregroundColor(palette.accent)
                    Text("胖乖生活").font(.system(size: 19, weight: .bold)).foregroundColor(palette.fg)
                    Spacer()
                    if session != nil {
                        Button("刷新收藏") { loadFavorites(session) }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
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
        .navigationTitle("胖乖生活")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if let s = session { phone = s.phone; loadFavorites(s) }
        }
        .onReceive(timer) { _ in if countdown > 0 { countdown -= 1 } }
        .sheet(isPresented: $showScanner) {
            QRScannerView { raw in
                showScanner = false
                input = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { resolveAndQuery() }
            }
        }
        .sheet(isPresented: $showCaptcha) {
            PangguaiCaptchaSheet(onVerify: { p in verifyCaptcha(p) }, onClose: { showCaptcha = false })
        }
    }

    private var loginCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("胖乖生活登录").font(.system(size: 20, weight: .bold)).foregroundColor(palette.fg)
            Text("使用手机号 + 短信验证码登录。首次可能需要手动完成阿里云滑块验证。本页仅查询设备状态，不代下单、不代支付。")
                .font(.system(size: 12)).foregroundColor(palette.secondary)
            TextField("手机号", text: Binding(get: { phone }, set: { phone = String($0.filter { $0.isNumber }.prefix(11)) }))
                .textFieldStyle(RoundedBorderTextFieldStyle()).keyboardType(.numberPad).disabled(busy)
            HStack(spacing: 8) {
                TextField("短信验证码", text: Binding(get: { smsCode }, set: { smsCode = String($0.filter { $0.isNumber }.prefix(6)) }))
                    .textFieldStyle(RoundedBorderTextFieldStyle()).keyboardType(.numberPad).disabled(busy)
                Button(countdown > 0 ? "\(countdown)s" : "获取验证码") { requestSms() }
                    .font(.system(size: 13)).foregroundColor(palette.accent)
                    .disabled(busy || countdown > 0)
            }
            Button(busy ? "处理中…" : "登录胖乖生活") { doLogin() }
                .font(.system(size: 15, weight: .medium)).foregroundColor(palette.accent).disabled(busy)
            Text("令牌在本机用 Keychain 加密保存；验证码不保存；收藏按手机号隔离。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
        }
        .padding(15).frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface).cornerRadius(20)
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionBox("账号与设备") {
                Text("\(maskPhone(session?.phone ?? "")) · 已登录").font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                Button(action: { showScanner = true }) {
                    HStack(spacing: 8) {
                        Image(systemName: "qrcode.viewfinder").font(.system(size: 17, weight: .semibold))
                        Text("扫码识别设备").font(.system(size: 15, weight: .semibold))
                    }
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(palette.accent)
                    .cornerRadius(14)
                }.buttonStyle(PlainButtonStyle()).disabled(busy)
                TextField("粘贴设备二维码链接或设备码", text: $input).textFieldStyle(RoundedBorderTextFieldStyle()).disabled(busy)
                Picker("字段", selection: $keyName) {
                    ForEach(["NQT", "IMEI", "SN", "goodsId"], id: \.self) { Text($0).tag($0) }
                }.pickerStyle(SegmentedPickerStyle()).disabled(busy)
                HStack(spacing: 8) {
                    Button(busy ? "查询中…" : "查询设备") { resolveAndQuery() }
                        .font(.system(size: 14, weight: .medium)).foregroundColor(palette.accent).disabled(busy)
                    Button("粘贴") { pasteFromClipboard() }.font(.system(size: 14)).foregroundColor(palette.accent).disabled(busy)
                }
                Text("支持 h5.qiekj.com / h5user.qiekj.com 设备二维码；手动输入时以上方字段类型为准。")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
            }
            if let b = bundle {
                sectionBox("当前设备") {
                    Text(b.goods.name).font(.system(size: 17, weight: .bold)).foregroundColor(palette.fg)
                    Text([b.goods.categoryCode, b.goods.brandName, b.goods.shopId].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(.system(size: 12)).foregroundColor(palette.secondary)
                    Text(deviceStatus(b)).font(.system(size: 14, weight: .medium)).foregroundColor(statusColor(b))
                    if let h = b.health {
                        Text(h.healthy ? "设备自检：正常" : "设备自检：\(h.faultDesc.isEmpty ? "异常" : h.faultDesc)")
                            .font(.system(size: 12)).foregroundColor(h.healthy ? palette.secondary : .red)
                    }
                    if !b.goods.deviceErrorCode.isEmpty {
                        Text("设备错误：\(b.goods.deviceErrorMsg.isEmpty ? b.goods.deviceErrorCode : b.goods.deviceErrorMsg)")
                            .font(.system(size: 12)).foregroundColor(.red)
                    }
                    if !b.goods.announcementContent.isEmpty {
                        Text("公告：\(b.goods.announcementContent)").font(.system(size: 12)).foregroundColor(palette.secondary)
                    }
                    if let o = b.lastOrder, !o.orderNo.isEmpty {
                        Text("上次订单：\(o.goodsName) · \(o.orderNo)").font(.system(size: 12)).foregroundColor(palette.secondary)
                    }
                    HStack(spacing: 8) {
                        Button("支付宝打开") { openOfficial() }.font(.system(size: 14, weight: .medium)).foregroundColor(palette.accent).disabled(busy)
                        Button("收藏") { favoriteCurrent() }.font(.system(size: 14)).foregroundColor(palette.accent).disabled(busy)
                    }
                    Text("设备状态仅供查询；预约、下单和支付请在官方支付宝小程序内完成。")
                        .font(.system(size: 11)).foregroundColor(palette.secondary)
                }
                if !b.skus.isEmpty {
                    sectionBox("可选服务") {
                        ForEach(Array(b.skus.enumerated()), id: \.offset) { _, s in
                            HStack {
                                Text(s.name).font(.system(size: 13)).foregroundColor(palette.fg)
                                Spacer()
                                Text(s.price.isEmpty ? "" : "¥\(s.price)").font(.system(size: 12)).foregroundColor(palette.accent)
                            }
                        }
                    }
                }
                if !b.attachments.isEmpty {
                    sectionBox("附加项") {
                        ForEach(Array(b.attachments.enumerated()), id: \.offset) { _, a in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(a.name).font(.system(size: 13)).foregroundColor(palette.fg)
                                if !a.description.isEmpty { Text(a.description).font(.system(size: 11)).foregroundColor(palette.secondary) }
                            }.frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                }
                if !b.reserves.isEmpty {
                    sectionBox("可预约服务") {
                        ForEach(Array(b.reserves.enumerated()), id: \.offset) { _, r in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(r.functionName).font(.system(size: 13)).foregroundColor(palette.fg)
                                if !r.functionDescribe.isEmpty { Text(r.functionDescribe).font(.system(size: 11)).foregroundColor(palette.secondary) }
                            }.frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                }
            }
            if !favorites.isEmpty {
                sectionBox("收藏设备（\(favorites.count)）") {
                    ForEach(Array(favorites.enumerated()), id: \.offset) { _, f in
                        HStack {
                            Button(f.name.isEmpty ? "设备 \(f.value)" : f.name) { queryFavorite(f) }
                                .font(.system(size: 12)).foregroundColor(palette.accent).disabled(busy)
                            Spacer()
                            Button("删除") { removeFavorite(f) }.font(.system(size: 12)).foregroundColor(.red).disabled(busy)
                        }.padding(.vertical, 2)
                    }
                }
            }
            Button("退出登录") { logout() }.font(.system(size: 14)).foregroundColor(.red).disabled(busy)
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
    private func maskPhone(_ p: String) -> String {
        p.count == 11 ? "\(p.prefix(3))****\(p.suffix(4))" : "已登录"
    }
    private func deviceStatus(_ b: PgBundle) -> String {
        let g = b.goods
        if !g.deviceErrorCode.isEmpty { return "设备异常" }
        if let h = b.health, !h.healthy { return "设备暂不可用：\(h.faultDesc.isEmpty ? "自检异常" : h.faultDesc)" }
        switch g.soldState {
        case 1: return "设备空闲"
        case 2: return "设备使用中"
        default: return "状态待确认"
        }
    }
    private func statusColor(_ b: PgBundle) -> Color {
        if !b.goods.deviceErrorCode.isEmpty { return .red }
        if let h = b.health, !h.healthy { return .red }
        return b.goods.soldState == 1 ? Color(hex: 0x15803D) : Color(hex: 0xB45309)
    }

    private func loadFavorites(_ s: PgSession?) {
        favorites = s == nil ? [] : PangguaiStore.favorites(s?.phone ?? "")
    }
    private func handleError(_ error: Error, prefix: String) {
        if let e = error as? PgException, e.code == 2 {
            PangguaiStore.clearSession(); session = nil; bundle = nil; favorites = []; status = "登录已失效，请重新登录"
        } else { status = "\(prefix)：\(error.localizedDescription)" }
    }
    private func requestSms() {
        let p = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        guard p.range(of: "^1[3-9]\\d{9}$", options: .regularExpression) != nil else { status = "请输入 11 位手机号"; return }
        if busy || countdown > 0 { return }
        busy = true; status = "正在检查是否需要安全验证…"; captchaPhone = p
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let need = try PangguaiAPI.needCaptcha(p)
                DispatchQueue.main.async {
                    if need { self.showCaptcha = true; self.status = "请手动完成阿里云滑块验证"; self.busy = false }
                    else { self.sendSms(p) }
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "检查安全验证失败") } }
        }
    }
    private func sendSms(_ p: String) {
        busy = true; status = "正在发送验证码…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                try PangguaiAPI.sendSmsCode(p)
                DispatchQueue.main.async { self.status = "验证码已发送，请查收短信"; self.countdown = 60; self.busy = false }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "发送验证码失败") } }
        }
    }
    private func verifyCaptcha(_ param: String) {
        let p = captchaPhone; showCaptcha = false; busy = true; status = "正在校验安全验证…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let ok = try PangguaiAPI.checkCaptcha(p, verifyParam: param)
                DispatchQueue.main.async {
                    if !ok { self.status = "安全验证未通过，请重试"; self.busy = false }
                    else { self.sendSms(p) }
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "安全验证失败") } }
        }
    }
    private func doLogin() {
        let p = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        let c = smsCode.trimmingCharacters(in: .whitespacesAndNewlines)
        guard p.range(of: "^1[3-9]\\d{9}$", options: .regularExpression) != nil else { status = "请输入 11 位手机号"; return }
        guard c.range(of: "^\\d{4,6}$", options: .regularExpression) != nil else { status = "请输入 4-6 位短信验证码"; return }
        busy = true; status = "正在登录胖乖生活…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let (s, forced) = try PangguaiAPI.login(phone: p, code: c)
                guard PangguaiStore.saveSession(s) else { throw PgException(message: "保存本机会话失败", code: nil) }
                DispatchQueue.main.async {
                    self.session = s; self.phone = s.phone; self.smsCode = ""; self.bundle = nil
                    self.loadFavorites(s); self.countdown = 0
                    self.status = forced ? "登录成功；该账号需在官方客户端完成手机号绑定" : ""
                    self.busy = false
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "登录失败") } }
        }
    }
    private func queryDevice(key: String, value: String, params: [String: String], machineUrl: String) {
        guard let s = session else { return }
        if value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { status = "请输入设备码或二维码链接"; return }
        busy = true; status = "正在查询设备…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let b = try PangguaiAPI.queryDevice(key: key, value: value, token: s.token, machineUrl: machineUrl, params: params)
                DispatchQueue.main.async {
                    self.bundle = b; self.currentKey = key; self.currentValue = value; self.currentMachineUrl = machineUrl
                    self.status = ""; self.busy = false
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "查询设备失败") } }
        }
    }
    private func resolveAndQuery() {
        let raw = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.isEmpty { status = "请粘贴二维码链接或设备码"; return }
        if raw.hasPrefix("http://") || raw.hasPrefix("https://") {
            guard let qr = PangguaiQr.parse(raw) else { status = "不是支持的胖乖设备二维码"; return }
            if qr.provider == "haier" { status = "海尔机身码暂不支持，请使用胖乖生活设备贴纸"; return }
            keyName = qr.key
            queryDevice(key: qr.key, value: qr.value, params: qr.params, machineUrl: qr.machineUrl)
        } else {
            let params = [keyName: raw]
            queryDevice(key: keyName, value: raw, params: params, machineUrl: PangguaiQr.miniLink(params))
        }
    }
    private func queryFavorite(_ f: PgFavorite) {
        let params = [f.key: f.value]
        input = f.value; keyName = f.key
        queryDevice(key: f.key, value: f.value, params: params,
                    machineUrl: f.machineUrl.isEmpty ? PangguaiQr.miniLink(params) : f.machineUrl)
    }
    private func favoriteCurrent() {
        guard let s = session, let b = bundle else { return }
        let f = PgFavorite(key: currentKey, value: currentValue, machineUrl: currentMachineUrl ?? "",
                           goodsId: b.goods.goodsId, name: b.goods.name)
        favorites = PangguaiStore.addFavorite(s.phone, f); status = "已收藏"
    }
    private func removeFavorite(_ f: PgFavorite) {
        guard let s = session else { return }
        favorites = PangguaiStore.removeFavorite(s.phone, goodsId: f.goodsId); status = "已取消收藏"
    }
    private func openOfficial() {
        guard let link = currentMachineUrl, !link.isEmpty, let url = URL(string: link) else {
            status = "当前设备没有可用的支付宝小程序链接"; return
        }
        UIApplication.shared.open(url)
    }
    private func pasteFromClipboard() {
        let text = UIPasteboard.general.string?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if text.isEmpty { status = "剪贴板为空" } else { input = text; status = "已粘贴" }
    }
    private func logout() {
        PangguaiStore.clearSession(); session = nil; bundle = nil; favorites = []; smsCode = ""; countdown = 0
        status = "已退出登录"
    }
}
