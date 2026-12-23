import XCTest
@testable import JiangxiaHub

final class HuiXinTests: XCTestCase {
    func testSceneAndPrice() {
        let m = HuiXinParser.parseSceneInfo("campus:1-sh#$#东校区;building:1001#$#1号楼;room:12215#$#215")
        XCTAssertEqual(m["campus"]?.id, "1-sh")
        XCTAssertEqual(m["campus"]?.label, "东校区")
        XCTAssertEqual(m["building"]?.id, "1001")
        XCTAssertEqual(m["room"]?.id, "12215")
        XCTAssertEqual(m["room"]?.label, "215")
        XCTAssertEqual(HuiXinParser.parsePrice("宿舍用电 0.55元/度"), 0.55, accuracy: 0.0001)
        XCTAssertEqual(HuiXinParser.parsePrice("0.62 元 / 度"), 0.62, accuracy: 0.0001)
    }

    func testOptionsAndReading() throws {
        let optsDoc: [String: Any] = ["code": 200, "map": ["data": [["name": "东校区", "value": "1-sh"], ["name": "西校区", "value": "2-x"]]]]
        let opts = HuiXinParser.parseOptions(optsDoc)
        XCTAssertEqual(opts.count, 2)
        XCTAssertEqual(opts.first?.value, "1-sh")

        let room = HxRoom(feeitemid: "221", campusId: "1-sh", campusName: "东校区", buildingId: "1001", buildingName: "1号楼", roomId: "12215", roomName: "215", pricePerKwh: 0.55, sno: "20210001")
        let doc: [String: Any] = ["code": 200, "map": ["showData": ["当前剩余电量": "12.34", "电表总用电量": "345.6"], "data": ["campus": "东校区", "building": "1号楼", "room": "215"]]]
        let r = try HuiXinParser.parseReading(doc, room: room, now: 123)
        XCTAssertEqual(r.surplusKwh, 12.34, accuracy: 0.0001)
        XCTAssertEqual(r.totalKwh ?? 0, 345.6, accuracy: 0.0001)
        XCTAssertEqual(r.balanceRmb, 12.34 * 0.55, accuracy: 0.001)
        XCTAssertEqual(r.roomLabel, "1号楼 215")
    }
}
