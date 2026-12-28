import SwiftUI
import UIKit
import UniformTypeIdentifiers
import CryptoKit
import CommonCrypto

enum BackupError: LocalizedError {
    case shortPassword
    case badFile
    case badVersion
    case decryptFailed

    var errorDescription: String? {
        switch self {
        case .shortPassword: return "备份密码至少8位"
        case .badFile: return "不是湖理校园通备份文件"
        case .badVersion: return "备份文件版本过新，请更新应用"
        case .decryptFailed: return "密码错误或文件损坏"
        }
    }
}

enum BackupCrypto {
    /// PBKDF2-HMAC-SHA256，240000 轮，32 字节（与 Android 一致）
    static func deriveKey(password: String, salt: Data) -> SymmetricKey {
        let pass = Array(password.utf8)
        var key = [UInt8](repeating: 0, count: 32)
        let saltBytes = Array(salt)
        _ = pass.withUnsafeBufferPointer { p -> Int32 in
            saltBytes.withUnsafeBufferPointer { s -> Int32 in
                CCKeyDerivationPBKDF(
                    CCPBKDFAlgorithm(kCCPBKDF2),
                    p.baseAddress?.withMemoryRebound(to: Int8.self, capacity: max(1, pass.count)) { $0 },
                    pass.count,
                    s.baseAddress,
                    saltBytes.count,
                    CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                    UInt32(240_000),
                    &key,
                    key.count)
            }
        }
        return SymmetricKey(data: Data(key))
    }

    static func randomBytes(_ count: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        _ = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        return Data(bytes)
    }

    // MARK: 旧 JXH1 二进制（仅用于读取兼容）

    static func exportEncrypted(_ text: String, password: String) throws -> Data {
        guard password.count >= 8 else { throw BackupError.shortPassword }
        let salt = randomBytes(16)
        let nonceData = randomBytes(12)
        let key = deriveKey(password: password, salt: salt)
        let nonce = try AES.GCM.Nonce(data: nonceData)
        let sealed = try AES.GCM.seal(Data(text.utf8), using: key, nonce: nonce)
        var out = Data("JXH1".utf8)
        out.append(salt)
        out.append(nonceData)
        out.append(sealed.ciphertext)
        out.append(sealed.tag)
        return out
    }

    static func importEncrypted(_ bytes: Data, password: String) throws -> String {
        guard bytes.count > 32, bytes.prefix(4) == Data("JXH1".utf8) else { throw BackupError.badFile }
        let salt = bytes.subdata(in: 4..<20)
        let nonceData = bytes.subdata(in: 20..<32)
        let payload = bytes.suffix(from: 32)
        guard payload.count > 16 else { throw BackupError.decryptFailed }
        let ciphertext = payload.prefix(payload.count - 16)
        let tag = payload.suffix(16)
        let key = deriveKey(password: password, salt: salt)
        do {
            let box = try AES.GCM.SealedBox(nonce: try AES.GCM.Nonce(data: nonceData),
                                            ciphertext: ciphertext, tag: tag)
            let plain = try AES.GCM.open(box, using: key)
            guard let text = String(data: plain, encoding: .utf8) else { throw BackupError.decryptFailed }
            return text
        } catch {
            throw BackupError.decryptFailed
        }
    }

    // MARK: 新格式：JSON 信封（与 Android 完全一致）

    static let aad = Data("HBPU-Hub-Backup-v1".utf8)

    static func exportEnvelope(payload: [String: Any], password: String, sections: [String]) throws -> Data {
        guard password.count >= 8 else { throw BackupError.shortPassword }
        let plain = try JSONSerialization.data(withJSONObject: payload, options: [])
        let salt = randomBytes(16)
        let nonceData = randomBytes(12)
        let key = deriveKey(password: password, salt: salt)
        let sealed = try AES.GCM.seal(plain, using: key, nonce: try AES.GCM.Nonce(data: nonceData), authenticating: aad)
        var cipher = Data()
        cipher.append(sealed.ciphertext)
        cipher.append(sealed.tag)
        let root: [String: Any] = [
            "app": "hbpu-hub",
            "format": "hbpu-hub-backup",
            "version": 1,
            "exportedAt": Int(Date().timeIntervalSince1970 * 1000),
            "sections": sections,
            "encryption": "pbkdf2-sha256-240000+aes-256-gcm+hbpu-aad",
            "salt": salt.base64EncodedString(),
            "nonce": nonceData.base64EncodedString(),
            "ciphertext": cipher.base64EncodedString()
        ]
        return try JSONSerialization.data(withJSONObject: root, options: [.prettyPrinted, .sortedKeys])
    }

