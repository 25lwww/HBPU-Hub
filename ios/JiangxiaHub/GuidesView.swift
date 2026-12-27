import SwiftUI
import UIKit

struct GuideImage: Identifiable, Equatable {
    let id: String
    let title: String
    let asset: String
    let section: String
}

enum GuideCatalog {
    static let sections = ["校历", "选课", "校园生活", "校园地图"]
    static let images: [GuideImage] = [
        GuideImage(id: "cal_1", title: "上学期校历", asset: "guide_calendar_1.png", section: "校历"),
        GuideImage(id: "cal_2", title: "下学期校历", asset: "guide_calendar_2.png", section: "校历"),
        GuideImage(id: "course_select", title: "选课教程", asset: "guide_course_select.jpg", section: "选课"),
        GuideImage(id: "map_1", title: "校园地图1", asset: "guide_map_1.jpg", section: "校园地图"),
        GuideImage(id: "map_2", title: "校园地图2", asset: "guide_map_2.jpg", section: "校园地图"),
        GuideImage(id: "map_3", title: "校园地图3", asset: "guide_map_3.jpg", section: "校园地图"),
        GuideImage(id: "map_4", title: "校园地图4", asset: "guide_map_4.jpg", section: "校园地图"),
        GuideImage(id: "map_5", title: "校园地图5", asset: "guide_map_5.jpg", section: "校园地图"),
        GuideImage(id: "express", title: "快递站点", asset: "guide_express.jpg", section: "校园生活"),
        GuideImage(id: "wifi", title: "校园WiFi账密", asset: "guide_wifi.jpg", section: "校园生活")
    ]

    static func byId(_ id: String) -> GuideImage? {
        images.first { $0.id == id }
    }
}

struct GuideCard: View {
    let image: GuideImage
    let palette: HubPalette
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 0) {
                GeometryReader { geo in
                    if let ui = UIImage(named: image.asset) {
                        Image(uiImage: ui)
                            .resizable()
                            .aspectRatio(contentMode: .fit)
                            .frame(width: geo.size.width, alignment: .center)
                    } else {
                        Color.clear
                    }
                }
                .frame(height: cardHeight)
                Text(image.title)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(palette.fg)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(palette.surface)
            .cornerRadius(16)
        }
        .buttonStyle(PlainButtonStyle())
    }

    private var cardHeight: CGFloat { 180 }
}

struct GuideZoomView: View {
    let image: GuideImage
    @Environment(\.presentationMode) private var mode

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
            ZoomableImageView(asset: image.asset)
                .ignoresSafeArea()
            Button(action: { mode.wrappedValue.dismiss() }) {
                Text("关闭")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
            }
            .padding(.top, 8)
            .padding(.trailing, 8)
        }
    }
}

struct ZoomableImageView: UIViewRepresentable {
    let asset: String

    func makeUIView(context: Context) -> UIScrollView {
        let scroll = UIScrollView()
        scroll.backgroundColor = .black
        scroll.minimumZoomScale = 1
        scroll.maximumZoomScale = 5
        scroll.showsVerticalScrollIndicator = false
        scroll.showsHorizontalScrollIndicator = false
        scroll.delegate = context.coordinator

        let iv = UIImageView(image: UIImage(named: asset))
        iv.contentMode = .scaleAspectFit
        iv.isUserInteractionEnabled = true
        iv.frame = scroll.bounds
        iv.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        scroll.addSubview(iv)

        context.coordinator.imageView = iv
        context.coordinator.scroll = scroll

        let doubleTap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleDoubleTap(_:)))
        doubleTap.numberOfTapsRequired = 2
        scroll.addGestureRecognizer(doubleTap)
        return scroll
    }

    func updateUIView(_ uiView: UIScrollView, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator: NSObject, UIScrollViewDelegate {
        weak var scroll: UIScrollView?
        weak var imageView: UIImageView?

        func viewForZooming(in scrollView: UIScrollView) -> UIView? { imageView }

        @objc func handleDoubleTap(_ gesture: UITapGestureRecognizer) {
            guard let scroll = scroll, let iv = imageView else { return }
            if scroll.zoomScale > 1.01 {
                scroll.setZoomScale(1, animated: true)
            } else {
                let scale: CGFloat = 2.5
                let point = gesture.location(in: iv)
                let size = CGSize(width: scroll.bounds.width / scale, height: scroll.bounds.height / scale)
                let rect = CGRect(x: point.x - size.width / 2, y: point.y - size.height / 2,
                                  width: size.width, height: size.height)
                scroll.zoom(to: rect, animated: true)
            }
        }
    }
}

struct GuidesView: View {
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @State private var zoomImage: GuideImage?

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                ForEach(GuideCatalog.sections, id: \.self) { section in
                    Text(section)
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(palette.fg)
                        .padding(.top, 8)
                        .padding(.leading, 2)
                    ForEach(GuideCatalog.images.filter { $0.section == section }) { img in
                        GuideCard(image: img, palette: palette) { zoomImage = img }
                    }
                }
            }
            .padding(.horizontal, 15)
            .padding(.bottom, 28)
        }
        .background(palette.bg.ignoresSafeArea())
        .navigationTitle("必备指南")
        .navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(item: $zoomImage) { img in
            GuideZoomView(image: img)
        }
    }
}

struct GuidePickerView: View {
    let current: [String]
    let onSave: ([String]) -> Void
    @Environment(\.presentationMode) private var mode
    @EnvironmentObject var store: PlanStore
    @Environment(\.colorScheme) private var scheme
    @Environment(\.editMode) private var editMode

    @State private var selected: Set<String> = []
    @State private var items: [String] = []

    init(current: [String], onSave: @escaping ([String]) -> Void) {
        self.current = current
        self.onSave = onSave
        let allIds = GuideCatalog.images.map { $0.id }
        let ordered = current.filter { allIds.contains($0) } + allIds.filter { !current.contains($0) }
        var seen = Set<String>()
        let unique = ordered.filter { seen.insert($0).inserted }
        _items = State(initialValue: unique)
        _selected = State(initialValue: Set(current))
    }

    var body: some View {
        let palette = HubPalette.resolve(theme: store.plan.theme, scheme: scheme)
        NavigationView {
            List {
                Section(header: Text("勾选要展示的图片；按住右侧三条横杠拖动排序，靠前的显示在前。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.secondary)) {
                    ForEach(items, id: \.self) { id in
                        if let img = GuideCatalog.byId(id) {
                            HStack(spacing: 10) {
                                Button(action: { toggle(id) }) {
                                    Image(systemName: selected.contains(id) ? "checkmark.circle.fill" : "circle")
                                        .foregroundColor(selected.contains(id) ? palette.accent : palette.secondary)
                                }
                                .buttonStyle(PlainButtonStyle())
                                Text("\(img.section) · \(img.title)")
                                    .font(.system(size: 13))
                                    .foregroundColor(palette.fg)
                            }
                        }
                    }
                    .onMove { offsets, dest in
                        items.move(fromOffsets: offsets, toOffset: dest)
                    }
                }
            }
            .environment(\.editMode, .constant(.active))
            .navigationTitle("主页必备指南")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(
                leading: Button("取消") { mode.wrappedValue.dismiss() },
                trailing: Button("保存") {
                    onSave(items.filter { selected.contains($0) })
                    mode.wrappedValue.dismiss()
                }
            )
        }
    }

    private func toggle(_ id: String) {
        if selected.contains(id) { selected.remove(id) } else { selected.insert(id) }
    }
}
