import Foundation
import Security

struct JwxtDirectSession: Codable, Equatable {
    var username: String; var name: String; var cookies: [String: String]
}
enum JwxtLoginOutcome {
    case success(JwxtDirectSession)
    case challenge(String)
    case failure(String)
}
struct JwxtTerm: Equatable { let xnm: String; let xqm: String; let title: String }
struct JwxtGrade: Equatable {
    let name: String; let courseId: String; let teacher: String; let className: String
    let credit: Double; let scoreText: String; let scoreNumber: Double?
    let officialPoint: Double?; let creditPoint: Double?; let gradeNature: String
    let courseNature: String; let category: String; let term: String; let submitTime: String
}
struct JwxtScheduleCourse: Equatable {
    let name: String; let teacher: String; let room: String; let day: Int
    let first: Int; let last: Int; let weeks: String; let sections: String; let termTitle: String
}
struct JwxtExam: Equatable {
    let name: String; let time: String; let room: String; let campus: String
    let seat: String; let type: String; let teacher: String; let credit: String; let courseId: String
}
struct JwxtGpaResult: Equatable {
    let official: Double?; let rule: Double?; let percent: Double?; let credits: Double; let count: Int
}
struct JwxtGpaCourse: Equatable {
    let name: String; let credit: Double; let score: Double; let nature: String
}
struct JwxtApiError: LocalizedError { let message: String; var errorDescription: String? { message } }
struct JwxtAuthError: LocalizedError { let message: String; var errorDescription: String? { message } }

enum JwxtDirectCrypto {
    private static func derLength(_ n: Int) -> Data {
        if n < 128 { return Data([UInt8(n)]) }
        var x = n; var bytes: [UInt8] = []
        while x > 0 { bytes.insert(UInt8(x & 0xff), at: 0); x >>= 8 }
        return Data([0x80 | UInt8(bytes.count)] + bytes)
    }
    private static func derInteger(_ input: Data) -> Data {
        var d = input
        while d.count > 1 && d.first == 0 { d.removeFirst() }
        if d.isEmpty { d = Data([0]) }
        if let first = d.first, (first & 0x80) != 0 { d.insert(0, at: 0) }
        return Data([0x02]) + derLength(d.count) + d
    }
    private static func rsaPublicKey(modulus: String, exponent: String) -> SecKey? {
        guard let m = Data(base64Encoded: modulus), let e = Data(base64Encoded: exponent) else { return nil }
        let seq = derInteger(m) + derInteger(e)
        let der = Data([0x30]) + derLength(seq.count) + seq
        let attrs: [String: Any] = [kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
                                    kSecAttrKeyClass as String: kSecAttrKeyClassPublic]
        var err: Unmanaged<CFError>?
        return SecKeyCreateWithData(der as CFData, attrs as CFDictionary, &err)
    }
    static func rsaEncrypt(_ password: String, modulus: String, exponent: String) -> String? {
        guard let key = rsaPublicKey(modulus: modulus, exponent: exponent) else { return nil }
        var err: Unmanaged<CFError>?
        guard let out = SecKeyCreateEncryptedData(key, .rsaEncryptionPKCS1, Data(password.utf8) as CFData, &err) else { return nil }
        return (out as Data).base64EncodedString()
    }
}