    static func decryptPayload(_ bytes: Data, password: String) throws -> [String: Any] {
        // 旧 JXH1 与江夏格式均不导入，保证两版备份互不兼容。
        if bytes.count > 32 && bytes.prefix(4) == Data("JXH1".utf8) {
            throw BackupError.badFile
        }
        guard let root = try? JSONSerialization.jsonObject(with: bytes) as? [String: Any] else {
            throw BackupError.badFile
        }
        let format = root["format"] as? String
        if format == "jxhub-backup" { throw BackupError.badFile }
        if format == "hbpu-hub-backup" {
            guard ((root["version"] as? Int) ?? 1) <= 1 else { throw BackupError.badVersion }
            guard let saltB64 = root["salt"] as? String, let nonceB64 = root["nonce"] as? String,
                  let cipherB64 = root["ciphertext"] as? String,
                  let salt = Data(base64Encoded: saltB64), let nonceData = Data(base64Encoded: nonceB64),
                  let cipher = Data(base64Encoded: cipherB64), cipher.count > 16 else {
                throw BackupError.badFile
            }
            let tag = cipher.suffix(16)
            let ct = cipher.prefix(cipher.count - 16)
            let key = deriveKey(password: password, salt: salt)
            do {
                let box = try AES.GCM.SealedBox(nonce: try AES.GCM.Nonce(data: nonceData), ciphertext: ct, tag: tag)
                let plain = try AES.GCM.open(box, using: key, authenticating: aad)
                guard let obj = try? JSONSerialization.jsonObject(with: plain) as? [String: Any] else {
                    throw BackupError.badFile
                }
                return obj
            } catch {
                throw BackupError.decryptFailed
            }
        }
        // 明文 Plan JSON
        return root
    }
}

struct BackupFile: FileDocument {
    static var readableContentTypes: [UTType] { [.data] }
    var data: Data

    init(data: Data) { self.data = data }

