import SwiftUI
import UIKit
import CoreImage.CIFilterBuiltins

// MARK: - 乐校通跳转设置

struct LexiaotongSettingsView: View {
    @Environment(\.presentationMode) private var mode
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @State private var channel = LexiaotongPrefs.channel
    @State private var hint = LexiaotongPrefs.hintEnabled

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        NavigationView {
            Form {
                Section(header: Text("跳转方式")) {
                    Button(action: { channel = "wechat" }) {
                        HStack {
                            Text("跳转微信小程序").foregroundColor(palette.fg)
                            Spacer()
                            if channel == "wechat" {
                                Image(systemName: "checkmark").foregroundColor(palette.accent)
                            }
                        }
                    }
                    Button(action: { channel = "alipay" }) {
                        HStack {
                            Text("跳转支付宝小程序").foregroundColor(palette.fg)
                            Spacer()
                            if channel == "alipay" {
                                Image(systemName: "checkmark").foregroundColor(palette.accent)
                            }
                        }
                    }
                }
                Section(header: Text("提示")) {
                    Toggle("跳转提示", isOn: $hint)
                    Text("开启后每次跳转都会提示，长按乐校通可更换方式。")
                        .font(.system(size: 11))
                        .foregroundColor(palette.secondary)
                }
            }
            .navigationTitle("乐校通跳转设置")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(
                leading: Button("取消") { mode.wrappedValue.dismiss() },
                trailing: Button("保存") {
                    LexiaotongPrefs.save(channel: channel, hint: hint)
                    mode.wrappedValue.dismiss()
                }
            )
        }
    }
}

// MARK: - 快递取件（深链快捷跳转，参考 QuickJump，MIT）

struct ExpressChain {
    let uris: [String]
}

struct ExpressEntry: Identifiable {
    let id = UUID()
    let title: String
    let app: String
    let symbol: String
    let chains: [ExpressChain]
    let web: String?
}

enum ExpressLauncher {
    static let entries: [ExpressEntry] = [
        ExpressEntry(title: "菜鸟身份码", app: "菜鸟裹裹", symbol: "shippingbox.fill",
                     chains: [ExpressChain(uris: ["cainiao://desktop/station_code", "cainiao://client.main"])],
                     web: nil),
        ExpressEntry(title: "淘宝身份码", app: "淘宝", symbol: "bag.fill",
                     chains: [ExpressChain(uris: [
                        "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue",
                        "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue"
                     ])],
                     web: "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code?x-ssr=true"),
        ExpressEntry(title: "淘宝待取快递", app: "淘宝", symbol: "bag.fill",
                     chains: [ExpressChain(uris: [
                        "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1100333%2Flast-mile-fe%2Fm-end-school-tab%2Fhome",
                        "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1100333%2Flast-mile-fe%2Fm-end-school-tab%2Fhome"
                     ])],
                     web: "https://pages-fast.m.taobao.com/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home"),
        ExpressEntry(title: "拼多多身份码", app: "拼多多", symbol: "bag.fill",
                     chains: [ExpressChain(uris: [
                        "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11&refer_page_name=login&refer_page_sn=10169",
                        "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11",
                        "pinduoduo://com.xunmeng.pinduoduo/mdkd/package"
                     ])],
                     web: "https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0"),
        ExpressEntry(title: "拼多多待取快递", app: "拼多多", symbol: "bag.fill",
                     chains: [ExpressChain(uris: ["pinduoduo://com.xunmeng.pinduoduo/mdkd/package"])],
                     web: "https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0"),
        ExpressEntry(title: "抖音待取快递", app: "抖音 / 抖音极速版", symbol: "play.rectangle.fill",
                     chains: [
                        ExpressChain(uris: ["snssdk1128://ecom_order_list", "snssdk1128://wallet"]),
                        ExpressChain(uris: ["snssdk2329://ecom_order_list", "snssdk2329://wallet"])
                     ], web: nil),
        ExpressEntry(title: "京东待取快递", app: "京东", symbol: "bag.fill",
                     chains: [ExpressChain(uris: ["openjd://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22orderlist%22%7D"])],
                     web: "https://order.jd.com/center/list.action")
    ]