enum JwxtDirectParser {
    private static func text(_ o: [String: Any], _ key: String) -> String {
        guard let v = o[key], !(v is NSNull) else { return "" }
        if let s = v as? String { return s.trimmingCharacters(in: .whitespacesAndNewlines) }
        if let n = v as? NSNumber { return n.stringValue }
        return ""
    }
    private static func number(_ o: [String: Any], _ key: String) -> Double? {
        if let n = o[key] as? NSNumber { return n.doubleValue }
        if let s = o[key] as? String { return Double(s.trimmingCharacters(in: .whitespacesAndNewlines)) }
        return nil
    }
    private static func scoreOf(_ cj: String, _ bfzcj: String) -> Double? {
        if let v = Double(cj.trimmingCharacters(in: .whitespacesAndNewlines)) { return v }
        if let v = Double(bfzcj.trimmingCharacters(in: .whitespacesAndNewlines)) { return v }
        switch cj.trimmingCharacters(in: .whitespacesAndNewlines) {
        case "优秀": return 92; case "良好": return 82; case "中等": return 72
        case "及格": return 62; case "合格": return 62; case "不及格": return 52; case "不合格": return 52
        default: return nil
        }
    }
    private static func items(_ envelope: [String: Any]) -> [[String: Any]] {
        if let a = envelope["items"] as? [[String: Any]] { return a }
        if let a = envelope["data"] as? [[String: Any]] { return a }
        if let o = envelope["data"] as? [String: Any], let a = o["items"] as? [[String: Any]] { return a }
        return []
    }
    static func parseGrades(_ envelope: [String: Any]) -> [JwxtGrade] {
        var out: [JwxtGrade] = []
        for o in items(envelope) {
            let name = text(o, "kcmc"); if name.isEmpty { continue }
            let cj = text(o, "cj"); let bf = text(o, "bfzcj")
            let term = [text(o, "xnmc"), text(o, "xqmmc")].filter { !$0.isEmpty }.joined(separator: " ")
            out.append(JwxtGrade(name: name, courseId: text(o, "kch_id").isEmpty ? text(o, "kch") : text(o, "kch_id"),
                                 teacher: text(o, "jsxm"), className: text(o, "jxbmc"), credit: number(o, "xf") ?? 0,
                                 scoreText: cj.isEmpty ? bf : cj, scoreNumber: scoreOf(cj, bf),
                                 officialPoint: number(o, "jd"), creditPoint: number(o, "xfjd"),
                                 gradeNature: text(o, "ksxz").isEmpty ? "正常考试" : text(o, "ksxz"),
                                 courseNature: text(o, "kcxzmc"), category: text(o, "kclbmc"),
                                 term: term, submitTime: text(o, "tjsj")))
        }
        return out
    }
    private static func sessions(_ raw: String) -> (Int, Int) {
        let nums = jwRegex("\\d+", in: raw).compactMap { Int($0[0]) }
        if nums.isEmpty { return (1, 2) }
        let first = min(max(nums[0], 1), 13)
        let last = nums.count > 1 ? min(max(nums[1], first), 13) : first
        return (first, last)
    }
    static func parseSchedule(_ envelope: [String: Any]) -> [JwxtScheduleCourse] {
        guard let arr = envelope["kbList"] as? [[String: Any]] else { return [] }
        var out: [JwxtScheduleCourse] = []
        for o in arr {
            let name = text(o, "kcmc"); if name.isEmpty { continue }
            guard let day = Int(text(o, "xqj")), (1...7).contains(day) else { continue }
            let jc = text(o, "jc"); let (first, last) = sessions(jc)
            out.append(JwxtScheduleCourse(name: name, teacher: text(o, "xm"), room: text(o, "cdmc"),
                                          day: day, first: first, last: last, weeks: text(o, "zcd"),
                                          sections: jc, termTitle: text(o, "xqmc")))
        }
        return out
    }
    static func parseExams(_ envelope: [String: Any]) -> [JwxtExam] {
        var out: [JwxtExam] = []
        for o in items(envelope) {
            let name = text(o, "kcmc"); if name.isEmpty { continue }
            out.append(JwxtExam(name: name, time: text(o, "kssj"), room: text(o, "cdmc"), campus: text(o, "cdxqmc"),
                                seat: text(o, "zwh"), type: text(o, "ksmc"), teacher: text(o, "jsxx"),
                                credit: text(o, "xf"), courseId: text(o, "kch")))
        }
        return out
    }
    static func scheduleRaw(_ courses: [JwxtScheduleCourse]) -> String {
        courses.map { c in
            ["\(c.day)", "\(c.first)", "\(c.last)", c.name, c.weeks, c.room, c.teacher].joined(separator: "\u{1F}")
        }.joined(separator: "\u{1E}")
    }
    static func currentTerm(_ now: Date = Date()) -> JwxtTerm {
        let cal = Calendar.current; let y = cal.component(.year, from: now); let m = cal.component(.month, from: now)
        if m >= 8 { return JwxtTerm(xnm: "\(y)", xqm: "3", title: "\(y)-\(y + 1) 第1学期") }
        if m == 1 { return JwxtTerm(xnm: "\(y - 1)", xqm: "3", title: "\(y - 1)-\(y) 第1学期") }
        return JwxtTerm(xnm: "\(y - 1)", xqm: "12", title: "\(y - 1)-\(y) 第2学期")
    }
}