    init(configuration: ReadConfiguration) throws {
        data = configuration.file.regularFileContents ?? Data()
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

struct BackupPanel: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme

    @State private var sheet: BackupSheet?
    @State private var parts: Set<String> = ["schedule", "settings", "qizhi", "dormpower", "zhiyuanhui", "jwxtsync"]
    @State private var exportPwd = ""
    @State private var importPwd = ""
    @State private var importData: Data?
    @State private var payload: [String: Any]?
    @State private var showImporter = false
    @State private var message = ""

    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        VStack(alignment: .leading, spacing: 8) {
            Text("备份与恢复")
                .font(.system(size: 15, weight: .bold))
                .foregroundColor(palette.fg)
            Text("备份为加密 JSON 文件，与 Android 版兼容；导入时需要输入导出时的密码。\n更新新版本前请做好备份，警防数据丢失。")
                .font(.system(size: 12))
                .foregroundColor(palette.secondary)
            HStack(spacing: 8) {
                Button(action: { sheet = .parts }) {
                    Text("导出").font(.system(size: 14, weight: .medium))
                        .foregroundColor(palette.accent)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(palette.accent, lineWidth: 1))
                }
                .buttonStyle(PlainButtonStyle())
                Button(action: { showImporter = true }) {
                    Text("导入").font(.system(size: 14, weight: .medium))
                        .foregroundColor(palette.accent)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(palette.accent, lineWidth: 1))
                }
                .buttonStyle(PlainButtonStyle())
            }
            .padding(.top, 4)
            if !message.isEmpty {
                Text(message).font(.system(size: 12)).foregroundColor(palette.secondary)
            }
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(21)
        .sheet(item: $sheet) { item in
            sheetContent(item)
        }
        .fileImporter(isPresented: $showImporter, allowedContentTypes: [.json, .data, .item],
                      allowsMultipleSelection: false) { result in
            do {
                guard let url = try result.get().first else { return }
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                importData = try Data(contentsOf: url)
                importPwd = ""
                sheet = .importPassword
            } catch {
                message = "读取文件失败：\(error.localizedDescription)"
            }
        }
    }

    @ViewBuilder
    private func sheetContent(_ item: BackupSheet) -> some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        switch item {
        case .parts:
            VStack(alignment: .leading, spacing: 12) {
                Text("选择要导出的数据").font(.system(size: 18, weight: .semibold)).foregroundColor(palette.fg)
                ForEach(backupParts.indices, id: \.self) { i in
                    let part = backupParts[i]
                    Button(action: { togglePart(part.0) }) {
                        HStack(alignment: .top, spacing: 10) {
                            Image(systemName: parts.contains(part.0) ? "checkmark.square.fill" : "square")
                                .foregroundColor(parts.contains(part.0) ? palette.accent : palette.secondary)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(part.1).font(.system(size: 14)).foregroundColor(palette.fg)
                                Text(part.2).font(.system(size: 11)).foregroundColor(palette.secondary)
                                if part.0 == "credentials" {
                                    Text("⚠ 此操作较危险，涉及敏感内容（登录凭证与 Cookie），泄露可能导致账号被他人使用或隐私外泄。请确认风险后再勾选。")
                                        .font(.system(size: 11)).foregroundColor(.red)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                            }
                            Spacer()
                        }
                    }
                    .buttonStyle(PlainButtonStyle())
                }
                Spacer()
                HStack {
                    Button("取消") { sheet = nil }.foregroundColor(palette.secondary)
                    Spacer()
                    Button("下一步") {
                        if parts.isEmpty { message = "至少选择一项" } else { exportPwd = ""; sheet = .exportPassword }
                    }
                    .foregroundColor(palette.accent)
                }
            }
            .padding(20).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .background(palette.bg.ignoresSafeArea())

        case .exportPassword:
            VStack(alignment: .leading, spacing: 12) {
                Text("设置加密密码").font(.system(size: 18, weight: .semibold)).foregroundColor(palette.fg)
                Text("密码至少 8 位，导入时需要输入同一个密码。").font(.system(size: 12)).foregroundColor(palette.secondary)
                SecureField("备份密码", text: $exportPwd)
                    .textFieldStyle(RoundedBorderTextFieldStyle())
                    .autocapitalization(.none)
                    .disableAutocorrection(true)
                Spacer()
                HStack {
                    Button("取消") { sheet = nil }.foregroundColor(palette.secondary)
                    Spacer()
                    Button("加密并导出") {
                        guard exportPwd.count >= 8 else { message = "备份密码至少8位"; return }
                        startExport()
                    }
                    .foregroundColor(palette.accent)
                }
            }
            .padding(20).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .background(palette.bg.ignoresSafeArea())

        case .importPassword:
            VStack(alignment: .leading, spacing: 12) {
                Text("输入备份密码").font(.system(size: 18, weight: .semibold)).foregroundColor(palette.fg)
                Text("密码正确才能解密并进入导入确认；输错不会影响本地数据。").font(.system(size: 12)).foregroundColor(palette.secondary)
                SecureField("备份密码", text: $importPwd)
                    .textFieldStyle(RoundedBorderTextFieldStyle())
                    .autocapitalization(.none)
                    .disableAutocorrection(true)
                Spacer()
                HStack {
                    Button("取消") { sheet = nil; importData = nil }.foregroundColor(palette.secondary)
                    Spacer()
                    Button("下一步") {
                        guard let bytes = importData else { sheet = nil; return }
                        guard !importPwd.isEmpty else { message = "请输入备份密码"; return }
                        do {
                            payload = try BackupCrypto.decryptPayload(bytes, password: importPwd)
                            sheet = .preview
                        } catch {
                            message = error.localizedDescription
                        }
                    }
                    .foregroundColor(palette.accent)
                }
            }
            .padding(20).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .background(palette.bg.ignoresSafeArea())

        case .preview:
            let localTerms = store.plan.terms.count
            let localLessons = store.plan.lessonCount
            let summary = backupPayloadSummary(payload ?? [:])
            VStack(alignment: .leading, spacing: 12) {
                Text("导入预览").font(.system(size: 18, weight: .semibold)).foregroundColor(palette.fg)
                Text("本地：\(localTerms) 个学期 / \(localLessons) 门课程\n备份：\(summary.0) 个学期 / \(summary.1) 门课程")
                    .font(.system(size: 13)).foregroundColor(palette.fg)
                Text("覆盖：用备份替换本地课表与设置。\n合并：保留本地其他学期，同名学期采用备份；设置保留本地；常用设备收藏取并集。")
                    .font(.system(size: 12)).foregroundColor(palette.secondary)
                if let p = payload, p["qizhiSession"] != nil || p["webCookies"] != nil || p["serviceAccounts"] != nil {
                    Text("⚠ 此备份包含账号与登录信息（敏感内容）：导入后将恢复趣智/乐校通/胖乖/慧新/运动世界/图书馆登录会话并写入网页 Cookie，覆盖本机对应登录状态。")
                        .font(.system(size: 12)).foregroundColor(.red)
                }
                Spacer()
                HStack(spacing: 16) {
                    Button("取消") { sheet = nil }.foregroundColor(palette.secondary)
                    Spacer()
                    Button("合并") {
                        guard let payload = payload else { sheet = nil; return }
                        store.replace(applyMergePayload(store.plan, payload: payload))
                        applyCredentials(payload)
                        applyPickupPayload(payload, overwrite: false)
                        applyXuexitongPayload(payload, overwrite: false)
                        applyZhiyuanhuiPayload(payload)
                        applyDormPowerPayload(payload, overwrite: false)
                        applyJwxtSyncPayload(payload)
                        applyQizhiFavorites(payload, overwrite: false)
                        sheet = nil
                        message = "导入完成（合并）"
                    }
                    .foregroundColor(palette.accent)
                    Button("覆盖") {
                        guard let payload = payload else { sheet = nil; return }
                        store.replace(applyOverwritePayload(store.plan, payload: payload))
                        applyCredentials(payload)
                        applyServiceSettingsPayload(payload)
                        applyPickupPayload(payload, overwrite: true)
                        applyXuexitongPayload(payload, overwrite: true)
                        applyZhiyuanhuiPayload(payload)
                        applyDormPowerPayload(payload, overwrite: true)
                        applyJwxtSyncPayload(payload)
                        applyQizhiFavorites(payload, overwrite: true)
                        sheet = nil
                        message = "导入完成（覆盖）"
                    }
                    .foregroundColor(palette.accent)
                }
            }
            .padding(20).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .background(palette.bg.ignoresSafeArea())
        }
    }

    private func togglePart(_ key: String) {
        if parts.contains(key) { parts.remove(key) } else { parts.insert(key) }
    }

    private func startExport() {
        let plannedParts = parts
        // Cookie 收集（WKHTTPCookieStore 的回调是异步的）放到后台等；
        // 其余 payload 构造 + 加密 + UI 状态更新全部回到主线程同步执行（与 0.3.5 相同路径）。
        if plannedParts.contains("credentials") {
            // WKHTTPCookieStore 必须在主线程异步读取，读完后回主线程继续导出
            BackupCredentials.collectWebCookies { cookies in
                self.performExport(parts: plannedParts, cookies: cookies)
            }
        } else {
            performExport(parts: plannedParts, cookies: [])
        }
    }

    private func performExport(parts plannedParts: Set<String>, cookies: [[String: Any]]) {
        do {
            let payload = buildBackupPayload(store.plan, parts: plannedParts, webCookies: cookies)
            // JSONSerialization 遇到不支持的类型会抛 NSException（Swift 无法 catch，直接闪退），先校验
            guard JSONSerialization.isValidJSONObject(payload) else {
                message = "备份数据包含不支持的类型，导出已取消"
                return
            }
            let data = try BackupCrypto.exportEnvelope(payload: payload, password: exportPwd, sections: Array(plannedParts))
            let f = DateFormatter(); f.dateFormat = "yyyyMMdd-HHmm"
            let name = "hbpu-hub-backup-\(f.string(from: Date())).json"
            // 直接写入 App 的 Documents 目录（已在 Info.plist 开启 UIFileSharingEnabled / LSSupportsOpeningDocumentsInPlace）：
            // 不经过任何系统文件选择器的模态呈现，避免与 SwiftUI sheet 冲突导致闪退。
            let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            let url = dir.appendingPathComponent(name)
            try data.write(to: url, options: .atomic)
            sheet = nil
            message = "导出成功（\(partsSummary(plannedParts))）：\(name) 已保存到「文件」App → 我的 iPhone → 湖理校园通"
        } catch {
            message = error.localizedDescription
        }
    }

    private func applyCredentials(_ payload: [String: Any]) {
        if let o = payload["qizhiSession"] as? [String: Any] {
            let s = QzSession(telephone: QizhiAPI.str(o["telephone"]),
                              loginCode: QizhiAPI.str(o["loginCode"]),
                              userId: QizhiAPI.str(o["userId"]),
                              accountId: QizhiAPI.str(o["accountId"]),
                              projectId: QizhiAPI.str(o["projectId"]),
                              userName: QizhiAPI.str(o["userName"]))
            if !s.loginCode.isEmpty && !s.userId.isEmpty && !s.accountId.isEmpty {
                _ = QizhiAPI.saveSession(s)
            }
        }
        if let cookies = payload["webCookies"] as? [[String: Any]] {
            BackupCredentials.restoreWebCookies(cookies)
        }
        if let s = payload["pickupAccounts"] as? String {
            PickupPlatformsIOS.shared.importAccounts(s)
        }
        if let c = payload["xuexitongCookies"] as? String, !c.isEmpty {
            XtStoreIOS.shared.cookies = c; XtStoreIOS.shared.save()
        }
        applyServiceAccountsPayload(payload)
    }

    private func applyServiceSettingsPayload(_ payload: [String: Any]) {
        guard let o = payload["serviceSettings"] as? [String: Any] else { return }
        if let lex = o["lexiaotong"] as? [String: Any] {
            LexiaotongPrefs.channel = (lex["channel"] as? String) ?? "wechat"
            LexiaotongPrefs.hintEnabled = (lex["hint"] as? Bool) ?? true
        }
        if let pg = o["pangguai"] as? [String: Any], let phone = pg["phone"] as? String,
           let arr = pg["favorites"] as? [[String: Any]] {
            let favs = arr.map { f in
                PgFavorite(key: f["key"] as? String ?? "", value: f["value"] as? String ?? "",
                           machineUrl: f["machineUrl"] as? String ?? "", goodsId: f["goodsId"] as? String ?? "",
                           name: f["name"] as? String ?? "")
            }
            PangguaiStore.saveFavorites(phone, favs)
        }
        if let hx = o["huixin"] as? [String: Any], let sno = hx["sno"] as? String, !sno.isEmpty {
            if let r = hx["room"] as? [String: Any] {
                HuiXinStore.saveRoom(HxRoom(feeitemid: r["feeitemid"] as? String ?? "221",
                    campusId: r["campusId"] as? String ?? "", campusName: r["campusName"] as? String ?? "",
                    buildingId: r["buildingId"] as? String ?? "", buildingName: r["buildingName"] as? String ?? "",
                    roomId: r["roomId"] as? String ?? "", roomName: r["roomName"] as? String ?? "",
                    pricePerKwh: r["pricePerKwh"] as? Double ?? 0.55, sno: r["sno"] as? String ?? sno))
            }
            HuiXinStore.saveAlert(sno: sno, enabled: (hx["alertEnabled"] as? Bool) ?? false,
                                  threshold: (hx["alertThreshold"] as? Double) ?? 10.0)
            if let arr = hx["history"] as? [[String: Any]] {
                let list = arr.map { r in
                    HxReading(surplusKwh: (r["surplus"] as? Double) ?? 0,
                              totalKwh: r["total"] as? Double,
                              balanceRmb: (r["balance"] as? Double) ?? 0,
                              roomLabel: r["roomLabel"] as? String ?? "",
                              campusLabel: r["campus"] as? String ?? "",
                              buildingLabel: r["building"] as? String ?? "",
                              roomLabelRaw: r["roomRaw"] as? String ?? "",
                              timestamp: (r["ts"] as? Int) ?? 0)
                }
                HuiXinStore.replaceHistory(sno: sno, readings: list)
            }
        }
    }

    private func applyServiceAccountsPayload(_ payload: [String: Any]) {
        guard let o = payload["serviceAccounts"] as? [String: Any] else { return }
        if let lex = o["lexiaotong"] as? [String: Any], let token = lex["token"] as? String, !token.isEmpty {
            LexiaotongPrefs.saveAccount(token: token, phone: lex["phone"] as? String ?? "",
                                        schoolId: lex["schoolId"] as? String ?? "",
                                        investorId: lex["investorId"] as? String ?? "",
                                        walletKey: lex["walletKey"] as? String ?? "")
        }
        if let pg = o["pangguai"] as? [String: Any], let token = pg["token"] as? String, !token.isEmpty,
           let phone = pg["phone"] as? String, !phone.isEmpty {
            _ = PangguaiStore.saveSession(PgSession(token: token, phone: phone))
        }
        if let hx = o["huixin"] as? [String: Any], let token = hx["accessToken"] as? String, !token.isEmpty,
           let sno = hx["sno"] as? String, !sno.isEmpty {
            _ = HuiXinStore.saveSession(HxSession(accessToken: token, tokenType: hx["tokenType"] as? String ?? "bearer",
                refreshToken: hx["refreshToken"] as? String ?? "", sno: sno, name: hx["name"] as? String ?? "",
                expiresAt: hx["expiresAt"] as? Int ?? 0, username: hx["username"] as? String ?? ""))
        }
        if let sw = o["sportWorld"] as? [String: Any], let token = sw["token"] as? String, !token.isEmpty {
            _ = SportWorldStore.saveSession(SwSession(uid: sw["uid"] as? Int ?? 0, token: token,
                unid: sw["unid"] as? String ?? "0", name: sw["name"] as? String ?? "",
                weight: sw["weight"] as? Double ?? 68.0, username: sw["username"] as? String ?? "",
                deviceId: sw["deviceId"] as? String ?? "", installTime: sw["installTime"] as? Int ?? 0,
                platform: sw["platform"] as? String ?? "ios"))
        }
        if let lib = o["library"] as? [String: Any], let token = lib["token"] as? String, !token.isEmpty {
            _ = LibraryStore.saveSession(LibSession(token: token, cookie: lib["cookie"] as? String ?? "",
                accNo: lib["accNo"] as? String ?? "", name: lib["name"] as? String ?? "",
                logonName: lib["logonName"] as? String ?? ""))
        }
    }

    private func applyQizhiFavorites(_ payload: [String: Any], overwrite: Bool) {
        guard let arr = payload["qizhiFavorites"] as? [[String: Any]], let s = QizhiAPI.savedSession() else { return }
        if overwrite { QizhiStore.replaceFavorites(s, arr) } else { QizhiStore.mergeFavorites(s, arr) }
    }
}

