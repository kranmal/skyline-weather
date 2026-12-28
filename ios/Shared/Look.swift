import SwiftUI

extension Color {
    init(_ hex: UInt32) { self.init(.sRGB, red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255) }

    static let mist = Color(0xE3EEF0)
    static let ink = Color(0x13232E)
    static let muted = Color(0x40555F)
    static let line = Color(0xB9CFD5)
    static let track = Color(0xC6D9DE)
    static let sea = Color(0x2E8C99)
    static let deep = Color(0x1C6470)
    static let stone = Color(0x33505E)
    static let alarm = Color(0xD93A26)
    static let sun = Color(0xFFC531)
    static let overcast = Color(0x93BECB)
    static let cloud = Color(0xDCEAEE)
    static let moon = Color(0xF7F1D8)
}

func skyColour(_ code: Int, _ isDay: Bool) -> Color {
    if code >= 95 { return Color(0x9AA5BA) }
    if code == 45 || code == 48 { return Color(0xCBD5D9) }
    if isSnow(code) { return Color(0xB9CDD6) }
    if !isDay { return Color(0x9299CC) }
    return code <= 2 ? Color(0x8FD0E0) : .overcast
}

func levelColour(_ level: Int) -> Color { level >= 4 ? Color(0xFF8A7A) : level == 3 ? Color(0xFF9F43) : .sun }

/// The sea, filling everything below a gently rolling line at `top`.
struct Wave: Shape {
    var top: CGFloat
    func path(in r: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: 0, y: top))
        var x: CGFloat = 0
        while x < r.width {
            p.addCurve(to: CGPoint(x: x + 110, y: top), control1: CGPoint(x: x + 38.5, y: top - 12), control2: CGPoint(x: x + 71.5, y: top + 12))
            x += 110
        }
        p.addLine(to: CGPoint(x: x, y: r.height))
        p.addLine(to: CGPoint(x: 0, y: r.height))
        p.closeSubpath()
        return p
    }
}

/// Keith. Decorative: what he says is always real text.
struct Gull: View {
    var size: CGFloat
    var hat = false
    var body: some View { Image(hat ? "gull_hat" : "gull").resizable().frame(width: size, height: size).accessibilityHidden(true) }
}
