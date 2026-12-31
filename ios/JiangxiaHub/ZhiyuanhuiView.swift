import SwiftUI
import Foundation
import CoreLocation
import EventKit

private let zyhTimeFormatter: DateFormatter = {
    let f = DateFormatter()
    f.locale = Locale(identifier: "zh_CN")
    f.dateFormat = "yyyy-MM-dd HH:mm"
    return f
}()
private let zyhDayFormatter: DateFormatter = {
    let f = DateFormatter()
    f.locale = Locale(identifier: "zh_CN")
    f.dateFormat = "MM-dd HH:mm"
    return f
}()
private let zyhMonthFormatter: DateFormatter = {
    let f = DateFormatter()
    f.locale = Locale(identifier: "zh_CN")
    f.dateFormat = "yyyy-MM"
    return f
}()
private func zyhFormatTime(_ ms: Double?) -> String {
    guard let ms = ms else { return "时间未知" }
    return zyhTimeFormatter.string(from: Date(timeIntervalSince1970: ms / 1000))
}
private func zyhFormatDay(_ ms: Double?) -> String {
    guard let ms = ms else { return "日期未知" }
    return zyhDayFormatter.string(from: Date(timeIntervalSince1970: ms / 1000))
}
private func zyhMonthKey(_ ms: Double) -> String {
    zyhMonthFormatter.string(from: Date(timeIntervalSince1970: ms / 1000))
}

final class ZyhLocationManager: NSObject, ObservableObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    @Published var location: CLLocation?
    @Published var status: String = "尚未获取当前位置"
    var onUpdate: ((CLLocation) -> Void)?

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
    }

    func request() {
        switch manager.authorizationStatus {
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            status = "正在获取当前位置…"
            manager.requestLocation()
        default:
            status = "需要定位权限才能签到和查看附近活动"
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let s = manager.authorizationStatus
        if s == .authorizedWhenInUse || s == .authorizedAlways {
            status = "正在获取当前位置…"
            manager.requestLocation()
        } else if s == .denied || s == .restricted {
            status = "需要定位权限才能签到和查看附近活动"
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last else { return }
        location = loc
        status = String(format: "已定位：%.5f, %.5f", loc.coordinate.latitude, loc.coordinate.longitude)
        onUpdate?(loc)
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        status = "未能获取当前位置，请开启系统定位后重试"
    }
}

enum ZyhCalendar {
    static func add(title: String, start: Double?, end: Double?, location: String, notes: String, completion: @escaping (String) -> Void) {
        guard let start = start else { completion("该活动没有开始时间，暂时不能写入日历"); return }
        let store = EKEventStore()
        let save: () -> Void = {
            let startDate = Date(timeIntervalSince1970: start / 1000)
            let endDate = Date(timeIntervalSince1970: (end ?? (start + 2 * 3600 * 1000)) / 1000)
            let event = EKEvent(eventStore: store)
            event.title = title
            event.startDate = startDate
            event.endDate = endDate
            event.location = location
            event.notes = notes
            event.calendar = store.defaultCalendarForNewEvents
            event.addAlarm(EKAlarm(relativeOffset: -600))
            do {
                try store.save(event, span: .thisEvent)
                DispatchQueue.main.async { completion("已写入系统日历并设置提前 10 分钟提醒") }
            } catch {
                DispatchQueue.main.async { completion("写入日历失败：\(error.localizedDescription)") }
            }
        }
        let finish: (Bool, Error?) -> Void = { granted, error in
            if granted {
                DispatchQueue.main.async { save() }
            } else {
                DispatchQueue.main.async { completion(error.map { "写入日历失败：\($0.localizedDescription)" } ?? "未授予日历权限") }
            }
        }
        if #available(iOS 17.0, *) {
            store.requestWriteOnlyAccessToEvents(completion: finish)
        } else {
            store.requestAccess(to: .event, completion: finish)
        }
    }
}

