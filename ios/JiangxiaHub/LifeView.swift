import SwiftUI

func serviceSymbol(_ name: String) -> String {
    switch name {
    case "胖乖生活": return "washer.fill"
    case "运动世界": return "figure.run"
    case "图书馆预约": return "book.closed.fill"
    case "趣智校园": return "drop.fill"
    case "快递取件", "快递取件码": return "shippingbox.fill"
    case "乐校通": return "drop.triangle.fill"
    case "宿舍购电": return "bolt.fill"
    case "故障报修": return "wrench.fill"
    case "教务系统": return "building.columns.fill"
    case "网上办事大厅": return "building.2.fill"
    case "学校官网": return "globe"
    case "第二课堂": return "graduationcap.fill"
    case "学生缴费": return "yensign.circle.fill"
    case "必备指南": return "map.fill"
    case "成绩查询": return "chart.bar.fill"
    case "考试安排": return "calendar.badge.clock"
    case "志愿汇": return "hands.sparkles.fill"
    case "查看学分": return "checkmark.seal.fill"
    case "宿舍电量查询": return "bolt.fill"
    case "智子校园": return "square.grid.2x2.fill"
    default: return "square.grid.2x2.fill"
    }
}

private func lifeTone(_ name: String) -> Color {
    switch name {
    case "胖乖生活": return Color(hex: 0x0EA5E9)
    case "运动世界": return Color(hex: 0xEF4444)
    case "图书馆预约": return Color(hex: 0x6366F1)
    case "趣智校园": return Color(hex: 0x3B82F6)
    case "乐校通": return Color(hex: 0x14B8A6)
    case "快递取件": return Color(hex: 0xF59E0B)
    case "志愿汇": return Color(hex: 0xEC4899)
    case "成绩查询": return Color(hex: 0x8B5CF6)
    case "考试安排": return Color(hex: 0x0EA5E9)
    case "查看学分": return Color(hex: 0x22C55E)
    case "宿舍电量查询": return Color(hex: 0xE07A2D)
    case "教务系统": return Color(hex: 0x6366F1)
    case "网上办事大厅": return Color(hex: 0x3B82F6)
    case "学生缴费": return Color(hex: 0x14B8A6)
    case "必备指南": return Color(hex: 0xF59E0B)
    case "智子校园": return Color(hex: 0x8B5CF6)
    case "学校官网": return Color(hex: 0x0EA5E9)
    default: return Color(hex: 0x5577D8)
    }
}

struct LifeTile: View {
    let name: String
    let subtitle: String
    let palette: HubPalette
    let onTap: () -> Void
    var onLongPress: (() -> Void)? = nil

    var body: some View {
        Button(action: onTap) {
        HStack(spacing: 9) {
            Image(systemName: serviceSymbol(name))
                .font(.system(size: 19))
                .foregroundColor(lifeTone(name))
                .frame(width: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(name)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(palette.fg)
                    .lineLimit(1)
                Text(subtitle)
                    .font(.system(size: 11))
                    .foregroundColor(palette.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
            }
            Spacer(minLength: 0)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .overlay(RoundedRectangle(cornerRadius: 20).fill(lifeTone(name).opacity(0.10)))
        .cornerRadius(20)
        .contentShape(Rectangle())
        }
        .buttonStyle(PlainButtonStyle())
        .simultaneousGesture(LongPressGesture(minimumDuration: 0.45).onEnded { _ in onLongPress?() })
    }
}

struct LifeView: View {
    @EnvironmentObject var store: PlanStore
    @EnvironmentObject var router: HubRouter
    @Environment(\.colorScheme) private var scheme

    private let groups: [(String, [(String, String)])] = [
        ("学习教务", [("成绩查询", "教务成绩"), ("考试安排", "教务考试"), ("教务系统", "选课/查询/教评")]),
        ("校园服务", [("志愿汇", "活动 · 签到 · 工时"), ("运动世界", "跑步记录 / 校园跑"), ("图书馆预约", "座位预约 / 签到"), ("网上办事大厅", "图书检索/校园卡"), ("必备指南", "地图 / 校历")]),
        ("生活工具", [("胖乖生活", "洗衣 / 洗鞋 / 设备查询"), ("趣智校园", "淋浴 · 饮水"), ("快递取件", "取件 / 身份码"), ("宿舍电量查询", "慧新易校 · 低电预警")])
    ]

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                ForEach(groups, id: \.0) { group in
                    Text(group.0).font(.system(size: 15, weight: .semibold)).foregroundColor(palette.secondary)
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 9), GridItem(.flexible(), spacing: 9)], spacing: 9) {
                        ForEach(group.1, id: \.0) { item in
                            LifeTile(name: item.0, subtitle: item.1, palette: palette,
                                     onTap: { router.open(item.0) },
                                     onLongPress: item.0 == "乐校通" ? { router.sheet = .lexSettings } : nil)
                        }
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.top, 12)
            .padding(.bottom, 24)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationBarTitle("校园生活", displayMode: .large)
    }
}
