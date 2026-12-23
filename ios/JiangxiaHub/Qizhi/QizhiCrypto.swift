import Foundation
import CommonCrypto
import CryptoKit

// 移植自 LinYu（https://github.com/yehu-imei/linyu），MIT，见 third_party/linyu/LICENSE

func qzMD5Hex(_ text: String) -> String {
    let data = Data(text.utf8)
    var digest = [UInt8](repeating: 0, count: Int(CC_MD5_DIGEST_LENGTH))
    data.withUnsafeBytes { raw in
        _ = CC_MD5(raw.baseAddress, CC_LONG(data.count), &digest)
    }
    return digest.map { String(format: "%02x", $0) }.joined()
}

enum KlcxkjSigner {
    private static let outerKey = "&key=sign-kailu-855c74a88b8b494187c99b08b8c9a744"

    static func signParams(sessionKey: String, raw: String) -> String? {
        if sessionKey.isEmpty { return nil }
        let inner = qzMD5Hex(raw + "&key=" + sessionKey)
        return qzMD5Hex(inner + outerKey)
    }
}

enum BleSignBuilder {
    private static func rawOf(_ params: [String: String?]) -> String {
        params.keys.sorted().map { k in
            guard let v = params[k] ?? nil else { return "" }
            return k + v
        }.joined()
    }

    static func macType(_ type: Int, _ a1: Int) -> String {
        String(format: "%02x%02x", type & 0xFF, a1 & 0xFF)
    }

    static func signRateOrder(loginCode: String, telephone: String, deviceId: String, xfModel: String, randomNumber: String) -> String? {
        KlcxkjSigner.signParams(sessionKey: loginCode, raw: rawOf([
            "telephone": telephone, "deviceId": deviceId, "xfModel": xfModel, "randomNumber": randomNumber.lowercased()
        ]))
    }

    static func signUpload(loginCode: String, telephone: String, xfData: String) -> String? {
        KlcxkjSigner.signParams(sessionKey: loginCode, raw: rawOf([
            "loginCode": loginCode, "telephone": telephone, "xfData": xfData.lowercased()
        ]))
    }

    static func signFail(loginCode: String, telephone: String, consumeDate: String) -> String? {
        KlcxkjSigner.signParams(sessionKey: loginCode, raw: rawOf([
            "consumeDate": consumeDate, "loginCode": loginCode, "telephone": telephone
        ]))
    }
}

enum MacFormat {
    static func normalize(_ mac: String) -> String? {
        let hex = mac.filter { $0.isLetter || $0.isNumber }
        if hex.count != 12 { return nil }
        let ok = hex.allSatisfy { ch in
            guard let v = ch.unicodeScalars.first?.value else { return false }
            return (v >= 48 && v <= 57) || (v >= 65 && v <= 70) || (v >= 97 && v <= 102)
        }
        if !ok { return nil }
        return hex.uppercased()
    }

    static func lookupVariants(_ mac: String) -> [String] {
        guard let canon = normalize(mac) else { return [mac] }
        var out = [mac]
        if let derived = publicAddressOf(canon), derived.lowercased() != mac {
            out.append(derived.lowercased())
        }
        return out
    }

    static func publicAddressOf(_ mac: String) -> String? {
        guard let canon = normalize(mac) else { return nil }
        let prefix = String(canon.prefix(2))
        guard let first = Int(prefix, radix: 16) else { return nil }
        if first & 0xC0 == 0 { return nil }
        return String(format: "%02X", first & 0x3F) + canon.dropFirst(2)
    }

    static func connectAddressFor(_ ledgerMac: String) -> String {
        guard let canon = normalize(ledgerMac) else { return ledgerMac }
        guard let first = Int(canon.prefix(2), radix: 16) else { return ledgerMac }
        if first & 0xC0 != 0 { return canon }
        return String(format: "%02X", first | 0xC0) + canon.dropFirst(2)
    }
}

enum BleFrame {
    static let head: UInt8 = 0x60
    static let tail: UInt8 = 0x16
    static let wireStart: UInt8 = 0x23
    static let wireEnd: UInt8 = 0x0A
    private static let flag: UInt8 = 0x80

