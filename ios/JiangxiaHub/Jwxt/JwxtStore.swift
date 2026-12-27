import Foundation
import Security

enum JwxtStore {
    private static let service = "edu.fjjxu.hub.jwxt"
    private static let accountKey = "credentials"

    private static var baseQuery: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: accountKey]
    }

    @discardableResult
    static func saveCredentials(account: String, password: String) -> Bool {
        SecItemDelete(baseQuery as CFDictionary)
        let payload = "\(account)\u{1F}\(password)"
        guard let data = payload.data(using: .utf8) else { return false }
        var add = baseQuery
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        return SecItemAdd(add as CFDictionary, nil) == errSecSuccess
    }

    static func loadCredentials() -> (account: String, password: String)? {
        var query = baseQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data,
              let text = String(data: data, encoding: .utf8) else { return nil }
        let parts = text.components(separatedBy: "\u{1F}")
        guard parts.count >= 2 else { return nil }
        return (parts[0], parts[1])
    }

    static func clear() {
        SecItemDelete(baseQuery as CFDictionary)
    }
}