enum JwxtGpa {
    static func gradePoint(_ score: Double?, _ nature: String) -> Double {
        guard let score = score else { return 0 }
        if nature.contains("补考") { return score >= 60 ? 1.0 : 0.0 }
        if nature.contains("重修") {
            if score >= 90 { return 4.0 } else if score >= 80 { return 3.0 }
            else if score >= 70 { return 2.0 } else if score >= 60 { return 1.0 } else { return 0 }
        }
        if score >= 90 { return 4.5 } else if score >= 80 { return 3.5 }
        else if score >= 70 { return 2.5 } else if score >= 60 { return 1.5 } else { return 0 }
    }
    static func bestCourses(_ grades: [JwxtGrade], dedupe: Bool = true) -> [JwxtGrade] {
        if !dedupe { return grades }
        var map: [String: JwxtGrade] = [:]
        var order: [String] = []
        for g in grades {
            let key = g.name
            if let old = map[key] {
                if (g.scoreNumber ?? -1) > (old.scoreNumber ?? -1) { map[key] = g }
            } else { map[key] = g; order.append(key) }
        }
        return order.compactMap { map[$0] }
    }
    static func compute(_ grades: [JwxtGrade], dedupe: Bool = true) -> JwxtGpaResult {
        let rows = bestCourses(grades, dedupe: dedupe).filter { $0.credit > 0 }
        if rows.isEmpty { return JwxtGpaResult(official: nil, rule: nil, percent: nil, credits: 0, count: 0) }
        let credits = rows.reduce(0) { $0 + $1.credit }
        var officialSum = 0.0, officialCredit = 0.0, officialOk = false
        var ruleSum = 0.0, percentSum = 0.0, percentCredit = 0.0, percentOk = false
        for g in rows {
            if let cp = g.creditPoint { officialSum += cp; officialCredit += g.credit; officialOk = true }
            else if let op = g.officialPoint { officialSum += op * g.credit; officialCredit += g.credit; officialOk = true }
            ruleSum += g.credit * gradePoint(g.scoreNumber, g.gradeNature)
            if let s = g.scoreNumber { percentSum += s * g.credit; percentCredit += g.credit; percentOk = true }
        }
        return JwxtGpaResult(official: officialOk && officialCredit > 0 ? officialSum / officialCredit : nil,
                             rule: ruleSum / credits,
                             percent: percentOk && percentCredit > 0 ? percentSum / percentCredit : nil,
                             credits: credits, count: rows.count)
    }
    static func manual(_ courses: [JwxtGpaCourse]) -> JwxtGpaResult {
        let credits = courses.reduce(0) { $0 + $1.credit }
        if courses.isEmpty || credits <= 0 { return JwxtGpaResult(official: nil, rule: nil, percent: nil, credits: 0, count: 0) }
        let sum = courses.reduce(0) { $0 + $1.credit * gradePoint($1.score, $1.nature) }
        return JwxtGpaResult(official: nil, rule: sum / credits, percent: nil, credits: credits, count: courses.count)
    }
}