    /// 依次尝试深链、网页；全部失败返回提示文案
    static func launch(_ entry: ExpressEntry, completion: @escaping (String?) -> Void) {
        var candidates: [String] = []
        for chain in entry.chains { candidates.append(contentsOf: chain.uris) }
        if let web = entry.web { candidates.append(web) }
        tryNext(candidates, index: 0, entry: entry, completion: completion)
    }

    private static func tryNext(_ urls: [String], index: Int, entry: ExpressEntry, completion: @escaping (String?) -> Void) {
        guard index < urls.count else {
            completion("暂时无法打开「\(entry.title)」，请确认已安装\(entry.app)或稍后重试")
            return
        }
        guard let url = URL(string: urls[index]) else {
            tryNext(urls, index: index + 1, entry: entry, completion: completion)
            return
        }
        UIApplication.shared.open(url, options: [:]) { ok in
            DispatchQueue.main.async {
                if ok { completion(nil) } else { tryNext(urls, index: index + 1, entry: entry, completion: completion) }
            }
        }
    }
}

struct ExpressView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var mode
    @State private var status = ""
    @State private var items: [PickupItemIOS] = PickupStoreIOS.load()
    @State private var query = ""
    @State private var showAdd = false
    @State private var editing: PickupItemIOS?
    @State private var undoItem: PickupItemIOS?
    @State private var retention = PickupStoreIOS.retentionDays()
    @State private var showRetention = false
    @State private var retentionText = ""
    @State private var platformStatus = ""
    @State private var syncing = false
    @State private var loginSheet: PlatformLoginSheet?
    @State private var showTrack = false
    @State private var identitySheet: IdentitySheetIOS?
    private let manager = PickupPlatformsIOS.shared
    private let topTitles = ["菜鸟身份码", "淘宝身份码", "拼多多身份码", "抖音待取快递"]

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("快递取件").font(.system(size: 24, weight: .bold)).foregroundColor(palette.fg)
                HStack(spacing: 4) {
                    ForEach(ExpressLauncher.entries.filter { topTitles.contains($0.title) }) { entry in
                        Button(action: {
                            if (entry.title == "菜鸟身份码" || entry.title == "淘宝身份码") && manager.hasTaobao {
                                Task {
                                    do { let ic = try await manager.taobaoIdentity(); identitySheet = IdentitySheetIOS(type: ic.type, content: ic.content) }
                                    catch { platformStatus = error.localizedDescription }
                                }
                            } else {
                                ExpressLauncher.launch(entry) { msg in status = msg ?? "" }
                            }
                        }) {
                            VStack(spacing: 5) {
                                Image(systemName: entry.symbol).font(.system(size: 22)).foregroundColor(palette.accent)
                                    .frame(width: 48, height: 48).background(palette.surface).cornerRadius(13)
                                Text(entry.title).font(.system(size: 9)).foregroundColor(palette.fg).lineLimit(1).minimumScaleFactor(0.7)
                            }.frame(maxWidth: .infinity)
                        }.buttonStyle(PlainButtonStyle())
                    }
                }
                if !status.isEmpty { Text(status).font(.system(size: 12)).foregroundColor(palette.secondary) }
                Text("平台账号（取件码自动同步）").font(.system(size: 13, weight: .semibold)).foregroundColor(palette.secondary)
                VStack(spacing: 6) {
                    ForEach([("taobao", "淘宝/菜鸟", manager.hasTaobao), ("pdd", "拼多多", manager.hasPdd), ("sf", "顺丰", manager.hasSf)], id: \.0) { item in
                        HStack {
                            VStack(alignment: .leading, spacing: 1) {
                                Text(item.1).font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                                Text(item.2 ? "已登录（凭证本地加密保存）" : "未登录 · 短信验证码登录").font(.system(size: 11)).foregroundColor(palette.secondary)
                            }
                            Spacer()
                            Button(item.2 ? "重新登录" : "登录") { loginSheet = PlatformLoginSheet(platform: item.0) }.font(.system(size: 12))
                        }
                    }
                }.padding(12).background(palette.surface).cornerRadius(18)
                HStack(spacing: 8) {
                    Button(action: {
                        if syncing { return }
                        syncing = true
                        Task { let r = await manager.syncAll(); DispatchQueue.main.async { platformStatus = r; items = PickupStoreIOS.load(); syncing = false } }
                    }) { Text(syncing ? "同步中…" : "同步取件").frame(maxWidth: .infinity).padding(.vertical, 8).background(palette.accent).foregroundColor(.white).cornerRadius(10) }.buttonStyle(PlainButtonStyle())
                    Button("单号查询") { showTrack = true }.padding(.vertical, 8).padding(.horizontal, 10).background(palette.surface).cornerRadius(10).buttonStyle(PlainButtonStyle())
                }
                if !platformStatus.isEmpty { Text(platformStatus).font(.system(size: 11)).foregroundColor(palette.secondary) }
                HStack {
                    Text("待取件").font(.system(size: 13, weight: .semibold)).foregroundColor(palette.secondary)
                    Spacer()
                    Button("添加") { showAdd = true }.font(.system(size: 12))
                    Button("已取\(retention)天清除") { retentionText = "\(retention)"; showRetention = true }.font(.system(size: 11))
                }
                TextField("搜索取件码 / 驿站 / 平台", text: $query)
                    .textFieldStyle(RoundedBorderTextFieldStyle())
                if let u = undoItem {
                    HStack {
                        Text("已删除取件码 \(u.code)").font(.system(size: 12)).foregroundColor(palette.fg)
                        Spacer()
                        Button("撤销") { PickupStoreIOS.save(PickupStoreIOS.load() + [u]); undoItem = nil; items = PickupStoreIOS.load() }
                    }
                }
                let filtered = items.filter { query.isEmpty || $0.station.localizedCaseInsensitiveContains(query) || $0.code.localizedCaseInsensitiveContains(query) || $0.platform.localizedCaseInsensitiveContains(query) }
                if filtered.isEmpty {
                    Text("暂无取件码。点击「添加」记录驿站与取件码。").font(.system(size: 12)).foregroundColor(palette.secondary)
                }
                ForEach(filtered) { item in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(item.station.isEmpty ? "快递" : item.station) · \(item.code)").font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                            if item.picked { Text("（已取）").font(.system(size: 12, weight: .semibold)).foregroundColor(.green) }
                            Text("\(item.platform) · \(item.picked ? "已取件" : "待取")").font(.system(size: 11)).foregroundColor(palette.secondary)
                        }
                        Spacer()
                        Button(item.picked ? "未取" : "已取") {
                            var list = PickupStoreIOS.load()
                            if let i = list.firstIndex(where: { $0.id == item.id }) {
                                list[i].picked.toggle(); list[i].pickedAt = list[i].picked ? Date().timeIntervalSince1970 : 0
                                PickupStoreIOS.save(list); items = PickupStoreIOS.load()
                            }
                        }.font(.system(size: 11))
                        Button("编辑") { editing = item }.font(.system(size: 11))
                    }
                    .padding(12)
                    .background(palette.surface)
                    .cornerRadius(18)
                }
                Text("隐私说明：未登录平台时，取件码、编辑、删除均在本地完成，并使用系统 Keychain 密钥 + AES-GCM 加密存储；无自建后端、不上传任何数据，源码开源可追溯。")
                    .font(.system(size: 11)).foregroundColor(palette.secondary).padding(.top, 6)
            }.padding(.horizontal, 18).padding(.vertical, 16)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("快递取件")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { items = PickupStoreIOS.load(); retention = PickupStoreIOS.retentionDays() }
        .sheet(item: $loginSheet) { sheet in
            PlatformLoginViewIOS(platform: sheet.platform) { items = PickupStoreIOS.load(); platformStatus = "登录成功" }
        }
        .sheet(item: $identitySheet) { ic in
            IdentityCodeViewIOS(type: ic.type, content: ic.content)
        }
        .sheet(isPresented: $showTrack) {
            TrackQueryViewIOS { msg in platformStatus = msg }
        }
        .sheet(isPresented: $showAdd) {
            PickupEditorIOS(station: "", code: "", exists: false, onSave: { st, cd in
                PickupStoreIOS.add(platform: "手动", station: st, code: cd); items = PickupStoreIOS.load(); showAdd = false
            }, onDelete: nil)
        }
        .sheet(item: $editing) { item in
            PickupEditorIOS(station: item.station, code: item.code, exists: true, onSave: { st, cd in
                var list = PickupStoreIOS.load()
                if let i = list.firstIndex(where: { $0.id == item.id }) { list[i].station = st; list[i].code = cd; PickupStoreIOS.save(list) }
                items = PickupStoreIOS.load(); editing = nil
            }, onDelete: {
                PickupStoreIOS.save(PickupStoreIOS.load().filter { $0.id != item.id })
                undoItem = item; items = PickupStoreIOS.load(); editing = nil
            })
        }
        .sheet(isPresented: $showRetention) {
            RetentionEditorIOS(days: retention) { d in
                PickupStoreIOS.setRetentionDays(d); retention = d; items = PickupStoreIOS.load(); showRetention = false
            }
        }
    }
}

