import Foundation
import UserNotifications

enum QzBleOpenResult {
    case opened(QzBleSession)
    case failed(String)
    case unconfirmed(String)
    case notBleDevice
}

enum QzBleCloseResult {
    case closed(QzApiResult?)
    /// 阀门已确认关闭，但账单结算未确认（可退出用水中状态、停止计时）
    case settledPending(String)
    case pending(String)
    case failed(String)
}

enum QzBleFlow {
    /// 从状态帧/广播数据里找出可能表示设备 MAC 的候选：
    /// 6 字节窗口（正序与逆序）+ ASCII 文本里的 12 位十六进制 MAC（支持 AA:BB:.. 形式）
    static func macCandidates(from payload: [UInt8]) -> [String] {
        guard payload.count >= 6 else { return [] }
        var out: [String] = []
        var seen = Set<String>()
        func add(_ raw: String) {
            guard let canon = MacFormat.normalize(raw) else { return }
            if seen.insert(canon).inserted { out.append(canon) }
        }
        for i in 0...(payload.count - 6) {
            let slice = Array(payload[i..<(i + 6)])
            if slice.allSatisfy({ $0 == 0 || $0 == 0xFF }) { continue }
            add(BleFrame.toHex(slice))
            add(BleFrame.toHex(slice.reversed()))
        }
        if let text = String(bytes: payload, encoding: .isoLatin1) {
            for m in asciiMacs(text) { add(m) }
        }
        return out
    }

    /// 从设备名或 ASCII 文本中提取 12 位十六进制 MAC（允许冒号/横线分隔）
    static func asciiMacs(_ text: String) -> [String] {
        var out: [String] = []
        var seen = Set<String>()
        let chars = Array(text)
        var i = 0
        while i < chars.count {
            var j = i
            var hex = ""
            while j < chars.count {
                let ch = chars[j]
                if ch.isHexDigit { hex.append(ch); j += 1 }
                else if ch == ":" || ch == "-" || ch == " " { j += 1 }
                else { break }
            }
            if let canon = MacFormat.normalize(hex), seen.insert(canon).inserted { out.append(canon) }
            i = max(j, i + 1)
        }
        return out
    }

    static func open(baseSession: QzSession, session: QzSession, device: QzWaterDevice, peripheralId: UUID, scope: String) -> QzBleOpenResult {
        let ledgerMac = device.ledgerMac
        let ble = QzBLE()
        switch ble.connect(identifier: peripheralId) {
        case .ready:
            break
        case .noService:
            ble.disconnect()
            return .notBleDevice
        case .failed(let reason):
            ble.disconnect()
            return .failed(reason)
        }
        guard let state = ble.query() else {
            ble.disconnect()
            return .failed("设备无响应，请靠近后重试")
        }
        // 与 LinYu BleShowerController 一致：state=3/6 是「已关阀但留有未结算消费记录」
        if state.state == 3 || state.state == 6 {
            let outcome = settlePending(session: session, ble: ble, state: state, peripheralId: peripheralId)
            if !outcome.uploaded {
                ble.disconnect()
                return .failed("设备有未结算记录，自动补结算失败：\(outcome.message)")
            }
            if !outcome.cleared {
                ble.disconnect()
                return .failed("账单已结清，设备清理未确认（\(outcome.message)），请靠近后重试")
            }
            ble.disconnect()
            return .failed("上笔账单已结清，请重新点一次「\(device.startLabel)」")
        }
        if state.state != 0 {
            ble.disconnect()
            return .failed(state.state == 1 ? "设备当前正在使用中" : "设备当前状态（\(state.state)）不可开启，请稍后重试")
        }
        guard let signature = BleSignBuilder.signRateOrder(loginCode: session.loginCode, telephone: session.telephone,
                                                          deviceId: device.id, xfModel: "0",
                                                          randomNumber: state.randomNumber) else {
            ble.disconnect()
            return .failed("费率签名失败")
        }
        let rateCall = QizhiAPI.bleRate(session, deviceId: device.id, mac: ledgerMac,
                                        macType: BleSignBuilder.macType(state.devType, state.a1),
                                        bigTypeId: String(device.bigTypeId), smallTypeId: String(device.smallTypeId),
                                        proto: state.protocolType, random: state.randomNumber,
                                        xfModel: "0", signature: signature)
        let (api, rate) = rateCall
        guard api.ok, let rate = rate, !rate.downData.isEmpty else {
            ble.disconnect()
            return .failed(api.message.isEmpty ? "服务端没有返回蓝牙费率包" : api.message)
        }
        guard let bytes = BleFrame.fromHex(rate.downData) else {
            ble.disconnect()
            return .failed("费率包格式无效，未写入设备")
        }
        if !ble.writeRate(bytes) {
            ble.disconnect()
            return .unconfirmed("费率命令已发送但设备未确认，结果未知；请检查设备，勿重复操作")
        }
        let newSession = QzBleSession(mac: ledgerMac, ledgerMac: ledgerMac, deviceId: device.id, sn: device.sn,
                                      projectId: device.projectId, accountId: session.accountId,
                                      proto: state.protocolType, random: state.randomNumber,
                                      consumeDate: rate.consumeDate, orderNo: rate.orderNo,
                                      peripheralId: peripheralId.uuidString)
        QizhiStore.saveBleSession(baseSession, scope: scope, session: newSession, startedAt: Date().timeIntervalSince1970 * 1000)
        return .opened(newSession)
    }

