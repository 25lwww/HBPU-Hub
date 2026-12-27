import Foundation

struct QzWaterDevice: Equatable {
    var name: String
    var mac: String
    var sn: String
    var id: String
    var projectId: String
    var smallTypeId: Int
    var bigTypeId: Int
    var isBle: Bool?
    var favourite: Bool
    var activeOrder: String
    var owner: Bool
    var autoEndAt: Double
    var ledgerMac: String
    /// CoreBluetooth 的设备标识（iOS 拿不到广播 MAC，靠它重连）
    var peripheralId: String = ""

    init(name: String = "热水器", mac: String = "", sn: String = "", id: String = "",
         projectId: String = "", smallTypeId: Int = 0, bigTypeId: Int = 0, isBle: Bool? = true,
         favourite: Bool = false, activeOrder: String = "", owner: Bool = false,
         autoEndAt: Double = 0, ledgerMac: String = "", peripheralId: String = "") {
        self.name = name
        self.mac = mac
        self.sn = sn
        self.id = id
        self.projectId = projectId
        self.smallTypeId = smallTypeId
        self.bigTypeId = bigTypeId
        self.isBle = isBle
        self.favourite = favourite
        self.activeOrder = activeOrder
        self.owner = owner
        self.autoEndAt = autoEndAt
        self.ledgerMac = ledgerMac.isEmpty ? mac : ledgerMac
        self.peripheralId = peripheralId
    }
}

struct QzBleSession {
    var mac: String
    var ledgerMac: String
    var deviceId: String
    var sn: String
    var projectId: String
    var accountId: String
    var proto: String
    var random: String
    var consumeDate: String
    var orderNo: String
    var peripheralId: String = ""

    func jsonString() -> String {
        let dict: [String: Any] = ["mac": mac, "ledgerMac": ledgerMac, "deviceId": deviceId, "sn": sn,
                                   "projectId": projectId, "accountId": accountId, "protocol": proto,
                                   "random": random, "consumeDate": consumeDate, "orderNo": orderNo,
                                   "peripheralId": peripheralId]
        let data = try? JSONSerialization.data(withJSONObject: dict)
        return data.flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
    }

    static func parse(_ raw: String) -> QzBleSession? {
        guard let data = raw.data(using: .utf8),
              let d = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        return QzBleSession(mac: (d["mac"] as? String) ?? "",
                            ledgerMac: (d["ledgerMac"] as? String) ?? "",
                            deviceId: (d["deviceId"] as? String) ?? "",
                            sn: (d["sn"] as? String) ?? "",
                            projectId: (d["projectId"] as? String) ?? "",
                            accountId: (d["accountId"] as? String) ?? "",
                            proto: (d["protocol"] as? String) ?? "",
                            random: (d["random"] as? String) ?? "",
                            consumeDate: (d["consumeDate"] as? String) ?? "",
                            orderNo: (d["orderNo"] as? String) ?? "",
                            peripheralId: (d["peripheralId"] as? String) ?? "")
    }
}

enum QizhiStore {
    private static var defaults: UserDefaults { UserDefaults.standard }

    private static func owner(_ s: QzSession) -> String {
        "\(s.userId):\(s.projectId):\(s.accountId)"
    }

    // 收藏
    private static func favKey(_ s: QzSession) -> String { "qz.fav.\(owner(s))" }