    static func build(cmd: UInt8, data: [UInt8] = []) -> [UInt8] {
        let len = data.count + 3
        var frame = [UInt8](repeating: 0, count: data.count + 8)
        frame[0] = head
        frame[1] = 0
        frame[2] = UInt8(len)
        frame[3] = flag
        frame[4] = cmd
        frame[5] = 0
        for (i, b) in data.enumerated() { frame[6 + i] = b }
        var sum = 0
        for b in data { sum += Int(b) }
        frame[6 + data.count] = UInt8((sum + Int(flag) + Int(cmd)) % 256)
        frame[7 + data.count] = tail
        return frame
    }

    static func toWire(_ frame: [UInt8]) -> [UInt8] {
        let hex = Array(toHex(frame).utf8)
        var out = [UInt8]()
        out.append(wireStart)
        out.append(contentsOf: hex)
        out.append(wireEnd)
        return out
    }

    static func cmdToWire(cmd: UInt8, data: [UInt8] = []) -> [UInt8] {
        toWire(build(cmd: cmd, data: data))
    }

    static func parseWire(_ wire: [UInt8]) -> [UInt8]? {
        guard let last = wire.last, last == wireEnd, !wire.isEmpty else { return nil }
        let start = wire[0] == wireStart ? 1 : 0
        let hexLen = wire.count - start - 1
        if hexLen <= 0 || hexLen % 2 != 0 { return nil }
        let hexBytes = Array(wire[start..<(start + hexLen)])
        guard let text = String(bytes: hexBytes, encoding: .ascii), let frame = fromHex(text) else { return nil }
        return verify(frame) ? frame : nil
    }

    static func verify(_ frame: [UInt8]) -> Bool {
        if frame.count < 8 { return false }
        if frame[0] != head { return false }
        let len = Int(frame[2])
        if frame.count != len + 5 { return false }
        if frame.last != tail { return false }
        let dataLen = len - 3
        if dataLen < 0 { return false }
        var sum = 0
        for i in 0..<dataLen { sum += Int(frame[6 + i]) }
        let expected = (sum + Int(frame[3]) + Int(frame[4])) % 256
        return Int(frame[frame.count - 2]) == expected
    }

    static func payloadOf(_ frame: [UInt8]) -> [UInt8]? {
        if !verify(frame) { return nil }
        let dataLen = Int(frame[2]) - 3
        if dataLen < 0 { return nil }
        return Array(frame[6..<(6 + dataLen)])
    }

    static func cmdOf(_ frame: [UInt8]) -> UInt8 { frame[4] }

    private static let hexChars = Array("0123456789ABCDEF")

    static func toHex(_ bytes: [UInt8]) -> String {
        var out = String()
        out.reserveCapacity(bytes.count * 2)
        for b in bytes {
            out.append(hexChars[Int(b >> 4)])
            out.append(hexChars[Int(b & 0x0F)])
        }
        return out
    }

    static func toHex(_ data: Data) -> String { toHex([UInt8](data)) }

    static func fromHex(_ hex: String) -> [UInt8]? {
        if hex.count % 2 != 0 { return nil }
        let chars = Array(hex)
        var out = [UInt8]()
        out.reserveCapacity(chars.count / 2)
        var i = 0
        while i < chars.count {
            guard let hi = hexVal(chars[i]), let lo = hexVal(chars[i + 1]) else { return nil }
            out.append((hi << 4) | lo)
            i += 2
        }
        return out
    }

    private static func hexVal(_ c: Character) -> UInt8? {
        switch c {
        case "0"..."9": return UInt8(String(c)).map { $0 }
        case "a"..."f": return UInt8(c.unicodeScalars.first!.value - 97 + 10)
        case "A"..."F": return UInt8(c.unicodeScalars.first!.value - 65 + 10)
        default: return nil
        }
    }
}

/// 凯路设备域 AES-128-ECB 解密（结算写回 clData）
enum KlcxkjCrypto {
    private static let key = Array("20210118klcx@002".utf8)