    struct SettleOutcome {
        let uploaded: Bool
        let cleared: Bool
        let message: String
    }

    private static func reportFail(session: QzSession, bleSession s: QzBleSession) {
        if s.consumeDate.isEmpty { return }
        guard let sig = BleSignBuilder.signFail(loginCode: session.loginCode, telephone: session.telephone,
                                                consumeDate: s.consumeDate) else { return }
        _ = QizhiAPI.bleFail(session, consumeDate: s.consumeDate, signature: sig)
    }

    /// 写回 0x86 后确认设备记录已清（state==0）。
    /// 设备在写回后可能短暂断开/重启或同连接状态滞后：多次查询，仍不行则断开重连再查/补写回，并带诊断信息。
    private static func confirmCleanup(ble: QzBLE, back: [UInt8]?, peripheralId: UUID?) -> (Bool, String) {
        var wrote = false
        var lastState = "状态查询无应答"
        func readState() -> Int? {
            if let st = ble.query(timeout: 4) {
                lastState = "state=\(st.state)"
                return st.state
            }
            return nil
        }
        if let b = back, !b.isEmpty { wrote = ble.writeBack(b) }
        Thread.sleep(forTimeInterval: 0.4)
        for attempt in 0..<3 {
            if readState() == 0 { return (true, "已清理") }
            if attempt < 2 { Thread.sleep(forTimeInterval: 0.5) }
        }
        // 同一连接状态滞后或写回后断连：断开重连复查；写回没应答的话重连后补一次
        if let pid = peripheralId {
            ble.disconnect()
            Thread.sleep(forTimeInterval: 0.6)
            if case .ready = ble.connect(identifier: pid) {
                if !wrote, let b = back, !b.isEmpty {
                    wrote = ble.writeBack(b)
                    Thread.sleep(forTimeInterval: 0.4)
                }
                for attempt in 0..<2 {
                    if readState() == 0 { return (true, "已清理（重连后）") }
                    if attempt < 1 { Thread.sleep(forTimeInterval: 0.5) }
                }
            } else {
                lastState += "，重连失败"
            }
        }
        let hasBack = (back?.isEmpty == false)
        return (false, "写回\(wrote ? "已应答" : "未应答")，\(lastState)，写回数据\(hasBack ? "有" : "无")")
    }

