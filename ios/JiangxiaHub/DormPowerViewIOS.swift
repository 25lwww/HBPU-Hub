import SwiftUI
import UIKit

struct DormPowerView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var presentation
    @State private var areas: [DormRoomNode] = []
    @State private var buildings: [DormRoomNode] = []
    @State private var units: [DormRoomNode] = []
    @State private var rooms: [DormRoomNode] = []
    @State private var areaId = ""
    @State private var buildId = ""
    @State private var unitId = ""
    @State private var areaName = ""
    @State private var buildName = ""
    @State private var hxSession = HuiXinStore.loadSession()
    @State private var hxUser = ""
    @State private var hxPass = ""
    @State private var hxLoginBusy = false
    @State private var hxLoginMsg = ""
    @State private var roomName = DormPowerStoreIOS.roomName
    @State private var roomVerify = DormPowerStoreIOS.roomVerify
    @State private var reading: DormReading? = DormPowerStoreIOS.cached()
    @State private var loading = false
    @State private var message = ""
    @State private var rebind = false
    @State private var enabled = DormPowerStoreIOS.enabled
    @State private var intervalText = String(DormPowerStoreIOS.intervalHours)
    @State private var thresholdText = String(format: "%.1f", DormPowerStoreIOS.threshold)
    @State private var showSettings = false
    @State private var chartMode = 0

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button("返回") { presentation.wrappedValue.dismiss() }.font(.system(size: 15)).foregroundColor(palette.accent)
                    Spacer()
                    Text("宿舍电量查询").font(.system(size: 18, weight: .semibold)).foregroundColor(palette.fg)
                    Spacer()
                    Button("设置") { showSettings = true }.font(.system(size: 14)).foregroundColor(palette.accent)
                    if !roomVerify.isEmpty {
                        Button("刷新") { refresh() }.font(.system(size: 14)).foregroundColor(palette.accent).disabled(loading)
                    }
                }
                if !message.isEmpty { Text(message).font(.system(size: 12)).foregroundColor(message.contains("失败") ? Color(hex: 0xD64545) : palette.secondary) }
                if loading { ProgressView().frame(maxWidth: .infinity) }
                if hxSession == nil {
                    loginCard(palette)
                } else if roomVerify.isEmpty || rebind {
                    treeCard(palette)
                } else {
                    boundCard(palette)
                    readingCard(palette)
                    chartCard(palette)
                }
            }.padding(.horizontal, 16).padding(.vertical, 10)
        }
        .background(palette.bg.ignoresSafeArea())
        .onAppear {
            if hxSession != nil {
                if roomVerify.isEmpty || rebind { loadAreas() }
                else if reading == nil { refresh() }
            }
        }
        .onChange(of: rebind) { _ in if rebind && areas.isEmpty && hxSession != nil { loadAreas() } }
        .onChange(of: roomVerify) { _ in if !roomVerify.isEmpty && reading == nil && !loading { refresh() } }
        .sheet(isPresented: $showSettings) { settingsSheet(palette) }
    }

    private func treeCard(_ palette: HubPalette) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("选择宿舍房间").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
            Text("慧新易校 · 电费查询").font(.system(size: 12)).foregroundColor(palette.secondary)
            Text("按 校区 → 楼栋 → 房间 选择；切换后自动重新查询。").font(.system(size: 11)).foregroundColor(palette.secondary)
            nodeList("校区", areas, selected: areaId, palette: palette) { areaName = $0.name; areaId = $0.id; buildings = []; rooms = []; loadBuildings($0.id) }
            if !areaId.isEmpty { nodeList("楼栋", buildings, selected: buildId, palette: palette) { buildName = $0.name; buildId = $0.id; rooms = []; loadRooms(areaId, $0.id) } }
            if !buildId.isEmpty { nodeList("房间", rooms, selected: "", palette: palette) { chooseRoom($0) } }
            if !roomVerify.isEmpty { Button("取消更换") { rebind = false }.font(.system(size: 13)).foregroundColor(palette.accent) }
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(16)
    }

    private func loginCard(_ palette: HubPalette) -> some View {
        VStack(alignment: .leading, spacing: 9) {
            Text("慧新易校登录").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
            Text("宿舍电量查询已接入慧新易校。账号一般为学号，密码一般为身份证后六位；登录后按校区、楼栋、房间选择。")
                .font(.system(size: 11)).foregroundColor(palette.secondary)
            TextField("学号", text: $hxUser).textFieldStyle(RoundedBorderTextFieldStyle()).disabled(hxLoginBusy)
            SecureField("密码", text: $hxPass).textFieldStyle(RoundedBorderTextFieldStyle()).disabled(hxLoginBusy)
            Button(hxLoginBusy ? "登录中…" : "登录慧新易校") { doLogin() }
                .font(.system(size: 14, weight: .medium)).foregroundColor(palette.accent).disabled(hxLoginBusy)
            if !hxLoginMsg.isEmpty { Text(hxLoginMsg).font(.system(size: 12)).foregroundColor(palette.secondary) }
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(16)
    }

    private func nodeList(_ title: String, _ nodes: [DormRoomNode], selected: String, palette: HubPalette, onPick: @escaping (DormRoomNode) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            if !nodes.isEmpty {
                Text(title).font(.system(size: 12, weight: .semibold)).foregroundColor(palette.secondary).padding(.top, 4)
                ForEach(nodes) { node in
                    Button { onPick(node) } label: {
                        HStack {
                            Text(node.name).font(.system(size: 13)).foregroundColor(node.id == selected ? palette.accent : palette.fg)
                            Spacer()
                            if node.id == selected { Text("已选").font(.system(size: 11)).foregroundColor(palette.accent) }
                        }.padding(.vertical, 5)
                    }.buttonStyle(PlainButtonStyle())
                }
            }
        }
    }

    private func boundCard(_ palette: HubPalette) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(roomName.isEmpty ? "已绑定房间" : roomName).font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
                Spacer()
                Button("更换房间") { rebind = true; areas = []; buildings = []; units = []; rooms = [] }.font(.system(size: 13)).foregroundColor(palette.accent)
            }
            Text("慧新易校 · 宿舍电费").font(.system(size: 11)).foregroundColor(palette.secondary)
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(16)
    }

    private func readingCard(_ palette: HubPalette) -> some View {
        let avg: Double? = reading.flatMap { DormPowerMathIOS.averageDaily($0, DormPowerStoreIOS.history()) }
        let remain = reading.flatMap { DormPowerMathIOS.remainingHours($0.odd, avg) }
        let now = Date().timeIntervalSince1970
        let forecast = reading.flatMap { DormPowerMathIOS.forecast(now, $0.odd, avg) }
        let th = Double(thresholdText) ?? DormPowerStoreIOS.threshold
        let alert = reading.flatMap { DormPowerMathIOS.alert($0, avg, threshold: th, now: now) }
        return VStack(alignment: .leading, spacing: 5) {
            Text("当前电量").font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
            if let r = reading {
                Text(String(format: "%.1f 度", r.odd)).font(.system(size: 32, weight: .bold)).foregroundColor(palette.accent)
                Text(String(format: "约 ¥%.2f（电价 0.533 元/度）", r.odd * 0.533)).font(.system(size: 12)).foregroundColor(palette.secondary)
                Text("近期日均：" + (avg.map { String(format: "%.1f 度/天", $0) } ?? "数据积累中")).font(.system(size: 12)).foregroundColor(palette.fg)
                Text("当前电量还能用：" + DormPowerMathIOS.durationText(remain)).font(.system(size: 12)).foregroundColor(palette.fg)
                Text("预计用完：" + DormPowerMathIOS.dateText(forecast)).font(.system(size: 12)).foregroundColor(palette.fg)
                Text("最近查询：" + DormPowerMathIOS.dateText(r.at)).font(.system(size: 11)).foregroundColor(palette.secondary)
            } else {
                Text(loading ? "正在查询…" : "暂无数据，点击右上角刷新").font(.system(size: 13)).foregroundColor(palette.secondary)
            }
            if let alert = alert { Text(alert).font(.system(size: 12)).foregroundColor(Color(hex: 0xD64545)) }
            Text("学校每日 00:00–00:30 为一卡通结算时段；低电预警按“撑到次日 08:00 + 20% 余量”计算。").font(.system(size: 11)).foregroundColor(palette.secondary)
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(16)
    }

    private func settingsSheet(_ palette: HubPalette) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("定时查询与低电预警").font(.system(size: 17, weight: .semibold)).foregroundColor(palette.fg)
            Toggle("开启定时查询", isOn: $enabled).toggleStyle(SwitchToggleStyle())
                .onChange(of: enabled) { on in if on { DormPowerIOS.requestNotificationPermission() } }
            HStack {
                Text("每").font(.system(size: 13)).foregroundColor(palette.fg)
                TextField("小时", text: $intervalText).keyboardType(.numberPad).textFieldStyle(RoundedBorderTextFieldStyle()).frame(width: 70)
                Text("小时自动查询").font(.system(size: 13)).foregroundColor(palette.fg)
            }
            HStack {
                Text("低电阈值").font(.system(size: 13)).foregroundColor(palette.fg)
                TextField("度", text: $thresholdText).keyboardType(.decimalPad).textFieldStyle(RoundedBorderTextFieldStyle()).frame(width: 80)
                Text("度").font(.system(size: 13)).foregroundColor(palette.fg)
            }
            Text("iOS 后台定时查询受系统调度限制，会结合后台刷新与回到前台时补查；请允许通知。").font(.system(size: 11)).foregroundColor(palette.secondary)
            if !message.isEmpty { Text(message).font(.system(size: 12)).foregroundColor(message.contains("失败") || message.contains("请输入") ? Color(hex: 0xD64545) : palette.secondary) }
            Spacer()
            HStack {
                Spacer()
                Button("取消") { showSettings = false }.font(.system(size: 14)).foregroundColor(palette.accent)
                Button("保存") { if saveSettings() { showSettings = false } }.font(.system(size: 14, weight: .semibold)).foregroundColor(palette.accent)
            }
        }.padding(20).background(palette.bg.ignoresSafeArea())
    }

    private func chartCard(_ palette: HubPalette) -> some View {
        let history = DormPowerStoreIOS.history().sorted { $0.0 < $1.0 }
        let points: [(Double, Double)] = chartMode == 0 ? zip(history, history.dropFirst()).compactMap { pair in
            let a = pair.0
            let b = pair.1
            let used = a.1 - b.1
            return used > 0 ? (b.0, used) : nil
        } : history
        return VStack(alignment: .leading, spacing: 6) {
            HStack {
                Button("用量") { chartMode = 0 }.font(.system(size: 13)).foregroundColor(chartMode == 0 ? palette.accent : palette.secondary)
                Button("余量") { chartMode = 1 }.font(.system(size: 13)).foregroundColor(chartMode == 1 ? palette.accent : palette.secondary)
                Spacer()
                Text(chartMode == 0 ? "单次消耗电量" : "剩余电量").font(.system(size: 11)).foregroundColor(palette.secondary)
            }
            if points.count < 2 {
                Text("数据积累中，定时/手动查询后会生成折线").font(.system(size: 12)).foregroundColor(palette.secondary).frame(maxWidth: .infinity, minHeight: 180)
            } else if #available(iOS 15.0, *) {
                DormPowerChartCanvas(points: points, palette: palette).frame(height: 190)
            } else {
                Text("系统版本过低，无法绘制折线图").font(.system(size: 12)).foregroundColor(palette.secondary).frame(maxWidth: .infinity, minHeight: 180)
            }
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).background(palette.surface).cornerRadius(16)
    }

    private func doLogin() {
        let u = hxUser.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !u.isEmpty, !hxPass.isEmpty else { hxLoginMsg = "请输入学号和密码"; return }
        hxLoginBusy = true; hxLoginMsg = "正在登录慧新易校…"
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                let s = try HuiXinAPI.login(username: u, password: hxPass)
                _ = HuiXinStore.saveSession(s)
                DispatchQueue.main.async {
                    hxSession = s; hxUser = s.username; hxPass = ""; hxLoginBusy = false; hxLoginMsg = ""
                    loadAreas()
                }
            } catch {
                DispatchQueue.main.async { hxLoginBusy = false; hxLoginMsg = "登录失败：\(error.localizedDescription)" }
            }
        }
    }

    private func loadAreas() {
        loading = true; message = "正在读取校区…"
        DormPowerAPI.shared.fetchAreas { result in
            loading = false
            switch result {
            case .success(let list): areas = list; message = ""
            case .failure(let e): handlePowerError(e, "读取校区失败")
            }
        }
    }

    private func handlePowerError(_ e: Error, _ prefix: String) {
        if let hx = e as? HxException, hx.sessionExpired {
            HuiXinStore.clearSession(); hxSession = nil; hxLoginMsg = "登录已失效，请重新登录"
        } else { message = "\(prefix)：\(e.localizedDescription)" }
    }
    private func loadBuildings(_ area: String) {
        loading = true
        DormPowerAPI.shared.fetchBuildings(area: area) { result in
            loading = false
            switch result { case .success(let list): buildings = list; case .failure(let e): handlePowerError(e, "读取楼栋失败") }
        }
    }
    private func loadUnits(_ area: String, _ build: String) {
        loading = true
        DormPowerAPI.shared.fetchUnits(area: area, build: build) { result in
            loading = false
            switch result { case .success(let list): units = list; case .failure(let e): message = "读取单元失败：\(e.localizedDescription)" }
        }
    }
    private func loadRooms(_ area: String, _ build: String, _ unit: String) {
        loading = true
        DormPowerAPI.shared.fetchRooms(area: area, build: build, unit: unit) { result in
            loading = false
            switch result { case .success(let list): rooms = list; case .failure(let e): handlePowerError(e, "读取房间失败") }
        }
    }
    private func chooseRoom(_ room: DormRoomNode) {
        guard let s = HuiXinStore.loadSession() else { return }
        let hxRoom = HxRoom(feeitemid: "221", campusId: areaId, campusName: areaName,
                            buildingId: buildId, buildingName: buildName,
                            roomId: room.id, roomName: room.name, pricePerKwh: 0.55, sno: s.sno)
        roomName = room.name; roomVerify = dormEncodeRoom(hxRoom); reading = nil; rebind = false
        DormPowerStoreIOS.save(roomName: room.name, roomVerify: roomVerify)
        refresh()
    }
    private func refresh() {
        guard !roomVerify.isEmpty, !loading else { return }
        loading = true; message = "正在查询电量…"
        DormPowerAPI.shared.fetchReading(roomName: roomName, roomVerify: roomVerify) { result in
            loading = false
            switch result {
            case .success(let r): reading = r; DormPowerStoreIOS.record(r); message = ""
            case .failure(let e): handlePowerError(e, "查询失败")
            }
        }
    }
    @discardableResult private func saveSettings() -> Bool {
        guard let hours = Int(intervalText), (1...24).contains(hours), let th = Double(thresholdText), th >= 0 else {
            message = "请输入有效的小时数和低电阈值"; return false
        }
        DormPowerStoreIOS.saveSettings(enabled: enabled, hours: hours, threshold: th)
        HubBackground.scheduleNextRefresh()
        if enabled { DormPowerIOS.runIfDue(force: true) }
        message = enabled ? "已保存：每 \(hours) 小时自动查询" : "已关闭定时查询"
        return true
    }
}

