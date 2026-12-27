import SwiftUI
import UIKit

enum HitokotoClient {
    static func fetch(_ completion: @escaping (String?) -> Void) {
        guard let url = URL(string: "https://v1.hitokoto.cn/?encode=json&charset=utf-8") else {
            completion(nil); return
        }
        var req = URLRequest(url: url)
        req.timeoutInterval = 8
        req.setValue("JiangxiaHub/0.3 iOS", forHTTPHeaderField: "User-Agent")
        URLSession.shared.dataTask(with: req) { data, _, _ in
            var result: String?
            if let data = data,
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let text = (obj["hitokoto"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) {
                let from = ((obj["from"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                if !text.isEmpty {
                    result = from.isEmpty ? text : "\(text) —— \(from)"
                }
            }
            DispatchQueue.main.async { completion(result) }
        }.resume()
    }
}

let hubAllServices = ["趣智校园", "快递取件", "宿舍电量查询", "成绩查询", "考试安排", "志愿汇", "教务系统", "网上办事大厅", "第二课堂", "必备指南", "宿舍购电", "故障报修"]

struct QuickServiceEditorView: View {
    let current: [String]
    let onSave: ([String]) -> Void
    @Environment(\.presentationMode) private var mode
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme

    @State private var selected: Set<String> = []
    @State private var items: [String] = []

    init(current: [String], onSave: @escaping ([String]) -> Void) {
        self.current = current
        self.onSave = onSave
        let known = current.filter { hubAllServices.contains($0) }
        let rest = hubAllServices.filter { !current.contains($0) }
        var seen = Set<String>()
        let ordered = (known + rest).filter { seen.insert($0).inserted }
        _items = State(initialValue: ordered)
        _selected = State(initialValue: Set(current))
    }

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        NavigationView {
            List {
                Section(header: Text("勾选要显示的快捷方式；按住右侧三条横杠拖动排序，靠前的显示在前。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.secondary)) {
                    ForEach(items, id: \.self) { service in
                        HStack(spacing: 10) {
                            Button(action: { toggle(service) }) {
                                Image(systemName: selected.contains(service) ? "checkmark.circle.fill" : "circle")
                                    .foregroundColor(selected.contains(service) ? palette.accent : palette.secondary)
                            }
                            .buttonStyle(PlainButtonStyle())
                            Image(systemName: serviceSymbol(service))
                                .font(.system(size: 15))
                                .foregroundColor(palette.accent)
                            Text(service).font(.system(size: 13)).foregroundColor(palette.fg)
                        }
                    }
                    .onMove { offsets, dest in items.move(fromOffsets: offsets, toOffset: dest) }
                }
            }
            .environment(\.editMode, .constant(.active))
            .navigationTitle("编辑常用服务")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(
                leading: Button("取消") { mode.wrappedValue.dismiss() },
                trailing: Button("保存") {
                    onSave(items.filter { selected.contains($0) })
                    mode.wrappedValue.dismiss()
                }
            )
        }
    }

    private func toggle(_ service: String) {
        if selected.contains(service) { selected.remove(service) } else { selected.insert(service) }
    }
}

struct HomeView: View {
    @EnvironmentObject var store: PlanStore
    @EnvironmentObject var router: HubRouter
    @Environment(\.colorScheme) private var scheme

    @ObservedObject private var xt = XtStoreIOS.shared
    @State private var quote = ""
    @State private var showShortcutEditor = false
    @State private var showGuidePicker = false
    @State private var zoomImage: GuideImage?
    @State private var showXtLogin = false
    @State private var xtDetail: XtNoticeIOS?
    @State private var xtDetailIsHw = true
    @State private var showXtManage = false
    @State private var xtManageAll = false
    @State private var xtUndoId: String?
    @State private var xtUndoTitle = ""
    @StateObject private var weather = WeatherIOSStore()
    @AppStorage("home_xt_expanded") private var xtExpanded = true
    @AppStorage("home_guide_expanded") private var guideExpanded = true

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        let plan = store.plan
        let today = HubDate.today
        let todayLessons = plan.on(today)
        let month = HubDate.cal.component(.month, from: today)
        let dayOfMonth = HubDate.cal.component(.day, from: today)
        let weekday = HubDate.weekday(today)
        let nowMin = HubTimes.minutes(HubTimes.text({ let c = HubDate.cal.dateComponents([.hour, .minute], from: Date()); return (c.hour ?? 0) * 60 + (c.minute ?? 0) }()))
        let nextId = todayLessons.filter { HubTimes.minutes(HubTimes.start($0.first)) > nowMin }.sorted { $0.first < $1.first }.first?.id

        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(quote.isEmpty ? "你好，今天也顺利" : quote)
                        .font(.system(size: 14))
                        .foregroundColor(palette.secondary)
                        .lineLimit(2)
                    HStack(alignment: .center, spacing: 10) {
                        Text("\(month)月\(dayOfMonth)日 · 星期\(HubTimes.weekNames[weekday - 1])")
                            .font(.system(size: 23, weight: .bold))
                            .foregroundColor(palette.fg)
                        Spacer(minLength: 0)
                        Button(action: { weather.refresh() }) {
                            if let w = weather.info {
                                VStack(spacing: 0) {
                                    Text("黄石市下陆区").font(.system(size: 8)).foregroundColor(palette.secondary)
                                    Text("\(w.icon) \(String(format: "%.0f", w.temperature))°")
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundColor(palette.fg)
                                }
                                .padding(.horizontal, 10).padding(.vertical, 6)
                                .background(palette.surface).cornerRadius(14)
                            } else {
                                VStack(spacing: 0) {
                                    Text("黄石市下陆区").font(.system(size: 8)).foregroundColor(palette.secondary)
                                    Text("--").font(.system(size: 14, weight: .semibold)).foregroundColor(palette.secondary)
                                }
                            }
                        }.buttonStyle(PlainButtonStyle())
                    }
                }
                .padding(.top, 17)
                .padding(.bottom, 16)

                SectionHeader(title: "今日课程", action: "查看课表", onAction: { router.tab = 1 }, palette: palette)
                VStack(alignment: .leading, spacing: 5) {
                    Text("今天有 \(todayLessons.count) 门课")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(palette.accent)
                    if todayLessons.isEmpty {
                        Text("没有课程安排，留些时间给自己。")
                            .font(.system(size: 13))
                            .foregroundColor(palette.secondary)
                    }
                    ForEach(todayLessons, id: \.id) { l in
                        Button(action: { router.focusLessonId = l.id; router.focusDate = today; router.tab = 1 }) {
                            HStack(alignment: .top, spacing: 0) {
                                VStack(alignment: .leading, spacing: 1) {
                                    Text("\(l.first)-\(l.last)")
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(palette.accent)
                                    Text("\(HubTimes.start(l.first))-\(HubTimes.end(l.last))")
                                        .font(.system(size: 10))
                                        .foregroundColor(palette.secondary)
                                }
                                .frame(width: 88, alignment: .leading)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(l.name)
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundColor(palette.fg)
                                    Text(l.room)
                                        .font(.system(size: 12))
                                        .foregroundColor(palette.secondary)
                                }
                                Spacer()
                                if l.id == nextId {
                                    Text("下一节课").font(.system(size: 10, weight: .semibold)).foregroundColor(palette.accent)
                                }
                            }
                            .padding(.vertical, 5)
                        }
                        .buttonStyle(PlainButtonStyle())
                    }
                }
                .padding(15)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.surface)
                .cornerRadius(23)

                Spacer().frame(height: 22)

                SectionHeader(title: "常用服务", action: "管理", onAction: { showShortcutEditor = true }, palette: palette)
                serviceGrid(services: plan.commonServices.filter { !["查看学分", "智子校园", "学生缴费", "乐校通"].contains($0) }, palette: palette)

                Spacer().frame(height: 22)

                Spacer().frame(height: 22)

                SectionHeader(title: "学习通知", action: xt.loggedIn ? "管理" : "登录", onAction: {
                    if xt.loggedIn { xtManageAll = false; showXtManage = true } else { showXtLogin = true }
                }, palette: palette, trailing: xtExpanded ? "收起" : "展开", onTrailing: { xtExpanded.toggle() })
                if xtExpanded {
                if let u = xtUndoId {
                    HStack {
                        Text("已归档：\(xtUndoTitle)").font(.system(size: 12)).foregroundColor(palette.fg).lineLimit(1)
                        Spacer()
                        Button("撤销") {
                            if let id = xtUndoId {
                                if xtDetailIsHw || true { xt.archivedIds.remove(id); xt.readIds.remove(id); xt.save() }
                            }
                            xtUndoId = nil
                        }.font(.system(size: 12))
                    }
                }
                let hwList = xt.notices.filter { ($0.category == "作业" || $0.category == "考试") && !xt.archivedIds.contains($0.id) }
                XtRowIOS(label: ["作", "业"], items: hwList, palette: palette) { n in xtDetail = n; xtDetailIsHw = true }
                let inboxList = xt.notices.filter { !xt.readIds.contains($0.id) && !xt.archivedIds.contains($0.id) }
                XtRowIOS(label: ["收", "件", "箱"], items: inboxList, palette: palette) { n in xtDetail = n; xtDetailIsHw = false }

                }
                SectionHeader(title: "必备指南", action: "管理", onAction: { showGuidePicker = true }, palette: palette, trailing: guideExpanded ? "收起" : "展开", onTrailing: { guideExpanded.toggle() })
                if guideExpanded {
                    let homeGuides = plan.homeGuides.compactMap { GuideCatalog.byId($0) }
                    if homeGuides.isEmpty {
                        Text("暂无展示图片，点击右上角「管理」添加")
                            .font(.system(size: 12))
                            .foregroundColor(palette.secondary)
                            .padding(.vertical, 6)
                    }
                    ForEach(homeGuides) { img in
                        GuideCard(image: img, palette: palette) { zoomImage = img }
                            .padding(.bottom, 10)
                    }
                }

                Spacer().frame(height: 22)

            }
            .padding(.horizontal, 18)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationBarHidden(true)
        .onAppear {
            weather.load()
            HitokotoClient.fetch { text in
                if let text = text { quote = text }
            }
        }
        .sheet(isPresented: $showShortcutEditor) {
            QuickServiceEditorView(current: store.plan.commonServices) { list in
                store.update { $0.commonServices = list }
            }
        }
        .sheet(isPresented: $showGuidePicker) {
            GuidePickerView(current: store.plan.homeGuides) { ids in
                store.update { $0.homeGuides = ids }
            }
        }
        .fullScreenCover(item: $zoomImage) { img in
            GuideZoomView(image: img)
        }
        .sheet(isPresented: $showXtLogin) {
            XuexitongLoginView {
                Task { _ = await xt.refresh() }
            }
        }
        .sheet(item: $xtDetail) { n in
            XtDetailIOSView(notice: n, isHomework: xtDetailIsHw, onClose: { xtDetail = nil }, onArchive: {
                xt.archivedIds.insert(n.id); xt.readIds.insert(n.id); xt.save()
                xtUndoId = n.id; xtUndoTitle = n.title
                xtDetail = nil
            })
        }
        .sheet(isPresented: $showXtManage) {
            XtManageIOSView(xt: xt, showAll: $xtManageAll, onLogout: {
                xt.clearAll(); showXtManage = false
            })
        }
        .onAppear {
            xt.load()
            if xt.loggedIn { Task { _ = await xt.refresh() } }
        }
    }

    private func serviceGrid(services: [String], palette: HubPalette) -> some View {
        let columns = [GridItem(.flexible(), spacing: 9), GridItem(.flexible(), spacing: 9), GridItem(.flexible(), spacing: 9)]
        return LazyVGrid(columns: columns, spacing: 9) {
            ForEach(Array(services.enumerated()), id: \.offset) { _, service in
                Button(action: { router.open(service) }) {
                    VStack(spacing: 8) {
                        Spacer(minLength: 0)
                        Image(systemName: serviceSymbol(service))
                            .font(.system(size: 22))
                            .foregroundColor(palette.accent)
                        Text(service)
                            .font(.system(size: 11, weight: .medium))
                            .foregroundColor(palette.fg)
                            .lineLimit(1)
                        Spacer(minLength: 0)
                    }
                    .frame(maxWidth: .infinity)
                    .frame(height: 95)
                    .background(palette.surface)
                    .cornerRadius(19)
                }
                .buttonStyle(PlainButtonStyle())
                .simultaneousGesture(LongPressGesture(minimumDuration: 0.45).onEnded { _ in
                    if service == "乐校通" { router.sheet = .lexSettings }
                })
            }
        }
    }
}

