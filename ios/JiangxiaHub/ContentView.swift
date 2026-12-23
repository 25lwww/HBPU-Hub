import SwiftUI
import UIKit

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
            .onChange(of: router.tab) { _ in
                if store.plan.haptic {
                    let g = UIImpactFeedbackGenerator(style: .light)
                    g.prepare()
                    g.impactOccurred()
                }
            }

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
    }
}
