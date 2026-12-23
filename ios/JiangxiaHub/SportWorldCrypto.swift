import Foundation
import Security
import CommonCrypto
import CryptoKit
import zlib

struct SwDevice {
    let platform: String
    let deviceId: String
    let deviceName: String
    let osVersion: String
    let logicPixel: String
    let physicPixel: String
    let cpuModel: String
    let appInstallTime: Int
}

struct SwEnvelope {
    let json: String
    let container: Data
    let reqKey: String
    let tsMs: Int
    let keyData: [String]
}

enum SportWorldCrypto {
    static let keyDataOne = "nhang.school"
    static let keyDataTwo = "5K0E8400-E29"
    static let keyDataThree = "597DEA1AFB49"
    static let saltAlphabet = Array("+kot8A*B45jF6CD@a!UVWubcdKLZ{efgMpNOxyz01PQ}Rn)Tvw23XYh(iG7rsEqJHI9+Slm/")
    static let tokenSignSuffix = "2slhe02lsfiwowlcixisla_sls-_slaor"
    static let salt = tokenSignSuffix
    static let iosAppVersion = "7.3.40"
    static let androidAppVersion = "7.3.92"
    static let uaIos = "SWCampus/7.3.40 (iPhone; iOS 18.1; Scale/3.00)"
    static let uaAndroid = "okhttp/4.12.0"
    private static let rsaPkcs1B64 = "MIGJAoGBALmmqVPOwY1mTVHGEfg7jHck1MNXsVtUfrqY99bm/W2cjLi3LvG/wMYwbhmf9O+y3CUlZ5g4AMd2Ly4XbWUloG/O8+1USGJ8ddmrzbl8j2EZi0OhpVCYI381+zZ0qa3z1cOuG2XdJnE7pO6Y4JNC37miqMXYmjejVi2QDIbONomfAgMBAAE="

    private static let rsaPublicKey: SecKey? = {
        guard let der = Data(base64Encoded: rsaPkcs1B64) else { return nil }
        let attrs: [String: Any] = [kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
                                    kSecAttrKeyClass as String: kSecAttrKeyClassPublic]
        var err: Unmanaged<CFError>?
        return SecKeyCreateWithData(der as CFData, attrs as CFDictionary, &err)
    }()

