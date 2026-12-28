import SwiftUI
import UIKit

enum HubSheet: Identifiable {
    case qizhi
    case express
    case guides
    case jwxtLogin
    case jwxtTool(String)
    case jwxtGrades
    case jwxtExams
    case zhiyuanhui
    case credit
    case dormPower
    case lexSettings
    case pangguai
    case sportWorld
    case library

    var id: String {
        switch self {
        case .qizhi: return "qizhi"
        case .express: return "express"
        case .guides: return "guides"
        case .jwxtLogin: return "jwxtLogin"
        case .jwxtTool(let t): return "jwxtTool-\(t)"
        case .jwxtGrades: return "jwxtGrades"
        case .jwxtExams: return "jwxtExams"
        case .zhiyuanhui: return "zhiyuanhui"
        case .credit: return "credit"
        case .dormPower: return "dormPower"
        case .lexSettings: return "lexSettings"
        case .pangguai: return "pangguai"
        case .sportWorld: return "sportWorld"
        case .library: return "library"
        }
    }
}

struct HubSheetView: View {
    let sheet: HubSheet
    @EnvironmentObject var store: PlanStore
    @EnvironmentObject var router: HubRouter
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Group {
        switch sheet {
        case .qizhi: QizhiHomeView()
        case .express: ExpressView()
        case .guides: GuidesView()
        case .jwxtLogin: JwxtLoginView()
        case .jwxtTool(let title): JwxtToolView(title: title)
        case .jwxtGrades: JwxtDataView(mode: .grades)
        case .jwxtExams: JwxtDataView(mode: .exams)
        case .zhiyuanhui: ZhiyuanhuiView()
        case .credit: CreditView()
        case .dormPower: DormPowerView()
        case .lexSettings: LexiaotongSettingsView()
        case .pangguai: PangguaiView()
        case .sportWorld: SportWorldView()
        case .library: LibraryView()
        }
        }
        .onAppear { applyHubBarAppearanceDeferred(hubBarPalette(store.plan.theme)) }
        .onChange(of: scheme) { _ in applyHubBarAppearanceDeferred(hubBarPalette(store.plan.theme)) }
        .onChange(of: store.plan.theme) { _ in applyHubBarAppearanceDeferred(hubBarPalette(store.plan.theme)) }
    }
}

final class HubRouter: ObservableObject {
    @Published var tab: Int = 0
    @Published var focusLessonId: String?
    @Published var focusDate: Date?
    @Published var sheet: HubSheet?
    @Published var toast: String?
    @Published var undo: UndoToast?

    private var undoWork: DispatchWorkItem?

    /// 带「撤销」按钮的提示，5 秒后自动消失（课表长按停课用）
    func showUndo(_ message: String, action: @escaping () -> Void) {
        undoWork?.cancel()
        undo = UndoToast(message: message, action: action)
        let w = DispatchWorkItem { [weak self] in self?.undo = nil }
        undoWork = w
        DispatchQueue.main.asyncAfter(deadline: .now() + 5, execute: w)
    }

    func dismissUndo() {
        undoWork?.cancel()
        undo = nil
    }

    private var dismissWork: DispatchWorkItem?

    func showToast(_ message: String?) {
        guard let message = message, !message.isEmpty else { return }
        toast = message
        dismissWork?.cancel()
        let work = DispatchWorkItem { [weak self] in self?.toast = nil }
        dismissWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 3.2, execute: work)
    }

    func open(_ name: String) {
        switch name {
        case "首页": tab = 0
        case "课表": tab = 1
        case "生活": tab = 2
        case "我的": tab = 3
        case "趣智校园": sheet = .qizhi
        case "快递取件", "快递取件码": sheet = .express
        case "必备指南": sheet = .guides
        case "教务系统": sheet = .jwxtLogin
        case "网上办事大厅": sheet = .jwxtTool("网上办事大厅")
        case "学校官网": sheet = .jwxtTool("学校官网")
        case "成绩查询": sheet = .jwxtGrades
        case "考试安排": sheet = .jwxtExams
        case "志愿汇": sheet = .zhiyuanhui
        case "胖乖生活": sheet = .pangguai
        case "运动世界": sheet = .sportWorld
        case "图书馆预约": sheet = .library
        case "查看学分": sheet = .credit
        case "宿舍电量查询": sheet = .dormPower
        case "智子校园": showToast(LifeLinks.openInWechatWeb(LifeLinks.ZHIZI))
        case "乐校通": showToast(LifeLinks.jumpLexiaotong())
        case "乐校通设置": sheet = .lexSettings
        case "宿舍购电":
            let ok = LifeLinks.openWechatApp()
            showToast(ok ? "购电入口：公众号->福建江夏学院->服务->智慧服务大厅->宿舍购电" : "未检测到微信，请先安装微信")
        case "故障报修":
            let ok = LifeLinks.openWechatApp()
            showToast(ok ? "报修入口：公众号->福建江夏学院->服务->智慧服务大厅->在线报修" : "未检测到微信，请先安装微信")
        case "第二课堂": showToast(LifeLinks.openInWechatWeb(LifeLinks.DEKT))
        case "学生缴费": showToast(LifeLinks.openInWechatWeb(LifeLinks.PAYMENT))
        default: tab = 2
        }
    }
}

// MARK: - 常用小组件

struct SectionHeader: View {
    let title: String
    var action: String? = nil
    var onAction: (() -> Void)? = nil
    let palette: HubPalette
    var trailing: String? = nil
    var onTrailing: (() -> Void)? = nil

    var body: some View {
        HStack {
            Text(title)
                .font(.system(size: 17, weight: .bold))
                .foregroundColor(palette.fg)
            Spacer()
            if let action = action, let onAction = onAction {
                Button(action: onAction) {
                    Text(action).font(.system(size: 12))
                }
                .foregroundColor(palette.accent)
            }
            if let trailing = trailing, let onTrailing = onTrailing {
                Button(action: onTrailing) {
                    Text(trailing).font(.system(size: 12))
                }
                .foregroundColor(palette.accent)
                .padding(.leading, 8)
            }
        }
        .padding(.bottom, 10)
    }
}

struct ToastOverlay: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.system(size: 13))
            .foregroundColor(.white)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(Color.black.opacity(0.82))
            .cornerRadius(12)
            .padding(.horizontal, 32)
            .padding(.bottom, 90)
    }
}

struct UndoToast: Identifiable {
    let id = UUID()
    let message: String
    let action: () -> Void
}