enum BackupSheet: Identifiable {
    case parts
    case exportPassword
    case importPassword
    case preview

    var id: String {
        switch self {
        case .parts: return "parts"
        case .exportPassword: return "exportPassword"
        case .importPassword: return "importPassword"
        case .preview: return "preview"
        }
    }
}

private let backupParts: [(String, String, String)] = [
    ("schedule", "课表与学期", "全部学期、课程、开学日期与当前学期"),
    ("settings", "设置与首页", "主题、提醒、常用服务、必备指南展示，以及乐校通/胖乖收藏/慧新电量等本地设置"),
    ("qizhi", "趣智校园", "常用设备收藏"),
    ("pickup", "快递取件数据", "待取件码、备注、已取记录与保留天数（不含平台登录凭证）"),
    ("xuexitong", "学习通数据", "学习通通知/作业缓存、已读与归档记录（不含登录 Cookie）"),
    ("zhiyuanhui", "志愿汇", "志愿汇登录会话"),
    ("dormpower", "宿舍电量查询", "房间绑定、当前电量、历史曲线、定时查询与低电预警设置"),
    ("jwxtsync", "课表定期更新", "自动更新开关、间隔与上次更新记录"),
    ("credentials", "账号与登录信息", "趣智、乐校通、胖乖、慧新、运动世界、图书馆、教务等登录会话，网页 Cookie 与快递平台账号凭证。极敏感，默认不勾选")
]

