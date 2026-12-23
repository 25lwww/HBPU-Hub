import XCTest
@testable import JiangxiaHub

final class ZhiyuanhuiTests: XCTestCase {
    func testWgs84ToBd09() {
        let bd = ZhiyuanhuiAPI.wgs84ToBd09(lat: 39.915, lng: 116.404)
        XCTAssertEqual(bd.0, 39.921337, accuracy: 0.0001)
        XCTAssertEqual(bd.1, 116.410369, accuracy: 0.0001)
    }

    func testHaversineDistance() {
        XCTAssertEqual(ZhiyuanhuiAPI.distanceMeters(lat1: 30, lng1: 120, lat2: 30, lng2: 120), 0, accuracy: 0.01)
        XCTAssertEqual(ZhiyuanhuiAPI.distanceMeters(lat1: 30, lng1: 120, lat2: 30.001, lng2: 120), 111.19, accuracy: 0.5)
    }
}
