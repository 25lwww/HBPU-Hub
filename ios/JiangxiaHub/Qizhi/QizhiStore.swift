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
    var bigTypeName: String = ""
    var smallTypeName: String = ""
    var accountId: String = ""
    var realMac: String = ""

    init(name: String = "热水器", mac: String = "", sn: String = "", id: String = "",
         projectId: String = "", smallTypeId: Int = 0, bigTypeId: Int = 0, isBle: Bool? = true,
         favourite: Bool = false, activeOrder: String = "", owner: Bool = false,
         autoEndAt: Double = 0, ledgerMac: String = "", peripheralId: String = "",
         bigTypeName: String = "", smallTypeName: String = "", accountId: String = "", realMac: String = "") {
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
        self.bigTypeName = bigTypeName
        self.smallTypeName = smallTypeName
        self.accountId = accountId
        self.realMac = realMac
    }

    var stableId: String { !sn.isEmpty ? sn : (!mac.isEmpty ? mac : id) }
    var displayName: String { qzFormatQizhiDeviceName(name) }
    var isDrinkingWater: Bool { qzIsDrinkingWater(name: name, bigTypeId: bigTypeId, bigTypeName: bigTypeName, smallTypeName: smallTypeName) }
    var kind: QzWaterKind { isDrinkingWater ? .drinking : .shower }
    var waterTemperature: String? { qzQizhiWaterTemperature(name: name, smallTypeName: smallTypeName) }
    var typeLabel: String { qzQizhiDeviceTypeLabel(name: name, bigTypeId: bigTypeId, bigTypeName: bigTypeName, smallTypeName: smallTypeName) }
    var statusText: String { qzQizhiStatusText(name: name, bigTypeId: bigTypeId, bigTypeName: bigTypeName, smallTypeName: smallTypeName) }
    var startLabel: String { isDrinkingWater ? "开始接水" : "开始用水" }
    var stopLabel: String { isDrinkingWater ? "结束接水" : "结束用水" }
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
                                "smallTypeId": device.smallTypeId, "bigTypeName": device.bigTypeName,
                                "smallTypeName": device.smallTypeName, "accountId": device.accountId,
                                "realMac": device.realMac]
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
                             peripheralId: (d["peripheralId"] as? String) ?? "",
                             bigTypeName: (d["bigTypeName"] as? String) ?? "",
                             smallTypeName: (d["smallTypeName"] as? String) ?? "",
                             accountId: (d["accountId"] as? String) ?? "",
                             realMac: (d["realMac"] as? String) ?? "")
    }

    private static func intVal(_ v: Any?) -> Int {
        if let n = v as? Int { return n }
        if let d = v as? Double { return Int(d) }
        if let s = v as? String { return Int(s) ?? 0 }
        return 0
    }

    // 进行中的订单
    private static func scopeSuffix(_ scope: String) -> String {
        scope.isEmpty || scope == "shower" ? "" : ".\(scope)"
    }
    private static func orderKey(_ s: QzSession, scope: String) -> String { "qz.order.\(owner(s))\(scopeSuffix(scope))" }

    static func saveOrder(_ s: QzSession, scope: String = "shower", device: QzWaterDevice, order: String, startedAt: Double, autoEndAt: Double) {
        var d: [String: Any] = ["deviceId": device.id, "deviceName": device.name, "sn": device.sn, "mac": device.mac,
                                "ledgerMac": device.ledgerMac, "projectId": device.projectId, "accountId": device.accountId,
                                "bigTypeId": device.bigTypeId, "smallTypeId": device.smallTypeId,
                                "bigTypeName": device.bigTypeName, "smallTypeName": device.smallTypeName,
                                "realMac": device.realMac, "favourite": device.favourite, "scope": scope,
                                "order": order, "started": startedAt, "autoEnd": autoEndAt, "name": device.name]
        if let ble = device.isBle { d["isBle"] = ble }
        if let data = try? JSONSerialization.data(withJSONObject: d) { defaults.set(data, forKey: orderKey(s, scope: scope)) }
    }

    static func activeOrder(_ s: QzSession, scope: String = "shower") -> [String: Any]? {
        if let data = defaults.data(forKey: orderKey(s, scope: scope)),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] { return obj }
        if scope.isEmpty || scope == "shower",
           let data = defaults.data(forKey: "qz.order.\(owner(s))"),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] { return obj }
        return nil
    }

    static func clearOrder(_ s: QzSession, scope: String = "shower") { defaults.removeObject(forKey: orderKey(s, scope: scope)) }

    static func deviceFromOrder(_ s: QzSession, _ o: [String: Any], defaultName: String = "用水设备") -> QzWaterDevice {
        let mac = (o["mac"] as? String) ?? ""
        let ledger = (o["ledgerMac"] as? String) ?? mac
        let project = (o["projectId"] as? String) ?? ""
        let ble: Bool? = o["isBle"].flatMap { v in
            if let b = v as? Bool { return b }
            if let n = v as? Int { return n != 0 }
            if let d = v as? Double { return d != 0 }
            if let str = v as? String { return str == "1" || str.lowercased() == "true" }
            return nil
        }
        return QzWaterDevice(name: (o["deviceName"] as? String) ?? (o["name"] as? String) ?? defaultName,
                             mac: mac, sn: (o["sn"] as? String) ?? "", id: (o["deviceId"] as? String) ?? "",
                             projectId: project.isEmpty ? s.projectId : project,
                             smallTypeId: intVal(o["smallTypeId"]), bigTypeId: intVal(o["bigTypeId"]),
                             isBle: ble, favourite: (o["favourite"] as? Bool) ?? false,
                             activeOrder: (o["order"] as? String) ?? "", owner: true,
                             autoEndAt: (o["autoEnd"] as? Double) ?? 0, ledgerMac: ledger,
                             peripheralId: (o["peripheralId"] as? String) ?? "",
                             bigTypeName: (o["bigTypeName"] as? String) ?? "",
                             smallTypeName: (o["smallTypeName"] as? String) ?? "",
                             accountId: (o["accountId"] as? String) ?? "",
                             realMac: (o["realMac"] as? String) ?? "")
    }

    // 蓝牙会话
    private static func bleKey(_ s: QzSession, scope: String) -> String { "qz.ble.\(owner(s))\(scopeSuffix(scope))" }

    static func saveBleSession(_ s: QzSession, scope: String = "shower", session: QzBleSession, startedAt: Double) {
        defaults.set(session.jsonString(), forKey: bleKey(s, scope: scope))
    }

    static func bleSession(_ s: QzSession, scope: String = "shower") -> QzBleSession? {
        if let raw = defaults.string(forKey: bleKey(s, scope: scope)), let parsed = QzBleSession.parse(raw) { return parsed }
        if scope.isEmpty || scope == "shower", let raw = defaults.string(forKey: "qz.ble.\(owner(s))"), let parsed = QzBleSession.parse(raw) { return parsed }
        return nil
    }

    static func clearBleSession(_ s: QzSession, scope: String = "shower") { defaults.removeObject(forKey: bleKey(s, scope: scope)) }

    static func autoEndAt(_ s: QzSession, scope: String = "shower") -> Double { defaults.double(forKey: "qz.autoe.\(owner(s))\(scopeSuffix(scope))") }
    static func setAutoEndAt(_ s: QzSession, _ v: Double, scope: String = "shower") { defaults.set(v, forKey: "qz.autoe.\(owner(s))\(scopeSuffix(scope))") }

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
    var projectId: String? = nil
    var accountId: String? = nil
    var scope: String? = nil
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
