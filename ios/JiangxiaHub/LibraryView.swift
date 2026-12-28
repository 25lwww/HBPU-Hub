import SwiftUI
import UIKit

private func libraryDateParam(_ d: Date) -> String {
    let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"; return f.string(from: d)
}
private func libraryDateKey(_ d: Date) -> String {
    let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyyMMdd"; return f.string(from: d)
}
private func defaultLibraryDate() -> Date {
    let cal = Calendar.current; let now = Date(); let today = cal.startOfDay(for: now)
    return cal.component(.hour, from: now) >= 22 ? (cal.date(byAdding: .day, value: 1, to: today) ?? today) : today
}

struct LibraryView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var mode

    @State private var session: LibSession? = LibraryStore.loadSession()
    @State private var rooms: [LibRoom] = []
    @State private var selectedRoomId: Int64 = 0
    @State private var date: Date = defaultLibraryDate()
    @State private var seats: [LibSeat] = []
    @State private var query = ""
    @State private var busy = false
    @State private var status = ""
    @State private var showLogin = false
    @State private var seatDialog: LibSeat?

    private var palette: HubPalette { HubPalette.resolve(theme: store.plan.theme, scheme: scheme) }
    private var today: Date { Calendar.current.startOfDay(for: Date()) }
    private var tomorrow: Date { Calendar.current.date(byAdding: .day, value: 1, to: today) ?? today }
    private var selectedRoom: LibRoom? { rooms.first { $0.id == selectedRoomId } }
    private var filteredSeats: [LibSeat] {
        query.trimmingCharacters(in: .whitespaces).isEmpty ? seats : seats.filter { $0.devName.localizedCaseInsensitiveContains(query) }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Button("‹ 返回") { mode.wrappedValue.dismiss() }.foregroundColor(palette.accent)
                Text("图书馆预约").font(.system(size: 19, weight: .bold)).foregroundColor(palette.fg)
                Spacer()
                if session != nil { Button("刷新") { loadSeats() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy) }
            }
            .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 6)
            if !status.isEmpty {
                Text(status).font(.system(size: 12)).foregroundColor(palette.accent).fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.bottom, 4)
            }
            if session == nil {
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("图书馆座位预约").font(.system(size: 20, weight: .bold)).foregroundColor(palette.fg)
                        Text("使用学校统一身份认证登录；预约成功后需在开始前 30 分钟至开始后 30 分钟内签到。")
                            .font(.system(size: 12)).foregroundColor(palette.secondary)
                        Button(busy ? "处理中…" : "统一身份认证登录") { showLogin = true }
                            .font(.system(size: 15, weight: .medium)).foregroundColor(palette.accent).disabled(busy)
                        Text("登录态（token 与 cookie）使用 Keychain 加密保存在本机，不保存账号密码。")
                            .font(.system(size: 11)).foregroundColor(palette.secondary)
                    }
                    .padding(.horizontal, 18).padding(.top, 8)
                }
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 8) {
                        accountCard
                        controlsCard
                        if seats.isEmpty {
                            Text(busy ? "正在加载…" : "该日期暂无可预约座位（可能尚未开放预约）")
                                .font(.system(size: 13)).foregroundColor(palette.secondary)
                                .padding(.vertical, 20).frame(maxWidth: .infinity)
                        }
                        ForEach(filteredSeats) { seat in
                            seatRow(seat)
                        }
                        VStack(alignment: .leading, spacing: 6) {
                            Button("打开官方预约页（签到/暂离/取消）") { openOfficial() }
                                .font(.system(size: 13)).foregroundColor(palette.accent)
                            Text("预约开放与取消时间以图书馆系统为准；通常可预约今明两天，22:30 后开放次日。")
                                .font(.system(size: 11)).foregroundColor(palette.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 6)
                    }
                    .padding(.horizontal, 16).padding(.bottom, 24)
                }
            }
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("图书馆预约").navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if session != nil { loadRooms() }
        }
        .onChange(of: selectedRoomId) { _ in if session != nil { loadSeats() } }
        .onChange(of: date) { _ in if session != nil { loadSeats() } }
        .sheet(isPresented: $showLogin) {
            LibraryLoginSheet(onLogin: { raw, cookie in handleLogin(raw, cookie) }, onClose: { showLogin = false })
        }
        .sheet(item: $seatDialog) { seat in
            LibrarySeatSheet(seat: seat, date: date, busy: busy, onDismiss: { seatDialog = nil },
                             onSubmit: { start, end in submitReservation(seat, start: start, end: end) })
        }
    }

    private var accountCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text((session?.name.isEmpty == false ? session!.name : "图书馆用户") + " · " + (session?.accNo ?? ""))
                        .font(.system(size: 13, weight: .medium)).foregroundColor(palette.fg)
                    if let l = session?.logonName, !l.isEmpty {
                        Text(l).font(.system(size: 11)).foregroundColor(palette.secondary)
                    }
                }
                Spacer()
                Button("退出") { logout() }.font(.system(size: 13)).foregroundColor(palette.accent).disabled(busy)
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(18)
    }
    private var controlsCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("自习室").font(.system(size: 12)).foregroundColor(palette.secondary)
                Picker("自习室", selection: $selectedRoomId) {
                    ForEach(rooms) { room in Text(room.path).tag(room.id) }
                }
                .pickerStyle(MenuPickerStyle()).disabled(busy)
            }
            HStack(spacing: 8) {
                Text("日期").font(.system(size: 12)).foregroundColor(palette.secondary)
                dateChip(today, "今天")
                dateChip(tomorrow, "明天")
            }
            TextField("搜索座位号", text: $query).textFieldStyle(RoundedBorderTextFieldStyle()).disabled(busy)
            Text("共 \(seats.count) 个座位；点座位选择时段并提交预约。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(18)
    }
    private func dateChip(_ d: Date, _ label: String) -> some View {
        let selected = Calendar.current.isDate(date, inSameDayAs: d)
        let f = DateFormatter(); f.locale = Locale(identifier: "zh_CN"); f.dateFormat = "M/d"
        return Button("\(label) \(f.string(from: d))") { date = d }
            .font(.system(size: 12, weight: selected ? .semibold : .regular))
            .foregroundColor(selected ? .white : palette.accent)
            .padding(.horizontal, 10).padding(.vertical, 6)
            .background(selected ? palette.accent : Color.clear).cornerRadius(8)
            .overlay(RoundedRectangle(cornerRadius: 8).stroke(palette.accent.opacity(0.5), lineWidth: 0.7))
            .disabled(busy)
    }
    private func seatRow(_ seat: LibSeat) -> some View {
        let blocked = (seat.devProp & 1) != 0
        let occupied = seat.occupied.filter { ($0.status & 128) == 0 }.count
        return Button { seatDialog = seat } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(seat.devName).font(.system(size: 14, weight: .medium)).foregroundColor(blocked ? .gray : palette.fg)
                    Text("\(seat.openStart)-\(seat.openEnd) · \(occupied > 0 ? "有 \(occupied) 段预约" : "暂无预约记录")")
                        .font(.system(size: 11)).foregroundColor(palette.secondary)
                }
                Spacer()
                Text(blocked ? "网页端不可预约" : "选择时段").font(.system(size: 12)).foregroundColor(blocked ? .gray : palette.accent)
            }
            .padding(12).frame(maxWidth: .infinity, alignment: .leading)
            .background(palette.surface).cornerRadius(14)
        }
        .buttonStyle(PlainButtonStyle())
        .disabled(busy || blocked)
    }

    private func loadRooms() {
        guard let s = session else { return }
        busy = true; status = "正在读取自习室…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let env = try LibraryAPI.seatMenu(s)
                let list = LibParser.parseRooms(env)
                DispatchQueue.main.async {
                    self.rooms = list
                    if list.isEmpty { self.selectedRoomId = 0; self.status = "没有可预约的自习室" }
                    else {
                        if !list.contains(where: { $0.id == self.selectedRoomId }) { self.selectedRoomId = list.first!.id }
                        if self.status.hasPrefix("正在读取") { self.status = "" }
                    }
                    self.busy = false
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, "读取自习室失败") } }
        }
    }
    private func loadSeats() {
        guard let s = session, selectedRoomId != 0 else { return }
        busy = true; status = "正在读取座位…"
        let roomId = selectedRoomId; let d = date
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let env = try LibraryAPI.area(s, roomId: roomId, date: libraryDateKey(d))
                let list = LibParser.parseSeats(env)
                DispatchQueue.main.async {
                    self.seats = list
                    self.status = list.isEmpty ? "该日期暂无可预约座位（可能尚未开放预约）" : ""
                    self.busy = false
                }
            } catch { DispatchQueue.main.async { self.seats = []; self.busy = false; self.handleError(error, "读取座位失败") } }
        }
    }
    private func handleLogin(_ raw: String, _ cookie: String) {
        showLogin = false
        busy = true; status = "正在完成登录…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let initial = LibParser.parseUserInfo(raw, cookie: cookie)
                let final: LibSession
                if initial == nil || initial!.token.isEmpty || initial!.accNo.isEmpty {
                    let env = try LibraryAPI.userInfo(cookie)
                    final = LibParser.parseUserInfoResponse(initial ?? LibSession(token: "", cookie: cookie, accNo: "", name: "", logonName: ""), env)
                } else { final = initial! }
                if final.token.isEmpty { throw LibException(message: "未获取到图书馆登录凭据，请重试", code: nil) }
                guard LibraryStore.saveSession(final) else { throw LibException(message: "保存本机会话失败", code: nil) }
                DispatchQueue.main.async {
                    self.session = final; self.rooms = []; self.seats = []; self.selectedRoomId = 0; self.status = "登录成功"; self.busy = false
                    self.loadRooms()
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, "登录失败") } }
        }
    }
    private func submitReservation(_ seat: LibSeat, start: String, end: String) {
        guard let s = session else { return }
        seatDialog = nil; busy = true; status = "正在提交预约…"
        let d = date
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let msg = try LibraryAPI.reserve(s, devId: seat.devId, date: libraryDateParam(d), start: start, end: end)
                DispatchQueue.main.async {
                    self.status = "\(msg)：\(seat.devName) \(start)-\(end)"; self.busy = false; self.loadSeats()
                }
            } catch { DispatchQueue.main.async { self.busy = false; self.handleError(error, "预约失败") } }
        }
    }
    private func handleError(_ error: Error, _ prefix: String) {
        if let e = error as? LibException, e.code == 300 {
            LibraryStore.clearSession(); session = nil; rooms = []; seats = []; selectedRoomId = 0; status = "登录已过期，请重新登录统一身份认证"
        } else { status = "\(prefix)：\(error.localizedDescription)" }
    }
    private func logout() {
        LibraryStore.clearSession(); session = nil; rooms = []; seats = []; selectedRoomId = 0; status = "已退出登录"
    }
    private func openOfficial() {
        if let url = URL(string: "http://zwyd.hbpu.edu.cn/#/ic/home") { UIApplication.shared.open(url) }
    }
}