private let backupSettingKeys = [
    "enabled", "strong", "start", "end", "minutes", "endMinutes", "sound", "weekend", "theme",
    "haptic", "full", "showOtherWeeks", "commonServices", "homeGuides", "summary", "summaryTime"
]

private func partsSummary(_ parts: Set<String>) -> String {
    backupParts.filter { parts.contains($0.0) }.map { $0.1 }.joined(separator: "、")
}

private func serviceSettingsPayload() -> [String: Any] {
    var out: [String: Any] = [:]
    out["lexiaotong"] = ["channel": LexiaotongPrefs.channel, "hint": LexiaotongPrefs.hintEnabled, "mode": "builtin"]
    if let pg = PangguaiStore.loadSession() {
        var favs: [[String: Any]] = []
        for f in PangguaiStore.favorites(pg.phone) {
            favs.append(["key": f.key, "value": f.value, "machineUrl": f.machineUrl, "goodsId": f.goodsId, "name": f.name])
        }
        out["pangguai"] = ["phone": pg.phone, "favorites": favs]
    }
    if let hx = HuiXinStore.loadSession() {
        var h: [String: Any] = ["sno": hx.sno, "alertEnabled": HuiXinStore.alertEnabled(sno: hx.sno),
                                "alertThreshold": HuiXinStore.alertThreshold(sno: hx.sno)]
        if let r = HuiXinStore.loadRoom(sno: hx.sno) {
            h["room"] = ["feeitemid": r.feeitemid, "campusId": r.campusId, "campusName": r.campusName,
                         "buildingId": r.buildingId, "buildingName": r.buildingName,
                         "roomId": r.roomId, "roomName": r.roomName,
                         "pricePerKwh": r.pricePerKwh, "sno": r.sno]
        }
        h["history"] = HuiXinStore.history(sno: hx.sno).map { r -> [String: Any] in
            ["surplus": r.surplusKwh, "total": r.totalKwh as Any? ?? NSNull(), "balance": r.balanceRmb,
             "roomLabel": r.roomLabel, "campus": r.campusLabel, "building": r.buildingLabel,
             "roomRaw": r.roomLabelRaw, "ts": r.timestamp]
        }
        out["huixin"] = h
    }
    return out
}