    static func favorites(_ s: QzSession) -> [[String: Any]] {
        guard let data = defaults.data(forKey: favKey(s)),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }
        return arr
    }

    private static func saveFavorites(_ s: QzSession, _ items: [[String: Any]]) {
        if let data = try? JSONSerialization.data(withJSONObject: items) {
            defaults.set(data, forKey: favKey(s))
        }
    }

    static func favoriteEntry(_ device: QzWaterDevice) -> [String: Any] {
        var d: [String: Any] = ["projectId": device.projectId, "deviceId": device.id,
                                "deviceName": device.name, "snCode": device.sn,
                                "macAddress": device.ledgerMac, "bigTypeId": device.bigTypeId,
                                "smallTypeId": device.smallTypeId]
        if let ble = device.isBle { d["isBle"] = ble }
        if !device.peripheralId.isEmpty { d["peripheralId"] = device.peripheralId }
        return d
    }

    static func isFavorite(_ s: QzSession, sn: String, projectId: String) -> Bool {
        favorites(s).contains { ($0["snCode"] as? String) == sn && ($0["projectId"] as? String) == projectId }
    }

    static func addFavorite(_ s: QzSession, _ device: QzWaterDevice) {
        var items = favorites(s)
        if !items.contains(where: { ($0["snCode"] as? String) == device.sn && ($0["projectId"] as? String) == device.projectId }) {
            items.append(favoriteEntry(device))
            saveFavorites(s, items)
        }
    }

    static func removeFavorite(_ s: QzSession, _ device: QzWaterDevice) {
        let items = favorites(s).filter { !(($0["snCode"] as? String) == device.sn && ($0["projectId"] as? String) == device.projectId) }
        saveFavorites(s, items)
    }

    static func device(fromFavorite d: [String: Any], session: QzSession) -> QzWaterDevice {
        let ble: Bool?
        if let v = d["isBle"], !(v is NSNull) {
            if let b = v as? Bool { ble = b }
            else if let n = v as? Int { ble = n != 0 }
            else if let str = v as? String { ble = (str == "1" || str.lowercased() == "true") }
            else { ble = true }
        } else { ble = true }
        let mac = (d["macAddress"] as? String) ?? ""
        return QzWaterDevice(name: (d["deviceName"] as? String) ?? "热水设备", mac: mac,
                             sn: (d["snCode"] as? String) ?? "", id: (d["deviceId"] as? String) ?? "",
                             projectId: (d["projectId"] as? String) ?? session.projectId,
                             smallTypeId: intVal(d["smallTypeId"]), bigTypeId: intVal(d["bigTypeId"]),
                             isBle: ble, favourite: true, ledgerMac: mac,
                             peripheralId: (d["peripheralId"] as? String) ?? "")
    }

    private static func intVal(_ v: Any?) -> Int {
        if let n = v as? Int { return n }
        if let d = v as? Double { return Int(d) }
        if let s = v as? String { return Int(s) ?? 0 }
        return 0
    }

    // 进行中的订单
    private static func orderKey(_ s: QzSession) -> String { "qz.order.\(owner(s))" }

    static func saveOrder(_ s: QzSession, device: QzWaterDevice, order: String, startedAt: Double, autoEndAt: Double) {
        let d: [String: Any] = ["deviceId": device.id, "sn": device.sn, "order": order,
                                "started": startedAt, "autoEnd": autoEndAt, "name": device.name]
        if let data = try? JSONSerialization.data(withJSONObject: d) { defaults.set(data, forKey: orderKey(s)) }
    }

    static func activeOrder(_ s: QzSession) -> [String: Any]? {
        guard let data = defaults.data(forKey: orderKey(s)) else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }

    static func clearOrder(_ s: QzSession) { defaults.removeObject(forKey: orderKey(s)) }

    // 蓝牙会话
    private static func bleKey(_ s: QzSession) -> String { "qz.ble.\(owner(s))" }

    static func saveBleSession(_ s: QzSession, session: QzBleSession, startedAt: Double) {
        defaults.set(session.jsonString(), forKey: bleKey(s))
    }

    static func bleSession(_ s: QzSession) -> QzBleSession? {
        guard let raw = defaults.string(forKey: bleKey(s)) else { return nil }
        return QzBleSession.parse(raw)
    }

    static func clearBleSession(_ s: QzSession) { defaults.removeObject(forKey: bleKey(s)) }

    static func autoEndAt(_ s: QzSession) -> Double { defaults.double(forKey: "qz.autoe.\(owner(s))") }
    static func setAutoEndAt(_ s: QzSession, _ v: Double) { defaults.set(v, forKey: "qz.autoe.\(owner(s))") }

    // 设备 MAC ↔ 外设标识 记忆
    private static let mapKey = "qz.peripheralMap"

    static func rememberPeripheral(peripheralId: String, mac: String) {
        var map = (defaults.dictionary(forKey: mapKey) as? [String: String]) ?? [:]
        map[peripheralId] = mac
        defaults.set(map, forKey: mapKey)
    }

    static func macForPeripheral(_ id: String) -> String? {
        (defaults.dictionary(forKey: mapKey) as? [String: String])?[id]
    }

    static func peripheralForMac(_ mac: String) -> String? {
        let map = (defaults.dictionary(forKey: mapKey) as? [String: String]) ?? [:]
        return map.first(where: { $0.value == mac })?.key
    }
}

struct QzPendingSettlement: Codable {
    let orderNo: String
    let sn: String
    let deviceName: String
    let startedAt: Double
    let createdAt: Double
    let elapsedSec: Int
}

extension QizhiStore {
    private static func pendingKey(_ s: QzSession) -> String {
        "qz.pending.\(s.userId):\(s.projectId):\(s.accountId)"
    }

    static func pendingSettlements(_ s: QzSession) -> [QzPendingSettlement] {
        guard let data = UserDefaults.standard.data(forKey: pendingKey(s)),
              let list = try? JSONDecoder().decode([QzPendingSettlement].self, from: data) else { return [] }
        return list
    }

    static func addPendingSettlement(_ s: QzSession, _ item: QzPendingSettlement) {
        var list = pendingSettlements(s).filter { $0.orderNo != item.orderNo }
        list.append(item)
        if let data = try? JSONEncoder().encode(list) { UserDefaults.standard.set(data, forKey: pendingKey(s)) }
    }

    static func removePendingSettlement(_ s: QzSession, orderNo: String) {
        let list = pendingSettlements(s).filter { $0.orderNo != orderNo }
        if let data = try? JSONEncoder().encode(list) { UserDefaults.standard.set(data, forKey: pendingKey(s)) }
    }

    /// 覆盖写入收藏列表（备份导入用）
    static func replaceFavorites(_ s: QzSession, _ items: [[String: Any]]) {
        saveFavorites(s, items)
    }

    /// 合并收藏（按 snCode 去重）
    static func mergeFavorites(_ s: QzSession, _ incoming: [[String: Any]]) {
        var items = favorites(s)
        for o in incoming {
            let sn = (o["snCode"] as? String) ?? ""
            if !items.contains(where: { ($0["snCode"] as? String) == sn }) { items.append(o) }
        }
        saveFavorites(s, items)
    }
}
