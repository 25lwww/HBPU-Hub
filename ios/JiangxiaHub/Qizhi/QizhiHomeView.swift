import SwiftUI
import Foundation

private func qzParseQrSn(_ raw: String) -> String? {
    let pattern = "(?i)(?<![0-9a-f])([0-9a-f]{12})(?![0-9a-f])"
    guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
    let range = NSRange(raw.startIndex..<raw.endIndex, in: raw)
    guard let m = regex.matches(in: raw, range: range).last,
          let r = Range(m.range(at: 1), in: raw) else { return nil }
    return String(raw[r]).uppercased()
}
import UIKit
import UserNotifications

struct QzFoundDevice: Identifiable {
    let id: UUID
    let name: String
    let rssi: Int
    /// BLE 广播里的制造商/服务数据（iOS 拿不到广播 MAC，从中提取候选 MAC）
    var adv: [UInt8] = []
}

private let qzCountdownChoices: [(String, Int)] = [("1分", 1), ("2分", 2), ("5分", 5), ("8分", 8), ("10分", 10)]

struct QizhiHomeView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.presentationMode) private var mode
    @Environment(\.colorScheme) private var scheme

    @State private var session: QzSession?
    @State private var phone = ""
    @State private var smsCode = ""
    @State private var smsSent = false
    @State private var loginBusy = false
    @State private var loginStatus = ""
    @State private var keepScreen = false
    @State private var countdownMinutes = 0
    @State private var selectedKind: QzWaterKind = .shower
    @State private var showScanner = false
    @State private var projectAccounts: [String: String] = [:]
    @State private var projectAccountGroups: [String: [String]] = [:]

    @StateObject private var shower = QzSectionModel(kind: .shower)
    @StateObject private var drinking = QzSectionModel(kind: .drinking)

    @State private var timer: Timer?
    @State private var reconcileTimer: Timer?

    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }
    private var models: [QzSectionModel] { [shower, drinking] }
    private func model(for kind: QzWaterKind) -> QzSectionModel { kind == .shower ? shower : drinking }
    private var currentModel: QzSectionModel { model(for: selectedKind) }
    private var allDevices: [QzWaterDevice] { shower.devices + drinking.devices }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("趣智校园").font(.system(size: 22, weight: .bold)).foregroundColor(palette.fg)
                Text("淋浴与饮水独立管理 · 智能蓝牙/云端水控").font(.system(size: 12)).foregroundColor(palette.secondary)

                if session != nil {
                    Button(action: { showScanner = true }) {
                        HStack(spacing: 8) {
                            Image(systemName: "qrcode.viewfinder").font(.system(size: 17, weight: .semibold))
                            Text("扫码识别饮水/淋浴设备").font(.system(size: 15, weight: .semibold))
                        }
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(qzSectionAccent(selectedKind))
                        .cornerRadius(14)
                    }.buttonStyle(PlainButtonStyle())
                }

                if session == nil {
                    loginCard
                } else {
                    accountCard
                    sectionTabs
                    sectionView(currentModel)
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 14)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("趣智校园")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { restoreState() }
        .sheet(isPresented: $showScanner) {
            QRScannerView { raw in
                showScanner = false
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { bindQr(raw) }
            }
        }
        .onDisappear {
            timer?.invalidate()
            reconcileTimer?.invalidate()
            UIApplication.shared.isIdleTimerDisabled = false
        }
    }

    // MARK: - 登录

    private var loginCard: some View {
        VStack(alignment: .leading, spacing: 9) {
            Text("手机号登录").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
            TextField("手机号", text: Binding(get: { phone }, set: { phone = String($0.filter { $0.isNumber }.prefix(11)); smsSent = false }))
                .keyboardType(.numberPad)
                .textFieldStyle(RoundedBorderTextFieldStyle())
                .disabled(loginBusy)
            HStack(spacing: 8) {
                TextField("短信验证码", text: Binding(get: { smsCode }, set: { smsCode = String($0.filter { $0.isNumber }.prefix(6)) }))
                    .keyboardType(.numberPad)
                    .textFieldStyle(RoundedBorderTextFieldStyle())
                    .disabled(loginBusy)
                Button(smsSent ? "已发送" : "获取验证码") { sendSms() }
                    .font(.system(size: 13))
                    .foregroundColor(palette.accent)
                    .disabled(loginBusy || phone.count != 11 || smsSent)
            }
            Button(loginBusy ? "处理中…" : "登录趣智校园") { login() }
                .font(.system(size: 15, weight: .medium))
                .foregroundColor(palette.accent)
                .disabled(loginBusy || !smsSent || smsCode.count != 6)
            Text("发码和登录均由你主动操作。会话令牌经 iOS Keychain 加密后保存在本机。")
                .font(.system(size: 11))
                .foregroundColor(palette.secondary)
            if !loginStatus.isEmpty {
                Text(loginStatus).font(.system(size: 12)).foregroundColor(palette.secondary)
            }
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    private var accountCard: some View {
        VStack(alignment: .leading, spacing: 9) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(displayName).font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
                    Text(maskPhone(phone)).font(.system(size: 12)).foregroundColor(palette.secondary)
                }
                Spacer()
                Button("退出") { logout() }.font(.system(size: 13)).foregroundColor(palette.accent)
            }
            Toggle(isOn: Binding(get: { keepScreen }, set: { v in
                keepScreen = v
                UserDefaults.standard.set(v, forKey: "qz.keepScreen")
                UIApplication.shared.isIdleTimerDisabled = v
            })) {
                Text("用水时屏幕常亮").font(.system(size: 13)).foregroundColor(palette.fg)
            }
            HStack(spacing: 6) {
                Text("超时关水").font(.system(size: 12)).foregroundColor(palette.secondary)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 5) {
                        ForEach(qzCountdownChoices.indices, id: \.self) { i in
                            let choice = qzCountdownChoices[i]
                            Button(choice.0) {
                                countdownMinutes = choice.1
                                UserDefaults.standard.set(choice.1, forKey: "qz.countdown")
                            }
                            .font(.system(size: 12))
                            .foregroundColor(countdownMinutes == choice.1 ? .white : palette.fg)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 5)
                            .background(countdownMinutes == choice.1 ? palette.accent : palette.line.opacity(0.55))
                            .cornerRadius(13)
                        }
                    }
                }
            }
            Text("淋浴与饮水各自保留设备、进行中订单和账单，切换板块互不影响。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    // MARK: - 板块切换

    private var sectionTabs: some View {
        HStack(spacing: 10) {
            sectionTab(.shower)
            sectionTab(.drinking)
        }
    }

    private func sectionTab(_ kind: QzWaterKind) -> some View {
        let selected = selectedKind == kind
        let accent = qzSectionAccent(kind)
        return Button(action: { selectedKind = kind }) {
            HStack(spacing: 7) {
                Text(kind.symbol).font(.system(size: 19))
                VStack(alignment: .leading, spacing: 1) {
                    Text(kind.title).font(.system(size: 15, weight: .bold))
                        .foregroundColor(selected ? .white : palette.fg)
                    Text(kind.subtitle).font(.system(size: 10))
                        .foregroundColor(selected ? .white.opacity(0.85) : palette.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(selected ? accent : palette.surface)
            .cornerRadius(20)
            .overlay(RoundedRectangle(cornerRadius: 20).stroke(selected ? Color.clear : palette.line.opacity(0.35), lineWidth: 1))
        }
        .buttonStyle(PlainButtonStyle())
    }

    // MARK: - 单个板块

    @ViewBuilder
    private func sectionView(_ model: QzSectionModel) -> some View {
        let accent = qzSectionAccent(model.kind)
        let foundList = visibleFound(model)
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 9) {
                HStack(spacing: 8) {
                    Text(model.kind.symbol).font(.system(size: 21))
                    VStack(alignment: .leading, spacing: 1) {
                        Text("\(model.kind.title)设备").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
                        Text(model.kind.subtitle).font(.system(size: 11)).foregroundColor(palette.secondary)
                    }
                }
                HStack(spacing: 10) {
                    Button(model.scanning ? "正在扫描…" : "扫描附近\(model.kind.title)设备") { scan(model) }
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(.white)
                        .padding(.horizontal, 12).padding(.vertical, 7)
                        .background(accent)
                        .cornerRadius(12)
                        .disabled(model.busy || model.scanning)
                    Button(model.wallet.isEmpty ? "读取余额" : "余额 ¥\(model.wallet)") { refreshWallet(model) }
                        .font(.system(size: 13))
                        .foregroundColor(accent)
                        .disabled(model.busy)
                }
                HStack(spacing: 12) {
                    Button("读取历史账单") { refreshBills(model) }.font(.system(size: 13)).foregroundColor(accent).disabled(model.busy)
                    Button("刷新常用") { restoreFavorites() }.font(.system(size: 13)).foregroundColor(accent).disabled(model.busy)
                    Button("清空") { clearPage(model) }.font(.system(size: 13)).foregroundColor(.red).disabled(model.busy)
                }
                if !model.status.isEmpty {
                    Text(model.status).font(.system(size: 12)).foregroundColor(palette.secondary)
                }
            }
            .padding(15)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(palette.surface)
            .cornerRadius(22)

            if !foundList.isEmpty { foundCard(model, list: foundList) }
            if !model.bills.isEmpty { billsCard(model, accent: accent) }
            ForEach(model.devices.filter { d in !foundList.contains(where: { $0.id.uuidString == d.peripheralId }) }, id: \.stableId) { device in
                deviceCard(device, model: model, accent: accent)
            }
        }
    }

    private func visibleFound(_ model: QzSectionModel) -> [QzFoundDevice] {
        model.found.filter { f in
            guard let known = allDevices.first(where: { $0.peripheralId == f.id.uuidString }) else { return true }
            return known.kind == model.kind
        }.sorted { $0.rssi > $1.rssi }
    }

    private func foundCard(_ model: QzSectionModel, list: [QzFoundDevice]) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("附近\(model.kind.title)设备").font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
            Text("信号 dBm 越接近 0 越强；识别后会自动归入淋浴或饮水板块。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
                .fixedSize(horizontal: false, vertical: true)
            ForEach(Array(list.enumerated()), id: \.element.id) { idx, f in
                let device = allDevices.first(where: { $0.peripheralId == f.id.uuidString })
                Button(action: {
                    if let device = device {
                        model.expandedFound = model.expandedFound == f.id.uuidString ? nil : f.id.uuidString
                        _ = device
                    } else {
                        inspectFound(f, model: model)
                    }
                }) {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(device?.displayName ?? "识别中…").font(.system(size: 13, weight: .semibold)).foregroundColor(palette.fg)
                            Text(device.map { "\($0.typeLabel) · 信号 \(f.rssi) dBm" } ?? "信号 \(f.rssi) dBm")
                                .font(.system(size: 11)).foregroundColor(palette.secondary)
                        }
                        Spacer()
                        if idx == 0 {
                            Text("（推荐）该设备信号最强，最可能是你要用的设备")
                                .font(.system(size: 10)).foregroundColor(palette.accent)
                                .multilineTextAlignment(.trailing)
                                .frame(maxWidth: 140)
                        }
                        if device?.favourite == true { Text("★").font(.system(size: 12)).foregroundColor(palette.accent) }
                        if model.busy && device == nil { Text("识别中…").font(.system(size: 12)).foregroundColor(palette.secondary) }
                    }
                    .padding(.vertical, 4)
                }
                .buttonStyle(PlainButtonStyle())
                if let device = device, model.expandedFound == f.id.uuidString {
                    deviceCard(device, model: model, accent: qzSectionAccent(model.kind))
                }
            }
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    private func billsCard(_ model: QzSectionModel, accent: Color) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Button("‹") { model.billMonth = HubDate.monthStart(HubDate.add(model.billMonth, days: -1)); refreshBills(model) }
                    .foregroundColor(accent)
                Text(monthTitle(model.billMonth)).font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg).frame(maxWidth: .infinity)
                Button("›") { model.billMonth = HubDate.monthStart(HubDate.add(model.billMonth, days: 32)); refreshBills(model) }
                    .foregroundColor(accent)
            }
            ForEach(model.bills.prefix(20).indices, id: \.self) { i in
                let b = model.bills[i]
                HStack {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(b.description.isEmpty ? "趣智消费" : b.description).font(.system(size: 12)).foregroundColor(palette.fg)
                        Text(b.date).font(.system(size: 10)).foregroundColor(palette.secondary)
                    }
                    Spacer()
                    Text("¥\(b.money)").font(.system(size: 12)).foregroundColor(palette.fg)
                }
                .padding(.vertical, 2)
            }
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    private func deviceCard(_ device: QzWaterDevice, model: QzSectionModel, accent: Color) -> some View {
        let inUse = isInUse(device, model)
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(device.isDrinkingWater ? "🚰" : "🚿").font(.system(size: 18))
                VStack(alignment: .leading, spacing: 2) {
                    Text(device.displayName).font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                    Text("\(device.typeLabel) · \(device.sn)").font(.system(size: 11)).foregroundColor(palette.secondary)
                }
                Spacer()
                Button(device.favourite ? "★ 常用" : "☆ 收藏") { toggleFavorite(device, model: model) }
                    .font(.system(size: 13)).foregroundColor(accent)
            }
            HStack {
                Text(device.isBle != false ? "通道：蓝牙直连" : "通道：云端")
                    .font(.system(size: 12)).foregroundColor(palette.secondary)
                Spacer()
                Button("切换通道") { toggleChannel(device, model: model) }
                    .font(.system(size: 13)).foregroundColor(accent)
            }
            if inUse {
                Text("\(device.statusText) · \(Int(model.elapsed) / 60)分\(Int(model.elapsed) % 60)秒")
                    .font(.system(size: 13)).foregroundColor(Color(hex: 0x10B981))
                Button(model.busy ? "正在复核…" : device.stopLabel) { stopUsage(device, model: model) }
                    .font(.system(size: 14, weight: .medium)).foregroundColor(.white)
                    .padding(.horizontal, 14).padding(.vertical, 7)
                    .background(accent).cornerRadius(12)
                    .disabled(model.busy)
            } else {
                Button(model.busy ? "处理中…" : device.startLabel) { startUsage(device, model: model) }
                    .font(.system(size: 14, weight: .medium)).foregroundColor(.white)
                    .padding(.horizontal, 14).padding(.vertical, 7)
                    .background(accent).cornerRadius(12)
                    .disabled(model.busy)
            }
            if device.isDrinkingWater, let temp = device.waterTemperature {
                Text("水温：\(temp)").font(.system(size: 11)).foregroundColor(accent)
            }
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    // MARK: - 会话/项目路由

    /// 后台可调用的项目上下文解析；缺少映射时向服务端刷新一次。
    private func ensureRequest(base: QzSession, projectId: String, accountId: String) -> QzSession? {
        if projectId.isEmpty || projectId == base.projectId { return base }
        if !accountId.isEmpty { return base.forProject(projectId, accountId: accountId) }
        let map = QizhiAPI.projectAccounts(base)
        if let acc = map[projectId], !acc.isEmpty {
            DispatchQueue.main.async {
                for (k, v) in map where self.projectAccounts[k] == nil { self.projectAccounts[k] = v }
            }
            return base.forProject(projectId, accountId: acc)
        }
        return nil
    }

    private func isInUse(_ device: QzWaterDevice, _ model: QzSectionModel) -> Bool {
        if !device.activeOrder.isEmpty { return true }
        guard let s = session else { return false }
        if let ble = QizhiStore.bleSession(s, scope: model.kind.rawValue), ble.sn == device.sn { return true }
        return false
    }

    private func sameDevice(_ a: QzWaterDevice, _ b: QzWaterDevice) -> Bool {
        if !a.sn.isEmpty && a.sn == b.sn { return true }
        if !a.mac.isEmpty && a.mac == b.mac { return true }
        if !a.peripheralId.isEmpty && a.peripheralId == b.peripheralId { return true }
        return false
    }

    private func upsert(_ device: QzWaterDevice) {
        let target = model(for: device.kind)
        for m in models where m !== target {
            if let idx = m.devices.firstIndex(where: { sameDevice($0, device) }) {
                let old = m.devices.remove(at: idx)
                if m.activeDevice.map({ sameDevice($0, old) }) == true {
                    m.activeDevice = nil
                    m.startedAt = 0
                    m.elapsed = 0
                }
            }
        }
        if let idx = target.devices.firstIndex(where: { sameDevice($0, device) }) {
            target.devices[idx] = device
        } else {
            target.devices.append(device)
        }
        if (!device.activeOrder.isEmpty || isInUse(device, target)) && device.owner {
            target.activeDevice = device
            if target.startedAt == 0 { target.startedAt = Date().timeIntervalSince1970 * 1000 }
        }
    }

    // MARK: - 状态恢复

    private func restoreState() {
        if let saved = QizhiAPI.savedSession() { session = saved }
        phone = session?.telephone ?? phone
        keepScreen = UserDefaults.standard.bool(forKey: "qz.keepScreen")
        let savedCountdown = UserDefaults.standard.integer(forKey: "qz.countdown")
        countdownMinutes = qzCountdownChoices.contains(where: { $0.1 == savedCountdown }) ? savedCountdown : 5
        UIApplication.shared.isIdleTimerDisabled = keepScreen
        if let base = session {
            loadLocalState(base)
            loadProjectAccounts(base)
            restoreFavorites()
        }
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
            for m in models {
                if let d = m.activeDevice, isInUse(d, m), m.startedAt > 0 {
                    m.elapsed = max(0, Date().timeIntervalSince1970 * 1000 - m.startedAt) / 1000
                }
            }
        }
        reconcilePending()
        reconcileTimer?.invalidate()
        reconcileTimer = Timer.scheduledTimer(withTimeInterval: 20, repeats: true) { _ in reconcilePending() }
    }

    private func loadProjectAccounts(_ base: QzSession) {
        DispatchQueue.global(qos: .userInitiated).async {
            let map = QizhiAPI.projectAccounts(base)
            let groups = QizhiAPI.projectAccountGroups(base)
            DispatchQueue.main.async {
                self.projectAccounts = map
                self.projectAccountGroups = groups
                if self.session?.loginCode == base.loginCode { self.restoreFavorites() }
            }
        }
    }

    private func monthTitle(_ d: Date) -> String {
        let c = HubDate.cal.dateComponents([.year, .month], from: d)
        return String(format: "%04d-%02d", c.year ?? 0, c.month ?? 0)
    }

    private func loadLocalState(_ base: QzSession) {
        for item in QizhiStore.favorites(base) {
            let d = QizhiStore.device(fromFavorite: item, session: base)
            let target = model(for: d.kind)
            if target.devices.contains(where: { sameDevice($0, d) }) { continue }
            target.devices.append(d)
        }
        for m in models {
            guard let order = QizhiStore.activeOrder(base, scope: m.kind.rawValue) else { continue }
            let fromOrder = QizhiStore.deviceFromOrder(base, order, defaultName: "\(m.kind.title)设备")
            let existing = allDevices.first(where: { sameDevice($0, fromOrder) })
            var merged = existing ?? fromOrder
            merged.activeOrder = fromOrder.activeOrder.isEmpty ? (order["order"] as? String ?? "") : fromOrder.activeOrder
            merged.owner = true
            merged.autoEndAt = (order["autoEnd"] as? Double) ?? fromOrder.autoEndAt
            if merged.projectId.isEmpty { merged.projectId = base.projectId }
            let started = (order["started"] as? Double) ?? Date().timeIntervalSince1970 * 1000
            let target = model(for: merged.kind)
            if let idx = target.devices.firstIndex(where: { sameDevice($0, merged) }) {
                target.devices[idx] = merged
            } else {
                target.devices.append(merged)
            }
            target.activeDevice = merged
            target.startedAt = started
        }
        QzWatcher.shared.start(session: base)
    }

    // MARK: - 登录

    private func sendSms() {
        loginBusy = true
        let p = phone
        QizhiAPI.run {
            do { return try QizhiAPI.sendSms(p).message } catch { return error.localizedDescription }
        } completion: { msg in
            loginBusy = false
            loginStatus = msg
            smsSent = true
        }
    }

    private func login() {
        loginBusy = true
        let p = phone, code = smsCode
        QizhiAPI.run { () -> (QzSession?, String) in
            do { return try QizhiAPI.loginSms(phone: p, code: code) } catch { return (nil, error.localizedDescription) }
        } completion: { pair in
            loginBusy = false
            guard let s = pair.0 else { loginStatus = pair.1; return }
            guard QizhiAPI.saveSession(s) else { loginStatus = "登录成功，但保存本机会话失败，请重试"; return }
            session = s
            loginStatus = pair.1
            loadLocalState(s)
            loadProjectAccounts(s)
            restoreFavorites()
        }
    }

    private func logout() {
        QizhiAPI.clearSession()
        QzWatcher.shared.stop()
        session = nil
        shower.devices = []; drinking.devices = []
        shower.found = []; drinking.found = []
        shower.bills = []; drinking.bills = []
        shower.activeDevice = nil; drinking.activeDevice = nil
        shower.wallet = ""; drinking.wallet = ""
        projectAccounts = [:] ; projectAccountGroups = [:]
        loginStatus = "已退出登录"
    }

    // MARK: - 余额/账单

    private func refreshWallet(_ model: QzSectionModel) {
        guard let base = session else { return }
        let device = model.activeDevice ?? model.devices.first(where: { !$0.projectId.isEmpty })
        if device == nil && model.kind == .drinking {
            model.status = "请先扫描并识别一台饮水设备"
            return
        }
        model.busy = true
        DispatchQueue.global(qos: .userInitiated).async {
            let maybeRequest: QzSession?
            if let device = device {
                maybeRequest = self.ensureRequest(base: base, projectId: device.projectId, accountId: device.accountId)
            } else {
                maybeRequest = base
            }
            guard let request = maybeRequest else {
                DispatchQueue.main.async { model.busy = false; model.status = "设备所属项目账户缺失，请刷新设备" }
                return
            }
            let r = QizhiAPI.wallet(request)
            DispatchQueue.main.async {
                model.busy = false
                model.wallet = QizhiAPI.str(r.data?["money"])
                model.status = r.message
            }
        }
    }

    private func refreshBills(_ model: QzSectionModel) {
        guard let base = session else { return }
        let device = model.activeDevice ?? model.devices.first(where: { !$0.projectId.isEmpty })
        if device == nil && model.kind == .drinking {
            model.status = "请先扫描并识别一台饮水设备"
            return
        }
        let month = monthTitle(model.billMonth)
        model.busy = true
        DispatchQueue.global(qos: .userInitiated).async {
            let maybeRequest: QzSession?
            if let device = device {
                maybeRequest = self.ensureRequest(base: base, projectId: device.projectId, accountId: device.accountId)
            } else {
                maybeRequest = base
            }
            guard let request = maybeRequest else {
                DispatchQueue.main.async { model.busy = false; model.status = "设备所属项目账户缺失，请刷新设备" }
                return
            }
            let type = request.projectId == base.projectId ? 2 : 0
            let pair = QizhiAPI.monthBills(request, month: month, billRequestType: type)
            DispatchQueue.main.async {
                model.busy = false
                model.bills = pair.1.filter { model.kind == .drinking ? $0.isDrinkingWater : !$0.isDrinkingWater }
                model.status = pair.0.ok ? "\(month) 账单 \(model.bills.count) 条" : pair.0.message
            }
        }
    }

    // MARK: - 扫描/识别

    private func scan(_ model: QzSectionModel) {
        guard !model.scanning else { return }
        model.scanning = true
        model.status = "正在扫描附近\(model.kind.title)设备…"
        model.found = []
        DispatchQueue.global(qos: .userInitiated).async {
            let ble = QzBLE()
            let list = ble.scan(timeout: 12) { _, _, _ in }
            ble.disconnect()
            DispatchQueue.main.async {
                model.scanning = false
                model.found = list.map { QzFoundDevice(id: $0.id, name: $0.name, rssi: $0.rssi, adv: $0.adv) }
                model.status = list.isEmpty ? "扫描结束，未发现趣智校园水控设备" : "扫描结束，发现 \(list.count) 台设备"
                if !model.found.isEmpty { hydrateFound(model) }
            }
        }
    }

    private func resolveDeviceInfo(session s: QzSession, candidates: [String]) -> (QzDeviceInfo?, String) {
        let lock = NSLock()
        var resolved: QzDeviceInfo?
        var ledger = ""
        let group = DispatchGroup()
        let sem = DispatchSemaphore(value: 4)
        let queue = DispatchQueue(label: "edu.hbpu.hub.qizhi.lookup", attributes: .concurrent)
        for cand in candidates {
            sem.wait()
            group.enter()
            queue.async {
                defer { sem.signal(); group.leave() }
                lock.lock(); let done = resolved != nil; lock.unlock()
                if done { return }
                let (api, info) = QizhiAPI.fullDeviceByMac(s, mac: cand)
                if api.ok, let info = info, !info.sn.isEmpty {
                    lock.lock()
                    if resolved == nil { resolved = info; ledger = cand }
                    lock.unlock()
                }
            }
        }
        group.wait()
        return (resolved, ledger)
    }

    private func hydrateBLEDevice(_ f: QzFoundDevice, session base: QzSession) -> (QzWaterDevice?, String) {
        var candidates: [String] = []; var seen = Set<String>()
        func addCandidate(_ raw: String) {
            guard let canon = MacFormat.normalize(raw) else { return }
            var variants = MacFormat.lookupVariants(canon)
            variants.append(canon); variants.append(canon.lowercased())
            for v in variants { let key = v.uppercased(); if seen.insert(key).inserted { candidates.append(v) } }
        }
        for c in QzBleFlow.asciiMacs(f.name) { addCandidate(c) }
        for c in QzBleFlow.macCandidates(from: f.adv) { addCandidate(c) }
        let ble = QzBLE()
        var connectNote = ""
        switch ble.connect(identifier: f.id) {
        case .failed(let reason): connectNote = "蓝牙连接失败：\(reason)"
        default:
            if let payload = ble.queryRaw() { for c in QzBleFlow.macCandidates(from: payload) { addCandidate(c) } }
            else if candidates.isEmpty { connectNote = "设备无应答（未读到状态帧）" }
            ble.disconnect()
        }
        guard !candidates.isEmpty else { return (nil, connectNote.isEmpty ? "未找到设备 MAC 候选" : connectNote) }
        let resolved = resolveDeviceInfoAcross(candidates, base: base)
        guard let info = resolved.0 else { return (nil, "设备信息查询失败（候选 MAC 未命中台账）") }
        let ledger = resolved.1
        let request: QzSession = resolved.2 ?? ensureRequest(base: base, projectId: info.projectId, accountId: "") ?? base
        let order = QizhiAPI.queryUsing(request, sn: info.sn)
        var keepOrder = ""
        if order.orderNo.isEmpty {
            let saved = ["shower", "drinking"].compactMap { QizhiStore.activeOrder(request, scope: $0) }
                .first { QizhiAPI.str($0["sn"]) == info.sn }
            if let saved = saved {
                let savedOrder = QizhiAPI.str(saved["order"])
                if !savedOrder.isEmpty && QizhiAPI.unsettledPreDeduct(request, sn: info.sn, order: savedOrder) != false {
                    keepOrder = savedOrder
                }
            }
        }
        QizhiStore.rememberPeripheral(peripheralId: f.id.uuidString, mac: ledger)
        let existing = QizhiStore.isFavorite(base, sn: info.sn, projectId: info.projectId)
        let device = QzWaterDevice(name: info.name, mac: ledger, sn: info.sn, id: info.id,
                                   projectId: info.projectId, smallTypeId: info.smallTypeId,
                                   bigTypeId: info.bigTypeId, isBle: info.isBle ?? true,
                                   favourite: existing,
                                   activeOrder: order.isOwner ? order.orderNo : keepOrder,
                                   owner: (!order.orderNo.isEmpty && order.isOwner) || !keepOrder.isEmpty,
                                   ledgerMac: ledger, peripheralId: f.id.uuidString,
                                   bigTypeName: info.bigTypeName, smallTypeName: info.smallTypeName,
                                   accountId: request.accountId, realMac: info.realMac)
        return (device, "")
    }

    private func upsertDevice(_ device: QzWaterDevice) {
        let target = model(for: device.kind)
        if let idx = target.devices.firstIndex(where: { ($0.sn == device.sn && !device.sn.isEmpty) || ($0.mac == device.mac && !device.mac.isEmpty) }) {
            target.devices[idx] = device
        } else {
            target.devices.append(device)
        }
    }

    private func resolveDeviceInfoAcross(_ candidates: [String], base: QzSession) -> (QzDeviceInfo?, String, QzSession?) {
        var groups = projectAccountGroups
        if groups.isEmpty {
            groups = QizhiAPI.projectAccountGroups(base)
            DispatchQueue.main.async { self.projectAccountGroups = groups }
        }
        var sessions = [base]
        for (pid, ids) in groups {
            for aid in ids where !aid.isEmpty {
                if pid == base.projectId && aid == base.accountId { continue }
                sessions.append(base.forProject(pid, accountId: aid))
            }
        }
        for s in sessions {
            let r = resolveDeviceInfo(session: s, candidates: candidates)
            if r.0 != nil { return (r.0, r.1, s) }
        }
        for g in [base.forProject("", accountId: ""), base.forProject("0", accountId: "0")] {
            let r = resolveDeviceInfo(session: g, candidates: candidates)
            if r.0 != nil { return (r.0, r.1, g) }
        }
        return (nil, "", nil)
    }

    private func hydrateQrDevice(_ sn: String, base: QzSession) -> QzWaterDevice? {
        let colon = stride(from: 0, to: sn.count, by: 2).map { i -> String in
            let a = sn.index(sn.startIndex, offsetBy: i)
            let b = sn.index(a, offsetBy: 2)
            return String(sn[a..<b])
        }.joined(separator: ":")
        let variants = Array(Set(MacFormat.lookupVariants(sn) + [sn.lowercased(), colon]))
        let resolved = resolveDeviceInfoAcross(variants, base: base)
        guard let info = resolved.0 else { return nil }
        let ledger = resolved.1
        let request: QzSession = resolved.2 ?? ensureRequest(base: base, projectId: info.projectId, accountId: "") ?? base
        let order = QizhiAPI.queryUsing(request, sn: info.sn)
        let activeOrder = (order.apiOk && order.isOwner) ? order.orderNo : ""
        var keepOrder = ""
        if order.orderNo.isEmpty {
            let saved = ["shower", "drinking"].compactMap { QizhiStore.activeOrder(request, scope: $0) }
                .first { QizhiAPI.str($0["sn"]) == info.sn }
            if let saved = saved {
                let savedOrder = QizhiAPI.str(saved["order"])
                if !savedOrder.isEmpty && QizhiAPI.unsettledPreDeduct(request, sn: info.sn, order: savedOrder) != false {
                    keepOrder = savedOrder
                }
            }
        }
        let existing = QizhiStore.isFavorite(base, sn: info.sn, projectId: info.projectId)
        return QzWaterDevice(name: info.name, mac: ledger, sn: info.sn, id: info.id,
                             projectId: info.projectId, smallTypeId: info.smallTypeId,
                             bigTypeId: info.bigTypeId, isBle: info.isBle ?? true,
                             favourite: existing,
                             activeOrder: activeOrder.isEmpty ? keepOrder : activeOrder,
                             owner: !activeOrder.isEmpty || !keepOrder.isEmpty,
                             ledgerMac: ledger, peripheralId: "",
                             bigTypeName: info.bigTypeName, smallTypeName: info.smallTypeName,
                             accountId: request.accountId, realMac: info.realMac)
    }

    private func bindQr(_ raw: String) {
        guard let base = session else { currentModel.status = "请先登录趣智校园"; return }
        guard let sn = qzParseQrSn(raw) else { currentModel.status = "未识别到趣智设备二维码"; return }
        let model = currentModel
        model.busy = true
        model.status = "正在识别二维码设备…"
        DispatchQueue.global(qos: .userInitiated).async {
            let device = self.hydrateQrDevice(sn, base: base)
            DispatchQueue.main.async {
                model.busy = false
                guard let device = device else {
                    model.status = "二维码设备查询失败，请确认已登录并属于当前项目"
                    return
                }
                self.upsertDevice(device)
                self.selectedKind = device.kind
                self.model(for: device.kind).status = "二维码识别成功：\(device.displayName)"
            }
        }
    }

    private func inspectFound(_ f: QzFoundDevice, model: QzSectionModel) {
        guard let base = session else { return }
        model.busy = true
        model.status = "正在核验设备与订单状态…"
        DispatchQueue.global(qos: .userInitiated).async {
            let (device, reason) = hydrateBLEDevice(f, session: base)
            DispatchQueue.main.async {
                model.busy = false
                guard let device = device else {
                    model.status = reason.isEmpty ? "未能核验设备信息/订单状态" : "未能核验设备信息/订单状态（\(reason)）"
                    return
                }
                self.upsert(device)
                model.expandedFound = f.id.uuidString
                model.status = device.activeOrder.isEmpty ? "设备已验证空闲，可以开始\(model.kind == .drinking ? "接水" : "用水")" : "已恢复本人进行中的订单"
            }
        }
    }

    private func hydrateFound(_ model: QzSectionModel) {
        guard let base = session else { return }
        let list = model.found
        DispatchQueue.global(qos: .userInitiated).async {
            var showerCount = 0, drinkCount = 0
            for f in list {
                let (device, _) = hydrateBLEDevice(f, session: base)
                guard let device = device else { continue }
                DispatchQueue.main.async { self.upsert(device) }
                if device.kind == .drinking { drinkCount += 1 } else { showerCount += 1 }
            }
            DispatchQueue.main.async {
                if showerCount + drinkCount > 0 {
                    model.status = "扫描识别完成：淋浴 \(showerCount) 台，饮水 \(drinkCount) 台"
                }
            }
        }
    }

    private func restoreFavorites() {
        guard let base = session else { return }
        for item in QizhiStore.favorites(base) {
            let raw = QizhiStore.device(fromFavorite: item, session: base)
            DispatchQueue.global(qos: .userInitiated).async {
                var resolved: QzDeviceInfo?
                var ledger = raw.mac
                for cand in MacFormat.lookupVariants(raw.mac) {
                    let (api, info) = QizhiAPI.fullDeviceByMac(base, mac: cand)
                    if api.ok, let info = info { resolved = info; ledger = cand; break }
                }
                guard let info = resolved else { return }
                let request = self.ensureRequest(base: base, projectId: info.projectId, accountId: raw.accountId)
                guard let request = request else { return }
                let order = QizhiAPI.queryUsing(request, sn: info.sn)
                if !order.apiOk || (!order.orderNo.isEmpty && !order.isOwner) { return }
                let device = QzWaterDevice(name: info.name, mac: ledger, sn: info.sn, id: info.id,
                                           projectId: info.projectId, smallTypeId: info.smallTypeId,
                                           bigTypeId: info.bigTypeId, isBle: info.isBle ?? raw.isBle,
                                           favourite: true, activeOrder: order.isOwner ? order.orderNo : "",
                                           owner: !order.orderNo.isEmpty && order.isOwner,
                                           ledgerMac: ledger, peripheralId: raw.peripheralId,
                                           bigTypeName: info.bigTypeName, smallTypeName: info.smallTypeName,
                                           accountId: request.accountId, realMac: info.realMac)
                DispatchQueue.main.async { self.upsert(device) }
            }
        }
    }

    // MARK: - 设备操作

    private func toggleFavorite(_ device: QzWaterDevice, model: QzSectionModel) {
        guard let base = session else { return }
        var d = device
        if d.favourite {
            QizhiStore.removeFavorite(base, d); d.favourite = false; model.status = "已移出常用设备"
        } else {
            QizhiStore.addFavorite(base, d); d.favourite = true; model.status = "已加入常用设备"
        }
        upsert(d)
    }

    private func toggleChannel(_ device: QzWaterDevice, model: QzSectionModel) {
        var d = device
        let currentlyBle = d.isBle != false
        d.isBle = !currentlyBle
        upsert(d)
        model.status = d.isBle == true ? "已切换为蓝牙直连" : "已切换为云端"
    }

    private func registerActiveOrder(_ device: QzWaterDevice, order: String, at: Double, ble: QzBleSession? = nil, model: QzSectionModel) {
        guard let base = session else { return }
        let end = countdownMinutes > 0 ? at + Double(countdownMinutes) * 60000 : 0
        var updated = device
        updated.activeOrder = order
        updated.owner = true
        updated.autoEndAt = end
        upsert(updated)
        model.activeDevice = updated
        model.startedAt = at
        QizhiStore.saveOrder(base, scope: model.kind.rawValue, device: updated, order: order, startedAt: at, autoEndAt: end)
        if let ble = ble { QizhiStore.saveBleSession(base, scope: model.kind.rawValue, session: ble, startedAt: at) }
        else { QizhiStore.clearBleSession(base, scope: model.kind.rawValue) }
        QzWatcher.shared.start(session: base)
        requestLocalNotificationPermission()
    }

    private func clearActiveOrder(_ device: QzWaterDevice, model: QzSectionModel) {
        guard let base = session else { return }
        model.activeDevice = nil
        model.startedAt = 0
        model.elapsed = 0
        var d = device
        d.activeOrder = ""
        d.owner = false
        d.autoEndAt = 0
        if let idx = model.devices.firstIndex(where: { sameDevice($0, device) }) { model.devices[idx] = d }
        QizhiStore.clearOrder(base, scope: model.kind.rawValue)
        QizhiStore.clearBleSession(base, scope: model.kind.rawValue)
        QzWatcher.shared.start(session: base)
    }

    private func requestLocalNotificationPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    private func startUsage(_ device: QzWaterDevice, model: QzSectionModel) {
        guard let base = session else { return }
        model.busy = true
        let scope = model.kind.rawValue
        DispatchQueue.global(qos: .userInitiated).async {
            guard let request = self.ensureRequest(base: base, projectId: device.projectId, accountId: device.accountId) else {
                DispatchQueue.main.async { model.busy = false; model.status = "设备所属项目账户缺失，请刷新设备" }
                return
            }
            if device.isBle != false {
                guard let pid = UUID(uuidString: device.peripheralId) else {
                    DispatchQueue.main.async { model.busy = false; model.status = "请先扫描附近设备并添加该设备（需要蓝牙绑定）" }
                    return
                }
                let result = QzBleFlow.open(baseSession: base, session: request, device: device, peripheralId: pid, scope: scope)
                DispatchQueue.main.async {
                    model.busy = false
                    switch result {
                    case .opened(let sess):
                        var orderNo = sess.orderNo
                        if orderNo.isEmpty {
                            let cur = QizhiAPI.queryUsing(request, sn: device.sn)
                            if cur.isOwner { orderNo = cur.orderNo }
                        }
                        self.registerActiveOrder(device, order: orderNo, at: Date().timeIntervalSince1970 * 1000, ble: sess, model: model)
                        model.status = "已通过蓝牙流程确认开阀"
                    case .notBleDevice:
                        model.status = "此设备不包含水控蓝牙服务"
                    case .unconfirmed(let m), .failed(let m):
                        model.status = m
                    }
                }
                return
            }
            let pre = QizhiAPI.currentOrder(request, sn: device.sn)
            let data = pre.data
            let occupiedOrder = QizhiAPI.str(data?["orderNo"])
            let inUse = pre.code == 307 || !occupiedOrder.isEmpty
            if !pre.ok && !inUse {
                DispatchQueue.main.async { model.busy = false; model.status = "无法确认设备空闲，未发送开水请求" }
                return
            }
            if inUse {
                DispatchQueue.main.async {
                    model.busy = false
                    let owner = QizhiAPI.flag(data?["isOwner"])
                    if owner && !occupiedOrder.isEmpty {
                        self.registerActiveOrder(device, order: occupiedOrder, at: Date().timeIntervalSince1970 * 1000, model: model)
                        model.status = "已恢复本人进行中的订单"
                    } else { model.status = "设备正由其他账户使用，未发送开水请求" }
                }
                return
            }
            let started = QizhiAPI.start(request, sn: device.sn)
            guard started.ok else {
                DispatchQueue.main.async { model.busy = false; model.status = "开水请求未确认：\(started.message)；请先核对设备状态，不会自动重发" }
                return
            }
            let deadline = Date().timeIntervalSince1970 + 12
            var confirmedOrder = ""
            for attempt in 0..<12 {
                if attempt > 0 && Date().timeIntervalSince1970 >= deadline { break }
                Thread.sleep(forTimeInterval: 0.7)
                let check = QizhiAPI.startResult(request, sn: device.sn)
                if check.ok, let d = check.data {
                    let no = QizhiAPI.str(d["orderNo"])
                    if !no.isEmpty, QizhiAPI.str(d["deviceSnCode"]) == device.sn { confirmedOrder = no; break }
                }
            }
            if confirmedOrder.isEmpty, Date().timeIntervalSince1970 < deadline {
                let q = QizhiAPI.queryUsing(request, sn: device.sn)
                if q.apiOk, q.isOwner, !q.orderNo.isEmpty { confirmedOrder = q.orderNo }
            }
            DispatchQueue.main.async {
                model.busy = false
                if confirmedOrder.isEmpty {
                    model.status = "开启结果未确认，请检查是否出水"
                } else {
                    self.registerActiveOrder(device, order: confirmedOrder, at: Date().timeIntervalSince1970 * 1000, model: model)
                    model.status = "已确认开始\(model.kind == .drinking ? "接水" : "用水")"
                }
            }
        }
    }

    private func stopUsage(_ device: QzWaterDevice, model: QzSectionModel) {
        guard let base = session else { return }
        model.busy = true
        let startSnapshot = model.startedAt
        let scope = model.kind.rawValue
        DispatchQueue.global(qos: .userInitiated).async {
            guard let request = self.ensureRequest(base: base, projectId: device.projectId, accountId: device.accountId) else {
                DispatchQueue.main.async { model.busy = false; model.status = "设备所属项目账户缺失，请刷新设备" }
                return
            }
            if let ble = QizhiStore.bleSession(base, scope: scope), ble.sn == device.sn {
                let bleRequest = self.ensureRequest(base: base, projectId: ble.projectId, accountId: ble.accountId) ?? request
                let res = QzBleFlow.close(baseSession: base, session: bleRequest, bleSession: ble, scope: scope)
                switch res {
                case .closed(let api):
                    DispatchQueue.main.async {
                        self.clearActiveOrder(device, model: model)
                        let money = QizhiAPI.str(api?.data?["upMoney"])
                        model.status = "\(model.kind.title)已结束并完成结算" + (money.isEmpty ? "" : " · 消费 ¥\(money)")
                        model.busy = false
                    }
                    return
                case .settledPending(let m):
                    DispatchQueue.main.async {
                        self.registerPending(orderNo: ble.orderNo, device: device, startedAtMs: startSnapshot, model: model)
                        self.clearActiveOrder(device, model: model)
                        model.status = m
                        model.busy = false
                    }
                    return
                case .pending(let m), .failed(let m):
                    DispatchQueue.main.async { model.status = m }
                }
                // 蓝牙未确认关闭时继续尝试云端关水
            }
            let pre = QizhiAPI.currentOrder(request, sn: device.sn)
            let order = QizhiAPI.str(pre.data?["orderNo"])
            let isOwner = (pre.data?["isOwner"] as? Bool) ?? false
            guard pre.ok, isOwner, order == device.activeOrder else {
                let old = device.activeOrder
                DispatchQueue.main.async {
                    if !old.isEmpty { self.registerPending(orderNo: old, device: device, startedAtMs: startSnapshot, model: model) }
                    self.clearActiveOrder(device, model: model)
                    model.busy = false
                    model.status = "订单状态冲突，已强制结束本地用水记录；如已扣费请稍后核对账单"
                }
                return
            }
            let close = QizhiAPI.stop(request, sn: device.sn, order: device.activeOrder)
            guard close.ok else {
                DispatchQueue.main.async { model.busy = false; model.status = "关水命令未确认：\(close.message)" }
                return
            }
            DispatchQueue.main.async { model.status = "关水请求已受理，正在检查设备订单状态" }
            for attempt in 1...6 {
                Thread.sleep(forTimeInterval: 1.5)
                let check = QizhiAPI.currentOrder(request, sn: device.sn)
                if check.ok, let data = check.data {
                    let current = QizhiAPI.str(data["orderNo"])
                    let stillOwner = (data["isOwner"] as? Bool) ?? false
                    if current.isEmpty || current != device.activeOrder {
                        let result = QizhiAPI.consumeResult(request, sn: device.sn, order: device.activeOrder)
                        DispatchQueue.main.async {
                            model.busy = false
                            let raw = (result.data?["consumeMoney"] as? NSNumber)?.doubleValue ?? -1
                            if raw > 0 {
                                self.clearActiveOrder(device, model: model)
                                model.status = String(format: "关水已确认，消费 ¥%.3f", raw / 1000.0)
                            } else {
                                self.registerPending(orderNo: device.activeOrder, device: device, startedAtMs: startSnapshot, model: model)
                                self.clearActiveOrder(device, model: model)
                                model.status = "关水已确认，金额稍后到账（账单有延迟）"
                            }
                        }
                        return
                    }
                    if !stillOwner {
                        let old = device.activeOrder
                        DispatchQueue.main.async {
                            if !old.isEmpty { self.registerPending(orderNo: old, device: device, startedAtMs: startSnapshot, model: model) }
                            self.clearActiveOrder(device, model: model)
                            model.busy = false
                            model.status = "订单状态变化，已强制结束本地用水记录，请稍后核对账单"
                        }
                        return
                    }
                }
                if attempt == 6 {
                    let old = device.activeOrder
                    DispatchQueue.main.async {
                        if !old.isEmpty { self.registerPending(orderNo: old, device: device, startedAtMs: startSnapshot, model: model) }
                        self.clearActiveOrder(device, model: model)
                        model.busy = false
                        model.status = "设备未确认空闲，已强制结束本地用水记录，请稍后核对账单"
                    }
                }
            }
        }
    }

    private func clearPage(_ model: QzSectionModel) {
        model.found = []
        model.bills = []
        model.expandedFound = nil
        model.devices.removeAll { !$0.favourite && $0.activeOrder.isEmpty }
        if let active = model.devices.first(where: { !$0.activeOrder.isEmpty || isInUse($0, model) }) {
            model.activeDevice = active
        } else {
            model.activeDevice = nil
            model.startedAt = 0
            model.elapsed = 0
        }
        model.wallet = ""
        model.status = ""
    }

    private var displayName: String {
        if let name = session?.userName, !name.isEmpty, name != "null" { return name }
        return "湖理学子"
    }

    private func maskPhone(_ p: String) -> String {
        guard p.count >= 7 else { return p }
        return p.prefix(3) + "****" + p.suffix(4)
    }

    private func registerPending(orderNo: String, device: QzWaterDevice, startedAtMs: Double, model: QzSectionModel) {
        guard let base = session, !orderNo.isEmpty else { return }
        let now = Date().timeIntervalSince1970 * 1000
        let elapsed = startedAtMs > 0 ? Int(max(0, (now - startedAtMs) / 1000)) : 0
        QizhiStore.addPendingSettlement(base, QzPendingSettlement(orderNo: orderNo, sn: device.sn, deviceName: device.name,
                                                                  startedAt: startedAtMs, createdAt: now, elapsedSec: elapsed,
                                                                  projectId: device.projectId, accountId: device.accountId,
                                                                  scope: model.kind.rawValue))
    }

    private func reconcilePending() {
        guard let base = session else { return }
        let list = QizhiStore.pendingSettlements(base)
        if list.isEmpty { return }
        DispatchQueue.global(qos: .utility).async {
            var resolved: (String, Double, String)?
            for item in list {
                let age = Date().timeIntervalSince1970 * 1000 - item.createdAt
                if age > 7 * 24 * 3600 * 1000 { QizhiStore.removePendingSettlement(base, orderNo: item.orderNo); continue }
                let project = item.projectId ?? ""
                let account = item.accountId ?? ""
                let request = self.ensureRequest(base: base, projectId: project, accountId: account) ?? base
                var amount: Double?
                let res = QizhiAPI.consumeResult(request, sn: item.sn, order: item.orderNo)
                let raw = (res.data?["consumeMoney"] as? NSNumber)?.doubleValue ?? -1
                if raw > 0 { amount = raw / 1000.0 }
                if amount == nil {
                    let date = Date(timeIntervalSince1970: item.createdAt / 1000)
                    let c = HubDate.cal.dateComponents([.year, .month], from: date)
                    let month = String(format: "%04d-%02d", c.year ?? 0, c.month ?? 0)
                    let type = request.projectId == base.projectId ? 2 : 0
                    let (_, bills) = QizhiAPI.monthBills(request, month: month, billRequestType: type)
                    let bill = bills.first { $0.orderId == item.orderNo || $0.orderNo == item.orderNo }
                    if let bill = bill, let m = Double(bill.money), m > 0 { amount = m }
                    else if bill != nil && age > 6 * 3600 * 1000 { amount = 0 }
                    else if bill == nil && raw == 0 && age > 10 * 60 * 1000 { amount = 0 }
                    else if bill == nil && raw < 0 && age > 24 * 3600 * 1000 { amount = 0 }
                }
                if let amount = amount {
                    QizhiStore.removePendingSettlement(base, orderNo: item.orderNo)
                    resolved = (item.deviceName, amount, item.scope ?? QzWaterKind.shower.rawValue)
                }
            }
            if let r = resolved {
                DispatchQueue.main.async {
                    let target = self.model(for: r.2 == QzWaterKind.drinking.rawValue ? .drinking : .shower)
                    target.status = r.1 > 0 ? String(format: "上一笔%@已结算：%@ 消费 ¥%.3f", target.kind.title, r.0, r.1) : "上一笔\(target.kind.title)已结束，无消费"
                }
            }
        }
    }
}

extension QizhiAPI {
    /// 在后台队列执行同步任务，结果回到主线程
    static func run<T>(_ work: @escaping () -> T, completion: @escaping (T) -> Void) {
        DispatchQueue.global(qos: .userInitiated).async {
            let value = work()
            DispatchQueue.main.async { completion(value) }
        }
    }
}
