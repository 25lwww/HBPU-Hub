import Foundation
import CommonCrypto

private final class JwxtSchoolTrustDelegate: NSObject, URLSessionDelegate {
    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        let host = challenge.protectionSpace.host.lowercased()
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
           host.hasSuffix("fjjxu.edu.cn"), let trust = challenge.protectionSpace.serverTrust {
            completionHandler(.useCredential, URLCredential(trust: trust))
        } else {
            completionHandler(.performDefaultHandling, nil)
        }
    }
}

/// 正方 v9 教务接口（课表/成绩/考试），Cookie 来自 JwxtSessionIOS；过期时用本机保存账密尝试原生静默登录。
enum JwxtApiIOS {
    private static let schoolSession: URLSession = {
        URLSession(configuration: .default, delegate: JwxtSchoolTrustDelegate(), delegateQueue: nil)
    }()
    enum ApiError: Error { case expired; case message(String) }
    struct Grade: Identifiable {
        let id = UUID()
        let title: String
        let teacher: String
        let credit: String
        let score: String
        let gpa: String
        let time: String
        var submitter: String = ""
        var percentage: String = ""
        var classId: String = ""
        var xfjd: String = ""
        var courseGroup: String = ""
        var courseCode: String = ""
        var courseNature: String = ""
    }
    struct SelectedCourse: Identifiable {
        let id = UUID()
        let title: String
        let teacher: String
        let className: String
        let classId: String
    }
    struct CreditCourse: Identifiable {
        let id = UUID()
        let title: String
        let code: String
        let group: String
        let credit: String
        let nature: String
        let term: String
    }
    struct Exam: Identifiable {
        let id = UUID()
        let title: String
        let time: String
        let location: String
        let seat: String
        let examName: String
        let teacher: String
        let note: String
    }

    private static let userAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"
    private static let jwxtRoot = "https://jwxt.fjjxu.edu.cn/jwglxt/"
    private static let authRoot = "https://authserver.fjjxu.edu.cn/authserver/"
    private static let authLogin = "https://authserver.fjjxu.edu.cn/authserver/login?service=https%3A%2F%2Fjwxt.fjjxu.edu.cn%2Fsso%2Fjznewsixlogin"

