import SwiftUI

func serviceSymbol(_ name: String) -> String {
    switch name {
    case "趣智校园": return "drop.fill"
    case "志愿汇": return "heart.fill"
    case "运动世界": return "figure.walk"
    case "慧新易校": return "bolt.fill"
    case "胖乖生活": return "drop.fill"
    case "图书馆预约": return "book"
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
    default: return "square.grid.2x2.fill"
    }
}

struct LifeTile: View {
    let name: String
    let subtitle: String
    let palette: HubPalette
    let onTap: () -> Void
    var onLongPress: (() -> Void)? = nil

    var body: some View {
        HStack(spacing: 9) {
            Image(systemName: serviceSymbol(name))
                .font(.system(size: 19))
                .foregroundColor(palette.accent)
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
            }
            Spacer(minLength: 0)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surface)
        .cornerRadius(20)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .simultaneousGesture(LongPressGesture(minimumDuration: 0.45).onEnded { _ in onLongPress?() })
    }
}

struct LifeView: View {
    @EnvironmentObject var store: PlanStore
    @EnvironmentObject var router: HubRouter
    @Environment(\.colorScheme) private var scheme

    private let items: [(String, String)] = [
        ("趣智校园", "宿舍洗澡/智慧饮水"),
        ("志愿汇", "活动 · 签到 · 工时"),
        ("运动世界", "真实跑步 · 官方直传"),
        ("慧新易校", "电费查询 · 余额提醒"),
        ("胖乖生活", "洗衣洗鞋 · 设备查询"),
        ("图书馆预约", "选座 · 签到 · 预约"),
        ("教务系统", "成绩 · 课表 · GPA"),
        ("快递取件", "取件 / 身份码"),
        ("宿舍购电", "智慧后勤服务大厅"),
        ("网上办事大厅", "选课 · 成绩 · 考试"),
        ("必备指南", "地图 / 校历"),
        ("学校官网", "湖北理工学院")
    ]

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 9), GridItem(.flexible(), spacing: 9)], spacing: 9) {
                ForEach(items, id: \.0) { item in
                    LifeTile(name: item.0, subtitle: item.1, palette: palette,
                             onTap: { router.open(item.0) })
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
