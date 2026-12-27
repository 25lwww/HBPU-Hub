import SwiftUI
import UIKit
import UserNotifications

@main
struct JiangxiaHubApp: App {
    @StateObject private var store = PlanStore.shared
    @Environment(\.scenePhase) private var scenePhase
    @UIApplicationDelegateAdaptor(HubAppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(store)
                .preferredColorScheme(store.plan.theme == 1 ? .dark : (store.plan.theme == 2 ? .light : nil))
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active {
                store.reload()
                ReminderCenter.shared.reschedule(plan: store.plan)
                JwxtSyncIOS.runIfDue(force: false)
                DormPowerIOS.runIfDue(force: false)
            } else if phase == .background {
                HubBackground.scheduleNextRefresh()
            }
        }
    }
}

final class HubAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        HubBackground.register()
        HubHaptics.shared.install()
        return true
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter,
                                willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .sound])
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter,
                                didReceive response: UNNotificationResponse,
                                withCompletionHandler completionHandler: @escaping () -> Void) {
        completionHandler()
    }
}