private func serviceAccountsPayload() -> [String: Any] {
    var out: [String: Any] = [:]
    let lex = ["token": LexiaotongPrefs.accountToken, "phone": LexiaotongPrefs.accountPhone,
               "schoolId": LexiaotongPrefs.schoolId, "investorId": LexiaotongPrefs.investorId,
               "walletKey": LexiaotongPrefs.walletKey]
    if !LexiaotongPrefs.accountToken.isEmpty || !LexiaotongPrefs.accountPhone.isEmpty {
        out["lexiaotong"] = lex
    }
    if let pg = PangguaiStore.loadSession() { out["pangguai"] = ["token": pg.token, "phone": pg.phone] }
    if let hx = HuiXinStore.loadSession() {
        out["huixin"] = ["accessToken": hx.accessToken, "tokenType": hx.tokenType, "refreshToken": hx.refreshToken,
                         "sno": hx.sno, "name": hx.name, "expiresAt": hx.expiresAt, "username": hx.username]
    }
    if let sw = SportWorldStore.loadSession() {
        out["sportWorld"] = ["uid": sw.uid, "token": sw.token, "unid": sw.unid, "name": sw.name,
                             "weight": sw.weight, "username": sw.username, "deviceId": sw.deviceId,
                             "installTime": sw.installTime, "platform": sw.platform]
    }
    if let lib = LibraryStore.loadSession() {
        out["library"] = ["token": lib.token, "cookie": lib.cookie, "accNo": lib.accNo,
                          "name": lib.name, "logonName": lib.logonName]
    }
    return out
}

