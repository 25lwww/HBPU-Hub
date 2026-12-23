import XCTest
@testable import JiangxiaHub

final class LibraryTests: XCTestCase {
    func testTimesAndOverlap() {
        XCTAssertEqual(LibTime.parseClock("07:00"), 420)
        XCTAssertEqual(LibTime.parseClock("22:00:00"), 1320)
        XCTAssertEqual(LibTime.formatClock(425), "07:05")
        XCTAssertNil(LibTime.parseClock("25:00"))
        XCTAssertTrue(LibTime.overlap(420, 480, 450, 540))
        XCTAssertFalse(LibTime.overlap(420, 480, 480, 540))
    }

    func testRoomsAndSeats() {
        let roomsDoc: [String: Any] = ["code": 0, "data": [[
            "id": 100455352, "name": "图书馆T1", "totalCount": 543, "remainCount": 500,
            "children": [[
                "id": 100455356, "name": "T1自修一室", "totalCount": 271, "remainCount": 250
            ]]
        ]]]
        let rooms = LibParser.parseRooms(roomsDoc)
        XCTAssertEqual(rooms.count, 1)
        XCTAssertEqual(rooms.first?.id, 100455356)
        XCTAssertEqual(rooms.first?.path, "图书馆T1 / T1自修一室")

        let seatsDoc: [String: Any] = ["code": 0, "data": [[
            "devId": 100455660, "devName": "T1-1-005", "labName": "T1", "roomName": "自修一室",
            "openStart": "07:00", "openEnd": "22:00", "devProp": 0,
            "openTimes": [["openStartTime": "07:00", "openEndTime": "22:00"]],
            "resvRule": ["minResvTime": 30, "maxResvTime": 240, "timeInterval": 30],
            "resvInfo": [["startTime": "2026-12-25 09:00:00", "endTime": "2026-12-25 10:00:00", "resvStatus": 4]]
        ]]]
        let seats = LibParser.parseSeats(seatsDoc)
        XCTAssertEqual(seats.count, 1)
        XCTAssertEqual(seats.first?.devId, 100455660)
        XCTAssertEqual(seats.first?.openStart, "07:00")
        XCTAssertEqual(seats.first?.rule.maxMinutes, 240)
        XCTAssertEqual(seats.first?.occupied.count, 1)
    }
}
