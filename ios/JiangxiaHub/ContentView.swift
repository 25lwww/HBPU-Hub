import SwiftUI
import UIKit

private func makeNavAppearance(_ palette: HubPalette) -> UINavigationBarAppearance {
    let a = UINavigationBarAppearance()
    a.configureWithOpaqueBackground()
    a.backgroundColor = UIColor(palette.bg)
    a.titleTextAttributes = [.foregroundColor: UIColor(palette.fg)]
    a.largeTitleTextAttributes = [.foregroundColor: UIColor(palette.fg)]
    return a
}

private func makeTabAppearance(_ palette: HubPalette) -> UITabBarAppearance {
    let a = UITabBarAppearance()
    a.configureWithOpaqueBackground()
    a.backgroundColor = UIColor(palette.surface)
    for item in [a.stackedLayoutAppearance, a.inlineLayoutAppearance, a.compactInlineLayoutAppearance] {
        item.normal.iconColor = UIColor(palette.secondary)
        item.normal.titleTextAttributes = [.foregroundColor: UIColor(palette.secondary)]
        item.selected.iconColor = UIColor(palette.accent)
        item.selected.titleTextAttributes = [.foregroundColor: UIColor(palette.accent)]
    }
    return a
}

private func applyBarAppearanceRecursively(_ vc: UIViewController?, nav: UINavigationBarAppearance, tab: UITabBarAppearance, accent: UIColor) {
    guard let vc = vc else { return }
    if let navVC = vc as? UINavigationController {
        navVC.navigationBar.standardAppearance = nav
        navVC.navigationBar.scrollEdgeAppearance = nav
        navVC.navigationBar.compactAppearance = nav
        navVC.navigationBar.tintColor = accent
        navVC.navigationBar.backgroundColor = nav.backgroundColor
    }
    if let tabVC = vc as? UITabBarController {
        tabVC.tabBar.standardAppearance = tab
        if #available(iOS 15.0, *) { tabVC.tabBar.scrollEdgeAppearance = tab }
        tabVC.tabBar.backgroundColor = tab.backgroundColor
    }
    for child in vc.children { applyBarAppearanceRecursively(child, nav: nav, tab: tab, accent: accent) }
    applyBarAppearanceRecursively(vc.presentedViewController, nav: nav, tab: tab, accent: accent)
}

func applyHubBarAppearance(_ palette: HubPalette) {
    let nav = UINavigationBar.appearance()
    let navAppearance = makeNavAppearance(palette)
    nav.standardAppearance = navAppearance
    nav.scrollEdgeAppearance = navAppearance
    nav.compactAppearance = navAppearance
    nav.tintColor = UIColor(palette.accent)

    let tab = UITabBar.appearance()
    let tabAppearance = makeTabAppearance(palette)
    tab.standardAppearance = tabAppearance
    if #available(iOS 15.0, *) { tab.scrollEdgeAppearance = tabAppearance }

    // 当前已经创建的 UINavigationController / UITabBarController 不会因为 appearance 变化自动重绘，
    // 需要直接刷新，否则切换深浅主题后“我的”等页面的顶部栏会停留旧颜色。
    let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap { $0.windows }
    for window in windows {
        applyBarAppearanceRecursively(window.rootViewController, nav: navAppearance, tab: tabAppearance, accent: UIColor(palette.accent))
    }
}

/// 栏外观必须使用当前真实窗口外观：跟随系统时不能依赖可能滞后的 SwiftUI colorScheme。
func hubBarPalette(_ theme: Int) -> HubPalette {
    if theme == 1 { return .dark }
    if theme == 2 { return .light }
    let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap { $0.windows }
    let style = (windows.first(where: { $0.isKeyWindow }) ?? windows.first)?.traitCollection.userInterfaceStyle ?? .unspecified
    return style == .dark ? .dark : .light
}

func applyHubBarAppearanceDeferred(_ palette: HubPalette) {
    applyHubBarAppearance(palette)
    DispatchQueue.main.async { applyHubBarAppearance(palette) }
}

struct ContentView: View {
    @EnvironmentObject var store: PlanStore
    @StateObject private var router = HubRouter()
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ZStack(alignment: .bottom) {
            TabView(selection: $router.tab) {
                NavigationView {
                    HomeView()
                }
                .navigationViewStyle(StackNavigationViewStyle())
                .tabItem { Label("首页", systemImage: "house") }
                .tag(0)

                NavigationView {
                    ScheduleView()
                }
                .navigationViewStyle(StackNavigationViewStyle())
                .tabItem { Label("课表", systemImage: "calendar") }
                .tag(1)

                NavigationView {
                    LifeView()
                }
                .navigationViewStyle(StackNavigationViewStyle())
                .tabItem { Label("生活", systemImage: "square.grid.2x2") }
                .tag(2)

                NavigationView {
                    MeView()
                }
                .navigationViewStyle(StackNavigationViewStyle())
                .tabItem { Label("我的", systemImage: "person") }
                .tag(3)
            }
            .accentColor(palette.accent)

            if let undo = router.undo {
                HStack(spacing: 12) {
                    Text(undo.message)
                        .font(.system(size: 13))
                        .foregroundColor(.white)
                    Button("撤销") {
                        undo.action()
                        router.dismissUndo()
                    }
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(.yellow)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(Color.black.opacity(0.82))
                .cornerRadius(12)
                .padding(.horizontal, 24)
                .padding(.bottom, 90)
            } else if let toast = router.toast {
                ToastOverlay(text: toast)
                    .transition(.opacity)
            }
        }
        .environmentObject(router)
        .sheet(item: $router.sheet) { sheet in
            HubSheetView(sheet: sheet)
                .environmentObject(store)
                .environmentObject(router)
        }
        .onAppear {
            applyHubBarAppearanceDeferred(hubBarPalette(store.plan.theme))
            ReminderCenter.shared.authorizationStatus { status in
                if status == .notDetermined {
                    ReminderCenter.shared.requestAuthorization { _ in
                        ReminderCenter.shared.reschedule(plan: store.plan)
                    }
                } else {
                    ReminderCenter.shared.reschedule(plan: store.plan)
                }
            }
        }
        .onChange(of: scheme) { _ in
            applyHubBarAppearanceDeferred(hubBarPalette(store.plan.theme))
        }
        .onChange(of: store.plan.theme) { _ in
            applyHubBarAppearanceDeferred(hubBarPalette(store.plan.theme))
        }
    }
}