struct PickupEditorIOS: View {
    @Environment(\.presentationMode) private var mode
    @State var station: String
    @State var code: String
    let exists: Bool
    let onSave: (String, String) -> Void
    let onDelete: (() -> Void)?

    var body: some View {
        NavigationView {
            Form {
                TextField("驿站/备注", text: $station)
                TextField("取件码", text: $code)
                if exists, let del = onDelete {
                    Button("删除") { del(); mode.wrappedValue.dismiss() }.foregroundColor(.red)
                }
            }
            .navigationTitle(exists ? "编辑取件码" : "添加取件码")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(
                leading: Button("取消") { mode.wrappedValue.dismiss() },
                trailing: Button("保存") {
                    if !station.trimmingCharacters(in: .whitespaces).isEmpty && !code.trimmingCharacters(in: .whitespaces).isEmpty {
                        onSave(station.trimmingCharacters(in: .whitespaces), code.trimmingCharacters(in: .whitespaces))
                        mode.wrappedValue.dismiss()
                    }
                }
            )
        }
    }
}

struct RetentionEditorIOS: View {
    @Environment(\.presentationMode) private var mode
    @State var days: Int
    let onSave: (Int) -> Void
    @State private var text: String = ""
    var body: some View {
        NavigationView {
            Form {
                TextField("已取件保留天数（1-365）", text: $text).keyboardType(.numberPad)
                Text("默认 7 天，当前 \(days) 天").font(.system(size: 12)).foregroundColor(.gray)
            }
            .navigationTitle("已取件自动清除")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(
                leading: Button("取消") { mode.wrappedValue.dismiss() },
                trailing: Button("保存") { onSave(max(1, min(365, Int(text) ?? days))) }
            )
            .onAppear { text = String(days) }
        }
    }
}

