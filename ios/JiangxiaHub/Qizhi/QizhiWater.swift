import Foundation
import SwiftUI

enum QzWaterKind: String, CaseIterable, Equatable {
    case shower
    case drinking

    var title: String { self == .drinking ? "饮水" : "淋浴" }
    var subtitle: String { self == .drinking ? "直饮水机 · 冷水/温水/热水" : "热水器 · 洗手台" }
    var symbol: String { self == .drinking ? "🚰" : "🚿" }
}

func qzSectionAccent(_ kind: QzWaterKind) -> Color {
    kind == .drinking ? Color(hex: 0x10B981) : Color(hex: 0x2563EB)
}

/// 正向识别饮水机；淋浴设备名称天然含“热水”，不能拿来兜底。
func qzIsDrinkingWater(name: String, bigTypeId: Int = 0, bigTypeName: String = "", smallTypeName: String = "") -> Bool {
    if bigTypeId == 5 || bigTypeName.contains("饮") { return true }
    return ["饮水", "直饮", "开水机", "开水器", "冷水"].contains { name.contains($0) }
}

func qzQizhiWaterTemperature(name: String, smallTypeName: String = "") -> String? {
    func classify(_ text: String) -> String? {
        if text.contains("温水") { return "温水" }
        if text.contains("冷水") || text.contains("凉水") { return "冷水" }
        if text.contains("热水") || text.contains("开水") { return "热水" }
        return nil
    }
    return classify(smallTypeName) ?? classify(name)
}

func qzQizhiDeviceTypeLabel(name: String, bigTypeId: Int = 0, bigTypeName: String = "", smallTypeName: String = "") -> String {
    if qzIsDrinkingWater(name: name, bigTypeId: bigTypeId, bigTypeName: bigTypeName, smallTypeName: smallTypeName) {
        if let temp = qzQizhiWaterTemperature(name: name, smallTypeName: smallTypeName) { return "直饮水机 · \(temp)" }
        return "直饮水机"
    }
    return name.hasPrefix("洗手台") ? "洗手台热水器" : "卫生间热水器"
}

func qzQizhiStatusText(name: String, bigTypeId: Int = 0, bigTypeName: String = "", smallTypeName: String = "") -> String {
    if qzIsDrinkingWater(name: name, bigTypeId: bigTypeId, bigTypeName: bigTypeName, smallTypeName: smallTypeName) {
        if let temp = qzQizhiWaterTemperature(name: name, smallTypeName: smallTypeName) { return "正在接\(temp)" }
        return "正在接水"
    }
    return name.hasPrefix("洗手台") ? "正在洗漱中" : "正在沐浴中"
}

/// 对齐 LinYu 的设备名精简；界面显示用，台账/收藏仍使用原始 name。
func qzFormatQizhiDeviceName(_ name: String) -> String {
    var s = name
    let patterns: [(String, String)] = [
        ("^热水[器表变][- ]*", ""),
        ("^直饮[- ]*(开水|冷水|热水|温水)[- ]*", ""),
        ("^(开水|冷水|温水)[- ]*", ""),
        ("^(平衡|直饮水?机?)[- ]*", ""),
        ("^洗手台\\d*[- ]*", ""),
        ("[- ](直饮)?(开水|冷水|热水|温水)$", ""),
        ("-\\d+层-", "-"),
        ("洗手台$", "房")
    ]
    for (pattern, replacement) in patterns {
        s = s.replacingOccurrences(of: pattern, with: replacement, options: .regularExpression)
    }
    s = s.replacingOccurrences(of: "-", with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
    return s.isEmpty ? name : s
}

func qzBillIsDrinkingWater(description: String, deviceTypeName: String, deviceDescription: String) -> Bool {
    let name = description.components(separatedBy: ":").dropFirst().joined(separator: ":")
    let all = [description, deviceTypeName, deviceDescription]
    if all.contains(where: { $0.contains("饮水") || $0.contains("直饮") || $0.contains("冷水") || $0.contains("开水机") || $0.contains("开水器") }) {
        return true
    }
    return name.hasPrefix("开水") || name.hasPrefix("温水") || deviceTypeName == "开水" || deviceTypeName == "温水"
}

/// 每个板块独立持有设备、订单、账单和状态；切换板块不会丢失另一个板块的进行中操作。
final class QzSectionModel: ObservableObject {
    let kind: QzWaterKind
    @Published var devices: [QzWaterDevice] = []
    @Published var found: [QzFoundDevice] = []
    @Published var activeDevice: QzWaterDevice?
    @Published var startedAt: Double = 0
    @Published var elapsed: Double = 0
    @Published var bills: [QzBill] = []
    @Published var billMonth: Date = HubDate.monthStart(Date())
    @Published var expandedFound: String?
    @Published var wallet: String = ""
    @Published var status: String = ""
    @Published var busy: Bool = false
    @Published var scanning: Bool = false

    init(kind: QzWaterKind) { self.kind = kind }
}