final class JwxtDirectApi {
    private let base = "https://jwglnew.hbpu.edu.cn"
    private let ua = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    private struct HttpResult { let status: Int; let text: String; let data: Data; let location: String }
    private func enc(_ s: String) -> String {
        var cs = CharacterSet.urlQueryAllowed; cs.remove(charactersIn: "&+=?%")
        return s.addingPercentEncoding(withAllowedCharacters: cs) ?? s
    }
    private func form(_ fields: [(String, String)]) -> String {
        fields.map { "\(enc($0.0))=\(enc($0.1))" }.joined(separator: "&")
    }
    private func cookieHeader(_ jar: [String: String]) -> String { jar.map { "\($0.key)=\($0.value)" }.joined(separator: "; ") }
    private func mergeCookies(_ response: HTTPURLResponse, _ url: URL, _ jar: inout [String: String]) {
        var fields: [String: String] = [:]
        for (k, v) in response.allHeaderFields { fields["\(k)"] = "\(v)" }
        for c in HTTPCookie.cookies(withResponseHeaderFields: fields, for: url) { jar[c.name] = c.value }
    }
    private func call(_ method: String, _ path: String, fields: [(String, String)]? = nil, jar: inout [String: String], accept: String = "application/json, text/javascript, */*; q=0.01", referer: String? = nil) throws -> HttpResult {
        guard let url = URL(string: base + path) else { throw JwxtApiError(message: "地址无效") }
        var req = URLRequest(url: url); req.httpMethod = method; req.timeoutInterval = 25
        req.setValue(ua, forHTTPHeaderField: "User-Agent"); req.setValue(accept, forHTTPHeaderField: "Accept")
        if let r = referer { req.setValue(base + r, forHTTPHeaderField: "Referer") }
        let header = cookieHeader(jar); if !header.isEmpty { req.setValue(header, forHTTPHeaderField: "Cookie") }
        if method != "GET" {
            req.setValue("application/x-www-form-urlencoded;charset=UTF-8", forHTTPHeaderField: "Content-Type")
            req.httpBody = Data(form(fields ?? []).utf8)
        }
        let sem = DispatchSemaphore(value: 0); var status = 0, text = "", data = Data(), location = "", error: Error?
        var responseObject: HTTPURLResponse?; var responseURL: URL?
        URLSession.shared.dataTask(with: req) { d, r, e in
            data = d ?? Data(); status = (r as? HTTPURLResponse)?.statusCode ?? 0
            text = String(data: data, encoding: .utf8) ?? ""
            location = (r as? HTTPURLResponse)?.value(forHTTPHeaderField: "Location") ?? ""
            responseObject = r as? HTTPURLResponse; responseURL = r?.url; error = e
            sem.signal()
        }.resume()
        sem.wait()
        if let error = error { throw JwxtApiError(message: "网络异常：\(error.localizedDescription)") }
        if let r = responseObject, let u = responseURL { mergeCookies(r, u, &jar) }
        return HttpResult(status: status, text: text, data: data, location: location)
    }
    private func postJson(_ session: JwxtDirectSession, _ path: String, _ fields: [(String, String)], _ referer: String) throws -> String {
        var jar = session.cookies
        let r = try call("POST", path, fields: fields, jar: &jar, referer: referer)
        if r.text.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("<") {
            if r.text.contains("login_slogin") || r.text.contains("用户登录") { throw JwxtAuthError(message: "教务会话已过期，请重新登录") }
            throw JwxtApiError(message: "教务接口返回页面（HTTP \(r.status)）")
        }
        if !(200...299).contains(r.status) { throw JwxtApiError(message: "教务接口 HTTP \(r.status)") }
        return r.text
    }
    private func gradeFields() -> [(String, String)] {
        [("xnm", ""), ("xqm", ""), ("sfzgcj", ""), ("kcbj", ""), ("pkey", ""), ("_search", "false"),
         ("nd", "\(Int(Date().timeIntervalSince1970 * 1000))"), ("queryModel.showCount", "200"),
         ("queryModel.currentPage", "1"), ("queryModel.sortName", ""), ("queryModel.sortOrder", "asc"), ("time", "0")]
    }
    func grades(_ session: JwxtDirectSession) throws -> [JwxtGrade] {
        var last: Error?
        for path in ["/cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005", "/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005"] {
            do {
                let text = try postJson(session, path, gradeFields(), "/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&layout=default")
                guard let json = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] else { throw JwxtApiError(message: "教务返回了无法解析的数据") }
                let list = JwxtDirectParser.parseGrades(json); if !list.isEmpty { return list }
            } catch let e as JwxtAuthError { throw e }
            catch { last = error }
        }
        if let e = last { throw e }
        return []
    }
    func schedule(_ session: JwxtDirectSession, term: JwxtTerm) throws -> [JwxtScheduleCourse] {
        var last: Error?
        let attempts: [(String, [(String, String)])] = [
            ("/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151", [("xnm", term.xnm), ("xqm", term.xqm), ("kzlx", "ck"), ("xsdm", ""), ("kclbdm", ""), ("kclxdm", "")]),
            ("/kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151", [("xnm", term.xnm), ("xqm", term.xqm)])
        ]
        for (path, fields) in attempts {
            do {
                let text = try postJson(session, path, fields, "/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151")
                guard let json = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] else { throw JwxtApiError(message: "教务返回了无法解析的数据") }
                let list = JwxtDirectParser.parseSchedule(json); if !list.isEmpty { return list }
            } catch let e as JwxtAuthError { throw e }
            catch { last = error }
        }
        if let e = last { throw e }
        return []
    }
    func exams(_ session: JwxtDirectSession, term: JwxtTerm) throws -> [JwxtExam] {
        let fields: [(String, String)] = [("xnm", term.xnm), ("xqm", term.xqm), ("ksmcdmb_id", ""), ("kch", ""), ("kc", ""), ("ksrq", ""), ("kkbm_id", ""), ("_search", "false"), ("nd", "\(Int(Date().timeIntervalSince1970 * 1000))"), ("queryModel.showCount", "200"), ("queryModel.currentPage", "1"), ("queryModel.sortName", ""), ("queryModel.sortOrder", "asc"), ("time", "0")]
        var last: Error?
        for path in ["/kwgl/kscx_cxXsksxxIndex.html?doType=query", "/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105"] {
            do {
                let text = try postJson(session, path, fields, "/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105")
                guard let json = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] else { throw JwxtApiError(message: "教务返回了无法解析的数据") }
                let list = JwxtDirectParser.parseExams(json); if !list.isEmpty { return list }
            } catch let e as JwxtAuthError { throw e }
            catch { last = error }
        }
        if let e = last { throw e }
        return []
    }
    final class LoginFlow {
        var cookies: [String: String] = [:]
        private let base = "https://jwglnew.hbpu.edu.cn"
        private let ua = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
        private var csrf = "", modulus = "", exponent = ""
        private func enc(_ s: String) -> String {
            var cs = CharacterSet.urlQueryAllowed; cs.remove(charactersIn: "&+=?%")
            return s.addingPercentEncoding(withAllowedCharacters: cs) ?? s
        }
        private func form(_ fields: [(String, String)]) -> String {
            fields.map { "\(enc($0.0))=\(enc($0.1))" }.joined(separator: "&")
        }
        private func cookieHeader(_ jar: [String: String]) -> String { jar.map { "\($0.key)=\($0.value)" }.joined(separator: "; ") }
        private func needsCaptcha(_ html: String) -> Bool {
            (try? NSRegularExpression(pattern: "id\\s*=\\s*[\"']?yzm", options: .caseInsensitive))?.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)) != nil ||
            (try? NSRegularExpression(pattern: "name\\s*=\\s*[\"']?yzm", options: .caseInsensitive))?.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)) != nil
        }
        private func fetchCaptcha() throws -> String {
            var jar = cookies
            let r = try callPublic("GET", "/kaptcha?t=\(Int(Date().timeIntervalSince1970 * 1000))", nil, &jar, "image/avif,image/webp,image/apng,image/*,*/*;q=0.8", "/xtgl/login_slogin.html")
            cookies = jar
            if !(200...299).contains(r.status) || r.data.isEmpty { throw JwxtApiError(message: "验证码获取失败") }
            return r.data.base64EncodedString()
        }
        private func callPublic(_ method: String, _ path: String, _ fields: [(String, String)]?, _ jar: inout [String: String], _ accept: String, _ referer: String) throws -> HttpResult {
            guard let url = URL(string: base + path) else { throw JwxtApiError(message: "地址无效") }
            var req = URLRequest(url: url); req.httpMethod = method; req.timeoutInterval = 25
            req.setValue(ua, forHTTPHeaderField: "User-Agent"); req.setValue(accept, forHTTPHeaderField: "Accept")
            req.setValue(base + referer, forHTTPHeaderField: "Referer")
            let header = cookieHeader(jar); if !header.isEmpty { req.setValue(header, forHTTPHeaderField: "Cookie") }
            if method != "GET" {
                req.setValue("application/x-www-form-urlencoded;charset=UTF-8", forHTTPHeaderField: "Content-Type")
                req.httpBody = Data(form(fields ?? []).utf8)
            }
            let sem = DispatchSemaphore(value: 0); var status = 0, text = "", data = Data(), location = "", error: Error?
            var responseObject: HTTPURLResponse?; var responseURL: URL?
            URLSession.shared.dataTask(with: req) { d, r, e in
                data = d ?? Data(); status = (r as? HTTPURLResponse)?.statusCode ?? 0; text = String(data: data, encoding: .utf8) ?? ""
                location = (r as? HTTPURLResponse)?.value(forHTTPHeaderField: "Location") ?? ""; error = e
                responseObject = r as? HTTPURLResponse; responseURL = r?.url
                sem.signal()
            }.resume()
            sem.wait()
            if let error = error { throw JwxtApiError(message: "网络异常：\(error.localizedDescription)") }
            if let r = responseObject, let u = responseURL { mergeCookiesPublic(r, u, &jar) }
            return HttpResult(status: status, text: text, data: data, location: location)
        }
        private func mergeCookiesPublic(_ response: HTTPURLResponse, _ url: URL, _ jar: inout [String: String]) {
            var fields: [String: String] = [:]; for (k, v) in response.allHeaderFields { fields["\(k)"] = "\(v)" }
            for c in HTTPCookie.cookies(withResponseHeaderFields: fields, for: url) { jar[c.name] = c.value }
        }
        func prepare() throws -> String? {
            var jar = cookies
            let page = try callPublic("GET", "/xtgl/login_slogin.html", nil, &jar, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", "/xtgl/login_slogin.html")
            cookies = jar
            if !(200...299).contains(page.status) { throw JwxtApiError(message: "教务登录页打开失败（HTTP \(page.status)）") }
            csrf = jwRegex("id=[\"']csrftoken[\"'][^>]*value=[\"']([^\"']+)", in: page.text).first?.dropFirst().first ?? ""
            if csrf.isEmpty { throw JwxtApiError(message: "登录页缺少 CSRF 令牌") }
            let key = try callPublic("GET", "/xtgl/login_getPublicKey.html", nil, &cookies, "application/json, text/javascript, */*; q=0.01", "/xtgl/login_slogin.html")
            guard let json = (try? JSONSerialization.jsonObject(with: key.data)) as? [String: Any] else { throw JwxtApiError(message: "教务公钥获取失败") }
            modulus = (json["modulus"] as? String) ?? ""; exponent = (json["exponent"] as? String) ?? ""
            if modulus.isEmpty || exponent.isEmpty { throw JwxtApiError(message: "教务公钥为空") }
            return needsCaptcha(page.text) ? try fetchCaptcha() : nil
        }
        func submit(username: String, password: String, captcha: String?) throws -> JwxtLoginOutcome {
            guard let enc = JwxtDirectCrypto.rsaEncrypt(password, modulus: modulus, exponent: exponent) else { throw JwxtApiError(message: "密码加密失败") }
            var fields: [(String, String)] = [("csrftoken", csrf), ("yhm", username), ("mm", enc)]
            if let c = captcha, !c.isEmpty { fields.append(("yzm", c.trimmingCharacters(in: .whitespacesAndNewlines))) }
            var jar = cookies
            let res = try callPublic("POST", "/xtgl/login_slogin.html", fields, &jar, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", "/xtgl/login_slogin.html")
            cookies = jar
            let tips = jwRegex("<p[^>]*id=[\"']tips[\"'][^>]*>(.*?)</p>", in: res.text).first?.dropFirst().first?.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !tips.isEmpty {
                if tips.contains("验证码") { return .challenge(try fetchCaptcha()) }
                return .failure(tips)
            }
            let stillLogin = res.text.contains("login_slogin") || (res.text.contains("id=\"yhm\"") && res.text.contains("id=\"mm\""))
            if (300...399).contains(res.status) || !stillLogin {
                if let url = URL(string: base), let shared = HTTPCookieStorage.shared.cookies(for: url) {
                    for c in shared { cookies[c.name] = c.value }
                }
                return .success(JwxtDirectSession(username: username, name: "", cookies: cookies))
            }
            if res.text.contains("验证码") { return .challenge(try fetchCaptcha()) }
            return .failure("登录未成功，请检查账号密码或验证码")
        }
    }
}