    /// 补结算（对齐 LinYu settlePending）：0x85 采集 → 上传（xfData 小写签名）→ 解密 clData → 0x86 写回 → 复查 state==0
    static func settlePending(session: QzSession, ble: QzBLE, state: QzDeviceState, peripheralId: UUID? = nil) -> SettleOutcome {
        guard let payload = ble.collect() else {
            return SettleOutcome(uploaded: false, cleared: false, message: "未能读取消费数据")
        }
        if payload.count < 42 || payload[0] != 0x80 {
            return SettleOutcome(uploaded: false, cleared: false, message: "设备返回的消费数据无效，请靠近后重试")
        }
        let xfData = BleFrame.toHex(payload).lowercased()
        guard let sig = BleSignBuilder.signUpload(loginCode: session.loginCode, telephone: session.telephone,
                                                  xfData: xfData) else {
            return SettleOutcome(uploaded: false, cleared: false, message: "签名失败")
        }
        let upload = QizhiAPI.bleUpload(session, proto: state.protocolType, random: state.randomNumber,
                                        xfData: xfData, signature: sig)
        let accepted = upload.ok || upload.code == 0 || upload.code == 206 || upload.code == 209
        let allowNullData = upload.code == 206 || upload.code == 209
        if !accepted || (upload.data == nil && !allowNullData) {
            let base = upload.message.isEmpty ? "上传失败" : upload.message
            let suffix = upload.code != 0 ? "（错误码 \(upload.code)）" : ""
            return SettleOutcome(uploaded: false, cleared: false, message: base + suffix)
        }
        let clData = QizhiAPI.str(upload.data?["clData"])
        let plain = KlcxkjCrypto.decryptByAes(clData)
        var backHex = ""
        if let plain = plain {
            if let dash = plain.firstIndex(of: "-") { backHex = String(plain[plain.index(after: dash)...]) } else { backHex = plain }
        }
        let back = BleFrame.fromHex(backHex)
        let (cleared, detail) = confirmCleanup(ble: ble, back: back, peripheralId: peripheralId)
        let upInfo = "上传码\(upload.code)，clData长度\(clData.count)"
        return SettleOutcome(uploaded: true, cleared: cleared, message: cleared ? detail : detail + "，\(upInfo)")
    }