    static func md5Hex(_ data: Data) -> String {
        Insecure.MD5.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
    static func md5Hex(_ s: String) -> String { md5Hex(Data(s.utf8)) }
    static func nowMs() -> Int { Int(Date().timeIntervalSince1970 * 1000) }
    static func base64(_ data: Data) -> String { data.base64EncodedString() }
    static func base64Decode(_ s: String) -> Data? { Data(base64Encoded: s) }

    private static func randomFragment(_ n: Int) -> String {
        String((0..<n).map { _ in saltAlphabet.randomElement()! })
    }
    static func reqKey() -> String { randomFragment(16) }
    static func normalizeRawKeyData(_ value: String) -> String {
        let bytes = Array(value.utf8)
        if bytes.count <= 7 { return value + randomFragment(12 - bytes.count) }
        if bytes.count >= 13 { return String(decoding: bytes[(bytes.count - 12)..<bytes.count], as: UTF8.self) }
        return value
    }
    static func keyDataFourFromMs(_ ms: Double) -> String {
        normalizeRawKeyData(String(format: "%.6f", ms))
    }

    static func aesEncrypt(_ key: Data, _ data: Data) -> Data? { cryptoAes(kCCEncrypt, key, data) }
    static func aesDecrypt(_ key: Data, _ data: Data) -> Data? { cryptoAes(kCCDecrypt, key, data) }
    private static func cryptoAes(_ op: Int, _ key: Data, _ data: Data) -> Data? {
        guard key.count == 16 else { return nil }
        let dataCount = data.count
        let outCount = dataCount + kCCBlockSizeAES128
        var out = Data(count: outCount)
        var outLen = 0
        let status = out.withUnsafeMutableBytes { outRaw -> CCCryptorStatus in
            data.withUnsafeBytes { inRaw -> CCCryptorStatus in
                key.withUnsafeBytes { keyRaw -> CCCryptorStatus in
                    CCCrypt(CCOperation(op), CCAlgorithm(kCCAlgorithmAES), CCOptions(kCCOptionPKCS7Padding),
                            keyRaw.baseAddress, kCCKeySizeAES128, nil,
                            inRaw.baseAddress, dataCount, outRaw.baseAddress, outCount, &outLen)
                }
            }
        }
        guard status == kCCSuccess else { return nil }
        return Data(out.prefix(outLen))
    }
    static func rsaEncrypt(_ data: Data) -> Data? {
        guard let key = rsaPublicKey else { return nil }
        var err: Unmanaged<CFError>?
        guard let out = SecKeyCreateEncryptedData(key, .rsaEncryptionPKCS1, data as CFData, &err) else { return nil }
        return out as Data
    }
    static func rsaRecoveredDigest(_ responseS: String) -> String? {
        guard let key = rsaPublicKey, let sig = Data(base64Encoded: responseS) else { return nil }
        var err: Unmanaged<CFError>?
        guard let emData = SecKeyCreateDecryptedData(key, .rsaEncryptionRaw, sig as CFData, &err) else { return nil }
        let em = [UInt8](emData as Data)
        guard em.count >= 2, em[0] == 0, em[1] == 1 else { return nil }
        guard let zero = em[2...].firstIndex(of: 0), zero >= 10 else { return nil }
        for i in 2..<zero where em[i] != 0xFF { return nil }
        let digest = Array(em[(zero + 1)...])
        guard digest.count == 32 else { return nil }
        guard digest.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else { return nil }
        return String(decoding: digest, as: UTF8.self)
    }

    final class EnvelopeSession {
        private var four: String?
        init(four: String? = nil) { self.four = four }
        func keyData() -> [String] {
            if four == nil { four = keyDataFourFromMs(Double(nowMs())) }
            return [keyDataOne, keyDataTwo, keyDataThree, four!]
        }
    }
    private static func container(_ dataB64: String, _ ts: Int, _ kd: [String]) -> Data {
        let s = "{\"data\":\"\(dataB64)\",\"timeStamp\":\(ts),\"platform\":1,\"keyDataOne\":\"\(kd[0])\",\"keyDataTwo\":\"\(kd[1])\",\"keyDataThree\":\"\(kd[2])\",\"keyDataFour\":\"\(kd[3])\"}"
        return Data(s.utf8)
    }
    static func buildEnvelope(_ session: EnvelopeSession, _ plain: String, order: String = "insert", tsMs: Int? = nil) -> SwEnvelope? {
        let ts = tsMs ?? nowMs()
        let kd = session.keyData()
        let dataB64 = base64(Data(plain.utf8))
        let cont = container(dataB64, ts, kd)
        let rk = reqKey()
        guard let dData = aesEncrypt(Data(rk.utf8), cont) else { return nil }
        let d = base64(dData), h = md5Hex(cont)
        guard let kData = rsaEncrypt(Data(rk.utf8)) else { return nil }
        let k = base64(kData)
        let json = order == "observed"
            ? "{\"k\":\"\(k)\",\"p\":101,\"d\":\"\(d)\",\"h\":\"\(h)\",\"t\":0}"
            : "{\"d\":\"\(d)\",\"h\":\"\(h)\",\"k\":\"\(k)\",\"p\":101,\"t\":0}"
        return SwEnvelope(json: json, container: cont, reqKey: rk, tsMs: ts, keyData: kd)
    }
    static func nativeTokenSign(uid: Int, token: String, tsMs: Int) -> String {
        md5Hex("timeStamp=\(tsMs)&token=\(token)&uid=\(uid)\(tokenSignSuffix)")
    }
    static func buildHeader(device: SwDevice, uid: Int, token: String, tsMs: Int? = nil) -> String {
        let ts = tsMs ?? nowMs()
        let nonce = UUID().uuidString.uppercased()
        let sign = nativeTokenSign(uid: uid, token: token, tsMs: ts)
        var m: [String: Any] = [:]
        if device.platform == "android" {
            m["Accept"] = "application/json"; m["Content-Type"] = "application/json"; m["appVersion"] = androidAppVersion
            m["osType"] = "0"; m["DeviceId"] = device.deviceId; m["osVersion"] = device.osVersion; m["deviceName"] = device.deviceName
            m["IMEI"] = ""; m["logicPixel"] = device.logicPixel; m["physicPixel"] = device.physicPixel
            m["androidId"] = ""; m["blMac"] = ""; m["wifiMac"] = ""; m["cpuModel"] = device.cpuModel
            m["isRoot"] = false; m["appUpdateTime"] = device.appInstallTime; m["appInstallTime"] = device.appInstallTime
            m["nonce"] = nonce; m["timeStamp"] = ts; m["CustomDeviceId"] = "\(device.deviceId)_android_sportsWorld_campus"
            m["uid"] = uid; m["token"] = token; m["studentId"] = uid; m["tokenSign"] = sign
        } else {
            m["osType"] = "1"; m["DeviceId"] = device.deviceId; m["deviceName"] = device.deviceName
            m["CustomDeviceId"] = "\(device.deviceId)_iOS_sportsWorld_campus"; m["osVersion"] = device.osVersion
            m["logicPixel"] = device.logicPixel; m["physicPixel"] = device.physicPixel; m["cpuModel"] = device.cpuModel
            m["appVersion"] = iosAppVersion; m["isRoot"] = false; m["appInstallTime"] = device.appInstallTime
            m["nonce"] = nonce
            if uid >= 1 { m["uid"] = uid; if !token.isEmpty { m["token"] = token } }
            m["timeStamp"] = ts; m["studentId"] = uid >= 1 ? uid : 0
            if uid >= 1 && !token.isEmpty { m["tokenSign"] = sign }
        }
        if let data = try? JSONSerialization.data(withJSONObject: m, options: []),
           let s = String(data: data, encoding: .utf8) { return s }
        return "{}"
    }

    private static func cStringBytes(_ s: String) -> [UInt8] {
        let b = Array(s.utf8)
        if let i = b.firstIndex(of: 0) { return Array(b[0..<i]) }
        return b
    }
    static func fold32(_ value: String) -> UInt32 {
        var h: UInt32 = 0
        for b in cStringBytes(value) {
            h = (((h & 0x00FFFFFF) << 8) | UInt32(b)) ^ (h >> 24)
        }
        return h
    }
    private static func ror32(_ v: UInt32, _ bits: UInt32) -> UInt32 { (v >> bits) | (v << (32 - bits)) }
    static func derivePaesKey(_ one: String, _ two: String, _ three: String, _ four: String) -> Data {
        let a = fold32(one), b = fold32(two), c = fold32(three), d = fold32(four)
        var w9 = c ^ a
        var w10 = w9 ^ ror32(w9, 24)
        w9 = w10 ^ ror32(w9, 8)
        w10 = w9 ^ b
        w9 ^= d
        var w8 = d ^ b
        var w11 = w8 ^ ror32(w8, 24)
        w8 = w11 ^ ror32(w8, 8)
        w11 = w8 ^ a
        w8 ^= c
        var w12 = w8 & w10
        w11 ^= w12
        w12 = w8 | w9
        w8 ^= w9
        w10 ^= w12
        w8 = w10 ^ (~w8)
        w12 = w8 ^ w11
        w8 |= w11
        w8 ^= w10
        w10 = w12 & (~w10)
        w9 ^= w10
        var out = Data()
        for v in [w9, w8, w12, w11] {
            var le = v.littleEndian
            withUnsafeBytes(of: &le) { out.append(contentsOf: $0) }
        }
        return out
    }
    static func decryptResponse(_ raw: String, key: Data) -> [String: Any]? {
        guard var obj = (try? JSONSerialization.jsonObject(with: Data(raw.utf8))) as? [String: Any] else { return nil }
        if let resp = obj["resp"] {
            if let s = resp as? String, let parsed = (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [String: Any] { obj = parsed }
            else if let d = resp as? [String: Any] { obj = d }
        }
        guard let r = obj["r"] as? String, let s = obj["s"] as? String, let v = obj["v"],
              let ver = Int("\(v)"), ver == 101 else { return obj }
        guard let expected = rsaRecoveredDigest(s), let layer1 = base64Decode(r), let layer1Data = aesDecrypt(key, layer1) else { return nil }
        guard md5Hex(layer1Data) == expected else { return nil }
        guard let env = (try? JSONSerialization.jsonObject(with: layer1Data)) as? [String: Any] else { return nil }
        var outer: [String: Any] = env
        if let d = env["d"] as? String, let dData = base64Decode(d), let dec = aesDecrypt(key, dData),
           let parsed = (try? JSONSerialization.jsonObject(with: dec)) as? [String: Any] { outer = parsed }
        if let data = outer["data"] as? String, let decoded = Data(base64Encoded: data),
           let parsed = (try? JSONSerialization.jsonObject(with: decoded)) as? [String: Any] { return parsed }
        return outer
    }
    static func md5UrlSign(_ url: String) -> String {
        md5Hex(url.replacingOccurrences(of: "https://", with: "http://", options: .literal) + salt)
    }
    private static let uploadFieldOrder = ["sportType","totalTime","totalDis","speed","startTime","stopTime","complete","selDistance","unCompleteReason","getPrize","status","uuid","uid","avgStepFreq","totalSteps","selectedUnid","calorie","policy","selRunTime","validDis","validTime","useMobilityTools","errorCode","geeToken","unauthorized","themeId","faceCheck","goalId","address","avgPower","totalAscent"]
    private static func signMap(_ values: [String: String], hasRoomId: Bool) -> [(String,String)] {
        var m: [(String,String)] = []
        for k in uploadFieldOrder { if let v = values[k] { m.append((k,v)) } }
        if hasRoomId, let v = values["roomId"] { m.append(("roomId", v)) }
        return m.filter { $0.0.lowercased() != "signature" }
    }
    static func originalSign(_ values: [String: String], hasRoomId: Bool = false) -> String {
        signMap(values, hasRoomId: hasRoomId).sorted { $0.0 < $1.0 }.map { "\($0.0)=\($0.1)" }.joined(separator: "&")
    }
    static func uploadSignature(_ values: [String: String], hasRoomId: Bool = false) -> String {
        let q = signMap(values, hasRoomId: hasRoomId).sorted { $0.0.lowercased() < $1.0.lowercased() }.map { "\($0.0)=\($0.1)" }.joined(separator: "&")
        return md5Hex(q + salt)
    }

    static func gzip(_ data: Data) -> Data {
        var stream = z_stream()
        let initStatus = deflateInit2_(&stream, Z_DEFAULT_COMPRESSION, Z_DEFLATED, 31, 8, Z_DEFAULT_STRATEGY, zlibVersion(), Int32(MemoryLayout<z_stream>.size))
        guard initStatus == Z_OK else { return data }
        var out = Data()
        let chunk = 16384
        var buffer = [UInt8](repeating: 0, count: chunk)
        data.withUnsafeBytes { raw in
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: raw.baseAddress!.assumingMemoryBound(to: Bytef.self))
            stream.avail_in = uInt(data.count)
            var done = false
            while !done {
                let rc: Int32 = buffer.withUnsafeMutableBytes { outRaw in
                    stream.next_out = outRaw.bindMemory(to: Bytef.self).baseAddress
                    stream.avail_out = uInt(chunk)
                    let code = deflate(&stream, Z_FINISH)
                    let produced = chunk - Int(stream.avail_out)
                    if produced > 0, let base = outRaw.bindMemory(to: UInt8.self).baseAddress {
                        out.append(base, count: produced)
                    }
                    return code
                }
                if rc == Z_STREAM_END || rc != Z_OK { done = true }
            }
        }
        deflateEnd(&stream)
        return out
    }
    static func gzipBase64(_ s: String) -> String { base64(gzip(Data(s.utf8))) }

    // MARK: 坐标系
    private static let A = 6378245.0, EE = 0.00669342162296594323
    private static func outOfChina(_ lat: Double, _ lng: Double) -> Bool {
        lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271
    }
    private static func transformLat(_ x: Double, _ y: Double) -> Double {
        var r = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        r += (20.0 * sin(6.0 * x * .pi) + 20.0 * sin(2.0 * x * .pi)) * 2.0 / 3.0
        r += (20.0 * sin(y * .pi) + 40.0 * sin(y / 3.0 * .pi)) * 2.0 / 3.0
        r += (160.0 * sin(y / 12.0 * .pi) + 320.0 * sin(y * .pi / 30.0)) * 2.0 / 3.0
        return r
    }
    private static func transformLng(_ x: Double, _ y: Double) -> Double {
        var r = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        r += (20.0 * sin(6.0 * x * .pi) + 20.0 * sin(2.0 * x * .pi)) * 2.0 / 3.0
        r += (20.0 * sin(x * .pi) + 40.0 * sin(x / 3.0 * .pi)) * 2.0 / 3.0
        r += (150.0 * sin(x / 12.0 * .pi) + 300.0 * sin(x / 30.0 * .pi)) * 2.0 / 3.0
        return r
    }
    static func wgs84ToGcj02(_ lat: Double, _ lng: Double) -> (Double, Double) {
        if outOfChina(lat, lng) { return (lat, lng) }
        var dLat = transformLat(lng - 105.0, lat - 35.0)
        var dLng = transformLng(lng - 105.0, lat - 35.0)
        let radLat = lat / 180.0 * .pi
        var magic = sin(radLat); magic = 1 - EE * magic * magic
        let sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * .pi)
        dLng = (dLng * 180.0) / (A / sqrtMagic * cos(radLat) * .pi)
        return (lat + dLat, lng + dLng)
    }
    static func gcj02ToBd09(_ lat: Double, _ lng: Double) -> (Double, Double) {
        let z = sqrt(lng * lng + lat * lat) + 0.00002 * sin(lat * .pi * 3000.0 / 180.0)
        let theta = atan2(lat, lng) + 0.000003 * cos(lng * .pi * 3000.0 / 180.0)
        return (z * sin(theta) + 0.006, z * cos(theta) + 0.0065)
    }
    static func bd09ToGcj02(_ lat: Double, _ lng: Double) -> (Double, Double) {
        let x = lng - 0.0065, y = lat - 0.006
        let z = sqrt(x * x + y * y) - 0.00002 * sin(y * .pi * 3000.0 / 180.0)
        let theta = atan2(y, x) - 0.000003 * cos(x * .pi * 3000.0 / 180.0)
        return (z * sin(theta), z * cos(theta))
    }
    static func wgs84ToBd09(_ lat: Double, _ lng: Double) -> (Double, Double) {
        let g = wgs84ToGcj02(lat, lng)
        return gcj02ToBd09(g.0, g.1)
    }
    static func gcj02ToWgs84(_ lat: Double, _ lng: Double) -> (Double, Double) {
        if outOfChina(lat, lng) { return (lat, lng) }
        var wLat = lat, wLng = lng
        for _ in 0..<6 {
            let g = wgs84ToGcj02(wLat, wLng)
            wLat += lat - g.0; wLng += lng - g.1
        }
        return (wLat, wLng)
    }
    static func bd09ToWgs84(_ lat: Double, _ lng: Double) -> (Double, Double) {
        let g = bd09ToGcj02(lat, lng)
        return gcj02ToWgs84(g.0, g.1)
    }
    static func haversineMeters(_ lat1: Double, _ lng1: Double, _ lat2: Double, _ lng2: Double) -> Double {
        let r = 6371000.0
        let dLat = (lat2 - lat1) * .pi / 180.0, dLng = (lng2 - lng1) * .pi / 180.0
        let a = sin(dLat / 2) * sin(dLat / 2) + cos(lat1 * .pi / 180.0) * cos(lat2 * .pi / 180.0) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}
