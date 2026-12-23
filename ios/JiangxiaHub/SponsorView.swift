import SwiftUI
import UIKit

/// 「我的 → 课表概况」右侧的赞助入口弹窗
struct SponsorView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.presentationMode) private var mode
    @State private var imageName: String?

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        VStack(alignment: .leading, spacing: 16) {
            Text("赞助")
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(palette.fg)
            Text("免费软件，喜欢可以赞助，如果发现软件有什么问题也欢迎反馈issue。")
                .font(.system(size: 14))
                .foregroundColor(palette.fg)
                .lineSpacing(4)
            Spacer()
            HStack(spacing: 18) {
                Button("返回") { mode.wrappedValue.dismiss() }
                    .font(.system(size: 14))
                    .foregroundColor(palette.secondary)
                Spacer()
                Button("微信") { imageName = "sponsor_wechat.png" }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(palette.accent)
                Button("支付宝") { imageName = "sponsor_alipay.jpg" }
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(palette.accent)
            }
        }
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(palette.bg.ignoresSafeArea())
        .fullScreenCover(isPresented: Binding(
            get: { imageName != nil },
            set: { if !$0 { imageName = nil } }
        )) {
            ZStack {
                Color.black.ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture { imageName = nil }
                if let name = imageName, let ui = UIImage(named: name) {
                    Image(uiImage: ui)
                        .resizable()
                        .scaledToFit()
                        .padding(24)
                        .background(Color.white)
                        .cornerRadius(16)
                        .padding(24)
                        .contentShape(Rectangle())
                        .onTapGesture { imageName = nil }
                }
            }
        }
    }
}