    static func close(baseSession: QzSession, session: QzSession, bleSession s: QzBleSession, scope: String) -> QzBleCloseResult {
        guard let pid = UUID(uuidString: s.peripheralId) else {
            return .failed("缺少蓝牙设备标识，请重新扫描")
        }
        let ble = QzBLE()
        switch ble.connect(identifier: pid) {
        case .ready:
            break
        case .noService:
            ble.disconnect()
            return .failed("设备未提供兼容蓝牙水控服务")
        case .failed(let reason):
            ble.disconnect()
            return .pending("关水流程需要重新连接：\(reason)")
        }
        // ① 关阀
        if !ble.closeValve() {
            reportFail(session: session, bleSession: s)
            ble.disconnect()
            return .pending("设备未确认关水；保留订单，重新连接后可复核")
        }
        // ② 关阀后必须断开重连再采集（同一连接里采集会被服务端判 226）
        ble.disconnect()
        Thread.sleep(forTimeInterval: 0.6)
        var reconnected = false
        if case .ready = ble.connect(identifier: pid) { reconnected = true } else {
            Thread.sleep(forTimeInterval: 0.5)
            if case .ready = ble.connect(identifier: pid) { reconnected = true }
        }
        if !reconnected { return .settledPending("已关闭，结算待完成；再次连接后重试") }
        // ③ 读状态，等机械阀从 state=1 落稳
        var st: QzDeviceState?
        for attempt in 0..<3 {
            st = ble.query(timeout: 4)
            if st != nil { break }
            if attempt < 2 { Thread.sleep(forTimeInterval: 0.6) }
        }
        if let s1 = st, s1.state == 1 {
            for _ in 0..<4 {
                Thread.sleep(forTimeInterval: 0.6)
                if let again = ble.query(timeout: 4) { st = again }
                if st?.state != 1 { break }
            }
        }
        guard let state = st else {
            return .settledPending("已关闭，结算待完成；再次连接后重试")
        }
        if state.state == 0 {
            ble.disconnect()
            QizhiStore.clearBleSession(baseSession, scope: scope)
            return .closed(nil)
        }
        // ④ 采集 → 上传 → 写回
        guard let payload = ble.collect() else {
            return .settledPending("已关闭，账单稍后核对")
        }
        if payload.count < 42 || payload[0] != 0x80 {
            reportFail(session: session, bleSession: s)
            return .settledPending("已关闭，设备返回数据未通过校验，账单稍后核对")
        }
        let xfData = BleFrame.toHex(payload).lowercased()
        guard let sig = BleSignBuilder.signUpload(loginCode: session.loginCode, telephone: session.telephone,
                                                  xfData: xfData) else {
            reportFail(session: session, bleSession: s)
            return .settledPending("已关闭，结算签名失败，账单稍后核对")
        }
        // 对齐 LinYu closeAndSettle：用关阀重连后状态帧的 protocolType / randomNumber，而非开阀时的旧值
        let upload = QizhiAPI.bleUpload(session, proto: state.protocolType, random: state.randomNumber, xfData: xfData, signature: sig)
        let accepted = upload.ok || upload.code == 0 || upload.code == 206 || upload.code == 209
        if !accepted {
            // 266：结算未就绪/延迟（短时用水常见），不上报作废
            if upload.code != 266 { reportFail(session: session, bleSession: s) }
            let tail = upload.code == 266 ? "已关闭，金额稍后到账（账单有延迟）" : "已关闭，金额稍后到账（账单有延迟，错误码 \(upload.code)）"
            return .settledPending(tail)
        }
        let clData = QizhiAPI.str(upload.data?["clData"])
        let plain = KlcxkjCrypto.decryptByAes(clData)
        var backHex = ""
        if let plain = plain {
            if let dash = plain.firstIndex(of: "-") { backHex = String(plain[plain.index(after: dash)...]) } else { backHex = plain }
        }
        let back = BleFrame.fromHex(backHex)
        let (cleared, rawDetail) = confirmCleanup(ble: ble, back: back, peripheralId: pid)
        let cleanupDetail = cleared ? rawDetail : rawDetail + "，上传码\(upload.code)，clData长度\(clData.count)"
        ble.disconnect()
        QizhiStore.clearBleSession(baseSession, scope: scope)
        if !cleared { return .settledPending("账单已结清，但设备清理未确认（\(cleanupDetail)），请靠近设备再点一次") }
        return .closed(upload)
    }
}

/// 订单监视（对应 Android 的 QizhiWatchService；iOS 无前台服务，改为 App 存活期间的定时复核 + 本地通知）
final class QzWatcher {
    static let shared = QzWatcher()
    private let queue = DispatchQueue(label: "edu.hbpu.hub.qizhi.watch")
    private var token = 0
    private let scopes = ["shower", "drinking"]

    func start(session: QzSession) {
        token += 1
        let my = token
        guard scopes.contains(where: { QizhiStore.activeOrder(session, scope: $0) != nil }) else { return }
        for scope in scopes where QizhiStore.activeOrder(session, scope: scope) != nil {
            queue.async { [weak self] in self?.loop(session: session, scope: scope, my: my) }
        }
    }

    func stop() { token += 1 }

    private func alive(_ my: Int) -> Bool { my == token }

    private func requestSession(base: QzSession, projectId: String, accountId: String) -> QzSession? {
        if projectId.isEmpty || projectId == base.projectId { return base }
        if accountId.isEmpty { return nil }
        return base.forProject(projectId, accountId: accountId)
    }

