import XCTest
@testable import JiangxiaHub

final class PangguaiTests: XCTestCase {
    func testSignMatchesOfficialVector() {
        XCTAssertEqual(
            PangguaiCrypto.sign(path: "/goods/scan/v2", timestamp: 1700000000000, token: "tok_123"),
            "f58f08d14892bd157839890c681c1658ae29d00ebc1169c397c91adc5d10ca3c"
        )
    }
    func testQrParseAndMiniLink() {
        let qr = PangguaiQr.parse("https://h5.qiekj.com/pages/machine/index?IMEI=123&NQT=ABC_9&SN=SN9")
        XCTAssertEqual(qr?.provider, "qiekj")
        XCTAssertEqual(qr?.key, "NQT")
        XCTAssertEqual(qr?.value, "ABC_9")
        XCTAssertTrue(qr?.machineUrl.contains("ds.alipay.com") == true)
    }
    func testRejectsUnsupportedHostAndKeepsGoodsId() {
        XCTAssertNil(PangguaiQr.parse("https://example.com/?NQT=ABC"))
        let qr = PangguaiQr.parse("https://h5user.qiekj.com/x?goodsId=8899")
        XCTAssertEqual(qr?.key, "goodsId")
        XCTAssertEqual(qr?.value, "8899")
    }
}