struct XtRowIOS: View {
    let label: [String]
    let items: [XtNoticeIOS]
    let palette: HubPalette
    let onTap: (XtNoticeIOS) -> Void
    var body: some View {
        HStack(alignment: .center, spacing: 6) {
            VStack(spacing: 2) { ForEach(label, id: \.self) { Text($0).font(.system(size: 14, weight: .bold)).foregroundColor(palette.fg) } }.frame(width: 32)
            if items.isEmpty {
                Text("暂无").font(.system(size: 12)).foregroundColor(palette.secondary)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(items) { n in
                        Button(action: { onTap(n) }) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(n.category).font(.system(size: 10)).foregroundColor(palette.accent)
                                Text(n.title).font(.system(size: 13, weight: .semibold)).foregroundColor(palette.fg).lineLimit(2)
                                if !n.content.isEmpty { Text(String(n.content.prefix(60))).font(.system(size: 11)).foregroundColor(palette.secondary).lineLimit(2) }
                                Spacer(minLength: 0)
                            }.padding(10).frame(width: 200, height: 106, alignment: .topLeading)
                            .background(palette.surface).cornerRadius(14)
                        }.buttonStyle(PlainButtonStyle())
                    }
                }
            }
        }.padding(.vertical, 4)
    }
}

struct XtDetailIOSView: View {
    let notice: XtNoticeIOS
    let isHomework: Bool
    let onClose: () -> Void
    let onArchive: () -> Void
    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    Text("\(notice.category) · \([notice.sender, notice.time].filter { !$0.isEmpty }.joined(separator: " · "))").font(.system(size: 12)).foregroundColor(.gray)
                    if !notice.content.isEmpty { Text(notice.content).font(.system(size: 14)) }
                }.padding(16)
            }
            .navigationTitle(notice.title)
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(leading: Button("关闭") { onClose() }, trailing: Button(isHomework ? "已完成" : "已读") { onArchive() })
        }
    }
}

