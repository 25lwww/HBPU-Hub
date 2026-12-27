import SwiftUI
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
    @State private var busy = false
    @State private var scanning = false
    @State private var status = ""
    @State private var wallet = ""
    @State private var keepScreen = false
    @State private var countdownMinutes = 0
    @State private var bills: [QzBill] = []
    @State private var showBills = false
    @State private var billMonth = HubDate.monthStart(Date())
    @State private var found: [QzFoundDevice] = []
    @State private var devices: [QzWaterDevice] = []
    @State private var activeDevice: QzWaterDevice?
    @State private var startedAt: Double = 0
    @State private var elapsed: Double = 0
    @State private var timer: Timer?
    @State private var reconcileTimer: Timer?
    @State private var expandedFound: String?

    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("趣智校园").font(.system(size: 22, weight: .bold)).foregroundColor(palette.fg)
                Text("宿舍热水 · 智能蓝牙/云端水控").font(.system(size: 12)).foregroundColor(palette.secondary)

                if session == nil {
                    loginCard
                } else {
                    accountCard
                    if !found.isEmpty { foundCard }
                    if showBills { billsCard }
                    ForEach(devices.filter { d in !found.contains(where: { $0.id.uuidString == d.peripheralId }) }, id: \.mac) { device in deviceCard(device) }
                }

                if !status.isEmpty {
                    Text(status).font(.system(size: 12)).foregroundColor(palette.secondary).padding(.vertical, 4)
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 14)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("趣智校园")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { restoreState() }
        .onDisappear { timer?.invalidate(); reconcileTimer?.invalidate(); UIApplication.shared.isIdleTimerDisabled = false }
    }

    // MARK: 登录卡片

    private var loginCard: some View {
        VStack(alignment: .leading, spacing: 9) {
            Text("手机号登录").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
            TextField("手机号", text: Binding(get: { phone }, set: { phone = String($0.filter { $0.isNumber }.prefix(11)); smsSent = false }))
                .keyboardType(.numberPad)
                .textFieldStyle(RoundedBorderTextFieldStyle())
                .disabled(busy)
            HStack(spacing: 8) {
                TextField("短信验证码", text: Binding(get: { smsCode }, set: { smsCode = String($0.filter { $0.isNumber }.prefix(6)) }))
                    .keyboardType(.numberPad)
                    .textFieldStyle(RoundedBorderTextFieldStyle())
                    .disabled(busy)
                Button(smsSent ? "已发送" : "获取验证码") { sendSms() }
                    .font(.system(size: 13))
                    .foregroundColor(palette.accent)
                    .disabled(busy || phone.count != 11 || smsSent)
            }
            Button(busy ? "处理中…" : "登录趣智校园") { login() }
                .font(.system(size: 15, weight: .medium))
                .foregroundColor(palette.accent)
                .disabled(busy || !smsSent || smsCode.count != 6)
            Text("发码和登录均由你主动操作。会话令牌经 iOS Keychain 加密后保存在本机。")
                .font(.system(size: 11))
                .foregroundColor(palette.secondary)
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    // MARK: 账户卡片

    private var accountCard: some View {
        VStack(alignment: .leading, spacing: 9) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(displayName)
                        .font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
                    Text(maskPhone(phone)).font(.system(size: 12)).foregroundColor(palette.secondary)
                }
                Spacer()
                Button("退出") { logout() }
                    .font(.system(size: 13)).foregroundColor(palette.accent)
            }
            HStack(spacing: 10) {
                Button(scanning ? "正在扫描…" : "扫描附近热水器") { scan() }
                    .font(.system(size: 13))
                    .foregroundColor(palette.accent)
                    .padding(.horizontal, 12).padding(.vertical, 8)
                    .background(palette.accent.opacity(0.12)).cornerRadius(13)
                    .disabled(busy || scanning)
                Button(wallet.isEmpty ? "读取余额" : "余额 ¥\(wallet)") { refreshWallet() }
                    .font(.system(size: 13))
                    .foregroundColor(palette.accent)
                    .disabled(busy)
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
            HStack(spacing: 12) {
                Button("查看历史账单") { refreshBills() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                Button("刷新常用") { restoreFavorites() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                Button("清空") { clearPage() }.font(.system(size: 13)).foregroundColor(.red).disabled(busy)
            }
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    private var foundCard: some View {
        let sorted = found.sorted { $0.rssi > $1.rssi }
        return VStack(alignment: .leading, spacing: 6) {
            Text("附近设备").font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
            Text("提示：信号 dBm 数值越接近 0 信号越强，说明设备距离你的手机越近（例如 -50 dBm 比 -80 dBm 更强）。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
                .fixedSize(horizontal: false, vertical: true)
            ForEach(Array(sorted.enumerated()), id: \.element.id) { idx, f in
                if let dev = devices.first(where: { $0.peripheralId == f.id.uuidString }) {
                    Button(action: { expandedFound = expandedFound == f.id.uuidString ? nil : f.id.uuidString }) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(dev.name).font(.system(size: 13, weight: .semibold)).foregroundColor(palette.fg)
                                Text("信号 \(f.rssi) dBm").font(.system(size: 11)).foregroundColor(palette.secondary)
                            }
                            Spacer()
                            if idx == 0 {
                                Text("（推荐）该设备信号最强，最有可能是你要用的设备")
                                    .font(.system(size: 10)).foregroundColor(palette.accent)
                                    .multilineTextAlignment(.trailing)
                                    .frame(maxWidth: 140)
                            }
                            if dev.favourite { Text("★").font(.system(size: 12)).foregroundColor(palette.accent) }
                        }
                        .padding(.vertical, 4)
                    }
                    .buttonStyle(PlainButtonStyle())
                    if expandedFound == f.id.uuidString {
                        deviceCard(dev)
                    }
                } else {
                    Button(action: { inspectFound(f) }) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("热水器").font(.system(size: 13, weight: .semibold)).foregroundColor(palette.fg)
                                Text("信号 \(f.rssi) dBm").font(.system(size: 11)).foregroundColor(palette.secondary)
                            }
                            Spacer()
                            if idx == 0 {
                                Text("（推荐）该设备信号最强，最有可能是你要用的设备")
                                    .font(.system(size: 10)).foregroundColor(palette.accent)
                                    .multilineTextAlignment(.trailing)
                                    .frame(maxWidth: 140)
                            }
                            if busy { Text("识别中…").font(.system(size: 12)).foregroundColor(palette.secondary) }
                        }
                        .padding(.vertical, 4)
                    }
                    .buttonStyle(PlainButtonStyle())
                }
            }
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    private var billsCard: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Button("‹") { billMonth = HubDate.monthStart(HubDate.add(billMonth, days: -1)); refreshBills() }
                    .foregroundColor(palette.accent)
                Text(monthTitle(billMonth)).font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg).frame(maxWidth: .infinity)
                Button("›") { billMonth = HubDate.monthStart(HubDate.add(billMonth, days: 32)); refreshBills() }
                    .foregroundColor(palette.accent)
            }
            if bills.isEmpty {
                Text("该月无消费账单").font(.system(size: 12)).foregroundColor(palette.secondary).frame(maxWidth: .infinity).padding(.vertical, 10)
            }
            ForEach(bills.prefix(20).indices, id: \.self) { i in
                let b = bills[i]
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

    /// 是否处于“用水中”：有订单号，或本机存在与该设备匹配的蓝牙会话（个别设备费率响应不带订单号）
    private func isInUse(_ device: QzWaterDevice) -> Bool {
        if !device.activeOrder.isEmpty { return true }
        if let s = session, let ble = QizhiStore.bleSession(s), ble.sn == device.sn { return true }
        return false
    }

    private func deviceCard(_ device: QzWaterDevice) -> some View {
        // 蓝牙开阀成功后会话已落盘；即便服务端暂未返回订单号，也视为“用水中”，显示结束用水
        let inUse = isInUse(device)
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(device.name).font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                    Text(device.sn).font(.system(size: 11)).foregroundColor(palette.secondary)
                }
                Spacer()
                Button(device.favourite ? "★ 常用" : "☆ 收藏") { toggleFavorite(device) }
                    .font(.system(size: 13)).foregroundColor(palette.accent)
            }
            HStack {
                Text(device.isBle != false ? "通道：蓝牙直连" : "通道：云端")
                    .font(.system(size: 12)).foregroundColor(palette.secondary)
                Spacer()
                Button("切换通道") { toggleChannel(device) }
                    .font(.system(size: 13)).foregroundColor(palette.accent)
            }
            if inUse {
                Text("用水中 · \(Int(elapsed) / 60)分\(Int(elapsed) % 60)秒")
                    .font(.system(size: 13)).foregroundColor(Color(hex: 0x4C9875))
                Button(busy ? "正在复核…" : "结束用水") { stopUsage(device) }
                    .font(.system(size: 14, weight: .medium)).foregroundColor(palette.accent)
                    .padding(.horizontal, 12).padding(.vertical, 8)
                    .background(palette.accent.opacity(0.12)).cornerRadius(13)
                    .disabled(busy)
            } else {
                Button(busy ? "处理中…" : "开始用水") { startUsage(device) }
                    .font(.system(size: 14, weight: .medium)).foregroundColor(palette.accent)
                    .padding(.horizontal, 12).padding(.vertical, 8)
                    .background(palette.accent.opacity(0.12)).cornerRadius(13)
                    .disabled(busy)
            }
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
    }

    // MARK: - 状态

    private func restoreState() {
        if let saved = QizhiAPI.savedSession() { session = saved }
        phone = session?.telephone ?? phone
        keepScreen = UserDefaults.standard.bool(forKey: "qz.keepScreen")
        let savedCountdown = UserDefaults.standard.integer(forKey: "qz.countdown")
        countdownMinutes = qzCountdownChoices.contains(where: { $0.1 == savedCountdown }) ? savedCountdown : 5
        UIApplication.shared.isIdleTimerDisabled = keepScreen
        if session != nil {
            loadLocalState()
            restoreFavorites()
            refreshWallet()
        }
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
            guard let device = activeDevice, isInUse(device), startedAt > 0 else { return }
            elapsed = max(0, Date().timeIntervalSince1970 - startedAt / 1000)
        }
        reconcilePending()
        reconcileTimer?.invalidate()
        reconcileTimer = Timer.scheduledTimer(withTimeInterval: 20, repeats: true) { _ in reconcilePending() }
    }

    private func monthTitle(_ d: Date) -> String {
        let c = HubDate.cal.dateComponents([.year, .month], from: d)
        return String(format: "%04d-%02d", c.year ?? 0, c.month ?? 0)
    }

    // MARK: - 登录

    private func sendSms() {
        busy = true
        let p = phone
        QizhiAPI.run { () -> String in
            do {
                let r = try QizhiAPI.sendSms(p)
                return r.ok ? r.message : (r.message.isEmpty ? "验证码发送失败" : r.message)
            } catch {
                return error.localizedDescription
            }
        } completion: { msg in
            busy = false
            status = msg
            smsSent = true
        }
    }

    private func login() {
        busy = true
        let p = phone, code = smsCode
        QizhiAPI.run { () -> (QzSession?, String) in
            do { return try QizhiAPI.loginSms(phone: p, code: code) } catch { return (nil, error.localizedDescription) }
        } completion: { pair in
            busy = false
            guard let s = pair.0 else { status = pair.1; return }
            if !QizhiAPI.saveSession(s) {
                status = "登录成功，但保存本机会话失败，请重试"
                return
            }
            session = s
            status = pair.1
            // 等本轮状态刷新后再读取 session（避免同一轮内读到旧值）
            DispatchQueue.main.async {
                refreshWallet()
                loadLocalState()
                restoreFavorites()
            }
        }
    }

    private func logout() {
        QizhiAPI.clearSession()
        session = nil
        devices = []
        activeDevice = nil
        startedAt = 0
        wallet = ""
        status = "已退出登录"
    }

    // MARK: - 余额 / 账单

    private func refreshWallet() {
        guard let s = session else { return }
        busy = true
        QizhiAPI.run { QizhiAPI.wallet(s) } completion: { r in
            busy = false
            wallet = QizhiAPI.str(r.data?["money"])
            status = r.message
        }
    }

    private func refreshBills() {
        showBills = true
        guard let s = session else { return }
        let month = monthTitle(billMonth)
        busy = true
        QizhiAPI.run { QizhiAPI.monthBills(s, month: month) } completion: { pair in
            busy = false
            bills = pair.1
            status = pair.0.ok ? "\(month) 账单 \(pair.1.count) 条" : pair.0.message
        }
    }

    // MARK: - 设备

    private func scan() {
        guard !scanning else { return }
        scanning = true
        status = "正在扫描附近热水器…"
        found = []
        DispatchQueue.global(qos: .userInitiated).async {
            let ble = QzBLE()
            let list = ble.scan(timeout: 12) { _, _, _ in }
            ble.disconnect()
            DispatchQueue.main.async {
                scanning = false
                found = list.map { QzFoundDevice(id: $0.id, name: $0.name, rssi: $0.rssi, adv: $0.adv) }
                status = list.isEmpty ? "扫描结束，未发现趣智校园热水器" : "扫描结束，发现 \(list.count) 台设备"
                if !found.isEmpty { hydrateFound() }
            }
        }
    }

    private func hydrateDevice(_ f: QzFoundDevice, session s: QzSession) -> (QzWaterDevice?, String) {
        var candidates: [String] = []
        var seen = Set<String>()
        func addCandidate(_ raw: String) {
            guard let canon = MacFormat.normalize(raw) else { return }
            var variants = MacFormat.lookupVariants(canon)
            variants.append(canon)
            variants.append(canon.lowercased())
            for v in variants {
                let key = v.uppercased()
                if seen.insert(key).inserted { candidates.append(v) }
            }
        }
        // 设备名 / 广播数据里的 MAC 候选（例如 KLCXKJ-Water,W,<MAC> 或 AA:BB:.. 形式）
        for c in QzBleFlow.asciiMacs(f.name) { addCandidate(c) }
        for c in QzBleFlow.macCandidates(from: f.adv) { addCandidate(c) }

        // 连接设备读取状态帧，帧里可能自报 MAC（官方 iOS 客户端走的路）
        let ble = QzBLE()
        let conn = ble.connect(identifier: f.id)
        var connectNote = ""
        switch conn {
        case .failed(let reason):
            connectNote = "蓝牙连接失败：\(reason)"
        default:
            if let payload = ble.queryRaw() {
                for c in QzBleFlow.macCandidates(from: payload) { addCandidate(c) }
            } else if candidates.isEmpty {
                connectNote = "设备无应答（未读到状态帧）"
            }
            ble.disconnect()
        }
        guard !candidates.isEmpty else {
            return (nil, connectNote.isEmpty ? "未找到设备 MAC 候选" : connectNote)
        }

        let resolved = resolveDeviceInfo(session: s, candidates: candidates)
        guard let info = resolved.0 else {
            return (nil, "设备信息查询失败（候选 MAC 未命中台账）")
        }
        let ledger = resolved.1
        QizhiStore.rememberPeripheral(peripheralId: f.id.uuidString, mac: ledger)
        let existing = QizhiStore.favorites(s).first { QizhiAPI.str($0["snCode"]) == info.sn }
        let order = QizhiAPI.queryUsing(s, sn: info.sn)
        if !order.apiOk { return (nil, "订单状态查询失败") }
        if !order.orderNo.isEmpty && !order.isOwner { return (nil, "设备正由其他账户使用") }
        let device = QzWaterDevice(name: info.name, mac: ledger, sn: info.sn, id: info.id,
                                   projectId: info.projectId, smallTypeId: info.smallTypeId,
                                   bigTypeId: info.bigTypeId, isBle: info.isBle ?? true,
                                   favourite: existing != nil,
                                   activeOrder: order.isOwner ? order.orderNo : "",
                                   owner: !order.orderNo.isEmpty && order.isOwner,
                                   ledgerMac: ledger, peripheralId: f.id.uuidString)
        if !order.orderNo.isEmpty && order.isOwner {
            QizhiStore.rememberPeripheral(peripheralId: f.id.uuidString, mac: ledger)
        }
        return (device, "")
    }

    /// 并发（最多 4 路）用候选 MAC 查设备信息，命中即停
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

    private func inspectFound(_ f: QzFoundDevice) {
        guard let s = session else { return }
        busy = true
        status = "正在核验设备与订单状态…"
        DispatchQueue.global(qos: .userInitiated).async {
            let (device, reason) = hydrateDevice(f, session: s)
            DispatchQueue.main.async {
                busy = false
                guard let device = device else {
                    status = reason.isEmpty ? "未能核验设备信息/订单状态，暂不加入可控设备" : "未能核验设备信息/订单状态，暂不加入可控设备（\(reason)）"
                    return
                }
                if !devices.contains(where: { $0.mac == device.mac }) { devices.append(device) }
                expandedFound = f.id.uuidString
                if !device.activeOrder.isEmpty {
                    if let idx = devices.firstIndex(where: { $0.mac == device.mac }) { devices[idx] = device }
                    registerActiveOrder(device, order: device.activeOrder, at: Date().timeIntervalSince1970 * 1000, ble: QizhiStore.bleSession(s))
                    status = "已恢复本人进行中的订单"
                } else {
                    status = "设备已验证空闲，可以开始使用"
                }
            }
        }
    }

    /// 扫描结束后自动识别附近设备，让列表直接显示设备名称
    private func hydrateFound() {
        guard let s = session else { return }
        let list = found
        let known = Set(devices.compactMap { $0.peripheralId.isEmpty ? nil : $0.peripheralId })
        DispatchQueue.global(qos: .userInitiated).async {
            for f in list {
                if known.contains(f.id.uuidString) { continue }
                if let device = hydrateDevice(f, session: s).0 {
                    DispatchQueue.main.async {
                        if !devices.contains(where: { $0.mac == device.mac }) { devices.append(device) }
                    }
                }
            }
        }
    }

    /// 清空页面信息流：账单、附近设备、已查询但未收藏的设备；星标设备与进行中的订单保留
    private func clearPage() {
        found = []
        bills = []
        showBills = false
        billMonth = HubDate.monthStart(Date())
        expandedFound = nil
        devices.removeAll { !$0.favourite && $0.activeOrder.isEmpty }
        if let active = devices.first(where: { !$0.activeOrder.isEmpty && $0.owner }) {
            activeDevice = active
        } else {
            activeDevice = nil
            startedAt = 0
            elapsed = 0
        }
        wallet = ""
        status = ""
    }

    private func setDevice(_ d: QzWaterDevice) {
        if let idx = devices.firstIndex(where: { $0.mac == d.mac }) { devices[idx] = d }
        else { devices.append(d) }
        if !d.activeOrder.isEmpty && d.owner {
            activeDevice = d
            if startedAt == 0 { startedAt = Date().timeIntervalSince1970 * 1000 }
        }
    }

    private func loadLocalState() {
        guard let s = session else { return }
        for item in QizhiStore.favorites(s) {
            let d = QizhiStore.device(fromFavorite: item, session: s)
            if !d.mac.isEmpty && !devices.contains(where: { $0.mac == d.mac }) { devices.append(d) }
        }
        if let saved = QizhiStore.activeOrder(s) {
            let sn = (saved["sn"] as? String) ?? ""
            if let row = devices.first(where: { $0.sn == sn }) {
                var order = row
                order.activeOrder = (saved["order"] as? String) ?? ""
                order.owner = true
                order.autoEndAt = (saved["autoEnd"] as? Double) ?? 0
                setDevice(order)
                startedAt = (saved["started"] as? Double) ?? Date().timeIntervalSince1970 * 1000
                QzWatcher.shared.start(session: s)
            }
        }
    }

    private func restoreFavorites() {
        guard let s = session else { return }
        for item in QizhiStore.favorites(s) {
            let raw = QizhiStore.device(fromFavorite: item, session: s)
            if raw.mac.isEmpty || devices.contains(where: { $0.mac == raw.mac }) { continue }
            var device = raw
            var resolved: QzDeviceInfo?
            var ledger = device.mac
            for cand in MacFormat.lookupVariants(device.mac) {
                let (api, info) = QizhiAPI.fullDeviceByMac(s, mac: cand)
                if api.ok, let info = info { resolved = info; ledger = cand; break }
            }
            if let info = resolved {
                device = QzWaterDevice(name: info.name, mac: ledger, sn: info.sn, id: info.id,
                                       projectId: info.projectId, smallTypeId: info.smallTypeId,
                                       bigTypeId: info.bigTypeId, isBle: info.isBle ?? true,
                                       favourite: true, ledgerMac: ledger, peripheralId: device.peripheralId)
                let order = QizhiAPI.queryUsing(s, sn: device.sn)
                if order.apiOk && (order.orderNo.isEmpty || order.isOwner) {
                    device.activeOrder = order.isOwner ? order.orderNo : ""
                    device.owner = !order.orderNo.isEmpty && order.isOwner
                }
            }
            let present = devices.contains(where: { $0.mac == device.mac })
            if !present { devices.append(device) }
        }
    }

    private func toggleFavorite(_ device: QzWaterDevice) {
        guard let s = session else { return }
        var d = device
        if d.favourite {
            QizhiStore.removeFavorite(s, d)
            d.favourite = false
            status = "已移出常用设备"
        } else {
            QizhiStore.addFavorite(s, d)
            d.favourite = true
            status = "已加入常用设备"
        }
        if let idx = devices.firstIndex(where: { $0.mac == device.mac }) { devices[idx] = d }
    }

    private func toggleChannel(_ device: QzWaterDevice) {
        var d = device
        let currentlyBle = d.isBle != false
        if currentlyBle && d.smallTypeId == 1 {
            status = "该设备仅支持蓝牙直连，不能切换到云端"
            return
        }
        d.isBle = !currentlyBle
        if let idx = devices.firstIndex(where: { $0.mac == device.mac }) { devices[idx] = d }
        status = d.isBle == true ? "已切换为蓝牙直连" : "已切换为云端"
    }

    private func registerActiveOrder(_ device: QzWaterDevice, order: String, at: Double, ble: QzBleSession? = nil) {
        guard let s = session else { return }
        let end = countdownMinutes > 0 ? at + Double(countdownMinutes) * 60000 : 0
        var updated = device
        updated.activeOrder = order
        updated.owner = true
        updated.autoEndAt = end
        setDevice(updated)
        startedAt = at
        activeDevice = updated
        QizhiStore.saveOrder(s, device: updated, order: order, startedAt: at, autoEndAt: end)
        if let ble = ble { QizhiStore.saveBleSession(s, session: ble, startedAt: at) } else { QizhiStore.clearBleSession(s) }
        QzWatcher.shared.start(session: s)
        requestLocalNotificationPermission()
    }

    private func clearActiveOrder(_ device: QzWaterDevice) {
        guard let s = session else { return }
        activeDevice = nil
        startedAt = 0
        elapsed = 0
        var d = device
        d.activeOrder = ""
        d.owner = false
        d.autoEndAt = 0
        if let idx = devices.firstIndex(where: { $0.mac == device.mac }) { devices[idx] = d }
        QizhiStore.clearOrder(s)
        QizhiStore.clearBleSession(s)
        QzWatcher.shared.stop()
    }

    private func requestLocalNotificationPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    // MARK: - 用水

    private func startUsage(_ device: QzWaterDevice) {
        guard let s = session else { return }
        busy = true
        DispatchQueue.global(qos: .userInitiated).async {
            if device.isBle != false {
                guard let pid = UUID(uuidString: device.peripheralId) else {
                    DispatchQueue.main.async { busy = false; status = "请先扫描附近热水器并添加该设备（需要蓝牙绑定）" }
                    return
                }
                let result = QzBleFlow.open(session: s, device: device, peripheralId: pid)
                DispatchQueue.main.async {
                    busy = false
                    switch result {
                    case .opened(let sess):
                        var orderNo = sess.orderNo
                        if orderNo.isEmpty {
                            // 个别设备费率响应不带订单号：开阀成功后向服务端查一次当前订单
                            let cur = QizhiAPI.queryUsing(s, sn: device.sn)
                            if cur.isOwner { orderNo = cur.orderNo }
                        }
                        registerActiveOrder(device, order: orderNo, at: Date().timeIntervalSince1970 * 1000, ble: sess)
                        status = "已通过蓝牙流程确认开阀"
                    case .notBleDevice:
                        status = "此设备不包含水控蓝牙服务"
                    case .unconfirmed(let m), .failed(let m):
                        status = m
                    }
                }
                return
            }
            // 云端通道：对齐 LinYu 的判定——success && data == nil 视为空闲可开；
            // errorCode 307 或有 orderNo 视为占用；其余失败才是无法确认。
            if device.smallTypeId == 1 {
                DispatchQueue.main.async { busy = false; status = "该设备仅支持蓝牙直连，请切换回蓝牙通道后再开始" }
                return
            }
            let pre = QizhiAPI.currentOrder(s, sn: device.sn)
            let data = pre.data
            let occupiedOrder = QizhiAPI.str(data?["orderNo"])
            let inUse = pre.code == 307 || !occupiedOrder.isEmpty
            if !pre.ok && !inUse {
                DispatchQueue.main.async { busy = false; status = "无法确认设备空闲，未发送开水请求" }
                return
            }
            if inUse {
                DispatchQueue.main.async {
                    busy = false
                    let owner = QizhiAPI.flag(data?["isOwner"])
                    if owner && !occupiedOrder.isEmpty {
                        registerActiveOrder(device, order: occupiedOrder, at: Date().timeIntervalSince1970 * 1000)
                        status = "已恢复本人进行中的订单"
                    } else { status = "设备正由其他账户使用，未发送开水请求" }
                }
                return
            }
            let started = QizhiAPI.start(s, sn: device.sn)
            guard started.ok else {
                DispatchQueue.main.async { busy = false; status = "开水请求未确认：\(started.message)；请先核对设备状态，不会自动重发" }
                return
            }
            var confirmedOrder = ""
            for _ in 0..<8 {
                Thread.sleep(forTimeInterval: 0.9)
                let check = QizhiAPI.startResult(s, sn: device.sn)
                if check.ok, let d = check.data {
                    let no = QizhiAPI.str(d["orderNo"])
                    if !no.isEmpty, QizhiAPI.str(d["deviceSnCode"]) == device.sn {
                        confirmedOrder = no
                        break
                    }
                }
            }
            DispatchQueue.main.async {
                busy = false
                if confirmedOrder.isEmpty {
                    status = "开水结果尚未确认，未重复提交请求；请手动刷新订单状态"
                } else {
                    registerActiveOrder(device, order: confirmedOrder, at: Date().timeIntervalSince1970 * 1000)
                    status = "已确认开始用水"
                }
            }
        }
    }

    private func stopUsage(_ device: QzWaterDevice) {
        guard let s = session else { return }
        busy = true
        let startSnapshot = startedAt
        DispatchQueue.global(qos: .userInitiated).async {
            if let ble = QizhiStore.bleSession(s), ble.sn == device.sn {
                let res = QzBleFlow.close(session: s, bleSession: ble)
                switch res {
                case .closed(let api):
                    DispatchQueue.main.async {
                        clearActiveOrder(device)
                        let money = QizhiAPI.str(api?.data?["upMoney"])
                        status = "蓝牙用水已结束并完成结算" + (money.isEmpty ? "" : " · 消费 ¥\(money)")
                        busy = false
                    }
                    return
                case .settledPending(let m):
                    DispatchQueue.main.async {
                        registerPending(orderNo: ble.orderNo, device: device, startedAtMs: startSnapshot)
                        clearActiveOrder(device)
                        status = m
                        busy = false
                    }
                    return
                case .pending(let m), .failed(let m):
                    DispatchQueue.main.async { status = m }
                }
                // 蓝牙未确认关闭时继续尝试云端关水
            }
            let pre = QizhiAPI.currentOrder(s, sn: device.sn)
            let order = QizhiAPI.str(pre.data?["orderNo"])
            let isOwner = (pre.data?["isOwner"] as? Bool) ?? false
            guard pre.ok, isOwner, order == device.activeOrder else {
                let old = device.activeOrder
                DispatchQueue.main.async {
                    if !old.isEmpty { registerPending(orderNo: old, device: device, startedAtMs: startSnapshot) }
                    clearActiveOrder(device)
                    busy = false
                    status = "订单状态冲突，已强制结束本地用水记录；如已扣费请稍后核对账单"
                }
                return
            }
            let close = QizhiAPI.stop(s, sn: device.sn, order: device.activeOrder)
            guard close.ok else {
                DispatchQueue.main.async { busy = false; status = "关水命令未确认：\(close.message)" }
                return
            }
            DispatchQueue.main.async { status = "关水请求已受理，正在检查设备订单状态" }
            for attempt in 1...6 {
                Thread.sleep(forTimeInterval: 1.5)
                let check = QizhiAPI.currentOrder(s, sn: device.sn)
                if check.ok, let data = check.data {
                    let current = QizhiAPI.str(data["orderNo"])
                    let stillOwner = (data["isOwner"] as? Bool) ?? false
                    if current.isEmpty || current != device.activeOrder {
                        let result = QizhiAPI.consumeResult(s, sn: device.sn, order: device.activeOrder)
                        DispatchQueue.main.async {
                            busy = false
                            let raw = (result.data?["consumeMoney"] as? NSNumber)?.doubleValue ?? -1
                            if raw > 0 {
                                clearActiveOrder(device)
                                status = String(format: "关水已确认，消费 ¥%.3f", raw / 1000.0)
                            } else {
                                registerPending(orderNo: device.activeOrder, device: device, startedAtMs: startSnapshot)
                                clearActiveOrder(device)
                                status = "关水已确认，金额稍后到账（账单有延迟）"
                            }
                        }
                        return
                    }
                    if !stillOwner {
                        let old = device.activeOrder
                        DispatchQueue.main.async {
                            if !old.isEmpty { registerPending(orderNo: old, device: device, startedAtMs: startSnapshot) }
                            clearActiveOrder(device)
                            busy = false
                            status = "订单状态变化，已强制结束本地用水记录，请稍后核对账单"
                        }
                        return
                    }
                }
                if attempt == 6 {
                    let old = device.activeOrder
                    DispatchQueue.main.async {
                        if !old.isEmpty { registerPending(orderNo: old, device: device, startedAtMs: startSnapshot) }
                        clearActiveOrder(device)
                        busy = false
                        status = "设备未确认空闲，已强制结束本地用水记录，请稍后核对账单"
                    }
                }
            }
        }
    }

    private var displayName: String {
        if let name = session?.userName, !name.isEmpty, name != "null" { return name }
        return "江夏学子"
    }

    private func maskPhone(_ p: String) -> String {
        guard p.count >= 7 else { return p }
        return p.prefix(3) + "****" + p.suffix(4)
    }

    private func registerPending(orderNo: String, device: QzWaterDevice, startedAtMs: Double) {
        guard let s = session, !orderNo.isEmpty else { return }
        let now = Date().timeIntervalSince1970 * 1000
        let elapsed = startedAtMs > 0 ? Int(max(0, (now - startedAtMs) / 1000)) : 0
        QizhiStore.addPendingSettlement(s, QzPendingSettlement(orderNo: orderNo, sn: device.sn, deviceName: device.name,
                                                               startedAt: startedAtMs, createdAt: now, elapsedSec: elapsed))
    }

    private func reconcilePending() {
        guard let s = session else { return }
        let list = QizhiStore.pendingSettlements(s)
        if list.isEmpty { return }
        DispatchQueue.global(qos: .utility).async {
            var resolved: (String, Double)?
            for item in list {
                let age = Date().timeIntervalSince1970 * 1000 - item.createdAt
                if age > 7 * 24 * 3600 * 1000 { QizhiStore.removePendingSettlement(s, orderNo: item.orderNo); continue }
                var amount: Double?
                let res = QizhiAPI.consumeResult(s, sn: item.sn, order: item.orderNo)
                let raw = (res.data?["consumeMoney"] as? NSNumber)?.doubleValue ?? -1
                if raw > 0 { amount = raw / 1000.0 }
                if amount == nil {
                    let date = Date(timeIntervalSince1970: item.createdAt / 1000)
                    let c = HubDate.cal.dateComponents([.year, .month], from: date)
                    let month = String(format: "%04d-%02d", c.year ?? 0, c.month ?? 0)
                    let (_, bills) = QizhiAPI.monthBills(s, month: month)
                    let bill = bills.first { $0.orderId == item.orderNo }
                    if let bill = bill, let m = Double(bill.money), m > 0 { amount = m }
                    else if bill != nil && age > 6 * 3600 * 1000 { amount = 0 }
                    else if bill == nil && raw == 0 && age > 10 * 60 * 1000 { amount = 0 }
                    else if bill == nil && raw < 0 && age > 24 * 3600 * 1000 { amount = 0 }
                }
                if let amount = amount {
                    QizhiStore.removePendingSettlement(s, orderNo: item.orderNo)
                    resolved = (item.deviceName, amount)
                }
            }
            if let r = resolved {
                DispatchQueue.main.async {
                    status = r.1 > 0 ? String(format: "上一笔用水已结算：%@ 消费 ¥%.3f", r.0, r.1) : "上一笔用水已结束，无消费"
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