    static func decryptByAes(_ cipher: String) -> String? {
        if cipher.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return nil }
        let decoded = base64Decode(cipher)
        if decoded.isEmpty { return nil }
        let decrypted: [UInt8]
        if decoded.count % 16 == 0 {
            decrypted = aesEcbDecrypt(decoded) ?? decoded
        } else {
            decrypted = decoded
        }
        let text = stripPaddingToText(decrypted)
        return text.isEmpty ? nil : text
    }

    private static func aesEcbDecrypt(_ data: [UInt8]) -> [UInt8]? {
        var out = [UInt8](repeating: 0, count: data.count + kCCBlockSizeAES128)
        var outLen = 0
        // 必须显式指定 ECB：CommonCrypto 默认是 CBC（options=0），
        // Android 端用的是 AES/ECB/NoPadding，两边必须一致，否则 clData 解不出来。
        let status = CCCrypt(CCOperation(kCCDecrypt), CCAlgorithm(kCCAlgorithmAES),
                             CCOptions(kCCOptionECBMode), key, key.count, nil,
                             data, data.count, &out, out.count, &outLen)
        guard status == kCCSuccess else { return nil }
        return Array(out.prefix(outLen))
    }

    private static func stripPaddingToText(_ decrypted: [UInt8]) -> String {
        let n = decrypted.count
        if n == 0 { return "" }
        let last = Int(decrypted[n - 1])
        var effective = decrypted
        if last >= 1 && last <= n {
            let start = n - last
            for i in stride(from: n - 1, through: start, by: -1) {
                if Int(decrypted[i]) != last { return "" }
            }
            effective = Array(decrypted.prefix(n - last))
        }
        if let zero = effective.firstIndex(of: 0) {
            effective = Array(effective.prefix(zero))
        }
        return String(bytes: effective, encoding: .utf8) ?? ""
    }

    private static let b64 = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/")

    private static func base64Decode(_ input: String) -> [UInt8] {
        var out = [UInt8]()
        var quad = [Int](repeating: 0, count: 4)
        var cnt = 0
        for ch in input {
            if ch == "=" { break }
            guard let idx = b64.firstIndex(of: ch) else { break }
            quad[cnt] = idx
            cnt += 1
            if cnt == 4 {
                out.append(UInt8(((quad[0] << 2) | ((quad[1] & 0x30) >> 4)) & 0xFF))
                out.append(UInt8((((quad[1] & 0x0F) << 4) | ((quad[2] & 0x3C) >> 2)) & 0xFF))
                out.append(UInt8((((quad[2] & 0x03) << 6) | quad[3]) & 0xFF))
                cnt = 0
            }
        }
        if cnt == 2 {
            out.append(UInt8(((quad[0] << 2) | ((quad[1] & 0x30) >> 4)) & 0xFF))
        } else if cnt == 3 {
            out.append(UInt8(((quad[0] << 2) | ((quad[1] & 0x30) >> 4)) & 0xFF))
            out.append(UInt8((((quad[1] & 0x0F) << 4) | ((quad[2] & 0x3C) >> 2)) & 0xFF))
        }
        return out
    }
}

struct QzDeviceState {
    let protocolType: String
    let randomNumber: String
    let state: Int
    let devType: Int
    let a1: Int
}

enum QzStateParser {
    static func requestData() -> [UInt8] { [0] }

    static func parse(_ payload: [UInt8]) -> QzDeviceState? {
        if payload.isEmpty || payload[0] != 0x80 { return nil }
        if payload.count == 28 {
            return QzDeviceState(protocolType: "",
                                 randomNumber: BleFrame.toHex(Array(payload[21..<23])),
                                 state: Int(payload[19]),
                                 devType: Int(payload[23]),
                                 a1: Int(payload[24]))
        }
        if payload.count >= 31 {
            return QzDeviceState(protocolType: String(format: "%02X", payload[19]),
                                 randomNumber: BleFrame.toHex(Array(payload[24..<28])),
                                 state: Int(payload[28]),
                                 devType: Int(payload[29]),
                                 a1: Int(payload[30]))
        }
        return nil
    }
}
