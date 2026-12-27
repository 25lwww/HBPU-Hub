import SwiftUI

// MARK: - 重叠课程聚合

struct CourseBlock: Identifiable {
    let lessons: [(lesson: Lesson, current: Bool)]

    var first: Int { lessons.map { $0.lesson.first }.min() ?? 1 }
    var last: Int { lessons.map { $0.lesson.last }.max() ?? 1 }
    var id: String { lessons.map { $0.lesson.id }.joined(separator: "+") }

    var primary: (lesson: Lesson, current: Bool) {
        lessons.sorted { a, b in
            if a.current != b.current { return a.current && !b.current }
            return a.lesson.first < b.lesson.first
        }.first ?? lessons[0]
    }
}

func buildBlocks(_ entries: [(lesson: Lesson, current: Bool)]) -> [CourseBlock] {
    let sorted = entries.sorted { a, b in
        if a.lesson.first != b.lesson.first { return a.lesson.first < b.lesson.first }
        return a.lesson.last > b.lesson.last
    }
    var groups: [[(lesson: Lesson, current: Bool)]] = []
    for entry in sorted {
        if let lastGroup = groups.last, let maxLast = lastGroup.map({ $0.lesson.last }).max(), entry.lesson.first <= maxLast {
            groups[groups.count - 1].append(entry)
        } else {
            groups.append([entry])
        }
    }
    return groups.map { CourseBlock(lessons: $0) }
}

// MARK: - 课表页

struct ScheduleView: View {
    @EnvironmentObject var store: PlanStore
    @EnvironmentObject var router: HubRouter
    @Environment(\.colorScheme) private var scheme

    @State private var date: Date = HubDate.today
    @State private var editorLesson: Lesson?
    @State private var editorIsNew = false
    @State private var showTermStart = false
    @State private var overlapBlock: CourseBlock?
    @State private var previewLesson: Lesson?
    @State private var flashLessonId: String?
    @State private var flashOn = true
    @State private var scheduleAction: ScheduleActionIOS?
    @State private var showImportPanel = false
    @State private var syncReload = 0

    private let rowHeight: CGFloat = 64

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        let plan = store.plan
        let term = plan.currentTerm(date)
        let week = min(max(term.week(date), 1), term.count)
        let monday = HubDate.add(term.firstMonday, days: (week - 1) * 7)