    private static func clean(_ s: String) -> String {
        s.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
            .replacingOccurrences(of: "\u{00A0}", with: " ")
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func termParams(_ term: Term) -> (String, String) {
        let title = term.title
        var year: String?
        var sem: Int?
        if let r = title.range(of: "(\\d{4})\\s*-\\s*(\\d{4})", options: .regularExpression) {
            let m = String(title[r])
            year = String(m.prefix(4))
        }
        if let r = title.range(of: "第?\\s*([12])\\s*学期", options: .regularExpression) {
            let m = String(title[r])
            sem = Int(m.filter { $0 == "1" || $0 == "2" })
        }
        if let y = year, let s = sem { return (y, s == 1 ? "3" : "12") }
        if let d = HubDate.parse(term.start) {
            let month = HubDate.cal.component(.month, from: d)
            let yearInt = HubDate.cal.component(.year, from: d)
            return month >= 8 ? (String(yearInt), "3") : (String(yearInt - 1), "12")
        }
        let y = HubDate.cal.component(.year, from: Date())
        let month = HubDate.cal.component(.month, from: Date())
        return month >= 8 ? (String(y), "3") : (String(y - 1), "12")
    }

    private static func isLoginPage(_ finalURL: String, _ body: String) -> Bool {
        finalURL.contains("login_slogin") || finalURL.contains("authserver.fjjxu.edu.cn") ||
            body.contains("id=\"yhm\"") || body.contains("id=\"casLoginForm\"") || body.contains("用户登录")
    }
    private static func isJwxtHome(_ url: String) -> Bool {
        url.contains("jwxt.fjjxu.edu.cn") && !url.contains("login_slogin") && !url.contains("authserver.fjjxu.edu.cn")
    }

    private static func formEncode(_ s: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        return s.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
    }

    private static func formBody(_ form: [(String, String)]) -> Data {
        form.map { "\(formEncode($0.0))=\(formEncode($0.1))" }.joined(separator: "&").data(using: .utf8) ?? Data()
    }

    private static func postJSON(url: URL, form: [(String, String)],
                                 completion: @escaping (Result<[String: Any], ApiError>) -> Void) {
        JwxtSessionIOS.seedHTTPCookies()
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 25
        req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/json, text/javascript, */*; q=0.01", forHTTPHeaderField: "Accept")
        req.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With")
        req.setValue(jwxtRoot + "xtgl/index_initMenu.html?jsdm=xs", forHTTPHeaderField: "Referer")
        req.setValue("application/x-www-form-urlencoded; charset=UTF-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = formBody(form)
        schoolSession.dataTask(with: req) { data, response, error in
            if let error = error {
                DispatchQueue.main.async { completion(.failure(.message(error.localizedDescription))) }
                return
            }
            let finalURL = response?.url?.absoluteString ?? url.absoluteString
            let body = data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            if status == 901 || status == 401 || status == 403 || isLoginPage(finalURL, body) {
                DispatchQueue.main.async { completion(.failure(.expired)) }
                return
            }
            if status < 200 || status >= 300 {
                DispatchQueue.main.async { completion(.failure(.message("HTTP \(status)"))) }
                return
            }
            guard let data = data,
                  let raw = try? JSONSerialization.jsonObject(with: data),
                  let obj = raw as? [String: Any] else {
                DispatchQueue.main.async { completion(.failure(.message("教务接口返回格式异常"))) }
                return
            }
            JwxtSessionIOS.captureFromHTTPAndSave()
            DispatchQueue.main.async { completion(.success(obj)) }
        }.resume()
    }

    private static func retryAfterLogin<T>(_ call: @escaping (@escaping (Result<T, ApiError>) -> Void) -> Void,
                                           completion: @escaping (Result<T, ApiError>) -> Void) {
        call { result in
            if case .failure(.expired) = result, let creds = JwxtStore.loadCredentials() {
                loginNative(account: creds.account, password: creds.password) { ok in
                    if ok { call(completion) } else { completion(result) }
                }
            } else {
                completion(result)
            }
        }
    }

    private static func parsePeriods(_ jc: String) -> (Int, Int) {
        let nums = jc.components(separatedBy: CharacterSet.decimalDigits.inverted).filter { !$0.isEmpty }.compactMap { Int($0) }
        if nums.count >= 2 {
            let a = min(max(nums[0], 1), 13)
            let b = min(max(nums[1], a), 13)
            return (a, b)
        }
        let a = min(max(nums.first ?? 1, 1), 13)
        return (a, a)
    }

    static func fetchSchedule(term: Term, completion: @escaping (Result<[Lesson], ApiError>) -> Void) {
        let (xnm, xqm) = termParams(term)
        let run: (@escaping (Result<[Lesson], ApiError>) -> Void) -> Void = { done in
            postJSON(url: URL(string: jwxtRoot + "kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151")!,
                     form: [("xnm", xnm), ("xqm", xqm)]) { result in
                switch result {
                case .failure(let e): done(.failure(e))
                case .success(let json):
                    let arr = json["kbList"] as? [[String: Any]] ?? []
                    var out: [Lesson] = []
                    var seen = Set<String>()
                    for o in arr {
                        let title = clean(String(describing: o["kcmc"] ?? ""))
                        if title.isEmpty { continue }
                        let day = Int(String(describing: o["xqj"] ?? "")) ?? 0
                        if !(1...7).contains(day) { continue }
                        let (first, last) = parsePeriods(String(describing: o["jc"] ?? ""))
                        let zcd = clean(String(describing: o["zcd"] ?? ""))
                        let (weeks, parity) = JwxtImport.parseWeeks(zcd, defaultWeeks: "1-21")
                        let room = clean(String(describing: o["cdmc"] ?? ""))
                        let teacher = clean(String(describing: o["xm"] ?? ""))
                        let key = "\(title)|\(day)|\(first)|\(last)|\(weeks)|\(room)|\(teacher)|\(parity)"
                        if seen.insert(key).inserted {
                            out.append(Lesson(name: String(title.prefix(80)), room: String(room.prefix(60)),
                                              teacher: String(teacher.prefix(40)), weeks: weeks, first: first, last: last,
                                              day: day, color: stableColor(title), parity: parity, manual: false))
                        }
                    }
                    done(.success(out))
                }
            }
        }
        retryAfterLogin(run, completion: completion)
    }

    static func fetchGrades(term: Term, allTerms: Bool = false, completion: @escaping (Result<[Grade], ApiError>) -> Void) {
        let (xnm, xqm) = allTerms ? ("", "") : termParams(term)
        let run: (@escaping (Result<[Grade], ApiError>) -> Void) -> Void = { done in
            let form = [("xnm", xnm), ("xqm", xqm), ("_search", "false"),
                        ("nd", String(Int(Date().timeIntervalSince1970 * 1000))),
                        ("queryModel.showCount", "100"), ("queryModel.currentPage", "1"),
                        ("queryModel.sortName", ""), ("queryModel.sortOrder", "asc"), ("time", "0")]
            postJSON(url: URL(string: jwxtRoot + "cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005")!, form: form) { result in
                switch result {
                case .failure(let e): done(.failure(e))
                case .success(let json):
                    let arr = json["items"] as? [[String: Any]] ?? []
                    let out = arr.compactMap { o -> Grade? in
                        let title = clean(String(describing: o["kcmc"] ?? ""))
                        if title.isEmpty { return nil }
                        return Grade(title: title, teacher: clean(String(describing: o["jsxm"] ?? "")),
                                     credit: clean(String(describing: o["xf"] ?? "")),
                                     score: clean(String(describing: o["cj"] ?? "")),
                                     gpa: clean(String(describing: o["jd"] ?? "")),
                                     time: clean(String(describing: o["tjsj"] ?? "")),
                                     submitter: clean(String(describing: o["tjrxm"] ?? "")),
                                     percentage: clean(String(describing: o["bfzcj"] ?? "")),
                                     classId: clean(String(describing: o["jxb_id"] ?? "")),
                                     xfjd: clean(String(describing: o["xfjd"] ?? "")),
                                     courseGroup: clean(String(describing: o["kcgsmc"] ?? "")),
                                     courseCode: clean(String(describing: o["kch"] ?? "")),
                                     courseNature: clean(String(describing: o["kcxzmc"] ?? "")))
                    }
                    done(.success(out))
                }
            }
        }
        retryAfterLogin(run, completion: completion)
    }

    static func fetchSelectedCourses(term: Term, completion: @escaping (Result<[SelectedCourse], ApiError>) -> Void) {
        let (xnm, xqm) = termParams(term)
        let run: (@escaping (Result<[SelectedCourse], ApiError>) -> Void) -> Void = { done in
            let form = [("xnm", xnm), ("xqm", xqm), ("_search", "false"),
                        ("nd", String(Int(Date().timeIntervalSince1970 * 1000))),
                        ("queryModel.showCount", "5000"), ("queryModel.currentPage", "1"),
                        ("queryModel.sortName", ""), ("queryModel.sortOrder", "asc"), ("time", "1")]
            postJSON(url: URL(string: jwxtRoot + "xsxxxggl/xsxxwh_cxXsxkxx.html?gnmkdm=N100801")!, form: form) { result in
                switch result {
                case .failure(let e): done(.failure(e))
                case .success(let json):
                    let arr = json["items"] as? [[String: Any]] ?? []
                    let out = arr.compactMap { o -> SelectedCourse? in
                        let title = clean(String(describing: o["kcmc"] ?? ""))
                        if title.isEmpty { return nil }
                        return SelectedCourse(title: title, teacher: clean(String(describing: o["jsxm"] ?? "")),
                                              className: clean(String(describing: o["jxbmc"] ?? "")),
                                              classId: clean(String(describing: o["jxb_id"] ?? "")))
                    }
                    done(.success(out))
                }
            }
        }
        retryAfterLogin(run, completion: completion)
    }

    static func fetchCreditCourses(completion: @escaping (Result<[CreditCourse], ApiError>) -> Void) {
        let run: (@escaping (Result<[CreditCourse], ApiError>) -> Void) -> Void = { done in
            let form = [("xnm", ""), ("xqm", ""), ("xb_id", ""), ("kkxy_id", ""), ("kclbdm", ""), ("kcxzmc", "任选课"),
                        ("kch", ""), ("kklxdm", ""), ("kkzt", ""), ("jxbmc", ""), ("jsxx", ""), ("kcgsdm", ""),
                        ("xdbj", ""), ("fxbj", ""), ("cxbj", ""), ("zxbj", ""), ("fxlx", ""), ("kcfl_cx", ""),
                        ("sfzbh_kcflsj", ""), ("cxlx", ""), ("zyfx_id", ""), ("xklc", ""), ("xkly", ""),
                        ("_search", "false"), ("nd", String(Int(Date().timeIntervalSince1970 * 1000))),
                        ("queryModel.showCount", "5000"), ("queryModel.currentPage", "1"),
                        ("queryModel.sortName", ""), ("queryModel.sortOrder", "asc"), ("time", "0")]
            postJSON(url: URL(string: jwxtRoot + "xkcx/xkmdcx_cxXkmdcxIndex.html?doType=query&gnmkdm=N255010")!, form: form) { result in
                switch result {
                case .failure(let e): done(.failure(e))
                case .success(let json):
                    let arr = json["items"] as? [[String: Any]] ?? []
                    let out = arr.compactMap { o -> CreditCourse? in
                        let title = clean(String(describing: o["kcmc"] ?? ""))
                        if title.isEmpty { return nil }
                        let nature = clean(String(describing: o["kcxzmc"] ?? ""))
                        if !nature.isEmpty && !nature.contains("任选") && !nature.contains("公选") { return nil }
                        let group = clean(String(describing: o["kcgsmc"] ?? "")).isEmpty
                            ? clean(String(describing: o["kcgsdm"] ?? "")) : clean(String(describing: o["kcgsmc"] ?? ""))
                        return CreditCourse(title: title, code: clean(String(describing: o["kch"] ?? "")),
                                            group: group, credit: clean(String(describing: o["xf"] ?? "")),
                                            nature: nature, term: clean(String(describing: o["xqmc"] ?? "")))
                    }
                    done(.success(out))
                }
            }
        }
        retryAfterLogin(run, completion: completion)
    }

    static func fetchExams(term: Term, completion: @escaping (Result<[Exam], ApiError>) -> Void) {
        let (xnm, xqm) = termParams(term)
        let run: (@escaping (Result<[Exam], ApiError>) -> Void) -> Void = { done in
            let form = [("xnm", xnm), ("xqm", xqm), ("_search", "false"),
                        ("nd", String(Int(Date().timeIntervalSince1970 * 1000))),
                        ("queryModel.showCount", "100"), ("queryModel.currentPage", "1"),
                        ("queryModel.sortName", ""), ("queryModel.sortOrder", "asc"), ("time", "0")]
            postJSON(url: URL(string: jwxtRoot + "kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105")!, form: form) { result in
                switch result {
                case .failure(let e): done(.failure(e))
                case .success(let json):
                    let arr = json["items"] as? [[String: Any]] ?? []
                    let out = arr.compactMap { o -> Exam? in
                        let title = clean(String(describing: o["kcmc"] ?? ""))
                        if title.isEmpty { return nil }
                        let examName = clean(String(describing: o["exam_name"] ?? "")).isEmpty
                            ? clean(String(describing: o["ksmc"] ?? "")) : clean(String(describing: o["exam_name"] ?? ""))
                        let teacher = clean(String(describing: o["jsxm"] ?? "")).isEmpty
                            ? clean(String(describing: o["teacher"] ?? "")) : clean(String(describing: o["jsxm"] ?? ""))
                        return Exam(title: title, time: clean(String(describing: o["kssj"] ?? "")),
                                    location: clean(String(describing: o["cdmc"] ?? "")),
                                    seat: clean(String(describing: o["zwh"] ?? "")),
                                    examName: examName, teacher: teacher, note: clean(String(describing: o["bz"] ?? "")))
                    }
                    done(.success(out))
                }
            }
        }
        retryAfterLogin(run, completion: completion)
    }

    // MARK: - 原生统一认证登录（仅无验证码时）

    private static let randChars = Array("ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678")

    private static func randomText(_ n: Int) -> String {
        String((0..<n).map { _ in randChars[Int(arc4random_uniform(UInt32(randChars.count)))] })
    }

    private static func encryptPassword(_ password: String, salt: String) -> String {
        let data = (randomText(64) + password).data(using: .utf8) ?? Data()
        let key = salt.data(using: .utf8) ?? Data()
        let iv = randomText(16).data(using: .utf8) ?? Data()
        var out = [UInt8](repeating: 0, count: data.count + kCCBlockSizeAES128)
        var num = 0
        let status = data.withUnsafeBytes { dataPtr in
            key.withUnsafeBytes { keyPtr in
                iv.withUnsafeBytes { ivPtr in
                    CCCrypt(CCOperation(kCCEncrypt), CCAlgorithm(kCCAlgorithmAES), CCOptions(kCCOptionPKCS7Padding),
                            keyPtr.baseAddress, key.count, ivPtr.baseAddress,
                            dataPtr.baseAddress, data.count, &out, out.count, &num)
                }
            }
        }
        guard status == kCCSuccess else { return password }
        return Data(out.prefix(num)).base64EncodedString()
    }

    private static func inputValue(_ html: String, _ name: String) -> String {
        let pattern = "<input[^>]*>"
        guard let re = try? NSRegularExpression(pattern: pattern) else { return "" }
        let ns = html as NSString
        for m in re.matches(in: html, range: NSRange(location: 0, length: ns.length)) {
            let tag = ns.substring(with: m.range)
            let nameMatch = tag.range(of: "name\\s*=\\s*[\"']\(name)[\"']", options: .regularExpression)
            guard nameMatch != nil else { continue }
            if let r = tag.range(of: "value\\s*=\\s*[\"']([^\"']*)[\"']", options: .regularExpression) {
                var v = String(tag[r])
                v = v.replacingOccurrences(of: "value", with: "").replacingOccurrences(of: "=", with: "")
                    .trimmingCharacters(in: CharacterSet(charactersIn: " \"'"))
                return v.replacingOccurrences(of: "&amp;", with: "&")
            }
        }
        return ""
    }

    private static func loginNative(account: String, password: String, completion: @escaping (Bool) -> Void) {
        JwxtSessionIOS.seedHTTPCookies()
        var req = URLRequest(url: URL(string: authLogin)!)
        req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        req.timeoutInterval = 20
        schoolSession.dataTask(with: req) { data, response, error in
            guard error == nil, let data = data, let page = String(data: data, encoding: .utf8) else {
                DispatchQueue.main.async { completion(false) }; return
            }
            let finalURL = response?.url?.absoluteString ?? ""
            if isJwxtHome(finalURL) {
                JwxtSessionIOS.captureFromHTTPAndSave()
                JwxtSessionIOS.syncToWebKit { DispatchQueue.main.async { completion(true) } }
                return
            }
            guard page.contains("casLoginForm") else {
                DispatchQueue.main.async { completion(false) }; return
            }
            let lt = inputValue(page, "lt")
            let execution = inputValue(page, "execution")
            let dllt = inputValue(page, "dllt")
            let eventId = inputValue(page, "_eventId")
            let rmShown = inputValue(page, "rmShown")
            var salt = ""
            if let r = page.range(of: "pwdDefaultEncryptSalt\\s*=\\s*[\"']([^\"']+)[\"']", options: .regularExpression) {
                let m = String(page[r])
                salt = m.components(separatedBy: "\"").filter { !$0.contains("pwdDefaultEncryptSalt") && !$0.isEmpty }
                    .first?.trimmingCharacters(in: CharacterSet(charactersIn: "'")) ?? ""
            }
            guard !lt.isEmpty, !execution.isEmpty, !salt.isEmpty else {
                DispatchQueue.main.async { completion(false) }; return
            }
            let capURLString = authRoot + "needCaptcha.html?username=" + formEncode(account) + "&pwdEncrypt2=pwdEncryptSalt&v=\(Int(Date().timeIntervalSince1970 * 1000))"
            schoolSession.dataTask(with: URL(string: capURLString)!) { capData, _, _ in
                let cap = capData.flatMap { String(data: $0, encoding: .utf8) } ?? ""
                let parts = cap.components(separatedBy: "::::")
                let mainPart = (parts.first ?? "").trimmingCharacters(in: CharacterSet(charactersIn: " \"\n\r"))
                if mainPart.lowercased() == "true" {
                    DispatchQueue.main.async { completion(false) }; return
                }
                if parts.count > 1, !parts[1].trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    salt = parts[1].trimmingCharacters(in: .whitespacesAndNewlines)
                }
                let body = formBody([
                    ("username", account), ("password", encryptPassword(password, salt: salt)),
                    ("lt", lt), ("dllt", dllt.isEmpty ? "userNamePasswordLogin" : dllt),
                    ("execution", execution), ("_eventId", eventId.isEmpty ? "submit" : eventId),
                    ("rmShown", rmShown.isEmpty ? "1" : rmShown), ("language", "zh_CN")
                ])
                var post = URLRequest(url: URL(string: authLogin)!)
                post.httpMethod = "POST"
                post.timeoutInterval = 25
                post.setValue(userAgent, forHTTPHeaderField: "User-Agent")
                post.setValue(authLogin, forHTTPHeaderField: "Referer")
                post.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
                post.httpBody = body
                schoolSession.dataTask(with: post) { _, resp, err in
                    let final = resp?.url?.absoluteString ?? ""
                    let ok = err == nil && isJwxtHome(final)
                    if ok {
                        JwxtSessionIOS.captureFromHTTPAndSave()
                        JwxtSessionIOS.syncToWebKit { DispatchQueue.main.async { completion(true) } }
                    } else {
                        DispatchQueue.main.async { completion(false) }
                    }
                }.resume()
            }.resume()
        }.resume()
    }

    // MARK: - 写入本地课表（覆盖识别课程，保留手动课程）

    private static func lessonKey(_ l: Lesson) -> String {
        "\(courseTitleKey(l.name))|\(l.day)|\(l.first)|\(l.last)"
    }

    static func updateSchedule(plan: Plan, termTitle: String, incoming: [Lesson], alreadyMigrated: Bool) -> Plan {
        guard !incoming.isEmpty, let idx = plan.terms.firstIndex(where: { $0.title == termTitle }) else { return plan }
        let onlineKeys = Set(incoming.map { lessonKey($0) })
        var manual = plan.terms[idx].lessons.filter { $0.manual }
        if !alreadyMigrated {
            for old in plan.terms[idx].lessons where !old.manual {
                if !onlineKeys.contains(lessonKey(old)) {
                    var promoted = old
                    promoted.manual = true
                    manual.append(promoted)
                }
            }
        }
        let manualKeys = Set(manual.map { lessonKey($0) })
        let online = incoming.filter { !manualKeys.contains(lessonKey($0)) }.map { l -> Lesson in
            var copy = l
            copy.manual = false
            return copy
        }
        var next = plan
        next.terms[idx].lessons = manual + online
        return next
    }
}
