import Foundation
import Combine
import UIKit

extension Plan {
    static func decodeJSON(_ data: Data) throws -> Plan {
        try JSONDecoder().decode(Plan.self, from: data)
    }

    func jsonData() -> Data {
        (try? JSONEncoder().encode(self)) ?? Data()
    }

    /// 与 Android PlanStore.export 一致的字符串格式
    static func export(_ p: Plan) -> String {
        String(data: p.jsonData(), encoding: .utf8) ?? "{}"
    }

    static func parse(_ s: String) throws -> Plan {
        try decodeJSON(Data(s.utf8))
    }

    static func migrated(_ p: Plan) -> Plan {
        var q = p
        if q.terms.contains(where: { $0.count != 25 }) {
            q.terms = q.terms.map { t in
                var n = t
                n.count = 25
                return n
            }
        }
        if q.terms.isEmpty { q.terms = [Term()] }
        return q
    }
}

final class PlanStore: ObservableObject {
    static let shared = PlanStore()

    @Published var plan: Plan
    @Published var revision: Int = 0

    private let fileURL: URL
    private let io = DispatchQueue(label: "edu.fjjxu.hub.planstore")

    private init() {
        let fm = FileManager.default
        let dir = (try? fm.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true))
            ?? fm.temporaryDirectory
        fileURL = dir.appendingPathComponent("plan.json")
        if let data = try? Data(contentsOf: fileURL), let p = try? Plan.decodeJSON(data) {
            plan = Plan.migrated(p)
        } else {
            plan = Plan.fresh()
        }
        HubHaptics.shared.enabled = plan.haptic
    }

    /// 读取磁盘上的最新数据（App 回到前台、或从通知点进来时）
    func reload() {
        guard let data = try? Data(contentsOf: fileURL), let p = try? Plan.decodeJSON(data) else { return }
        let q = Plan.migrated(p)
        if q != plan { plan = q; revision += 1 }
        HubHaptics.shared.enabled = plan.haptic
    }

    func update(_ mutate: (inout Plan) -> Void) {
        var next = plan
        mutate(&next)
        plan = Plan.migrated(next)
        persist()
    }

    func replace(_ next: Plan) {
        plan = Plan.migrated(next)
        persist()
    }

    /// 备份恢复：覆盖或按学期名合并（同名学期采用备份）
    func apply(_ incoming: Plan, merge: Bool) {
        if merge {
            let merged = plan.terms.filter { old in !incoming.terms.contains(where: { $0.title == old.title }) } + incoming.terms
            var next = plan
            next.terms = merged
            replace(next)
        } else {
            replace(incoming)
        }
    }

    var exportString: String { Plan.export(plan) }

    private func persist() {
        let snapshot = plan
        HubHaptics.shared.enabled = snapshot.haptic
        io.async { [fileURL] in
            if let data = try? JSONEncoder().encode(snapshot) {
                try? data.write(to: fileURL, options: .atomic)
            }
            DispatchQueue.main.async {
                self.revision += 1
            }
            ReminderCenter.shared.reschedule(plan: snapshot)
            HubBackground.scheduleNextRefresh()
        }
    }
}