struct ZhiyuanhuiView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var mode
    @StateObject private var locator = ZyhLocationManager()

    @State private var session: ZyhSession? = ZhiyuanhuiAPI.savedSession()
    @State private var preview = false
    @State private var tab = 0
    @State private var account = ""
    @State private var password = ""
    @State private var busy = false
    @State private var status = ""
    @State private var profile: ZyhProfile?
    @State private var signState: ZyhSignState?
    @State private var signActivity: ZyhSignActivity?
    @State private var nearby: [ZyhActivity] = []
    @State private var signups: [ZyhActivity] = []
    @State private var records: [ZyhRecord] = []
    @State private var code = ""
    @State private var location: CLLocation?
    @State private var loadedOnce = false

    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }
    private var previewProfile: ZyhProfile {
        ZyhProfile(name: "湖理学子", nickname: "预览账号", mobile: "138****0000", region: "湖北 黄石",
                   hoursTotal: 12.5, hoursSystem: 8.0, hoursHistory: 4.5, training: 0, points: 120, ranking: "1000+")
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button("‹ 返回") { mode.wrappedValue.dismiss() }.foregroundColor(palette.accent)
                    Text("志愿汇").font(.system(size: 19, weight: .bold)).foregroundColor(palette.fg)
                    Spacer()
                    if session != nil && !preview {
                        Button("刷新") { reloadAll() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
                    }
                }
                if !status.isEmpty {
                    Text(status).font(.system(size: 12)).foregroundColor(palette.accent).fixedSize(horizontal: false, vertical: true)
                }
                if session == nil && !preview {
                    loginCard
                } else {
                    if preview {
                        HStack {
                            Text("预览模式 · 示例数据").font(.system(size: 12)).foregroundColor(palette.accent)
                            Spacer()
                            Button("退出预览") { exitPreview() }.font(.system(size: 12)).foregroundColor(palette.accent)
                        }
                    }
                    Picker("", selection: $tab) {
                        Text("活动").tag(0)
                        Text("打卡").tag(1)
                        Text("工时").tag(2)
                        Text("我的").tag(3)
                    }
                    .pickerStyle(SegmentedPickerStyle())
                    if tab == 0 { activityTab } else if tab == 1 { signTab } else if tab == 2 { hoursTab } else { meTab }
                }
                Spacer(minLength: 20)
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 24)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("志愿汇")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            account = session?.username ?? account
            if code.isEmpty, let s = session { code = ZhiyuanhuiAPI.savedSignCode(userId: s.userId) }
            locator.onUpdate = { loc in afterLocation(loc) }
            if session != nil && !loadedOnce { reloadAll() }
        }
    }

    // MARK: - 登录

    private var loginCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("志愿汇登录").font(.system(size: 20, weight: .bold)).foregroundColor(palette.fg)
            Text("使用手机号 / 身份证号 / 登录名登录。账号密码只在本机直接请求志愿汇官方接口，不经过第三方服务器。")
                .font(.system(size: 12)).foregroundColor(palette.secondary)
            TextField("账号", text: $account)
                .textFieldStyle(RoundedBorderTextFieldStyle())
                .disabled(busy)
                .autocapitalization(.none)
                .disableAutocorrection(true)
            SecureField("密码", text: $password)
                .textFieldStyle(RoundedBorderTextFieldStyle())
                .disabled(busy)
            Button(busy ? "正在登录…" : "登录志愿汇") { doLogin() }
                .font(.system(size: 15, weight: .medium))
                .foregroundColor(palette.accent)
                .disabled(busy || account.isEmpty || password.isEmpty)
            Button("免登录预览") { enterPreview() }
                .font(.system(size: 14))
                .foregroundColor(palette.accent)
                .disabled(busy)
            Text("会话令牌经 iOS Keychain 加密保存；退出登录会清除本机会话。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
        }
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(20)
    }

    // MARK: - 活动

    private var activityTab: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top) {
                Text("当前位置：\(locator.status)").font(.system(size: 12)).foregroundColor(palette.secondary)
                Spacer()
                Button(location == nil ? "获取当前位置" : "重新定位") { locator.request() }
                    .font(.system(size: 12)).foregroundColor(palette.accent).disabled(busy || preview)
            }
            sectionBox("当前签到状态") {
                if let st = signState {
                    Text(st.operation == "sign_out" ? "已签到，待签退\(signActivity.map { "：\($0.title)" } ?? "")" : "当前可以签到\(signActivity.map { "：\($0.title)" } ?? "")")
                        .font(.system(size: 13)).foregroundColor(palette.fg)
                    if !st.signTime.isEmpty { Text("签到时间：\(st.signTime)").font(.system(size: 12)).foregroundColor(palette.secondary) }
                    if let d = signActivity, d.startMillis != nil {
                        Button("加入系统日历") { addSignCalendar() }.font(.system(size: 12)).foregroundColor(palette.accent)
                    }
                    if st.operation == "sign_out" {
                        Button("立即签退") { fillSignCodeAndGo() }.font(.system(size: 12)).foregroundColor(palette.accent)
                    }
                } else {
                    Text("当前没有可签到或签退的活动").font(.system(size: 13)).foregroundColor(palette.secondary)
                }
            }
            sectionBox("已报名活动（\(signups.count)）") {
                if signups.isEmpty {
                    Text("暂无已报名活动").font(.system(size: 13)).foregroundColor(palette.secondary)
                } else {
                    ForEach(signups) { a in
                        let active = signState?.operation == "sign_out" && (a.id == signActivity?.id || a.title == signActivity?.title)
                        activityCard(a, showSignOut: active)
                    }
                }
            }
            sectionBox("附近活动（\(nearby.count)）") {
                if nearby.isEmpty {
                    Text("获取当前位置后显示附近志愿活动").font(.system(size: 13)).foregroundColor(palette.secondary)
                } else {
                    ForEach(nearby) { a in
                        let active = signState?.operation == "sign_out" && (a.id == signActivity?.id || a.title == signActivity?.title)
                        activityCard(a, showSignOut: active)
                    }
                }
            }
            sectionBox("历史记录（\(records.count)）") {
                if records.isEmpty {
                    Text("暂无历史记录").font(.system(size: 13)).foregroundColor(palette.secondary)
                } else {
                    ForEach(Array(records.prefix(20))) { r in recordCard(r) }
                }
            }
        }
    }

    // MARK: - 打卡

    private var signTab: some View {
        VStack(alignment: .leading, spacing: 10) {
            if preview {
                Text("预览模式不可签到；登录后可输入活动编码并校验定位。")
                    .font(.system(size: 13)).foregroundColor(palette.accent)
            }
            sectionBox("活动编码签到 / 签退") {
                Text(signState?.operation == "sign_out" ? "当前活动已签到，下一步为签退" : "当前没有进行中的签到，下一步为签到")
                    .font(.system(size: 13)).foregroundColor(palette.fg)
                TextField("6位活动编码", text: Binding(get: { code }, set: { v in
                    let nv = String(v.filter { $0.isLetter || $0.isNumber }.uppercased().prefix(6))
                    code = nv
                    if let s = session, !preview, signState?.operation == "sign_out" { ZhiyuanhuiAPI.saveSignCode(userId: s.userId, code: nv) }
                }))
                    .textFieldStyle(RoundedBorderTextFieldStyle())
                    .autocapitalization(.allCharacters)
                    .disableAutocorrection(true)
                    .disabled(busy || preview)
                HStack(alignment: .top) {
                    Text("定位：\(locator.status)").font(.system(size: 12)).foregroundColor(palette.secondary)
                    Spacer()
                    Button("获取当前位置") { locator.request() }.font(.system(size: 12)).foregroundColor(palette.accent).disabled(busy || preview)
                }
                Button(signState?.operation == "sign_out" ? "签退" : "签到") { performSign() }
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(palette.accent)
                    .disabled(busy || preview || code.count != 6)
                if let d = signActivity {
                    if d.faceRequired { Text("该活动要求人脸核验，请使用志愿汇官方 App 完成。").font(.system(size: 12)).foregroundColor(.red) }
                    Text("当前活动：\(d.title)").font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                    if let loc = location, !d.positions.isEmpty {
                        let bd = ZhiyuanhuiAPI.wgs84ToBd09(lat: loc.coordinate.latitude, lng: loc.coordinate.longitude)
                        if let p = d.positions.min(by: { ZhiyuanhuiAPI.distanceMeters(lat1: bd.0, lng1: bd.1, lat2: $0.lat, lng2: $0.lng) < ZhiyuanhuiAPI.distanceMeters(lat1: bd.0, lng1: bd.1, lat2: $1.lat, lng2: $1.lng) }) {
                            let dist = ZhiyuanhuiAPI.distanceMeters(lat1: bd.0, lng1: bd.1, lat2: p.lat, lng2: p.lng)
                            Text("最近签到点：\(p.address) · 距你约 \(Int(dist)) 米（允许 \(Int(p.radius)) 米）")
                                .font(.system(size: 12)).foregroundColor(palette.secondary)
                        }
                    } else if let p = d.positions.first {
                        Text("签到点：\(p.address) · 获取当前位置后可查看距离").font(.system(size: 12)).foregroundColor(palette.secondary)
                    }
                }
                Text("签到/签退要求活动处于可操作时间、手机在围栏范围内；人脸活动请回官方 App。")
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
            }
        }
    }

    // MARK: - 工时

    private var hoursTab: some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionBox("工时与积分") {
                if let prof = profile {
                    HStack(spacing: 8) {
                        metricBox("累计工时", String(format: "%.1f", prof.hoursTotal))
                        metricBox("信用时数", String(format: "%.1f", prof.hoursSystem))
                        metricBox("荣誉时数", String(format: "%.1f", prof.hoursHistory))
                    }
                    HStack(spacing: 8) {
                        metricBox("培训时长", String(format: "%.1f", prof.training))
                        metricBox("公益益币", String(format: "%.0f", prof.points))
                        metricBox("个人排名", prof.ranking.isEmpty ? "-" : prof.ranking)
                    }
                } else {
                    Text("登录后读取").font(.system(size: 13)).foregroundColor(palette.secondary)
                }
            }
            sectionBox("按月汇总") {
                let months = Dictionary(grouping: records.filter { $0.dateMillis != nil }) { zyhMonthKey($0.dateMillis!) }
                if months.isEmpty {
                    Text("暂无按月工时记录").font(.system(size: 13)).foregroundColor(palette.secondary)
                } else {
                    ForEach(months.keys.sorted(by: >), id: \.self) { m in
                        let list = months[m] ?? []
                        HStack {
                            Text(m).font(.system(size: 13)).foregroundColor(palette.fg)
                            Spacer()
                            Text(String(format: "%.1f 小时 · %d 条", list.reduce(0) { $0 + $1.hours }, list.count))
                                .font(.system(size: 12)).foregroundColor(palette.secondary)
                        }
                    }
                }
            }
            sectionBox("工时记录") {
                if records.isEmpty {
                    Text("暂无工时记录（累计工时以上方资料为准）").font(.system(size: 13)).foregroundColor(palette.secondary)
                } else {
                    ForEach(Array(records.prefix(30))) { r in recordCard(r) }
                }
            }
        }
    }

    private var meTab: some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionBox("我的志愿汇") {
                if let prof = profile {
                    Text(prof.name.isEmpty ? "志愿汇用户" : prof.name).font(.system(size: 17, weight: .bold)).foregroundColor(palette.fg)
                    if !prof.nickname.isEmpty { Text("昵称：\(prof.nickname)").font(.system(size: 13)).foregroundColor(palette.fg) }
                    if !prof.mobile.isEmpty { Text("手机：\(prof.mobile)").font(.system(size: 13)).foregroundColor(palette.fg) }
                    if !prof.region.isEmpty { Text("地区：\(prof.region)").font(.system(size: 13)).foregroundColor(palette.fg) }
                    Text("累计工时 \(String(format: "%.1f", prof.hoursTotal)) 小时 · 益币 \(String(format: "%.0f", prof.points))")
                        .font(.system(size: 12)).foregroundColor(palette.secondary)
                } else {
                    Text("登录后读取个人资料").font(.system(size: 13)).foregroundColor(palette.secondary)
                }
                if !preview {
                    Button("退出登录") { logout() }.font(.system(size: 14)).foregroundColor(.red).disabled(busy)
                }
            }
            sectionBox("说明") {
                Text("本页账号直接连接志愿汇官方接口，不经过第三方服务器；登录会顶掉官方 App 当前会话。人脸核验活动请使用官方 App。")
                    .font(.system(size: 12)).foregroundColor(palette.secondary)
            }
        }
    }

    // MARK: - 组件

    @ViewBuilder
    private func sectionBox<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
            content()
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(18)
    }

    private func metricBox(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.system(size: 16, weight: .bold)).foregroundColor(Color(hex: 0x3355AA))
            Text(label).font(.system(size: 10)).foregroundColor(Color(hex: 0x667699))
        }
        .padding(9)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(hex: 0xEEF3FF))
        .cornerRadius(13)
    }

    private func activityCard(_ a: ZyhActivity, showSignOut: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(a.title).font(.system(size: 14, weight: .medium)).foregroundColor(palette.fg)
                Spacer()
                Button("加入日历") { addCalendar(a) }.font(.system(size: 12)).foregroundColor(palette.accent)
                if showSignOut { Button("立即签退") { fillSignCodeAndGo() }.font(.system(size: 12)).foregroundColor(palette.accent) }
            }
            let meta = [a.dept, a.status, a.hours > 0 ? String(format: "%.1f 小时", a.hours) : ""].filter { !$0.isEmpty }.joined(separator: " · ")
            if !meta.isEmpty { Text(meta).font(.system(size: 12)).foregroundColor(palette.secondary) }
            Text("\(zyhFormatTime(a.startMillis)) 至 \(zyhFormatTime(a.endMillis))").font(.system(size: 12)).foregroundColor(palette.secondary)
            if !a.address.isEmpty { Text(a.address).font(.system(size: 12)).foregroundColor(palette.secondary) }
        }
        .padding(.vertical, 3)
    }

    private func recordCard(_ r: ZyhRecord) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(r.title).font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                Text([r.dept, zyhFormatDay(r.dateMillis)].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.system(size: 11)).foregroundColor(palette.secondary)
            }
            Spacer()
            Text(String(format: "%.1f 小时", r.hours)).font(.system(size: 12)).foregroundColor(palette.accent)
        }
        .padding(.vertical, 3)
    }

    // MARK: - 数据

    private func clearUserData() {
        profile = nil; signState = nil; signActivity = nil
        nearby = []; signups = []; records = []; code = ""; loadedOnce = false
    }

    private func handleError(_ error: Error, prefix: String = "操作失败") {
        if let e = error as? ZyhApiError, e.sessionExpired {
            ZhiyuanhuiAPI.clearSession(); session = nil; clearUserData(); preview = false
            status = "登录已失效，请重新登录"
        } else {
            status = "\(prefix)：\(error.localizedDescription)"
        }
    }

    private func loadProfileWithRetry(_ s: ZyhSession) throws -> ZyhProfile {
        var lastError: Error?
        for attempt in 0..<3 {
            do { return try ZhiyuanhuiAPI.profile(s) }
            catch {
                if let e = error as? ZyhApiError, e.sessionExpired { throw error }
                lastError = error
                if attempt < 2 { Thread.sleep(forTimeInterval: 0.45 * Double(attempt + 1)) }
            }
        }
        throw lastError ?? ZyhApiError(message: "加载失败", sessionExpired: false)
    }

    private func reloadAll(showMessage: Bool = true) {
        guard let s = session, !preview else { return }
        busy = true
        if showMessage { status = "正在读取志愿汇数据…" }
        let locSnapshot = location
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let prof = try self.loadProfileWithRetry(s)
                let st = try? ZhiyuanhuiAPI.signState(s)
                var detail: ZyhSignActivity?
                if let st = st, st.operation == "sign_out", !st.cardActivityId.isEmpty {
                    detail = try? ZhiyuanhuiAPI.signDetail(s, operation: st.operation, cardActivityId: st.cardActivityId, code: "", latBd: 0, lngBd: 0)
                }
                let rec = (try? ZhiyuanhuiAPI.myRecords(s)) ?? []
                let su = (try? ZhiyuanhuiAPI.mySignups(s, latBd: nil, lngBd: nil)) ?? []
                var near: [ZyhActivity] = []
                if let loc = locSnapshot {
                    let bd = ZhiyuanhuiAPI.wgs84ToBd09(lat: loc.coordinate.latitude, lng: loc.coordinate.longitude)
                    near = (try? ZhiyuanhuiAPI.nearbyActivities(s, latBd: bd.0, lngBd: bd.1)) ?? []
                }
                DispatchQueue.main.async {
                    self.profile = prof; self.signState = st; self.signActivity = detail
                    self.records = rec; self.signups = su
                    if !near.isEmpty { self.nearby = near }
                    self.loadedOnce = true; self.busy = false
                    if showMessage { self.status = "" }
                }
            } catch {
                DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "加载失败") }
            }
        }
    }

    private func doLogin() {
        let acc = account.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !acc.isEmpty, !password.isEmpty else { status = "请输入志愿汇账号和密码"; return }
        busy = true; status = "正在登录志愿汇…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let s = try ZhiyuanhuiAPI.login(account: acc, password: self.password)
                guard ZhiyuanhuiAPI.saveSession(s) else {
                    DispatchQueue.main.async { self.busy = false; self.status = "登录成功，但保存本机会话失败，请重试" }
                    return
                }
                DispatchQueue.main.async {
                    self.session = s; self.account = s.username; self.password = ""; self.preview = false
                    self.clearUserData(); self.code = ZhiyuanhuiAPI.savedSignCode(userId: s.userId)
                    self.busy = false; self.status = ""
                    self.reloadAll()
                }
            } catch {
                DispatchQueue.main.async { self.busy = false; self.status = "登录失败：\(error.localizedDescription)" }
            }
        }
    }

    private func enterPreview() {
        preview = true; session = nil; account = ""; password = ""; clearUserData()
        profile = previewProfile
        let now = Date().timeIntervalSince1970 * 1000
        nearby = [
            ZyhActivity(id: "p1", title: "校园清洁志愿服务", dept: "校团委", address: "图书馆广场", startMillis: now + 3600_000, endMillis: now + 3 * 3600_000, hours: 2, status: "可报名"),
            ZyhActivity(id: "p2", title: "图书馆整理志愿活动", dept: "校青协", address: "图书馆一楼", startMillis: now + 24 * 3600_000, endMillis: now + 26 * 3600_000, hours: 2, status: "可报名"),
            ZyhActivity(id: "p3", title: "社区公益宣传", dept: "青年志愿者协会", address: "桂花广场", startMillis: now + 48 * 3600_000, endMillis: now + 50 * 3600_000, hours: 2, status: "可报名")
        ]
        signups = [
            ZyhActivity(id: "s1", title: "校园文明引导", dept: "校青协", address: "校门广场", startMillis: now + 30 * 60_000, endMillis: now + 2 * 3600_000, hours: 1.5, status: "已报名"),
            ZyhActivity(id: "s2", title: "实验室安全宣传", dept: "学院青协", address: "教学楼A", startMillis: now + 24 * 3600_000, endMillis: now + 25 * 3600_000, hours: 1, status: "已报名")
        ]
        records = [
            ZyhRecord(id: "r1", title: "迎新志愿服务", dept: "校青协", hours: 4, dateMillis: now - 20 * 24 * 3600_000),
            ZyhRecord(id: "r2", title: "图书馆整理", dept: "校青协", hours: 2.5, dateMillis: now - 50 * 24 * 3600_000),
            ZyhRecord(id: "r3", title: "社区清洁", dept: "院青协", hours: 2, dateMillis: now - 80 * 24 * 3600_000)
        ]
        signState = nil; signActivity = nil
        status = "预览模式：下列为示例数据，登录后可查看真实志愿汇数据"
    }

    private func exitPreview() {
        preview = false; clearUserData(); profile = nil; status = ""
    }

    private func logout() {
        ZhiyuanhuiAPI.clearSession(); session = nil; preview = false; clearUserData(); profile = nil; status = "已退出登录"
    }

    private func afterLocation(_ loc: CLLocation) {
        location = loc
        guard let s = session, !preview else { return }
        let bd = ZhiyuanhuiAPI.wgs84ToBd09(lat: loc.coordinate.latitude, lng: loc.coordinate.longitude)
        DispatchQueue.global(qos: .userInitiated).async {
            let near = (try? ZhiyuanhuiAPI.nearbyActivities(s, latBd: bd.0, lngBd: bd.1)) ?? []
            DispatchQueue.main.async { if !near.isEmpty { self.nearby = near } }
        }
    }

    private func performSign() {
        if preview { status = "预览模式不可签到"; return }
        guard let s = session else { status = "请先登录志愿汇"; return }
        let clean = code.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        guard clean.count == 6, clean.allSatisfy({ $0.isLetter || $0.isNumber }) else { status = "请输入6位活动编码"; return }
        guard let loc = location else { status = "请先点击「获取当前位置」"; return }
        let operation = signState?.operation == "sign_out" ? "sign_out" : "sign_in"
        let card = signState?.cardActivityId ?? ""
        let bd = ZhiyuanhuiAPI.wgs84ToBd09(lat: loc.coordinate.latitude, lng: loc.coordinate.longitude)
        busy = true; status = "正在核验活动与位置…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let detail = try ZhiyuanhuiAPI.signDetail(s, operation: operation, cardActivityId: card,
                                                          code: operation == "sign_in" ? clean : "", latBd: bd.0, lngBd: bd.1)
                if detail.status != 2 {
                    DispatchQueue.main.async { self.busy = false; self.signActivity = detail; self.status = "当前不在可签到或签退时间" }
                    return
                }
                if detail.faceRequired {
                    DispatchQueue.main.async { self.busy = false; self.signActivity = detail; self.status = "该活动要求人脸核验，请使用志愿汇官方 App 完成" }
                    return
                }
                if detail.positions.isEmpty {
                    DispatchQueue.main.async { self.busy = false; self.signActivity = detail; self.status = "该活动未配置签到范围" }
                    return
                }
                var nearest = detail.positions[0]
                var nearestDist = ZhiyuanhuiAPI.distanceMeters(lat1: bd.0, lng1: bd.1, lat2: nearest.lat, lng2: nearest.lng)
                for p in detail.positions.dropFirst() {
                    let d = ZhiyuanhuiAPI.distanceMeters(lat1: bd.0, lng1: bd.1, lat2: p.lat, lng2: p.lng)
                    if d < nearestDist { nearest = p; nearestDist = d }
                }
                if nearestDist > nearest.radius {
                    DispatchQueue.main.async {
                        self.busy = false; self.signActivity = detail
                        self.status = "距\(nearest.address)约 \(Int(nearestDist)) 米，超出 \(Int(nearest.radius)) 米签到范围"
                    }
                    return
                }
                let msg = try ZhiyuanhuiAPI.submitSign(s, operation: operation, activityId: detail.id, code: clean, latBd: bd.0, lngBd: bd.1)
                DispatchQueue.main.async {
                    self.signActivity = detail
                    self.status = "\(detail.title)：\(msg)"
                    if operation == "sign_in" {
                        ZhiyuanhuiAPI.saveSignCode(userId: s.userId, code: clean)
                        self.code = clean
                    } else {
                        ZhiyuanhuiAPI.clearSignCode(userId: s.userId)
                        self.code = ""
                    }
                    self.busy = false
                    self.loadedOnce = false
                    self.reloadAll(showMessage: false)
                }
            } catch {
                DispatchQueue.main.async { self.busy = false; self.handleError(error, prefix: "签到失败") }
            }
        }
    }

    private func fillSignCodeAndGo() {
        guard let s = session else { status = "请先登录志愿汇"; return }
        let saved = ZhiyuanhuiAPI.savedSignCode(userId: s.userId)
        let value = saved.isEmpty ? code : saved
        if value.count != 6 {
            status = "未找到当前活动的6位编码，请在打卡页手动输入"; tab = 1; return
        }
        code = value; tab = 1; status = "已填入6位活动编码，请获取当前位置后签退"
    }

    private func addCalendar(_ a: ZyhActivity) {
        ZyhCalendar.add(title: a.title, start: a.startMillis, end: a.endMillis, location: a.address,
                        notes: [a.dept, a.status].filter { !$0.isEmpty }.joined(separator: " · ")) { msg in
            self.status = msg
        }
    }

    private func addSignCalendar() {
        guard let d = signActivity else { return }
        ZyhCalendar.add(title: d.title, start: d.startMillis, end: d.endMillis, location: d.address, notes: "志愿汇活动") { msg in
            self.status = msg
        }
    }
}
