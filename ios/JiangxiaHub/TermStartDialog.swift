import SwiftUI

struct TermStartDialogView: View {
    let term: Term
    let palette: HubPalette
    let onApply: (Date) -> Void
    let onDismiss: () -> Void

    @State private var selected: Date
    @State private var monthStart: Date

    init(term: Term, palette: HubPalette, onApply: @escaping (Date) -> Void, onDismiss: @escaping () -> Void) {
        self.term = term
        self.palette = palette
        self.onApply = onApply
        self.onDismiss = onDismiss
        let initial = HubDate.parse(term.start) ?? HubDate.today
        _selected = State(initialValue: initial)
        _monthStart = State(initialValue: HubDate.monthStart(initial))
    }

    private var today: Date { HubDate.today }

    private var weekText: String {
        let startMonday = HubDate.monday(selected)
        let calculated = HubDate.floorDiv(HubDate.dayDiff(startMonday, today), 7) + 1
        if calculated < 1 {
            return "按此日期尚未开学（第 1 周从 \(HubDate.string(startMonday)) 开始）"
        } else if calculated > term.count {
            return "按此日期已到第 \(calculated) 周，超过本学期 \(term.count) 周"
        } else {
            return "按此日期，今天是第 \(calculated) 周"
        }
    }

    private var monthTitle: String {
        let comps = HubDate.cal.dateComponents([.year, .month], from: monthStart)
        return "\(comps.year ?? 0)年\(comps.month ?? 0)月"
    }

    private var cells: [Date?] {
        let days = HubDate.daysInMonth(monthStart)
        let offset = HubDate.weekday(monthStart) - 1
        var out: [Date?] = Array(repeating: nil, count: offset)
        for d in 0..<days { out.append(HubDate.add(monthStart, days: d)) }
        while out.count % 7 != 0 { out.append(nil) }
        return out
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("设定开学日期")
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(palette.fg)
            Text("一般为2月22日或8月31日，具体以学校校历为准")
                .font(.system(size: 12))
                .foregroundColor(.gray)
            Text(weekText)
                .font(.system(size: 14, weight: .medium))
                .foregroundColor(palette.fg)
                .padding(.vertical, 4)

            HStack {
                Button(action: { monthStart = HubDate.monthStart(HubDate.add(monthStart, days: -1)) }) {
                    Text("‹").font(.system(size: 24)).foregroundColor(palette.fg)
                }
                Spacer()
                Text(monthTitle).font(.system(size: 15, weight: .semibold)).foregroundColor(palette.fg)
                Spacer()
                Button(action: { monthStart = HubDate.monthStart(HubDate.add(monthStart, days: 32)) }) {
                    Text("›").font(.system(size: 24)).foregroundColor(palette.fg)
                }
            }

            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 0), count: 7), spacing: 0) {
                ForEach(HubTimes.weekNames.indices, id: \.self) { i in
                    Text(HubTimes.weekNames[i])
                        .font(.system(size: 12))
                        .foregroundColor(.gray)
                        .frame(maxWidth: .infinity)
                }
                ForEach(cells.indices, id: \.self) { i in
                    if let day = cells[i] {
                        let isSelected = HubDate.string(day) == HubDate.string(selected)
                        let isToday = HubDate.string(day) == HubDate.string(today)
                        Button(action: { selected = day }) {
                            Text("\(HubDate.cal.component(.day, from: day))")
                                .font(.system(size: 13, weight: (isSelected || isToday) ? .semibold : .regular))
                                .foregroundColor(isSelected ? .white : (isToday ? palette.accent : palette.fg))
                                .frame(width: 34, height: 34)
                                .background(isSelected ? palette.accent : Color.clear)
                                .clipShape(Circle())
                                .frame(height: 40)
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(PlainButtonStyle())
                    } else {
                        Color.clear.frame(height: 40)
                    }
                }
            }

            HStack {
                Spacer()
                Button("取消") { onDismiss() }
                    .font(.system(size: 14))
                    .foregroundColor(palette.secondary)
                    .padding(.trailing, 8)
                Button("采用该日期") { onApply(selected) }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(palette.accent)
            }
            .padding(.top, 4)
        }
        .padding(18)
        .background(palette.surface)
        .cornerRadius(26)
        .padding(20)
    }
}
