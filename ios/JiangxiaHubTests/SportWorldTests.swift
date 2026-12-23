import XCTest
@testable import JiangxiaHub

final class SportWorldTests: XCTestCase {
    private func hex(_ data: Data) -> String { data.map { String(format: "%02x", $0) }.joined() }

    func testCryptoVectors() {
        XCTAssertEqual(SportWorldCrypto.md5Hex("abc"), "900150983cd24fb0d6963f7d28e17f72")
        let key = Data("0123456789abcdef".utf8)
        let data = Data("hello world, this is a test!!".utf8)
        XCTAssertEqual(hex(SportWorldCrypto.aesEncrypt(key, data)!), "c4cf3b785dd429f0d80254ad853d92e1295bc6969a5f029dd83b939da9566c78")
        XCTAssertEqual(SportWorldCrypto.aesDecrypt(key, SportWorldCrypto.aesEncrypt(key, data)!)!, data)
        XCTAssertEqual(SportWorldCrypto.keyDataFourFromMs(1788958186123.4568).utf8.count, 12)
        XCTAssertEqual(SportWorldCrypto.normalizeRawKeyData("5K0E8400-E29B-11D4"), "00-E29B-11D4")
        XCTAssertEqual(SportWorldCrypto.nativeTokenSign(uid: 13056447, token: "TOKENABC", tsMs: 1788958186123), "4a8d163186d91ac7b539a7bb07d457ba")
        let p = SportWorldCrypto.derivePaesKey("nhang.school", "5K0E8400-E29", "597DEA1AFB49", "86123.456789")
        XCTAssertEqual(hex(p), "faaed5a4d99af386a7d3f5d109071f13")
        XCTAssertEqual(SportWorldCrypto.fold32("nhang.school"), 0x61297d61)
    }

    func testSubmitSignatureVectors() {
        let m: [String: String] = [
            "sportType": "3", "totalTime": "1000", "totalDis": "1200", "speed": "1200",
            "startTime": "1700000000000", "stopTime": "1700000001000", "complete": "true",
            "selDistance": "1500", "unCompleteReason": "0", "getPrize": "false", "status": "1",
            "uuid": "test-uuid", "uid": "13056447", "avgStepFreq": "134", "totalSteps": "1000",
            "selectedUnid": "57501", "calorie": "0", "policy": "0", "selRunTime": "0",
            "validDis": "1100", "validTime": "900", "useMobilityTools": "0", "errorCode": "0",
            "geeToken": "", "unauthorized": "0", "themeId": "0", "faceCheck": "1",
            "goalId": "null", "address": "", "avgPower": "0", "totalAscent": "0", "roomId": "1001"
        ]
        XCTAssertEqual(SportWorldCrypto.uploadSignature(m, hasRoomId: true), "f2b958b2b9c8e99c4156076fbc72aabe")
        XCTAssertEqual(SportWorldCrypto.uploadSignature(m, hasRoomId: false), "6187185669bbd60d0c9ff4148f33e16d")
        XCTAssertEqual(String(SportWorldCrypto.originalSign(m, hasRoomId: true).prefix(20)), "address=&avgPower=0&")
    }

    func testEnvelope() {
        let s = SportWorldCrypto.EnvelopeSession(four: "86123.456789")
        guard let env = SportWorldCrypto.buildEnvelope(s, "{\"runMode\":1}", order: "insert", tsMs: 1788958186123) else {
            XCTFail("envelope generation failed"); return
        }
        guard let obj = try? JSONSerialization.jsonObject(with: Data(env.json.utf8)) as? [String: Any],
              let d = obj["d"] as? String, let h = obj["h"] as? String, let k = obj["k"] as? String else {
            XCTFail("envelope json invalid"); return
        }
        XCTAssertEqual(h, SportWorldCrypto.md5Hex(env.container))
        let plain = SportWorldCrypto.aesDecrypt(Data(env.reqKey.utf8), Data(base64Encoded: d)!)
        XCTAssertEqual(plain, env.container)
        XCTAssertEqual(Data(base64Encoded: k)?.count, 128)
    }

    func testCoordinates() {
        let gcj = SportWorldCrypto.wgs84ToGcj02(30, 120)
        let w = SportWorldCrypto.gcj02ToWgs84(gcj.0, gcj.1)
        XCTAssertEqual(w.0, 30, accuracy: 0.0001)
        XCTAssertEqual(w.1, 120, accuracy: 0.0001)
        XCTAssertEqual(SportWorldCrypto.haversineMeters(30, 120, 30, 120), 0, accuracy: 0.01)
    }
}