    private func loop(session: QzSession, scope: String, my: Int) {
        while alive(my) {
            guard let order = QizhiStore.activeOrder(session, scope: scope) else { return }
            let sn = QizhiAPI.str(order["sn"])
            let orderNo = QizhiAPI.str(order["order"])
            let autoEnd = (order["autoEnd"] as? Double) ?? 0
            let now = Date().timeIntervalSince1970 * 1000
            let projectId = QizhiAPI.str(order["projectId"])
            let accountId = QizhiAPI.str(order["accountId"])
            guard let request = requestSession(base: session, projectId: projectId, accountId: accountId) else {
                notify("设备所属项目账户缺失，请打开应用刷新设备")
                Thread.sleep(forTimeInterval: 15)
                continue
            }
            let ble = QizhiStore.bleSession(session, scope: scope)
            if let ble = ble, ble.sn == sn {
                let bleRequest = requestSession(base: session, projectId: ble.projectId, accountId: ble.accountId) ?? request
                if autoEnd > 0 && now >= autoEnd {
                    let result = QzBleFlow.close(baseSession: session, session: bleRequest, bleSession: ble, scope: scope)
                    switch result {
                    case .closed:
                        QizhiStore.clearOrder(session, scope: scope)
                        QizhiStore.clearBleSession(session, scope: scope)
                        notify("蓝牙倒计时结束，已关阀并结算")
                        return
                    case .settledPending(let m):
                        QizhiStore.clearOrder(session, scope: scope)
                        QizhiStore.clearBleSession(session, scope: scope)
                        notify("蓝牙倒计时结束：\(m)")
                        return
                    case .pending(let m), .failed(let m):
                        notify("倒计时结束：\(m)")
                    }
                    Thread.sleep(forTimeInterval: 15)
                    continue
                }
                let wait = autoEnd > 0 ? min(max((autoEnd - now) / 1000, 1), 15) : 15
                Thread.sleep(forTimeInterval: wait)
                continue
            }
            if autoEnd > 0 && now >= autoEnd {
                let result = QizhiAPI.queryUsing(request, sn: sn)
                if result.apiOk && result.isOwner && result.orderNo == orderNo {
                    let close = QizhiAPI.stop(request, sn: sn, order: result.orderNo)
                    if close.ok {
                        if confirmIdle(request: request, sn: sn, orderNo: orderNo) {
                            QizhiStore.clearOrder(session, scope: scope)
                            notify("倒计时结束，已确认关水")
                            return
                        }
                        notify("倒计时结束，正在复核关水状态")
                    } else {
                        notify("倒计时结束，关水请求未确认；请立即检查设备")
                    }
                } else if result.apiOk && result.orderNo.isEmpty {
                    QizhiStore.clearOrder(session, scope: scope)
                    notify("设备报告空闲")
                    return
                } else {
                    notify("无法确认原订单状态，未自动发送关水")
                }
                Thread.sleep(forTimeInterval: 15)
                continue
            }
            let check = QizhiAPI.queryUsing(request, sn: sn)
            if check.apiOk {
                if check.orderNo.isEmpty {
                    QizhiStore.clearOrder(session, scope: scope)
                    notify("设备已报告空闲")
                    return
                }
                if check.orderNo != orderNo || !check.isOwner {
                    notify("检测到订单变化，请打开应用检查设备")
                    Thread.sleep(forTimeInterval: 15)
                    continue
                }
            }
            let wait = autoEnd > 0 ? min(max((autoEnd - now) / 1000, 1), 15) : 15
            Thread.sleep(forTimeInterval: wait)
        }
    }

    private func confirmIdle(request: QzSession, sn: String, orderNo: String) -> Bool {
        for _ in 0..<6 {
            Thread.sleep(forTimeInterval: 1.5)
            let r = QizhiAPI.queryUsing(request, sn: sn)
            if r.apiOk && (r.orderNo.isEmpty || r.orderNo != orderNo) { return true }
        }
        return false
    }

    private func notify(_ text: String) {
        let content = UNMutableNotificationContent()
        content.title = "湖理校园通 · 趣智校园"
        content.body = text
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 1, repeats: false)
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: trigger))
    }
}