private func buildBackupPayload(_ plan: Plan, parts: Set<String>, webCookies: [[String: Any]] = []) -> [String: Any] {
    var payload: [String: Any] = [:]
    let planObj = (try? JSONSerialization.jsonObject(with: Data(Plan.export(plan).utf8))) as? [String: Any] ?? [:]
    if parts.contains("schedule") {
        payload["terms"] = planObj["terms"] ?? []
        payload["activeTerm"] = planObj["activeTerm"] ?? ""
    }
    if parts.contains("settings") {
        var settings: [String: Any] = [:]
        for k in backupSettingKeys { if let v = planObj[k] { settings[k] = v } }
        payload["settings"] = settings
        payload["serviceSettings"] = serviceSettingsPayload()
    }
    if parts.contains("qizhi") {
        let favs = QizhiAPI.savedSession().map { QizhiStore.favorites($0) } ?? []
        payload["qizhiFavorites"] = favs
    }
    if parts.contains("pickup") {
        let items = PickupStoreIOS.load()
        payload["pickupItems"] = items.map { ["id": $0.id, "platform": $0.platform, "station": $0.station, "code": $0.code, "time": $0.time, "picked": $0.picked, "pickedAt": $0.pickedAt] as [String: Any] }
        payload["pickupRetentionDays"] = PickupStoreIOS.retentionDays()
    }
    if parts.contains("xuexitong") {
        payload["xuexitongData"] = XtStoreIOS.shared.exportBackup()
    }
    if parts.contains("zhiyuanhui") {
        if let s = ZhiyuanhuiAPI.savedSession() {
            payload["zhiyuanhuiSession"] = ["authorization": s.authorization, "userId": s.userId, "platformId": s.platformId, "username": s.username]
        }
    }
    if parts.contains("dormpower") {
        payload["dormpowerData"] = DormPowerStoreIOS.exportBackup()
    }
    if parts.contains("jwxtsync") {
        payload["jwxtSyncData"] = JwxtSyncIOS.exportBackup()
    }
    if parts.contains("credentials") {
        if let s = QizhiAPI.savedSession() {
            payload["qizhiSession"] = [
                "telephone": s.telephone, "loginCode": s.loginCode, "userId": s.userId,
                "accountId": s.accountId, "projectId": s.projectId, "userName": s.userName
            ]
        }
        payload["webCookies"] = webCookies
        payload["pickupAccounts"] = PickupPlatformsIOS.shared.exportAccounts()
        payload["xuexitongCookies"] = XtStoreIOS.shared.cookies
        payload["serviceAccounts"] = serviceAccountsPayload()
    }
    return payload
}

private func backupPayloadSummary(_ payload: [String: Any]) -> (Int, Int) {
    guard let arr = payload["terms"] as? [[String: Any]] else { return (0, 0) }
    var lessons = 0
    for t in arr { lessons += (t["lessons"] as? [[String: Any]])?.count ?? 0 }
    return (arr.count, lessons)
}

private func applyXuexitongPayload(_ payload: [String: Any], overwrite: Bool) {
    guard let data = payload["xuexitongData"] as? [String: Any] else { return }
    XtStoreIOS.shared.importBackup(data, overwrite: overwrite)
}