        ZStack {
            ScrollView {
                VStack(spacing: 0) {
                    header(plan: plan, term: term, week: week, palette: palette)
                    weekdayBar(monday: monday, palette: palette)
                    if !hasThisWeek(term: term, monday: monday) && !term.lessons.isEmpty {
                        Text("当前周没有课程，点击左上角「第\(week)周」设置开学日期；也可在「我的 → 偏好设置」开启显示非本周课程")
                            .font(.system(size: 11))
                            .foregroundColor(palette.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 3)
                    }
                    grid(term: term, monday: monday, plan: plan, palette: palette)
                    Text(JwxtSyncIOS.statusLine())
                        .font(.system(size: 10))
                        .foregroundColor(palette.secondary)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)
                        .padding(.horizontal, 12)
                        .padding(.top, 2)
                    Text("单击课程进行编辑，长按可快捷调课/停课\n注：停课只会去掉当周这节课，不影响后续单双周安排")
                        .font(.system(size: 10))
                        .foregroundColor(palette.secondary)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)
                        .padding(.horizontal, 12)
                        .padding(.bottom, 18)
                }
            }
            if showImportPanel {
                JwxtImportPanelIOS(showing: $showImportPanel, onRefreshFinished: { syncReload += 1 })
                    .environmentObject(store)
                    .environmentObject(router)
            }
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationBarTitle("课表", displayMode: .inline)
        .sheet(item: $editorLesson) { lesson in
            CourseEditorView(lesson: lesson, isNew: editorIsNew, termTitle: term.title, palette: palette,
                             onSave: { saved in
                                 saveLesson(saved, isNew: editorIsNew)
                                 editorLesson = nil
                             },
                             onDelete: {
                                 deleteLesson(lesson)
                                 editorLesson = nil
                             },
                             onClose: { editorLesson = nil })
        }
        .sheet(isPresented: $showTermStart) {
            ZStack {
                Color.black.opacity(0.35).ignoresSafeArea()
                TermStartDialogView(term: term, palette: palette, onApply: { newStart in
                    store.update { p in
                        if let idx = p.terms.firstIndex(where: { $0.title == term.title }) {
                            p.terms[idx].start = HubDate.string(newStart)
                        }
                    }
                    showTermStart = false
                    date = HubDate.today
                }, onDismiss: { showTermStart = false })
            }
        }
        .sheet(item: $overlapBlock) { block in
            OverlapListView(block: block, palette: palette,
                            onEdit: { lesson in
                                overlapBlock = nil
                                DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                                    editorIsNew = false
                                    editorLesson = lesson
                                }
                            },
                            onClose: { overlapBlock = nil })
        }
        .sheet(item: $previewLesson) { lesson in
            ZStack {
                Color.black.opacity(0.35).ignoresSafeArea()
                CoursePreviewCard(lesson: lesson, palette: palette) { previewLesson = nil }
            }
        }
        .sheet(item: $scheduleAction) { action in
            switch action {
            case .menu(let lesson):
                LessonActionMenuIOS(lesson: lesson, week: store.plan.currentTerm(date).week(date), palette: palette, onCancel: { scheduleAction = nil }, onSkip: {
                    scheduleAction = nil
                    skipWeekForCurrentDate(lesson)
                }, onReschedule: { scheduleAction = .reschedule(lesson) })
            case .reschedule(let lesson):
                RescheduleIOS(lesson: lesson, baseDate: date, term: store.plan.currentTerm(date), palette: palette, onCancel: { scheduleAction = nil }) { target, first, last in
                    scheduleAction = nil
                    rescheduleLesson(lesson, to: target, first: first, last: last)
                }
            }
        }
        .onAppear {
            normalizeDate()
            if let fid = router.focusLessonId {
                if let d = router.focusDate { date = d }
                flashLessonId = fid; flashOn = true
                router.focusLessonId = nil; router.focusDate = nil
                for i in 0..<4 {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.2 + Double(i) * 0.35) { flashOn.toggle() }
                }
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.55) { flashLessonId = nil; flashOn = true }
            }
        }
        // 从其他标签回到课表时自动回到本周、今天
        .onChange(of: router.tab) { tab in
            if tab == 1 {
                date = HubDate.today
                normalizeDate()
            }
        }
    }

    // MARK: 头部

    private func header(plan: Plan, term: Term, week: Int, palette: HubPalette) -> some View {
        HStack(spacing: 0) {
            Button(action: { showTermStart = true }) {
                VStack(alignment: .leading, spacing: 1) {
                    Text("第\(week)周  ▾")
                        .font(.system(size: 21, weight: .bold))
                        .foregroundColor(palette.fg)
                    Text(term.title)
                        .font(.system(size: 14))
                        .foregroundColor(palette.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .buttonStyle(PlainButtonStyle())
            Button(action: { date = HubDate.add(date, days: -7); normalizeDate() }) {
                Image(systemName: "chevron.left").foregroundColor(palette.fg)
            }
            .padding(.horizontal, 6)
            Button(action: { date = HubDate.add(date, days: 7); normalizeDate() }) {
                Image(systemName: "chevron.right").foregroundColor(palette.fg)
            }
            .padding(.horizontal, 6)
            Button(action: { showImportPanel = true }) {
                Image(systemName: "calendar").foregroundColor(palette.fg)
            }
            .padding(.horizontal, 6)
            Button(action: {
                editorIsNew = true
                editorLesson = Lesson(day: HubDate.weekday(date))
            }) {
                Image(systemName: "plus").foregroundColor(palette.fg)
            }
            .padding(.horizontal, 6)
        }
        .padding(.horizontal, 8)
        .frame(height: 62)
    }

    private func weekdayBar(monday: Date, palette: HubPalette) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                VStack(spacing: 0) {
                    Text("\(HubDate.cal.component(.month, from: monday))")
                        .font(.system(size: 11))
                        .foregroundColor(palette.secondary)
                    Text("月")
                        .font(.system(size: 11))
                        .foregroundColor(palette.secondary)
                }
                .frame(width: 40)
                ForEach(0..<7, id: \.self) { n in
                    let d = HubDate.add(monday, days: n)
                    let selected = HubDate.string(d) == HubDate.string(date)
                    Button(action: { date = d }) {
                        VStack(spacing: 3) {
                            Text(HubTimes.weekNames[n])
                                .font(.system(size: 15, weight: .medium))
                                .foregroundColor(palette.fg)
                            Text("\(HubDate.cal.component(.day, from: d))")
                                .font(.system(size: 14))
                                .foregroundColor(selected ? .white : palette.secondary)
                                .frame(width: 35, height: 30)
                                .background(selected ? palette.accent : Color.clear)
                                .cornerRadius(8)
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(PlainButtonStyle())
                }
            }
            .frame(height: 58)
            .padding(.horizontal, 5)
            Rectangle().fill(palette.line).frame(height: 0.7)
        }
    }

    // MARK: 网格

    private func grid(term: Term, monday: Date, plan: Plan, palette: HubPalette) -> some View {
        HStack(alignment: .top, spacing: 0) {
            VStack(spacing: 0) {
                ForEach(0..<13, id: \.self) { i in
                    VStack(spacing: 1) {
                        Text("\(i + 1)")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(palette.fg)
                        Text(HubTimes.start(i + 1))
                            .font(.system(size: 9))
                            .foregroundColor(palette.secondary)
                        Text(HubTimes.end(i + 1))
                            .font(.system(size: 9))
                            .foregroundColor(palette.secondary)
                    }
                    .frame(height: rowHeight)
                }
            }
            .frame(width: 40)

            HStack(alignment: .top, spacing: 0) {
                ForEach(0..<7, id: \.self) { dayIndex in
                    let d = HubDate.add(monday, days: dayIndex)
                    let rawEntries: [(lesson: Lesson, current: Bool)] = plan.showOtherWeeks
                        ? term.onWithStatus(d)
                        : term.on(d).map { (lesson: $0, current: true) }
                    let blocks = buildBlocks(rawEntries)
                    ZStack(alignment: .topLeading) {
                        VStack(spacing: 0) {
                            ForEach(0..<13, id: \.self) { _ in
                                Rectangle().fill(palette.line).frame(height: 0.7)
                                Spacer().frame(height: rowHeight - 0.7)
                            }
                        }
                        ForEach(blocks) { block in
                            blockView(block: block, plan: plan, palette: palette)
                                .padding(.horizontal, 1.5)
                                .frame(height: CGFloat(block.last - block.first + 1) * rowHeight - 4)
                                .offset(y: CGFloat(block.first - 1) * rowHeight + 2)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .frame(height: rowHeight * 13, alignment: .topLeading)
                }
            }
        }
        .padding(.horizontal, 3)
        .padding(.bottom, 24)
    }

    private func blockView(block: CourseBlock, plan: Plan, palette: HubPalette) -> some View {
        let primary = block.primary
        let lesson = primary.lesson
        let inWeek = primary.current
        let colors = courseColor(lesson.color)
        let overlap = block.lessons.count > 1
        let cardBg = inWeek ? colors.bg : Color(hex: 0xE0E0E0)
        let border = inWeek ? colors.fg : Color(hex: 0xB0B0B0)
        let titleColor = inWeek ? Color(hex: 0x263142) : Color(hex: 0x6F6F6F)
        let subColor = inWeek ? Color(hex: 0x4F5B6B) : Color(hex: 0x8A8A8A)

        let isFocus = flashLessonId == lesson.id
        return ZStack(alignment: .topLeading) {
            VStack(spacing: 0) {
                Rectangle().fill(border).frame(height: 4)
                VStack(spacing: 1) {
                    Text(inWeek ? lesson.name : lesson.name + "（非本周）")
                        .font(.system(size: plan.full ? 9 : 10, weight: .bold))
                        .foregroundColor(titleColor)
                        .multilineTextAlignment(.center)
                        .lineLimit(plan.full ? (block.last > block.first ? 3 : 2) : 5)
                    if plan.full {
                        if !lesson.teacher.isEmpty {
                            Text("师 \(lesson.teacher)").font(.system(size: 7, weight: .medium)).foregroundColor(subColor).lineLimit(1)
                        }
                        if !lesson.room.isEmpty {
                            Text(lesson.room).font(.system(size: 7)).foregroundColor(subColor).lineLimit(1)
                        }
                        Text("\(lesson.weeks)周").font(.system(size: 7)).foregroundColor(subColor).lineLimit(1)
                        if block.last > block.first && !lesson.note.isEmpty {
                            Text(lesson.note).font(.system(size: 7)).foregroundColor(subColor).lineLimit(1)
                        }
                    } else {
                        if !lesson.room.isEmpty {
                            Text(lesson.room).font(.system(size: 8, weight: .medium)).foregroundColor(subColor).multilineTextAlignment(.center).lineLimit(2)
                        }
                    }
                }
                .padding(.horizontal, 2)
                .padding(.vertical, 1)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .background(cardBg)
            .cornerRadius(7)

            if overlap {
                Text("\(block.lessons.count)")
                    .font(.system(size: 9, weight: .bold))
                    .foregroundColor(.white)
                    .frame(width: 16, height: 16)
                    .background(Color(hex: 0x1D4E89))
                    .clipShape(Circle())
                    .padding(3)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
        .overlay(RoundedRectangle(cornerRadius: 7).stroke(palette.accent, lineWidth: isFocus ? 2.5 : 0))
        .opacity((inWeek ? 1 : 0.65) * (isFocus && !flashOn ? 0.35 : 1))
        .contentShape(Rectangle())
        .onTapGesture {
            if overlap { overlapBlock = block } else { editorIsNew = false; editorLesson = lesson }
        }
        .onLongPressGesture {
            if overlap { overlapBlock = block } else { scheduleAction = .menu(lesson) }
        }
    }

    // MARK: 数据操作

    private func normalizeDate() {
        let term = store.plan.currentTerm(date)
        let week = term.week(date)
        if week < 1 || week > term.count {
            date = HubDate.today
        }
    }

    private func hasThisWeek(term: Term, monday: Date) -> Bool {
        (0..<7).contains { term.on(HubDate.add(monday, days: $0)).isEmpty == false }
    }

    private func saveLesson(_ lesson: Lesson, isNew: Bool) {
        let termTitle = store.plan.currentTerm(date).title
        store.update { p in
            guard let idx = p.terms.firstIndex(where: { $0.title == termTitle }) else { return }
            if let existing = p.terms[idx].lessons.firstIndex(where: { $0.id == lesson.id }) {
                p.terms[idx].lessons[existing] = lesson
            } else {
                var copy = lesson
                if isNew { copy.manual = true }
                p.terms[idx].lessons.append(copy)
            }
        }
    }

    private func deleteLesson(_ lesson: Lesson) {
        let termTitle = store.plan.currentTerm(date).title
        store.update { p in
            guard let idx = p.terms.firstIndex(where: { $0.title == termTitle }) else { return }
            p.terms[idx].lessons.removeAll { $0.id == lesson.id }
        }
    }

    private func removeWeekFromWeeks(_ weeks: String, _ week: Int) -> String {
        var parts: [String] = []
        for raw in weeks.split(separator: ",") {
            let t = String(raw).trimmingCharacters(in: .whitespaces)
            if t.isEmpty { continue }
            let a = Int(t.components(separatedBy: "-").first ?? "") ?? 0
            let b = Int(t.components(separatedBy: "-").last ?? t) ?? a
            if week < a || week > b { parts.append(t) }
            else {
                if a <= week - 1 { parts.append(a == week - 1 ? "\(a)" : "\(a)-\(week - 1)") }
                if week + 1 <= b { parts.append(week + 1 == b ? "\(b)" : "\(week + 1)-\(b)") }
            }
        }
        return parts.joined(separator: ",")
    }

    private func skipWeekForCurrentDate(_ lesson: Lesson) {
        let term = store.plan.currentTerm(date)
        let week = term.week(date)
        let old = lesson.weeks
        let next = removeWeekFromWeeks(old, week)
        if next == old { router.showToast("该周没有这门课"); return }
        let backup = store.plan
        store.update { p in
            guard let ti = p.terms.firstIndex(where: { $0.title == term.title }) else { return }
            guard let li = p.terms[ti].lessons.firstIndex(where: { $0.id == lesson.id }) else { return }
            p.terms[ti].lessons[li].weeks = next
        }
        router.showUndo("已停课：\(lesson.name)（第\(week)周已移除）") { store.replace(backup) }
    }

    private func rescheduleLesson(_ lesson: Lesson, to target: Date, first: Int, last: Int) {
        let term = store.plan.currentTerm(date)
        let origWeek = term.week(date)
        let backup = store.plan
        store.update { p in
            guard let ti = p.terms.firstIndex(where: { $0.title == term.title }) else { return }
            guard let li = p.terms[ti].lessons.firstIndex(where: { $0.id == lesson.id }) else { return }
            p.terms[ti].lessons[li].weeks = removeWeekFromWeeks(p.terms[ti].lessons[li].weeks, origWeek)
            var moved = p.terms[ti].lessons[li]
            moved.id = UUID().uuidString
            moved.weeks = "1-\(term.count)"
            moved.first = first
            moved.last = last
            moved.day = HubDate.weekday(target)
            moved.date = HubDate.string(target)
            moved.manual = true
            p.terms[ti].lessons.append(moved)
        }
        router.showUndo("已调课：\(lesson.name) → \(HubDate.string(target)) 第\(first)-\(last)节") { store.replace(backup) }
    }

    private func skipLesson(_ lesson: Lesson) {
        let termTitle = store.plan.currentTerm(date).title
        let dayText = HubDate.string(date)
        store.update { p in
            guard let idx = p.terms.firstIndex(where: { $0.title == termTitle }) else { return }
            guard let lidx = p.terms[idx].lessons.firstIndex(where: { $0.id == lesson.id }) else { return }
            if !p.terms[idx].lessons[lidx].skip.contains(dayText) {
                p.terms[idx].lessons[lidx].skip.append(dayText)
            }
        }
        router.showUndo("已停课：\(lesson.name)（\(dayText)）") {
            store.update { p in
                guard let idx = p.terms.firstIndex(where: { $0.title == termTitle }) else { return }
                guard let lidx = p.terms[idx].lessons.firstIndex(where: { $0.id == lesson.id }) else { return }
                p.terms[idx].lessons[lidx].skip.removeAll { $0 == dayText }
            }
        }
    }
}

enum ScheduleActionIOS: Identifiable {
    case menu(Lesson)
    case reschedule(Lesson)
    var id: String {
        switch self {
        case .menu(let l): return "menu-\(l.id)"
        case .reschedule(let l): return "resched-\(l.id)"
        }
    }
}

struct LessonActionMenuIOS: View {
    let lesson: Lesson
    let week: Int
    let palette: HubPalette
    let onCancel: () -> Void
    let onSkip: () -> Void
    let onReschedule: () -> Void

    var body: some View {
        NavigationView {
            VStack(alignment: .leading, spacing: 12) {
                Text(lesson.name).font(.system(size: 18, weight: .bold)).foregroundColor(palette.fg)
                Text("第\(lesson.first)-\(lesson.last)节 · 周\(HubTimes.weekNames[max(0, min(6, lesson.day - 1))]) · 第\(week)周 · \(lesson.weeks)周")
                    .font(.system(size: 13)).foregroundColor(palette.secondary)
                if !lesson.room.isEmpty { Text("教室：\(lesson.room)").font(.system(size: 13)).foregroundColor(palette.secondary) }
                if !lesson.teacher.isEmpty { Text("教师：\(lesson.teacher)").font(.system(size: 13)).foregroundColor(palette.secondary) }
                Spacer()
                Button(action: onSkip) {
                    Text("停课")
                        .font(.system(size: 15, weight: .semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(Color(hex: 0xD64545).opacity(0.10))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(hex: 0xD64545).opacity(0.65), lineWidth: 1))
                        .cornerRadius(12)
                        .foregroundColor(Color(hex: 0xD64545))
                }.buttonStyle(PlainButtonStyle())
                Button(action: onReschedule) {
                    Text("调课").frame(maxWidth: .infinity).padding(.vertical, 12).background(palette.accent).cornerRadius(12).foregroundColor(.white)
                }.buttonStyle(PlainButtonStyle())
                Button("取消") { onCancel() }.frame(maxWidth: .infinity).foregroundColor(palette.secondary)
            }
            .padding(20)
            .navigationTitle("课程操作")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

struct RescheduleIOS: View {
    let lesson: Lesson
    let baseDate: Date
    let term: Term
    let palette: HubPalette
    let onCancel: () -> Void
    let onApply: (Date, Int, Int) -> Void
    @State private var targetDate: Date
    @State private var first: Int
    @State private var last: Int

    init(lesson: Lesson, baseDate: Date, term: Term, palette: HubPalette, onCancel: @escaping () -> Void, onApply: @escaping (Date, Int, Int) -> Void) {
        self.lesson = lesson
        self.baseDate = baseDate
        self.term = term
        self.palette = palette
        self.onCancel = onCancel
        self.onApply = onApply
        // 默认目标按「这门课自己的星期」来：单次课程用其日期，周课用当前教学周里该课的星期几
        let week = term.week(baseDate)
        let weekMonday = HubDate.add(term.firstMonday, days: (week - 1) * 7)
        let lessonDay = max(0, min(6, lesson.day - 1))
        let defaultDate = HubDate.parse(lesson.date) ?? HubDate.add(weekMonday, days: lessonDay)
        _targetDate = State(initialValue: defaultDate)
        _first = State(initialValue: lesson.first)
        _last = State(initialValue: lesson.last)
    }

    var body: some View {
        let week = term.week(targetDate)
        let monday = HubDate.monday(targetDate)
        let originalWeek = HubDate.parse(lesson.date).map { term.week($0) } ?? term.week(baseDate)
        NavigationView {
            Form {
                Section {
                    Text("原：第\(originalWeek)周 · 星期\(HubTimes.weekNames[max(0, min(6, lesson.day - 1))]) · 第\(lesson.first)-\(lesson.last)节")
                        .font(.system(size: 12))
                        .foregroundColor(palette.secondary)
                }
                Section(header: Text("目标周次 / 日期（同步）")) {
                    HStack {
                        Button(action: { targetDate = HubDate.add(targetDate, days: -7) }) {
                            Text("◀ 上一周").font(.system(size: 13))
                        }.buttonStyle(BorderlessButtonStyle())
                        Spacer()
                        Text("第\(week)周 · 星期\(HubTimes.weekNames[HubDate.weekday(targetDate) - 1])").font(.system(size: 14, weight: .semibold))
                        Spacer()
                        Button(action: { targetDate = HubDate.add(targetDate, days: 7) }) {
                            Text("下一周 ▶").font(.system(size: 13))
                        }.buttonStyle(BorderlessButtonStyle())
                    }
                    HStack(spacing: 4) {
                        ForEach(0..<7, id: \.self) { i in
                            Button(action: { targetDate = HubDate.add(monday, days: i) }) {
                                Text(HubTimes.weekNames[i])
                                    .font(.system(size: 12, weight: targetDate == HubDate.add(monday, days: i) ? .bold : .regular))
                                    .frame(maxWidth: .infinity, minHeight: 32)
                                    .foregroundColor(targetDate == HubDate.add(monday, days: i) ? palette.accent : palette.secondary)
                                    .background(
                                        RoundedRectangle(cornerRadius: 8)
                                            .fill(targetDate == HubDate.add(monday, days: i) ? palette.accent.opacity(0.12) : Color.clear)
                                    )
                            }
                            .buttonStyle(BorderlessButtonStyle())
                        }
                    }
                    DatePicker("具体日期", selection: $targetDate, displayedComponents: .date)
                }
                Section(header: Text("课程节次")) {
                    Stepper("开始节次：第\(first)节", value: $first, in: 1...13)
                    Stepper("结束节次：第\(last)节", value: $last, in: max(first, 1)...13)
                }
                Section {
                    Text("调课后原周次会移除该课程，并新增目标日期/节次的一次性课程；可撤销。")
                        .font(.system(size: 12)).foregroundColor(palette.secondary)
                    HStack(spacing: 12) {
                        Button(action: onCancel) {
                            Text("取消")
                                .font(.system(size: 15, weight: .medium))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(RoundedRectangle(cornerRadius: 12).fill(palette.surface))
                                .overlay(RoundedRectangle(cornerRadius: 12).stroke(palette.secondary.opacity(0.35), lineWidth: 1))
                                .foregroundColor(palette.secondary)
                        }
                        .buttonStyle(BorderlessButtonStyle())
                        Button(action: {
                            if last < first { last = first }
                            onApply(targetDate, first, last)
                        }) {
                            Text("确认调课")
                                .font(.system(size: 15, weight: .semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(RoundedRectangle(cornerRadius: 12).fill(palette.accent))
                                .foregroundColor(.white)
                        }
                        .buttonStyle(BorderlessButtonStyle())
                    }
                    .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
                }
            }
            .navigationTitle("调课")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

// MARK: - 重叠课程列表 & 课程预览

struct OverlapListView: View {
    let block: CourseBlock
    let palette: HubPalette
    let onEdit: (Lesson) -> Void
    let onClose: () -> Void

    var body: some View {
        NavigationView {
            List(block.lessons.indices, id: \.self) { i in
                let l = block.lessons[i].lesson
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(l.name).font(.system(size: 14, weight: .semibold)).foregroundColor(palette.fg)
                        Text("第\(l.first)-\(l.last)节 · \(l.weeks)周\(l.room.isEmpty ? "" : " · \(l.room)")")
                            .font(.system(size: 11))
                            .foregroundColor(palette.secondary)
                        if !l.teacher.isEmpty {
                            Text("教师：\(l.teacher)").font(.system(size: 11)).foregroundColor(palette.secondary)
                        }
                    }
                    Spacer()
                    Button("编辑") { onEdit(l) }
                        .font(.system(size: 13))
                        .foregroundColor(palette.accent)
                }
            }
            .listStyle(PlainListStyle())
            .navigationTitle("重叠课程")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(trailing: Button("关闭") { onClose() })
        }
    }
}

struct CoursePreviewCard: View {
    let lesson: Lesson
    let palette: HubPalette
    let onClose: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(lesson.name).font(.system(size: 18, weight: .bold)).foregroundColor(palette.fg)
            Text("第\(lesson.first)-\(lesson.last)节 · \(lesson.timeText)").font(.system(size: 13)).foregroundColor(palette.secondary)
            if !lesson.room.isEmpty {
                Text("教室：\(lesson.room)").font(.system(size: 13)).foregroundColor(palette.fg)
            }
            if !lesson.teacher.isEmpty {
                Text("教师：\(lesson.teacher)").font(.system(size: 13)).foregroundColor(palette.fg)
            }
            Text(lesson.date.isEmpty ? "周次：\(lesson.weeks)（\(lesson.parity == 0 ? "全周" : (lesson.parity == 1 ? "单周" : "双周"))）" : "单次课程：\(lesson.date)")
                .font(.system(size: 13))
                .foregroundColor(palette.fg)
            if !lesson.note.isEmpty {
                Text("备注：\(lesson.note)").font(.system(size: 13)).foregroundColor(palette.secondary)
            }
            HStack {
                Spacer()
                Button("关闭") { onClose() }.foregroundColor(palette.accent)
            }
            .padding(.top, 6)
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(22)
        .padding(24)
    }
}
