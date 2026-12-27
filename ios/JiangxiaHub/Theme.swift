import SwiftUI
import UIKit

extension Color {
    init(hex: UInt32) {
        self.init(.sRGB,
                  red: Double((hex >> 16) & 0xFF) / 255.0,
                  green: Double((hex >> 8) & 0xFF) / 255.0,
                  blue: Double(hex & 0xFF) / 255.0,
                  opacity: 1.0)
    }
}

struct HubPalette {
    let bg: Color
    let surface: Color
    let fg: Color
    let secondary: Color
    let accent: Color
    let line: Color

    static let light = HubPalette(
        bg: Color(hex: 0xF8F9FC), surface: .white, fg: Color(hex: 0x202634),
        secondary: Color(hex: 0x747D8D), accent: Color(hex: 0x5577D8), line: Color(hex: 0xE4E9F2))

    static let dark = HubPalette(
        bg: Color(hex: 0x131821), surface: Color(hex: 0x202733), fg: Color(hex: 0xF2F4F8),
        secondary: Color(hex: 0xB4BECC), accent: Color(hex: 0x9DB4FF), line: Color(hex: 0x2E3746))

    static func resolve(theme: Int, scheme: ColorScheme) -> HubPalette {
        switch theme {
        case 1: return .dark
        case 2: return .light
        default: return scheme == .dark ? .dark : .light
        }
    }
}

struct CourseColors {
    let bg: Color
    let fg: Color
}

/// 与 Android MainActivity 的 courseColors 一一对应
let hubCourseColors: [CourseColors] = [
    CourseColors(bg: Color(hex: 0xF0EDFC), fg: Color(hex: 0xC7B3F5)),
    CourseColors(bg: Color(hex: 0xEDF4FC), fg: Color(hex: 0xAECDF4)),
    CourseColors(bg: Color(hex: 0xFFF8E8), fg: Color(hex: 0xF1D47D)),
    CourseColors(bg: Color(hex: 0xEDFAF0), fg: Color(hex: 0xA8E1AE)),
    CourseColors(bg: Color(hex: 0xFFF0F2), fg: Color(hex: 0xF1B8C6)),
    CourseColors(bg: Color(hex: 0xFFEEDB), fg: Color(hex: 0xF5A14C)),
    CourseColors(bg: Color(hex: 0xEAF8F8), fg: Color(hex: 0xA5DDDA)),
    CourseColors(bg: Color(hex: 0xF4F6F8), fg: Color(hex: 0xC5D0DA)),
    CourseColors(bg: Color(hex: 0xF6EBE2), fg: Color(hex: 0xB98562)),
    CourseColors(bg: Color(hex: 0xF1F6E8), fg: Color(hex: 0xC7DDA4)),
    CourseColors(bg: Color(hex: 0xFFE9EC), fg: Color(hex: 0xF28C9D)),
    CourseColors(bg: Color(hex: 0xFFF1F5), fg: Color(hex: 0xE9A7C0)),
    CourseColors(bg: Color(hex: 0xF3E8DF), fg: Color(hex: 0xA47B5D))
]

func courseColor(_ i: Int) -> CourseColors {
    hubCourseColors[((i % hubCourseColors.count) + hubCourseColors.count) % hubCourseColors.count]
}

extension View {
    func cardBackground(_ palette: HubPalette) -> some View {
        self.padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(palette.surface)
            .cornerRadius(16)
    }
}
