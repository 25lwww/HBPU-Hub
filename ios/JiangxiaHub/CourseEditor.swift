import SwiftUI

struct CourseEditorView: View {
    let initial: Lesson
    let isNew: Bool
    let palette: HubPalette
    let termTitle: String
    let onSave: (Lesson) -> Void
    let onDelete: () -> Void
    let onClose: () -> Void

    @State private var name: String
    @State private var room: String
    @State private var teacher: String
    @State private var weeks: String
    @State private var day: Int
    @State private var first: Int
    @State private var last: Int
    @State private var date: String
    @State private var parity: Int
    @State private var color: Int
    @State private var note: String
    @State private var singleMode: Bool
    @State private var validationMessage: String = ""

    init(lesson: Lesson, isNew: Bool, termTitle: String, palette: HubPalette,
         onSave: @escaping (Lesson) -> Void, onDelete: @escaping () -> Void, onClose: @escaping () -> Void) {
        self.initial = lesson
        self.isNew = isNew
        self.termTitle = termTitle
        self.palette = palette
        self.onSave = onSave
        self.onDelete = onDelete
        self.onClose = onClose
        let single = !lesson.date.isEmpty
        _name = State(initialValue: lesson.name)
        _room = State(initialValue: lesson.room)
        _teacher = State(initialValue: lesson.teacher)
        _weeks = State(initialValue: lesson.weeks)
        _day = State(initialValue: lesson.day)
        _first = State(initialValue: lesson.first)
        _last = State(initialValue: lesson.last)
        _date = State(initialValue: single ? lesson.date : HubDate.string(HubDate.today))
        _parity = State(initialValue: lesson.parity)
        _color = State(initialValue: single ? lesson.color : (lesson.name.isEmpty ? stableColor(lesson.id) : lesson.color))
        _note = State(initialValue: lesson.note)
        _singleMode = State(initialValue: single)
    }

    private let colorNames = HubTimes.colorNames

    var body: some View {
        NavigationView {
            Form {
                Section {
                    TextField("课程名称", text: $name)
                    TextField("上课地点", text: $room)
                    TextField("任课老师", text: $teacher)
                }
                Section {
                    Toggle("单次课程", isOn: $singleMode)
                    if singleMode {
                        TextField("单次日期 YYYY-MM-DD", text: $date)
                            .keyboardType(.numbersAndPunctuation)
                            .autocapitalization(.none)
                    } else {
                        Picker("星期", selection: $day) {
                            ForEach(1...7, id: \.self) { n in
                                Text("周\(HubTimes.weekNames[n - 1])").tag(n)
                            }
                        }
                        TextField("周次，如 1-6,9-21", text: $weeks)
                            .keyboardType(.numbersAndPunctuation)
                            .autocapitalization(.none)
                        Picker("单双周", selection: $parity) {
                            Text("全周").tag(0)
                            Text("单周").tag(1)
                            Text("双周").tag(2)
                        }
                        .pickerStyle(SegmentedPickerStyle())
                    }
                }
                Section(header: Text("节次范围")) {
                    Picker("开始节次", selection: $first) {
                        ForEach(1...13, id: \.self) { n in Text("第\(n)节").tag(n) }
                    }
                    Picker("结束节次", selection: $last) {
                        ForEach(1...13, id: \.self) { n in Text("第\(n)节").tag(n) }
                    }
                }
                Section(header: Text("课程颜色（新课程默认柔和彩色）")) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(0..<11, id: \.self) { i in
                                Button(action: { color = i }) {
                                    Text(colorNames[i])
                                        .font(.system(size: 12))
                                        .foregroundColor(color == i ? .white : Color(hex: 0x263142))
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 6)
                                        .background(color == i ? Color(hex: 0x5577D8) : courseColor(i).bg)
                                        .cornerRadius(14)
                                }
                                .buttonStyle(PlainButtonStyle())
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
                Section(header: Text("备注")) {
                    TextField("备注（可选）", text: $note)
                }
                if !validationMessage.isEmpty {
                    Section {
                        Text(validationMessage).font(.system(size: 12)).foregroundColor(.red)
                    }
                }
                Text("同门课程的其他上课时间，可分别新增同名时段。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.secondary)
            }
            .navigationTitle(isNew ? "添加课程" : "编辑课程")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(
                leading: Button("取消") { onClose() },
                trailing: HStack(spacing: 12) {
                    if !isNew {
                        Button("删除") { onDelete() }.foregroundColor(.red)
                    }
                    Button("保存") { save() }
                }
            )
        }
    }

    private func save() {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty else { validationMessage = "请填写课程名称"; return }
        guard first <= last else { validationMessage = "结束节次不能早于开始节次"; return }
        let finalDate = singleMode ? date.trimmingCharacters(in: .whitespaces) : ""
        let finalWeeks = singleMode ? initial.weeks : weeks
        guard Lesson.valid(weeks: singleMode ? "1-53" : finalWeeks, date: finalDate, first: first, last: last) else {
            validationMessage = singleMode ? "单次日期格式应为 YYYY-MM-DD" : "周次格式应为 1-6,9-21 这类写法"
            return
        }
        var out = initial
        out.name = trimmedName
        out.room = room.trimmingCharacters(in: .whitespaces)
        out.teacher = teacher.trimmingCharacters(in: .whitespaces)
        out.weeks = finalWeeks
        out.day = day
        out.first = first
        out.last = last
        out.date = finalDate
        out.parity = parity
        out.color = color
        out.note = note
        onSave(out)
    }
}