struct XtManageIOSView: View {
    @ObservedObject var xt: XtStoreIOS
    @Binding var showAll: Bool
    let onLogout: () -> Void
    @Environment(\.presentationMode) private var mode
    var archivedList: [XtNoticeIOS] { xt.notices.filter { xt.archivedIds.contains($0.id) } }
    var body: some View {
        NavigationView {
            List {
                Section(header: Text("个人学习通信息")) {
                    Text("登录状态：已登录")
                    Text("UID：\(xt.uid.isEmpty ? "（未获取到）" : xt.uid)")
                    Text("通知缓存：\(xt.notices.count) 条（未读 \(xt.notices.filter { !xt.readIds.contains($0.id) && !xt.archivedIds.contains($0.id) }.count) / 归档 \(xt.archivedIds.count)）")
                    if xt.lastSync > 0 {
                        Text("上次同步：\(DateFormatter.localizedString(from: Date(timeIntervalSince1970: xt.lastSync), dateStyle: .short, timeStyle: .short))")
                    }
                }
                Section(header: Text("归档通知（最近 \(min(3, archivedList.count)) 条）")) {
                    ForEach(showAll ? archivedList : Array(archivedList.prefix(3))) { n in
                        HStack {
                            Text(n.title).font(.system(size: 12)).lineLimit(1)
                            Spacer()
                            Button("取消归档") { xt.archivedIds.remove(n.id); xt.save() }.font(.system(size: 11))
                        }
                    }
                    if archivedList.count > 3 {
                        Button(showAll ? "收起" : "查看更多（共 \(archivedList.count) 条）") { showAll.toggle() }.font(.system(size: 12))
                    }
                }
                Section {
                    Button("退出账号") { onLogout() }.foregroundColor(.red)
                    Text("退出会清空学习通 Cookie、通知缓存、已读与归档记录等全部本地敏感信息。").font(.system(size: 11)).foregroundColor(.gray)
                }
            }
            .navigationTitle("学习通账号管理")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(leading: Button("关闭") { showAll = false; mode.wrappedValue.dismiss() })
        }
    }
}
