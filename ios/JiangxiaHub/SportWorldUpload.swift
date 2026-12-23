import Foundation

struct SwBuilt {
    let body: [String: Any]
    let uuid: String
    let startTime: Int
    let totalTime: Int
    let totalDistance: Double
    let totalSteps: Int
    let localRrid: Int
    let fiveInner: String
    let wireJson: String
    let segmentJson: String
    let speedJson: String
    let stepJson: String
    let lapsJson: String
}
struct SwUploadResult {
    let rrid: Int
    let obsUploaded: Int
    let obsKeys: Int
    let message: String
}

enum SportWorldUpload {
    private static func r2(_ x: Double, _ digits: Int) -> Double {
        Double(String(format: "%.\(digits)f", x)) ?? x
    }
    private static func jsonString(_ obj: Any) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: obj), let s = String(data: data, encoding: .utf8) else { return "" }
        return s
    }
    private static func officialKcal(_ weight: Double, _ totalTime: Double, _ totalDis: Double) -> Int {
        let km = totalDis / 1000.0
        let pace = (totalTime / 60.0) / max(km, 1e-9)
        let met: Double = km <= 0 ? 12.0 : (pace < 10 ? 33.0 / pace + 4.1 : (pace < 12 ? 102.0 / pace - 3.7 : 33.6 / pace + 1.0))
        return Int((weight * r2(met, 1) * (totalTime / 3600.0)).rounded())
    }
    private static func avgPower(_ weight: Double, _ totalDis: Double, _ totalTime: Double) -> Int {
        totalTime <= 0 ? 0 : Int((1.1 * weight * (totalDis / totalTime)).rounded())
    }
    private static func buildFive(_ points: [SwPoint]) -> String {
        if points.isEmpty { return "" }
        var arr: [[String: Any]] = []
        for (i, p) in points.enumerated() {
            arr.append(["flag": 0, "glat": r2(p.gcjLat, 7), "glon": r2(p.gcjLng, 7), "id": i + 1,
                        "isFixed": i == 0, "isPass": true, "lat": r2(p.lat, 7), "lon": r2(p.lng, 7),
                        "pointName": p.name, "position": 999, "state": 0])
        }
        return jsonString(arr)
    }
    private static func wirePoint(gLat: Double, gLng: Double, avgSpeed: Double, speed: Double,
                                  radius: Double, type: Int, totalTime: Double, totalDis: Double,
                                  steps: Int, stepDistance: Double, bdA: Double, bdD: Double,
                                  bdS: Double, count: Int) -> [String: Any] {
        ["avgSpeed": r2(avgSpeed, 4), "bdA": r2(bdA, 2), "bdD": r2(bdD, 2), "bdG": 1, "bdS": r2(bdS, 3),
         "coorType": "gcj02", "count": count, "dtr": 0, "flag": 0, "gLat": r2(gLat, 7), "gLng": r2(gLng, 7),
         "gainTime": 0, "id": 0, "lat": -1.0, "lng": -1.0, "locType": 1, "locationId": 0, "queueNum": 0,
         "radius": r2(radius, 2), "speed": r2(speed, 4), "state": 1, "stepDistance": r2(stepDistance, 3),
         "totalDis": r2(totalDis, 3), "totalTime": r2(totalTime, 3), "type": type,
         "validDis": r2(totalDis, 3), "validTime": r2(totalTime, 3)]
    }
    private static func buildWindows(_ points: [[String: Any]], totalTime: Int, startMs: Int, idBase: Int, body: Bool) -> ([[String: Any]], [[String: Any]], [[String: Any]]) {
        var speeds: [[String: Any]] = [], stepsOut: [[String: Any]] = [], segs: [[String: Any]] = []
        func valAt(_ tt: Int, _ key: String) -> Double {
            var d = 0.0
            for o in points { if let t = o["totalTime"] as? NSNumber, t.doubleValue <= Double(tt) + 1e-9, let x = o[key] as? NSNumber { d = x.doubleValue } }
            return d
        }
        func stepsAt(_ tt: Int) -> Int {
            var s = 0
            for o in points { if let t = o["totalTime"] as? NSNumber, t.doubleValue <= Double(tt) + 1e-9, let x = o["steps"] as? NSNumber { s = x.intValue } }
            return s
        }
        let total = max(1, totalTime)
        var idx = 0
        var w = 10
        func push(_ lo: Int, _ hi: Int) {
            let dLo = valAt(lo, "totalDis"), dHi = valAt(hi, "totalDis")
            let sLo = stepsAt(lo), sHi = stepsAt(hi)
            let dist = max(dHi - dLo, 0), st = max(sHi - sLo, 0), dur = max(hi - lo, 1)
            let begin = startMs + lo * 1000, end = startMs + hi * 1000
            let id = body ? 60000 + idx : (idBase % 100000) * 1000 + hi
            speeds.append(["beginTime": begin, "distance": r2(dist, body ? 4 : 3), "endTime": end,
                           "flag": startMs, "id": id, "queueNum": idx, "state": 0])
            stepsOut.append(["avgDiff": 0.0, "beginTime": begin, "endTime": end, "flag": startMs,
                             "id": id, "maxDiff": 0, "minDiff": 1000, "queueNum": idx, "state": 0, "stepsNum": st])
            if !body {
                let avgStep = Int((Double(st) / Double(dur) * 60.0).rounded())
                let pace = dist > 0 ? (Double(dur) / 60.0) / (dist / 1000.0) : 0
                segs.append(["avgSpeed": r2(pace, 6), "avgStep": avgStep, "distance": r2(dist, 3),
                             "endTime": end, "flag": startMs, "id": id, "intervalStepModel": 0,
                             "originAvgStep": avgStep, "speedStandard": 900, "startTime": begin, "state": 0])
            }
            idx += 1
        }
        while w <= total { push(w - 10, min(w, total)); w += 10 }
        if speeds.isEmpty { push(0, total) }
        return (speeds, stepsOut, segs)
    }
    private static func buildLaps(_ points: [[String: Any]], startMs: Int) -> [[String: Any]] {
        var laps: [[String: Any]] = []
        var prevD = 0.0, prevT = 0.0, prevSteps = 0, gain = 0.0
        let alt0 = (points.first?["bdA"] as? NSNumber)?.doubleValue ?? 0
        for i in points.indices {
            let p = points[i]
            if i > 0 {
                let a = (p["bdA"] as? NSNumber)?.doubleValue ?? 0
                let b = (points[i - 1]["bdA"] as? NSNumber)?.doubleValue ?? 0
                if a - b > 0 { gain += a - b }
            }
            let d = (p["totalDis"] as? NSNumber)?.doubleValue ?? 0
            let t = (p["totalTime"] as? NSNumber)?.doubleValue ?? 0
            let st = (p["steps"] as? NSNumber)?.intValue ?? 0
            let last = i == points.count - 1
            if d - prevD >= 1000.0 || last {
                let lapD = d - prevD, lapT = max(t - prevT, 1), lapSteps = st - prevSteps
                laps.append(["avgCadence": r2(Double(lapSteps) / (lapT / 60.0), 2),
                             "avgPace": r2((lapT / 60.0) / max(lapD / 1000.0, 0.001), 2),
                             "avgStride": r2(lapD / Double(max(1, lapSteps)) * 100.0, 2),
                             "cumulativeDuration": r2(t, 3), "distance": r2(lapD, 4), "duration": r2(lapT, 3),
                             "elevationGain": r2(gain, 2),
                             "endAltAbs": r2((p["bdA"] as? NSNumber)?.doubleValue ?? 0, 2),
                             "endAltRel": r2(((p["bdA"] as? NSNumber)?.doubleValue ?? 0) - alt0, 2),
                             "flag": startMs, "id": laps.count + 1, "isFullLap": lapD >= 1000,
                             "lapIndex": laps.count + 1, "step": lapSteps])
                prevD = d; prevT = t; prevSteps = st; gain = 0
            }
        }
        return laps
    }

    static func build(state: SwRunState, checkpoints: [SwPoint], uid: Int, selectedUnid: Int,
                      weight: Double, gmtOffsetMs: Int, runUuid: String = UUID().uuidString.uppercased(),
                      localRrid: Int = Int.random(in: 1_000_000...9_999_999)) throws -> SwBuilt {
        let raw = state.points
        guard raw.count >= 3, let firstRaw = raw.first else {
            throw SwApiError(message: "有效 GPS 轨迹点不足，请到空旷处重新跑步", sessionExpired: false, code: "")
        }
        let baseElapsed = firstRaw.elapsedMs, baseSteps = firstRaw.steps
        let norm = raw.map { p -> SwTrackPoint in
            var q = p; q.elapsedMs = max(0, p.elapsedMs - baseElapsed); q.steps = max(0, p.steps - baseSteps); return q
        }
        let totalTimeSec = max(0, Double(state.elapsedMs - baseElapsed) / 1000.0)
        let totalTime = Int(totalTimeSec)
        guard totalTime >= 10 else { throw SwApiError(message: "跑步时间太短，至少 10 秒", sessionExpired: false, code: "") }
        let totalSteps = max(0, state.steps - firstRaw.steps)
        var wire: [[String: Any]] = []
        var prev = norm[0]
        let firstGcj = SportWorldCrypto.wgs84ToGcj02(prev.lat, prev.lng)
        func add(_ o: [String: Any]) { wire.append(o) }
        add(wirePoint(gLat: firstGcj.0, gLng: firstGcj.1, avgSpeed: 0, speed: 0,
                      radius: Double(min(max(prev.accuracy, 1), 99)), type: 0, totalTime: 0, totalDis: 0,
                      steps: 0, stepDistance: 0, bdA: prev.alt, bdD: 0, bdS: 0, count: 20))
        add(wirePoint(gLat: firstGcj.0, gLng: firstGcj.1, avgSpeed: 0, speed: 0,
                      radius: 2, type: 5, totalTime: 0, totalDis: 0, steps: 0, stepDistance: 0,
                      bdA: prev.alt, bdD: 0, bdS: 0, count: 20))
        var cumDist = 0.0, prevSteps = 0
        for i in 1..<norm.count {
            let p = norm[i]
            let d = SportWorldCrypto.haversineMeters(prev.lat, prev.lng, p.lat, p.lng)
            let dt = max(Double(p.elapsedMs - prev.elapsedMs) / 1000.0, 0.1)
            cumDist += d
            let segSpeed = d / dt
            let g = SportWorldCrypto.wgs84ToGcj02(p.lat, p.lng)
            var bearing = p.bearing
            if bearing == 0 {
                let dx = (p.lng - prev.lng) * cos(p.lat * .pi / 180.0)
                let dy = p.lat - prev.lat
                bearing = Float((atan2(dx, dy) * 180.0 / .pi + 360.0).truncatingRemainder(dividingBy: 360.0))
            }
            let stepDelta = p.steps - prevSteps
            let stepDist = stepDelta > 0 ? d / Double(stepDelta) : 0.7
            let kmh = p.speedMps > 0 ? p.speedMps * 3.6 : segSpeed * 3.6
            let type = i == norm.count - 1 ? 6 : 3
            add(wirePoint(gLat: g.0, gLng: g.1, avgSpeed: segSpeed, speed: kmh,
                          radius: Double(min(max(p.accuracy, 1), 99)), type: type,
                          totalTime: Double(p.elapsedMs) / 1000.0, totalDis: cumDist, steps: p.steps,
                          stepDistance: stepDist, bdA: p.alt, bdD: Double(bearing),
                          bdS: segSpeed * 0.8, count: 20))
            prev = p; prevSteps = p.steps
        }
        let totalDistance = cumDist
        guard totalDistance > 0 else { throw SwApiError(message: "GPS 轨迹距离为 0，请到空旷处重新跑步", sessionExpired: false, code: "") }
        let startMs = state.startMs + baseElapsed + gmtOffsetMs
        if wire.count >= 2 {
            let lastTime = (wire.last?["totalTime"] as? NSNumber)?.doubleValue ?? 0
            if lastTime < Double(totalTime) - 0.5 {
                var tail = wire.removeLast()
                tail["id"] = wire.count + 1
                tail["totalTime"] = r2(totalTimeSec, 3); tail["validTime"] = r2(totalTimeSec, 3)
                tail["steps"] = totalSteps; tail["speed"] = 0.0; tail["avgSpeed"] = 0.0; tail["bdS"] = 0.0; tail["type"] = 6
                wire.append(tail)
            }
            wire[wire.count - 1]["type"] = 6
            if wire.count > 1 {
                for i in 0..<(wire.count - 1) where (wire[i]["type"] as? NSNumber)?.intValue == 6 { wire[i]["type"] = 3 }
            }
        }
        for i in wire.indices {
            wire[i]["id"] = i
            if i == wire.count - 1 { wire[i]["steps"] = totalSteps }
        }
        let speedBody = buildWindows(wire, totalTime: totalTime, startMs: startMs, idBase: localRrid, body: true)
        let obsWin = buildWindows(wire, totalTime: totalTime, startMs: startMs, idBase: localRrid, body: false)
        let laps = buildLaps(wire, startMs: startMs)
        let fiveInner = buildFive(checkpoints)
        var fiveWrapper = ""
        if !fiveInner.isEmpty {
            fiveWrapper = jsonString(["useZip": false, "fivePointJson": fiveInner, "runAreaId": -1,
                                      "geoFencesJson": "[]", "freedomShowFence": false])
        }
        let totalDisInt = Int(r2(totalDistance, 0))
        let disCeil = ceil(totalDistance * 100.0) / 100.0
        let speed = Int(r2(Double(totalTime) / max(disCeil, 1e-9) * 50.0 / 3.0, 2) * 1024.0)
        let avgStepFreq = max(1, Int((Double(totalSteps) / Double(totalTime) * 60.0).rounded()))
        let kcal = officialKcal(weight, Double(totalTime), totalDistance)
        let power = avgPower(weight, totalDistance, Double(totalTime))
        var ascent = 0.0
        for i in 1..<wire.count {
            let a = (wire[i]["bdA"] as? NSNumber)?.doubleValue ?? 0
            let b = (wire[i - 1]["bdA"] as? NSNumber)?.doubleValue ?? 0
            if a - b > 0 { ascent += a - b }
        }
        let startBd = SportWorldCrypto.wgs84ToBd09(prev.lat, prev.lng)
        let signValues: [String: String] = [
            "sportType": "1", "policy": "1", "totalTime": "\(totalTime)", "startTime": "\(startMs)",
            "stopTime": "\(startMs + totalTime * 1000)", "getPrize": "false", "status": "0", "uuid": runUuid,
            "uid": "\(uid)", "selectedUnid": "\(selectedUnid)", "selRunTime": "\(totalTime)",
            "selDistance": "\(totalDisInt)", "totalDis": "\(totalDisInt)", "speed": "\(speed)",
            "validDis": "\(totalDisInt)", "validTime": "\(totalTime)", "complete": "true",
            "unCompleteReason": "0", "calorie": "\(kcal)", "totalSteps": "\(totalSteps)",
            "avgStepFreq": "\(avgStepFreq)", "useMobilityTools": "0", "faceCheck": "1",
            "totalAscent": "\(Int(r2(ascent, 0)))", "avgPower": "\(power)", "errorCode": "0",
            "geeToken": "", "unauthorized": "0", "themeId": "0", "goalId": "null", "address": ""
        ]
        var body: [String: Any] = [
            "sportType": 1, "policy": 1, "totalTime": totalTime, "startTime": startMs,
            "stopTime": startMs + totalTime * 1000, "getPrize": false, "status": 0, "uuid": runUuid,
            "uid": uid, "selectedUnid": selectedUnid, "selRunTime": totalTime, "selDistance": totalDisInt,
            "totalDis": totalDisInt, "speed": speed, "validDis": totalDisInt, "validTime": totalTime,
            "complete": true, "unCompleteReason": 0, "calorie": kcal, "totalSteps": totalSteps,
            "avgStepFreq": avgStepFreq, "useMobilityTools": 0, "faceCheck": 1,
            "totalAscent": Int(r2(ascent, 0)), "avgPower": power, "errorCode": 0, "geeToken": "",
            "unauthorized": 0, "themeId": 0, "goalId": NSNull(), "address": "",
            "allLocJson": "", "speedPerTenSec": speedBody.0, "stepsPerTenSec": speedBody.1,
            "isUpload": false, "more": false, "latitude": startBd.0, "longitude": startBd.1,
            "maxRunTime": 0, "minSteps": 0
        ]
        if !fiveWrapper.isEmpty { body["fivePointJson"] = fiveWrapper }
        body["signature"] = SportWorldCrypto.uploadSignature(signValues)
        body["originalSign"] = SportWorldCrypto.originalSign(signValues)
        return SwBuilt(body: body, uuid: runUuid, startTime: startMs, totalTime: totalTime,
                       totalDistance: totalDistance, totalSteps: totalSteps, localRrid: localRrid,
                       fiveInner: fiveInner, wireJson: jsonString(wire), segmentJson: jsonString(obsWin.2),
                       speedJson: jsonString(obsWin.0), stepJson: jsonString(obsWin.1), lapsJson: jsonString(laps))
    }

    static func obsObject(_ built: SwBuilt, serverRrid: Int, uid: Int) -> [String: Any] {
        let runData = jsonString(["allLocJson": built.wireJson, "useZip": false])
        let fixed = jsonString(["fivePointJson": built.fiveInner, "freedomShowFence": false,
                                "geoFencesJson": "[]", "runAreaId": -1, "useZip": false])
        func gz(_ s: String) -> String { SportWorldCrypto.gzipBase64(s) }
        return ["rrid": gz("\(serverRrid)"), "uuid": gz(built.uuid), "uid": gz("\(uid)"),
                "run_data": gz(runData), "fixed_point_json": gz(fixed),
                "segment_json": gz(built.segmentJson), "speed_json": gz(built.speedJson),
                "step_freq_json": gz(built.stepJson), "laps_json": gz(built.lapsJson),
                "runFaceCheck": gz(""), "extension_json": gz("")]
    }
    static func obsKeys(_ startMs: Int, _ rrid: Int, _ uuid: String) -> [String] {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "Asia/Shanghai")
        f.dateFormat = "yyyyMMddHH"
        let hour = f.string(from: Date(timeIntervalSince1970: Double(startMs) / 1000.0))
        return ["run_data/\(hour)/\(uuid).json", "run_data/\(rrid / 1000000)/\(rrid).json"]
    }
    private static func put(_ url: String, _ data: Data) -> Int {
        guard let u = URL(string: url) else { return 0 }
        var req = URLRequest(url: u)
        req.httpMethod = "PUT"; req.timeoutInterval = 60
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = data
        let sem = DispatchSemaphore(value: 0)
        var code = 0
        URLSession.shared.dataTask(with: req) { _, response, _ in
            code = (response as? HTTPURLResponse)?.statusCode ?? 0
            sem.signal()
        }.resume()
        sem.wait()
        return code
    }
    static func upload(_ client: SwClient, _ built: SwBuilt, uid: Int) throws -> SwUploadResult {
        let runes = "\(built.startTime)\(uid)"
        let runef = built.uuid + "\(built.startTime)"
        let j = try client.saveRecord(built.body, runes: runes, runef: runef)
        let d = j["data"] as? [String: Any]
        let rawRrid = (j["rrid"] ?? d?["rrid"])
        let rrid = (rawRrid as? NSNumber)?.intValue ?? Int((rawRrid as? String) ?? "") ?? 0
        guard rrid > 0 else { throw SwApiError(message: "运动世界未返回记录编号", sessionExpired: false, code: "") }
        let keys = obsKeys(built.startTime, rrid, built.uuid)
        let payload = try JSONSerialization.data(withJSONObject: obsObject(built, serverRrid: rrid, uid: uid))
        var uploaded = 0
        for key in keys {
            if let url = try? client.obsSignedUrl(key: key), (200...299).contains(put(url, payload)) { uploaded += 1 }
        }
        return SwUploadResult(rrid: rrid, obsUploaded: uploaded, obsKeys: keys.count,
                              message: uploaded == keys.count ? "记录 \(rrid) 已提交，轨迹已上传" : "记录 \(rrid) 已提交，轨迹上传 \(uploaded)/\(keys.count)")
    }
}