private struct LibrarySeatSheet: View {
    let seat: LibSeat
    let date: Date
    let busy: Bool
    let onDismiss: () -> Void
    let onSubmit: (String, String) -> Void

    @State private var start = ""
    @State private var end = ""
    @State private var error = ""

    private var openStart: Int { LibTime.parseClock(seat.openStart) ?? 420 }
    private var openEnd: Int { LibTime.parseClock(seat.openEnd) ?? 1320 }
    private var minMin: Int { max(1, min(1440, seat.rule.minMinutes)) }
    private var maxMin: Int { max(minMin, seat.rule.maxMinutes) }
    private var interval: Int { max(1, min(1440, seat.rule.interval)) }
    private var isToday: Bool { Calendar.current.isDateInToday(date) }
    private var nowMin: Int { let c = Calendar.current.dateComponents([.hour, .minute], from: Date()); return (c.hour ?? 0) * 60 + (c.minute ?? 0) }
    private var startOptions: [Int] {
        guard openStart <= openEnd - minMin else { return [] }
        let all = Array(stride(from: openStart, through: openEnd - minMin, by: interval))
        return isToday ? all.filter { $0 > nowMin } : all
    }
    private var startMin: Int { LibTime.parseClock(start) ?? openStart }
    private var endOptions: [Int] {
        guard openStart + minMin <= openEnd else { return [] }
        return Array(stride(from: openStart + minMin, through: openEnd, by: interval)).filter { $0 > startMin }
    }
    private var occupiedToday: [LibOccupied] {
        let dayStart = Calendar.current.startOfDay(for: date)
        guard let dayEnd = Calendar.current.date(byAdding: .day, value: 1, to: dayStart) else { return [] }
        return seat.occupied.filter { o in
            if (o.status & 128) != 0 { return false }
            guard let a = LibTime.parseDateTime(o.start), let b = LibTime.parseDateTime(o.end) else { return false }
            return a < dayEnd && b > dayStart
        }
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text(seat.devName).font(.system(size: 18, weight: .bold))
                Text("\(libraryDateParam(date)) · 开放 \(seat.openStart)-\(seat.openEnd) · 时长 \(minMin)-\(maxMin) 分钟")
                    .font(.system(size: 12)).foregroundColor(.secondary)
                if startOptions.isEmpty {
                    Text("今天已无可预约时段，请选择明天。").font(.system(size: 13)).foregroundColor(.red)
                }
                HStack(spacing: 10) {
                    Text("开始").font(.system(size: 12))
                    Picker("开始", selection: $start) {
                        ForEach(startOptions, id: \.self) { m in Text(LibTime.formatClock(m)).tag(LibTime.formatClock(m)) }
                    }.pickerStyle(MenuPickerStyle()).disabled(busy || startOptions.isEmpty)
                    Text("结束").font(.system(size: 12))
                    Picker("结束", selection: $end) {
                        ForEach(endOptions, id: \.self) { m in Text(LibTime.formatClock(m)).tag(LibTime.formatClock(m)) }
                    }.pickerStyle(MenuPickerStyle()).disabled(busy || endOptions.isEmpty)
                }
                if !occupiedToday.isEmpty {
                    Text("已有预约").font(.system(size: 12, weight: .medium))
                    ForEach(Array(occupiedToday.prefix(8).enumerated()), id: \.offset) { _, o in
                        Text("\(o.start) - \(o.end)").font(.system(size: 11)).foregroundColor(.secondary)
                    }
                }
                if !error.isEmpty { Text(error).font(.system(size: 12)).foregroundColor(.red) }
                Text("预约成功后请按时签到；开始前 30 分钟至开始后 30 分钟内未签到会记违约。")
                    .font(.system(size: 11)).foregroundColor(.secondary)
                HStack(spacing: 10) {
                    Button("取消") { onDismiss() }.font(.system(size: 14)).disabled(busy)
                    Spacer()
                    Button(busy ? "提交中…" : "提交预约") {
                        if let err = validate() { error = err } else { onSubmit(start, end) }
                    }.font(.system(size: 14, weight: .medium)).disabled(busy || startOptions.isEmpty)
                }
            }
            .padding(16)
        }
        .onAppear {
            if start.isEmpty {
                let st = startOptions.first ?? openStart
                start = LibTime.formatClock(st)
                end = LibTime.formatClock(min(openEnd, st + min(maxMin, 120)))
            }
        }
        .onChange(of: start) { _ in
            let e = LibTime.parseClock(end) ?? 0
            if e <= startMin, let first = endOptions.first { end = LibTime.formatClock(first) }
        }
    }
    private func validate() -> String? {
        guard let s = LibTime.parseClock(start), let e = LibTime.parseClock(end) else { return "请选择时间" }
        if s >= e { return "结束时间必须晚于开始时间" }
        if s < openStart || e > openEnd { return "时间需在 \(seat.openStart)-\(seat.openEnd) 内" }
        let dur = e - s
        if dur < minMin { return "预约时长不能少于 \(minMin) 分钟" }
        if dur > maxMin { return "预约时长不能超过 \(maxMin) 分钟" }
        if isToday && s <= nowMin { return "开始时间需晚于当前时间" }
        let cal = Calendar.current
        var comps = cal.dateComponents([.year, .month, .day], from: date)
        comps.hour = s / 60; comps.minute = s % 60; comps.second = 0
        guard let a = cal.date(from: comps) else { return "时间无效" }
        comps.hour = e / 60; comps.minute = e % 60
        guard let b = cal.date(from: comps) else { return "时间无效" }
        for o in seat.occupied {
            if (o.status & 128) != 0 { continue }
            guard let os = LibTime.parseDateTime(o.start), let oe = LibTime.parseDateTime(o.end) else { continue }
            if os < b && oe > a { return "该时段已被预约：\(o.start.prefix(16)) - \(o.end.prefix(16))" }
        }
        return nil
    }
}
