import Foundation
import CoreBluetooth

enum BleConnectResult {
    case ready
    case noService
    case failed(String)
}

final class QzBLE: NSObject {
    static let serviceUUID = CBUUID(string: "0000FF00-0000-1000-8000-00805F9B34FB")
    static let notifyUUID = CBUUID(string: "0000FF01-0000-1000-8000-00805F9B34FB")
    static let writeUUID = CBUUID(string: "0000FF02-0000-1000-8000-00805F9B34FB")

    static let cmdQuery: UInt8 = 0x23
    static let cmdRate: UInt8 = 0x21
    static let cmdClose: UInt8 = 0x22
    static let cmdCollect: UInt8 = 0x85
    static let cmdWriteBack: UInt8 = 0x86

    private let queue = DispatchQueue(label: "edu.fjjxu.hub.qizhi.ble")
    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var writeChar: CBCharacteristic?
    private var ready = false
    private var sawNoService = false
    private var poweredOn = false

    private var powerSem: DispatchSemaphore?
    private var connectSem: DispatchSemaphore?
    private var connectOutcome: BleConnectResult?
    private var writeSem: DispatchSemaphore?
    private var writeOK = false

    private var pending: [(cmd: UInt8, payload: [UInt8])] = []
    private let cond = NSCondition()
    private var rxBuf: [UInt8] = []

    private var scanning = false
    private var found: [(id: UUID, name: String, rssi: Int, adv: [UInt8])] = []
    private let foundLock = NSLock()

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: queue)
    }

    // MARK: - 扫描

    func scan(timeout: TimeInterval, onFound: @escaping (UUID, String, Int) -> Void) -> [(id: UUID, name: String, rssi: Int, adv: [UInt8])] {
        guard ensurePowered() else { return [] }
        foundLock.lock(); found = []; foundLock.unlock()
        scanning = true
        central.scanForPeripherals(withServices: nil, options: nil)
        let deadline = Date().addingTimeInterval(timeout)
        // 周期性把新设备回调出去；同时到点停止
        while Date() < deadline {
            Thread.sleep(forTimeInterval: 0.4)
            foundLock.lock()
            let snapshot = found
            foundLock.unlock()
            for item in snapshot { onFound(item.id, item.name, item.rssi) }
        }
        scanning = false
        central.stopScan()
        foundLock.lock()
        let result = found
        foundLock.unlock()
        return result
    }

    private func ensurePowered() -> Bool {
        let sem = DispatchSemaphore(value: 0)
        powerSem = sem
        queue.async {
            if self.poweredOn { sem.signal() }
        }
        _ = sem.wait(timeout: .now() + 4)
        powerSem = nil
        return poweredOn
    }

    // MARK: - 连接

    func connect(identifier: UUID, timeout: TimeInterval = 15) -> BleConnectResult {
        guard ensurePowered() else { return .failed("蓝牙未开启，请先在设置里打开蓝牙") }
        disconnect()
        ready = false
        sawNoService = false
        let foundPeripherals = central.retrievePeripherals(withIdentifiers: [identifier])
        guard let p = foundPeripherals.first else {
            return .failed("找不到该设备，请重新扫描")
        }
        peripheral = p
        p.delegate = self
        let sem = DispatchSemaphore(value: 0)
        connectSem = sem
        connectOutcome = nil
        central.connect(p, options: nil)
        if sem.wait(timeout: .now() + timeout) == .timedOut {
            if sawNoService { disconnect(); return .noService }
            disconnect()
            return .failed("连接超时，请靠近设备后重试")
        }
        let outcome = connectOutcome ?? .failed("连接中断")
        if case .ready = outcome { return outcome }
        disconnect()
        return outcome
    }

    func disconnect() {
        ready = false
        if let p = peripheral {
            p.delegate = nil
            central.cancelPeripheralConnection(p)
        }
        peripheral = nil
        writeChar = nil
        cond.lock()
        pending.removeAll()
        rxBuf.removeAll()
        cond.unlock()
        foundLock.lock()
        found = []
        foundLock.unlock()
    }

    // MARK: - 收发

    private func pushFrame(cmd: UInt8, payload: [UInt8]) {
        cond.lock()
        pending.append((cmd, payload))
        cond.broadcast()
        cond.unlock()
    }

    private func drainIncoming() {
        cond.lock()
        pending.removeAll()
        cond.unlock()
    }

    private func waitFrame(cmd: UInt8, timeout: TimeInterval) -> [UInt8]? {
        let deadline = Date().addingTimeInterval(timeout)
        cond.lock()
        defer { cond.unlock() }
        while true {
            if let idx = pending.firstIndex(where: { $0.cmd == cmd }) {
                return pending.remove(at: idx).payload
            }
            if !cond.wait(until: deadline) { return nil }
            if Date() > deadline { return nil }
        }
    }

    private func sendAndAwait(cmd: UInt8, data: [UInt8] = [], reply: UInt8? = nil, timeout: TimeInterval = 8) -> [UInt8]? {
        if !ready { return nil }
        drainIncoming()
        guard write(BleFrame.cmdToWire(cmd: cmd, data: data)) else { return nil }
        return waitFrame(cmd: reply ?? cmd, timeout: timeout)
    }

    private func write(_ wire: [UInt8]) -> Bool {
        guard let p = peripheral, let c = writeChar else { return false }
        var offset = 0
        let chunkSize = 20
        while offset < wire.count {
            let len = min(chunkSize, wire.count - offset)
            let chunk = Data(wire[offset..<(offset + len)])
            let sem = DispatchSemaphore(value: 0)
            writeSem = sem
            writeOK = false
            p.writeValue(chunk, for: c, type: .withResponse)
            if sem.wait(timeout: .now() + 3) == .timedOut {
                writeSem = nil
                return false
            }
            writeSem = nil
            if !writeOK { return false }
            offset += len
            if offset < wire.count { Thread.sleep(forTimeInterval: 0.02) }
        }
        return true
    }

    private func writeAndCheckAck(cmd: UInt8, data: [UInt8], timeout: TimeInterval = 8) -> Bool {
        guard let payload = sendAndAwait(cmd: cmd, data: data, timeout: timeout) else { return false }
        guard let first = payload.first else { return false }
        return first == 0x80
    }

    // MARK: - 命令

    func queryRaw(timeout: TimeInterval = 8) -> [UInt8]? {
        sendAndAwait(cmd: QzBLE.cmdQuery, data: [0], timeout: timeout)
    }

    func query(timeout: TimeInterval = 8) -> QzDeviceState? {
        guard let payload = queryRaw(timeout: timeout) else { return nil }
        return QzStateParser.parse(payload)
    }

    func writeRate(_ downData: [UInt8], timeout: TimeInterval = 8) -> Bool {
        writeAndCheckAck(cmd: QzBLE.cmdRate, data: downData, timeout: timeout)
    }

    func closeValve(timeout: TimeInterval = 8) -> Bool {
        guard let payload = sendAndAwait(cmd: QzBLE.cmdClose, data: [0], timeout: timeout),
              let first = payload.first else { return false }
        return first == 0x81 || first == 0x80
    }

    func collect(timeout: TimeInterval = 8) -> [UInt8]? {
        sendAndAwait(cmd: QzBLE.cmdCollect, data: [0], timeout: timeout)
    }

    func writeBack(_ data: [UInt8], timeout: TimeInterval = 8) -> Bool {
        writeAndCheckAck(cmd: QzBLE.cmdWriteBack, data: data, timeout: timeout)
    }
}