struct PlatformLoginSheet: Identifiable { let id = UUID(); let platform: String }
struct IdentitySheetIOS: Identifiable { let id = UUID(); let type: String; let content: String }

struct PlatformLoginViewIOS: View {
    @Environment(\.presentationMode) private var mode
    let platform: String
    let onDone: () -> Void
    @State private var phone = ""
    @State private var code = ""
    @State private var msg = ""
    @State private var busy = false
    @State private var verifyReq: PickupVerifySheetIOS?
    @State private var showSfCaptcha = false
    var name: String { platform == "taobao" ? "淘宝/菜鸟" : (platform == "pdd" ? "拼多多" : "顺丰") }
    var body: some View {
        NavigationView {
            Form {
                TextField("手机号", text: $phone).keyboardType(.numberPad)
                HStack {
                    TextField("短信验证码", text: $code).keyboardType(.numberPad)
                    Button("获取验证码") {
                        if platform == "sf" { showSfCaptcha = true; return }
                        busy = true; msg = ""
                        Task {
                            do { try await PickupPlatformsIOS.shared.sendCode(platform, phone: phone); DispatchQueue.main.async { msg = "验证码已发送"; busy = false } }
                            catch { DispatchQueue.main.async { msg = error.localizedDescription; busy = false } }
                        }
                    }.disabled(busy || phone.count < 11)
                }
                if !msg.isEmpty { Text(msg).font(.system(size: 12)).foregroundColor(.gray) }
                Button("登录") {
                    busy = true; msg = ""
                    Task {
                        do {
                            try await PickupPlatformsIOS.shared.login(platform, phone: phone, code: code)
                            _ = await PickupPlatformsIOS.shared.syncAll()
                            DispatchQueue.main.async { busy = false; onDone(); mode.wrappedValue.dismiss() }
                        } catch let v as PickupVerificationRequiredIOS {
                            DispatchQueue.main.async { busy = false; verifyReq = PickupVerifySheetIOS(platform: v.platform, url: v.url, cookies: v.cookies); msg = "需要完成安全验证" }
                        } catch { DispatchQueue.main.async { msg = error.localizedDescription; busy = false } }
                    }
                }.disabled(busy || phone.count < 11 || code.isEmpty)
            }
            .navigationTitle("登录\(name)")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(leading: Button("取消") { mode.wrappedValue.dismiss() })
        }
        .sheet(isPresented: $showSfCaptcha) {
            SfCaptchaSheetView { payload in
                busy = true; msg = ""
                Task {
                    do {
                        try await PickupPlatformsIOS.shared.sendCode(platform, phone: phone, payload: payload)
                        DispatchQueue.main.async { msg = "验证码已发送"; busy = false }
                    } catch { DispatchQueue.main.async { msg = error.localizedDescription; busy = false } }
                }
            }
        }
        .sheet(item: $verifyReq) { req in
            PickupVerifySheetView(request: req) { cookies in
                busy = true
                Task {
                    do {
                        _ = try await PickupPlatformsIOS.shared.completeVerification(platform: req.platform, cookies: cookies)
                        _ = await PickupPlatformsIOS.shared.syncAll()
                        DispatchQueue.main.async { busy = false; onDone(); mode.wrappedValue.dismiss() }
                    } catch { DispatchQueue.main.async { busy = false; msg = error.localizedDescription } }
                }
            }
        }
    }
}

