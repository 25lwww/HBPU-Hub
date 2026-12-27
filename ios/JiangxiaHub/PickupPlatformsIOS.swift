import Foundation
import CryptoKit
import Security

struct PickupVerificationRequiredIOS: Error {
    let platform: String
    let url: String
    let cookies: [String: String]
}

/// iOS 快递平台账号管理：凭证用 Keychain 密钥 + AES-GCM 加密后保存在 UserDefaults。
final class PickupPlatformsIOS {
    static let shared = PickupPlatformsIOS()
    let taobao = TBTaobaoAdapter()
    let pdd = PDDAdapter()
    let sf = SFAdapter()
    private let keyTag = "edu.fjjxu.hub.pickup.accounts.key"

    private func key() -> SymmetricKey {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: keyTag, kSecReturnData as String: true]
        var out: CFTypeRef?
        if SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data { return SymmetricKey(data: d) }
        let k = SymmetricKey(size: .bits256)
        let raw = k.withUnsafeBytes { Data($0) }
        let add: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: keyTag, kSecValueData as String: raw]
        SecItemDelete(add as CFDictionary); SecItemAdd(add as CFDictionary, nil)
        return k
    }
    private func loadData<T: Decodable>(_ name: String, as type: T.Type) -> T? {
        guard let raw = UserDefaults.standard.data(forKey: "pickup_acc_" + name),
              let box = try? AES.GCM.SealedBox(combined: raw), let plain = try? AES.GCM.open(box, using: key()) else { return nil }
        return try? JSONDecoder().decode(T.self, from: plain)
    }
    private func saveData<T: Encodable>(_ name: String, _ value: T) {
        guard let plain = try? JSONEncoder().encode(value), let sealed = try? AES.GCM.seal(plain, using: key()), let combined = sealed.combined else { return }
        UserDefaults.standard.set(combined, forKey: "pickup_acc_" + name)
    }
    var hasTaobao: Bool { loadData("taobao", as: TBPickupCredential.self) != nil }
    var hasPdd: Bool { loadData("pdd", as: PDDCredential.self) != nil }
    var hasSf: Bool { loadData("sf", as: SFPickupCredential.self) != nil }

    func sendCode(_ platform: String, phone: String, payload: [String: String] = [:]) async throws {
        switch platform {
        case "taobao": try await taobao.sendSmsCode(phone: phone, payload: payload)
        case "pdd": try await pdd.sendSmsCode(phone: phone, payload: payload)
        default: try await sf.sendSmsCode(phone: phone, payload: payload)
        }
    }
    func login(_ platform: String, phone: String, code: String) async throws {
        do {
            switch platform {
            case "taobao": saveData("taobao", try await taobao.loginWithSmsCode(phone: phone, code: code))
            case "pdd": saveData("pdd", try await pdd.loginWithSmsCode(phone: phone, code: code))
            default: saveData("sf", try await sf.loginWithSmsCode(phone: phone, code: code))
            }
        } catch let e as TBPickupError {
            if case .needsVerification(_, let url, let cookies) = e {
                throw PickupVerificationRequiredIOS(platform: platform, url: url, cookies: cookies)
            }
            throw e
        } catch let e as PDDError {
            if case .needsVerification(_, let url, let cookies) = e {
                throw PickupVerificationRequiredIOS(platform: platform, url: url, cookies: cookies)
            }
            throw e
        } catch let e as SFPickupError {
            if case .needsVerification(let url, let cookies) = e {
                throw PickupVerificationRequiredIOS(platform: platform, url: url, cookies: cookies)
            }
            throw e
        }
    }

    /// WebView 完成安全验证后，把网页 Cookie 交回平台适配器完成登录并保存凭证。
    func completeVerification(platform: String, cookies: [String: String]) async throws -> String {
        switch platform {
        case "taobao":
            saveData("taobao", try await taobao.completeVerification(cookies: cookies))
        case "pdd":
            saveData("pdd", try await pdd.completeVerification(cookies: cookies))
        default:
            saveData("sf", try await sf.completeVerification(cookies: cookies))
        }
        return platform
    }
    func syncAll() async -> String {
        var msgs: [String] = []
        if let c = loadData("taobao", as: TBPickupCredential.self) {
            do {
                _ = try await taobao.checkAlive(credential: c)
                var page = 1; var n = 0
                while page <= 10 {
                    let list = try await taobao.fetchExpressList(credential: c, page: page)
                    if list.isEmpty { break }
                    for p in list {
                        var code = p.code
                        if code.isEmpty { code = (try? await taobao.fetchPickupCode(credential: c, item: p)) ?? "" }
                        if !code.isEmpty { PickupStoreIOS.upsert(platform: "淘宝", station: p.station, code: code, time: Double(p.arrivedAt) / 1000.0, picked: p.pickedAt != nil); n += 1 }
                    }
                    if list.count < taobao.pageSize { break }; page += 1
                }
                msgs.append("淘宝: \(n) 条")
            } catch { msgs.append("淘宝: \(error.localizedDescription)") }
        }
        if let c = loadData("pdd", as: PDDCredential.self) {
            do {
                _ = try await pdd.checkAlive(c)
                var page = 1; var n = 0
                while page <= 10 {
                    let list = try await pdd.fetchExpressList(c, page: page)
                    if list.isEmpty { break }
                    for p in list {
                        var code = p.code
                        if code.isEmpty { code = (try? await pdd.fetchPickupCode(c, item: p)) ?? "" }
                        if !code.isEmpty { PickupStoreIOS.upsert(platform: "拼多多", station: p.station, code: code, time: Double(p.arrivedAt) / 1000.0, picked: p.pickedAt != nil); n += 1 }
                    }
                    if list.count < pdd.pageSize { break }; page += 1
                }
                msgs.append("拼多多: \(n) 条")
            } catch { msgs.append("拼多多: \(error.localizedDescription)") }
        }
        if let c = loadData("sf", as: SFPickupCredential.self) {
            do {
                _ = try await sf.checkAlive(credential: c)
                var page = 1; var n = 0
                while page <= 10 {
                    let list = try await sf.fetchExpressList(credential: c, page: page)
                    if list.isEmpty { break }
                    for p in list {
                        var code = p.code
                        if code.isEmpty { code = (try? await sf.fetchPickupCode(credential: c, item: p)) ?? "" }
                        if !code.isEmpty { PickupStoreIOS.upsert(platform: "顺丰", station: p.station, code: code, time: Double(p.arrivedAt) / 1000.0, picked: p.pickedAt != nil); n += 1 }
                    }
                    if list.count < sf.pageSize { break }; page += 1
                }
                msgs.append("顺丰: \(n) 条")
            } catch { msgs.append("顺丰: \(error.localizedDescription)") }
        }
        return msgs.isEmpty ? "还没有登录任何平台账号" : "同步完成：" + msgs.joined(separator: "；")
    }
    func exportAccounts() -> String {
        // 与 Android 统一：JSON 数组 [{source,token,extra,capturedAt}]
        var out: [[String: Any]] = []
        if let c = loadData("taobao", as: TBPickupCredential.self) {
            out.append(["source": "TAOBAO", "token": c.token, "extra": c.extra, "capturedAt": NSNumber(value: c.capturedAt)])
        }
        if let c = loadData("pdd", as: PDDCredential.self) {
            out.append(["source": "PDD", "token": c.token, "extra": c.extra, "capturedAt": NSNumber(value: c.capturedAt)])
        }
        if let c = loadData("sf", as: SFPickupCredential.self) {
            out.append(["source": "SF", "token": c.token, "extra": c.extra, "capturedAt": NSNumber(value: c.capturedAt)])
        }
        return (try? JSONSerialization.data(withJSONObject: out)).flatMap { String(data: $0, encoding: .utf8) } ?? "[]"
    }
    func importAccounts(_ json: String) {
        guard let data = json.data(using: .utf8), let root = try? JSONSerialization.jsonObject(with: data) else { return }
        // 兼容旧版 iOS 备份：{"taobao":"<base64>","pdd":"<base64>","sf":"<base64>"}
        if let obj = root as? [String: String] {
            if let s = obj["taobao"], let d = Data(base64Encoded: s), let c = try? JSONDecoder().decode(TBPickupCredential.self, from: d) { saveData("taobao", c) }
            if let s = obj["pdd"], let d = Data(base64Encoded: s), let c = try? JSONDecoder().decode(PDDCredential.self, from: d) { saveData("pdd", c) }
            if let s = obj["sf"], let d = Data(base64Encoded: s), let c = try? JSONDecoder().decode(SFPickupCredential.self, from: d) { saveData("sf", c) }
            return
        }
        // Android 备份/新版 iOS：数组
        guard let arr = root as? [[String: Any]] else { return }
        for o in arr {
            guard let source = (o["source"] as? String)?.uppercased(),
                  let token = o["token"] as? String, !token.isEmpty else { continue }
            var extra: [String: String] = [:]
            if let e = o["extra"] as? [String: Any] {
                for (k, v) in e { extra[k] = (v as? String) ?? "\(v)" }
            }
            let capturedAt = (o["capturedAt"] as? NSNumber)?.int64Value ?? 0
            switch source {
            case "TAOBAO":
                saveData("taobao", TBPickupCredential(source: .taobao, token: token, extra: extra, capturedAt: capturedAt))
            case "PDD":
                saveData("pdd", PDDCredential(source: .pdd, token: token, extra: extra, capturedAt: capturedAt))
            case "SF":
                saveData("sf", SFPickupCredential(source: .sf, token: token, extra: extra, capturedAt: capturedAt))
            default:
                break
            }
        }
    }

    func taobaoIdentity() async throws -> TBIdentityCode {
        guard let c = loadData("taobao", as: TBPickupCredential.self) else { throw TBPickupError.loginFailed("请先登录淘宝/菜鸟") }
        return try await taobao.fetchIdentityCode(credential: c)
    }
    func track(_ no: String, phoneTail: String) async -> String {
        if let c = loadData("taobao", as: TBPickupCredential.self), taobao.supportsTrackingSearch {
            if let d = try? await taobao.searchByTrackingNo(credential: c, trackingNo: no, phoneTail: phoneTail.isEmpty ? nil : phoneTail) {
                return [d.courier, d.statusDesc, d.trackingNo].compactMap { $0 }.joined(separator: " · ") + "\n" + d.tracks.suffix(5).map { "\($0.time) \($0.description)" }.joined(separator: "\n")
            }
        }
        if let c = loadData("pdd", as: PDDCredential.self), pdd.supportsTrackingSearch {
            if let d = try? await pdd.searchByTrackingNo(c, trackingNo: no, phoneTail: phoneTail.isEmpty ? nil : phoneTail) {
                return [d.courier, d.statusDesc, d.trackingNo].compactMap { $0 }.joined(separator: " · ") + "\n" + d.tracks.suffix(5).map { "\($0.time) \($0.description)" }.joined(separator: "\n")
            }
        }
        if let c = loadData("sf", as: SFPickupCredential.self), sf.supportsTrackingSearch {
            if let d = try? await sf.searchByTrackingNo(credential: c, trackingNo: no, phoneTail: phoneTail.isEmpty ? nil : phoneTail) {
                return [d.courier, d.statusDesc, d.trackingNo].compactMap { $0 }.joined(separator: " · ") + "\n" + d.tracks.suffix(5).map { "\($0.time) \($0.description)" }.joined(separator: "\n")
            }
        }
        return "没有已登录且支持单号查询的平台，或查询失败"
    }
}
