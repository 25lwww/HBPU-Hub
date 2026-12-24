import UIKit

/// 全局交互震感：开关由 PlanStore 同步；窗口级 TapGesture 覆盖底部 Tab、按钮、开关、弹窗等所有点击。
final class HubHaptics: NSObject, UIGestureRecognizerDelegate {
    static let shared = HubHaptics()
    var enabled = false
    private var installed = false

    func install() {
        guard !installed else { return }
        installed = true
        NotificationCenter.default.addObserver(self, selector: #selector(windowBecameKey(_:)),
                                               name: UIWindow.didBecomeKeyNotification, object: nil)
        for scene in UIApplication.shared.connectedScenes {
            guard let ws = scene as? UIWindowScene else { continue }
            ws.windows.forEach { attach(to: $0) }
        }
    }

    @objc private func windowBecameKey(_ note: Notification) {
        if let w = note.object as? UIWindow { attach(to: w) }
    }

    private func attach(to window: UIWindow) {
        if window.gestureRecognizers?.contains(where: { $0.name == "hubHaptics" }) == true { return }
        let g = UITapGestureRecognizer(target: self, action: #selector(tapped))
        g.name = "hubHaptics"
        g.cancelsTouchesInView = false
        g.delaysTouchesEnded = false
        g.delegate = self
        window.addGestureRecognizer(g)
    }

    @objc private func tapped() {
        guard enabled else { return }
        let g = UIImpactFeedbackGenerator(style: .light)
        g.prepare()
        g.impactOccurred()
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        true
    }
}