private func applyZhiyuanhuiPayload(_ payload: [String: Any]) {
    guard let o = payload["zhiyuanhuiSession"] as? [String: Any],
          let auth = o["authorization"] as? String, !auth.isEmpty,
          let uid = o["userId"] as? String, !uid.isEmpty else { return }
    _ = ZhiyuanhuiAPI.saveSession(ZyhSession(authorization: auth, userId: uid,
                                             platformId: (o["platformId"] as? String) ?? "3",
                                             username: (o["username"] as? String) ?? ""))
}

private func applyDormPowerPayload(_ payload: [String: Any], overwrite: Bool) {
    guard let data = payload["dormpowerData"] as? [String: Any] else { return }
    DormPowerStoreIOS.importBackup(data, overwrite: overwrite)
}

private func applyJwxtSyncPayload(_ payload: [String: Any]) {
    guard let data = payload["jwxtSyncData"] as? [String: Any] else { return }
    JwxtSyncIOS.importBackup(data)
}

private func applyPickupPayload(_ payload: [String: Any], overwrite: Bool) {
    guard let arr = payload["pickupItems"] as? [[String: Any]] else { return }
    let incoming: [PickupItemIOS] = arr.compactMap { o in
        guard let code = o["code"] as? String, !code.isEmpty else { return nil }
        // Android 的 time / pickedAt 是毫秒，iOS 是秒；大于 1e10 视为毫秒。
        func sec(_ v: Double) -> Double { v > 10_000_000_000 ? v / 1000 : v }
        let pickedAt = sec((o["pickedAt"] as? NSNumber)?.doubleValue ?? 0)
        let time = sec((o["time"] as? NSNumber)?.doubleValue ?? Date().timeIntervalSince1970)
        return PickupItemIOS(id: (o["id"] as? String) ?? UUID().uuidString, platform: (o["platform"] as? String) ?? "备份", station: (o["station"] as? String) ?? "", code: code, picked: (o["picked"] as? Bool) ?? false, pickedAt: pickedAt, time: time)
    }
    if overwrite { PickupStoreIOS.save(incoming); return }
    var list = PickupStoreIOS.load()
    for item in incoming where !list.contains(where: { $0.code == item.code && $0.station == item.station }) { list.append(item) }
    PickupStoreIOS.save(list)
    if let d = payload["pickupRetentionDays"] as? Int { PickupStoreIOS.setRetentionDays(d) }
}

private func applyOverwritePayload(_ local: Plan, payload: [String: Any]) -> Plan {
    var planObj = (try? JSONSerialization.jsonObject(with: Data(Plan.export(local).utf8))) as? [String: Any] ?? [:]
    if let terms = payload["terms"] { planObj["terms"] = terms }
    if let active = payload["activeTerm"] { planObj["activeTerm"] = active }
    if let settings = payload["settings"] as? [String: Any] {
        for k in backupSettingKeys { if let v = settings[k] { planObj[k] = v } }
    } else {
        for k in backupSettingKeys { if let v = payload[k] { planObj[k] = v } }
    }
    guard let data = try? JSONSerialization.data(withJSONObject: planObj),
          let parsed = try? Plan.decodeJSON(data), !parsed.terms.isEmpty else { return local }
    return parsed
}

private func applyMergePayload(_ local: Plan, payload: [String: Any]) -> Plan {
    var planObj = (try? JSONSerialization.jsonObject(with: Data(Plan.export(local).utf8))) as? [String: Any] ?? [:]
    if let backupTerms = payload["terms"] as? [[String: Any]] {
        let backupTitles = backupTerms.compactMap { $0["title"] as? String }
        let localTerms = (planObj["terms"] as? [[String: Any]]) ?? []
        let kept = localTerms.filter { t in
            guard let title = t["title"] as? String else { return true }
            return !backupTitles.contains(title)
        }
        let merged = kept + backupTerms
        planObj["terms"] = merged
        let titles = merged.compactMap { $0["title"] as? String }
        let localActive = planObj["activeTerm"] as? String ?? ""
        let backupActive = payload["activeTerm"] as? String ?? ""
        if titles.contains(localActive) { planObj["activeTerm"] = localActive }
        else if titles.contains(backupActive) { planObj["activeTerm"] = backupActive }
        else { planObj["activeTerm"] = titles.first ?? "" }
    }
    guard let data = try? JSONSerialization.data(withJSONObject: planObj),
          let parsed = try? Plan.decodeJSON(data), !parsed.terms.isEmpty else { return local }
    return parsed
}