extension QzBLE: CBCentralManagerDelegate, CBPeripheralDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        let on = central.state == .poweredOn
        poweredOn = on
        if on {
            powerSem?.signal()
        } else {
            ready = false
            connectSem?.signal()
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let name = peripheral.name ?? (advertisementData[CBAdvertisementDataLocalNameKey] as? String) ?? ""
        guard name.uppercased().contains("KLCXKJ-WATER") else { return }
        let rssi = RSSI.intValue
        // iOS 拿不到广播地址；设备有时会把 MAC 放在制造商数据/服务数据里，全部收集起来作为候选
        var advBytes: [UInt8] = []
        if let md = advertisementData[CBAdvertisementDataManufacturerDataKey] as? Data { advBytes.append(contentsOf: [UInt8](md)) }
        if let sd = advertisementData[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data] {
            for v in sd.values { advBytes.append(contentsOf: [UInt8](v)) }
        }
        foundLock.lock()
        if let idx = found.firstIndex(where: { $0.id == peripheral.identifier }) {
            found[idx].rssi = rssi
            found[idx].name = name
            if !advBytes.isEmpty { found[idx].adv = advBytes }
        } else {
            found.append((id: peripheral.identifier, name: name, rssi: rssi, adv: advBytes))
        }
        foundLock.unlock()
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices([QzBLE.serviceUUID])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        connectOutcome = .failed("连接失败：\(error?.localizedDescription ?? "未知原因")")
        connectSem?.signal()
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        ready = false
        if connectOutcome == nil {
            connectOutcome = .failed("连接中断")
            connectSem?.signal()
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        if let error = error {
            connectOutcome = .failed("服务发现失败：\(error.localizedDescription)")
            connectSem?.signal()
            return
        }
        guard let service = peripheral.services?.first(where: { $0.uuid == QzBLE.serviceUUID }) else {
            sawNoService = true
            connectOutcome = .noService
            connectSem?.signal()
            return
        }
        // CBService 的 characteristics 在 discoverServices 之后仍为空，必须先 discoverCharacteristics
        peripheral.discoverCharacteristics([QzBLE.notifyUUID, QzBLE.writeUUID], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        if let error = error {
            connectOutcome = .failed("特征发现失败：\(error.localizedDescription)")
            connectSem?.signal()
            return
        }
        guard let notify = service.characteristics?.first(where: { $0.uuid == QzBLE.notifyUUID }),
              let write = service.characteristics?.first(where: { $0.uuid == QzBLE.writeUUID }) else {
            sawNoService = true
            connectOutcome = .noService
            connectSem?.signal()
            return
        }
        writeChar = write
        peripheral.setNotifyValue(true, for: notify)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?) {
        if let error = error {
            connectOutcome = .failed("开启通知失败：\(error.localizedDescription)")
            connectSem?.signal()
            return
        }
        if characteristic.isNotifying {
            ready = true
            connectOutcome = .ready
            connectSem?.signal()
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        writeOK = (error == nil)
        writeSem?.signal()
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let data = characteristic.value, !data.isEmpty else { return }
        cond.lock()
        rxBuf.append(contentsOf: [UInt8](data))
        var frames: [[UInt8]] = []
        var start = 0
        for i in 0..<rxBuf.count where rxBuf[i] == BleFrame.wireEnd {
            frames.append(Array(rxBuf[start...i]))
            start = i + 1
        }
        if start > 0 {
            rxBuf = Array(rxBuf[start...])
        }
        cond.unlock()
        for raw in frames {
            guard let frame = BleFrame.parseWire(raw) else { continue }
            let cmd = BleFrame.cmdOf(frame)
            let payload = BleFrame.payloadOf(frame) ?? []
            pushFrame(cmd: cmd, payload: payload)
        }
    }
}