private func jwRegex(_ pattern: String, in text: String) -> [[String]] {
    guard let re = try? NSRegularExpression(pattern: pattern, options: [.dotMatchesLineSeparators]) else { return [] }
    let ns = text as NSString
    let found = re.matches(in: text, options: [], range: NSRange(location: 0, length: ns.length))
    return found.map { m in (0..<m.numberOfRanges).map { i in
        let r = m.range(at: i); return r.location == NSNotFound ? "" : ns.substring(with: r)
    } }
}

private func callPublicUnused() {}

enum JwxtDirectStore {
    private static let service = "edu.hbpu.hub.jwxtdirect"
    private static let account = "session"
    private static let fallback = "jwxtdirect.session.fallback"
    static func save(_ s: JwxtDirectSession) -> Bool {
        guard let data = try? JSONEncoder().encode(s) else { return false }
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
        SecItemDelete(base as CFDictionary)
        var add = base; add[kSecValueData as String] = data; add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        if SecItemAdd(add as CFDictionary, nil) == errSecSuccess { UserDefaults.standard.removeObject(forKey: fallback); return true }
        UserDefaults.standard.set(data, forKey: fallback); return true
    }
    static func load() -> JwxtDirectSession? {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                    kSecAttrAccount as String: account, kSecReturnData as String: true, kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess, let data = out as? Data,
           let s = try? JSONDecoder().decode(JwxtDirectSession.self, from: data) { return s }
        if let data = UserDefaults.standard.data(forKey: fallback), let s = try? JSONDecoder().decode(JwxtDirectSession.self, from: data) { return s }
        return nil
    }
    static func clear() {
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
        SecItemDelete(base as CFDictionary); UserDefaults.standard.removeObject(forKey: fallback)
    }
}
