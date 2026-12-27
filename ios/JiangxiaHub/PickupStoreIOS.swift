import Foundation
import CryptoKit
import Security

struct PickupItemIOS: Codable, Identifiable, Equatable {
    var id: String = UUID().uuidString
    var platform: String = "手动"
    var station: String = ""
    var code: String = ""
    var picked: Bool = false
    var pickedAt: TimeInterval = 0
    var time: TimeInterval = Date().timeIntervalSince1970
}

enum PickupStoreIOS {
    private static let dataKey = "pickup_secure_ios"
    private static let retentionKey = "pickup_retention_days_ios"
    private static let keyTag = "edu.fjjxu.hub.pickup.key"

    static func retentionDays() -> Int { UserDefaults.standard.object(forKey: retentionKey) as? Int ?? 7 }
    static func setRetentionDays(_ d: Int) { UserDefaults.standard.set(max(1, min(365, d)), forKey: retentionKey) }

    private static func key() -> SymmetricKey {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: keyTag, kSecReturnData as String: true]
        var out: CFTypeRef?
        if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess, let data = out as? Data {
            return SymmetricKey(data: data)
        }
        let k = SymmetricKey(size: .bits256)
        let raw = k.withUnsafeBytes { Data($0) }
        let add: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: keyTag, kSecValueData as String: raw]
        SecItemDelete(add as CFDictionary)
        SecItemAdd(add as CFDictionary, nil)
        return k
    }

    static func load() -> [PickupItemIOS] {
        guard let raw = UserDefaults.standard.data(forKey: dataKey),
              let box = try? AES.GCM.SealedBox(combined: raw),
              let plain = try? AES.GCM.open(box, using: key()),
              let list = try? JSONDecoder().decode([PickupItemIOS].self, from: plain) else { return [] }
        let cutoff = Date().timeIntervalSince1970 - Double(retentionDays()) * 86400
        let kept = list.filter { !($0.picked && $0.pickedAt > 0 && $0.pickedAt < cutoff) }
        if kept.count != list.count { save(kept) }
        return kept
    }

    static func save(_ list: [PickupItemIOS]) {
        guard let plain = try? JSONEncoder().encode(list),
              let sealed = try? AES.GCM.seal(plain, using: key()),
              let combined = sealed.combined else { return }
        UserDefaults.standard.set(combined, forKey: dataKey)
    }

    static func add(platform: String, station: String, code: String) {
        upsert(platform: platform, station: station, code: code)
    }

    static func upsert(platform: String, station: String, code: String, time: TimeInterval = Date().timeIntervalSince1970, picked: Bool = false) {
        if code.isEmpty { return }
        var list = load()
        if list.contains(where: { $0.code == code && $0.station == station }) { return }
        list.insert(PickupItemIOS(platform: platform, station: station, code: code, picked: picked, pickedAt: picked ? time : 0, time: time), at: 0)
        save(list)
    }
}