struct IdentityCodeViewIOS: View {
    @Environment(\.presentationMode) private var mode
    let type: String
    let content: String
    @State private var oldBrightness: CGFloat = 0.5
    var codeImage: UIImage? {
        var out: CIImage?
        if type == "BARCODE" {
            let f = CIFilter.code128BarcodeGenerator()
            f.message = Data(content.utf8)
            out = f.outputImage
        } else {
            let f = CIFilter.qrCodeGenerator()
            f.message = Data(content.utf8)
            out = f.outputImage
        }
        guard let img = out else { return nil }
        let scaled = img.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
        guard let cg = CIContext().createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
    var body: some View {
        VStack(spacing: 12) {
            Text("菜鸟身份码").font(.system(size: 17, weight: .bold))
            if let img = codeImage { Image(uiImage: img).resizable().scaledToFit().frame(maxHeight: 300) }
            Text(content).font(.system(size: 12)).foregroundColor(.gray)
            Text("屏幕亮度已调至最亮，请对准驿站扫码").font(.system(size: 11)).foregroundColor(.gray)
            Button("关闭") { mode.wrappedValue.dismiss() }
        }
        .padding(16)
        .onAppear { oldBrightness = UIScreen.main.brightness; UIScreen.main.brightness = 1.0 }
        .onDisappear { UIScreen.main.brightness = oldBrightness }
    }
}

struct TrackQueryViewIOS: View {
    @Environment(\.presentationMode) private var mode
    let onResult: (String) -> Void
    @State private var no = ""
    @State private var tail = ""
    @State private var result = ""
    @State private var busy = false
    var body: some View {
        NavigationView {
            Form {
                TextField("运单号", text: $no)
                TextField("收件手机后4位（顺丰可选）", text: $tail).keyboardType(.numberPad)
                Button("查询") {
                    busy = true
                    Task {
                        let r = await PickupPlatformsIOS.shared.track(no, phoneTail: tail)
                        DispatchQueue.main.async { result = r; busy = false; onResult(r) }
                    }
                }.disabled(busy || no.isEmpty)
                if !result.isEmpty { Text(result).font(.system(size: 12)) }
            }
            .navigationTitle("单号物流查询")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(leading: Button("关闭") { mode.wrappedValue.dismiss() })
        }
    }
}