@available(iOS 15.0, *)
private struct DormPowerChartCanvas: View {
    let points: [(Double, Double)]
    let palette: HubPalette
    var body: some View {
        Canvas { context, size in
            let t0 = points.first!.0, t1 = points.last!.0
            let span = max(t1 - t0, 1)
            let maxY = max(points.map { $0.1 }.max() ?? 0.1, 0.1)
            let labels = (0..<4).map { String(format: "%.1f", maxY * Double(3 - $0) / 3.0) }
            let font = UIFont.systemFont(ofSize: 9)
            let maxLabelWidth = labels.map { ($0 as NSString).size(withAttributes: [.font: font]).width }.max() ?? 0
            let axisLeft = CGFloat(maxLabelWidth) + 14
            let plotLeft = axisLeft + 10
            let top: CGFloat = 22
            let bottom: CGFloat = 38
            let plotRight = size.width - 16
            let w = max(plotRight - plotLeft, 1)
            let h = max(size.height - top - bottom, 1)
            for i in 0..<4 {
                let y = top + h * CGFloat(i) / 3.0
                var grid = Path()
                grid.move(to: CGPoint(x: plotLeft, y: y))
                grid.addLine(to: CGPoint(x: plotRight, y: y))
                context.stroke(grid, with: .color(palette.secondary.opacity(0.30)), style: StrokeStyle(lineWidth: 1))
                context.draw(Text(labels[i]).font(.system(size: 9)).foregroundColor(palette.secondary), at: CGPoint(x: axisLeft - 6, y: y), anchor: .trailing)
            }
            var axes = Path()
            axes.move(to: CGPoint(x: axisLeft, y: top))
            axes.addLine(to: CGPoint(x: axisLeft, y: top + h))
            axes.move(to: CGPoint(x: axisLeft, y: top + h))
            axes.addLine(to: CGPoint(x: plotRight, y: top + h))
            context.stroke(axes, with: .color(palette.secondary.opacity(0.30)), style: StrokeStyle(lineWidth: 1))
            let fmt = span <= 86400 ? "HH:mm" : (span <= 45 * 86400 ? "MM/dd" : "yyyy/MM")
            let df = DateFormatter()
            df.dateFormat = fmt
            var path = Path()
            for (idx, p) in points.enumerated() {
                let x = plotLeft + w * CGFloat((p.0 - t0) / span)
                let y = top + h * CGFloat(1.0 - p.1 / maxY)
                if idx == 0 { path.move(to: CGPoint(x: x, y: y)) } else { path.addLine(to: CGPoint(x: x, y: y)) }
                context.fill(Path(ellipseIn: CGRect(x: x - 2.5, y: y - 2.5, width: 5, height: 5)), with: .color(palette.accent))
                if idx == 0 || idx == points.count - 1 {
                    let label = df.string(from: Date(timeIntervalSince1970: p.0))
                    context.draw(Text(label).font(.system(size: 9)).foregroundColor(palette.secondary), at: CGPoint(x: idx == 0 ? plotLeft : plotRight, y: size.height - 8), anchor: idx == 0 ? .bottomLeading : .bottomTrailing)
                }
            }
            context.stroke(path, with: .color(palette.accent), style: StrokeStyle(lineWidth: 2, lineCap: .round))
        }
    }
}
