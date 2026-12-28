import SwiftUI

/// Text sizes from the design that still follow the reader's text size setting.
private struct Sized: ViewModifier {
    @ScaledMetric private var size: CGFloat
    let weight: Font.Weight
    init(_ size: CGFloat, _ weight: Font.Weight) { _size = ScaledMetric(wrappedValue: size, relativeTo: .body); self.weight = weight }
    func body(content: Content) -> some View { content.font(.system(size: size, weight: weight)) }
}

extension View {
    func sized(_ size: CGFloat, _ weight: Font.Weight = .regular) -> some View { modifier(Sized(size, weight)) }
    func card(_ colour: Color = .white, _ radius: CGFloat = 22) -> some View {
        padding(18).frame(maxWidth: .infinity, alignment: .leading).background(colour, in: .rect(cornerRadius: radius))
    }
    /// Lines of text shouldn't be cut short when the reader uses large text.
    func wraps() -> some View { fixedSize(horizontal: false, vertical: true) }
}

struct Title: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).sized(20, .heavy).wraps().accessibilityAddTraits(.isHeader) }
}

struct PageTitle: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).sized(24, .heavy).wraps().accessibilityAddTraits(.isHeader) }
}

struct IconButton: View {
    let icon: String, label: String
    let action: () -> Void
    var body: some View {
        Button(action: action) { Image(icon).frame(width: 44, height: 44).contentShape(.rect) }.buttonStyle(.plain).accessibilityLabel(label)
    }
}

struct BackTitle: View {
    let text: String
    let back: () -> Void
    var body: some View {
        HStack(spacing: 2) { IconButton(icon: "ic_back", label: "Back to today", action: back); PageTitle(text) }.padding(.leading, -12)
    }
}

struct Bubble: View {
    let text: String
    var action: (() -> Void)?
    var body: some View {
        let shape = UnevenRoundedRectangle(topLeadingRadius: 18, bottomLeadingRadius: 18, bottomTrailingRadius: 4, topTrailingRadius: 18)
        let words = Text(text).sized(17, .semibold).foregroundStyle(Color.ink).multilineTextAlignment(.leading).wraps()
            .padding(.horizontal, 16).padding(.vertical, 14).background(.white, in: shape)
        if let action {
            Button(action: action) { words }.buttonStyle(.plain).accessibilityHint("Hear another")
        } else { words }
    }
}

/// Keith and what he says. With nothing to say he just stands there.
struct KeithRow: View {
    let line: String?
    var size: CGFloat = 132
    var hat = false
    var body: some View {
        HStack(alignment: .bottom, spacing: 4) {
            if let line { Bubble(text: line).padding(.bottom, 14) }
            Spacer(minLength: 0)
            Gull(size: size, hat: hat)
        }
    }
}

struct Credit: View {
    let text: String, url: String
    var body: some View {
        Link(destination: URL(string: url)!) { Text(text).sized(13).multilineTextAlignment(.leading).foregroundStyle(Color.muted).frame(minHeight: 44) }
    }
}

/// Ink on yellow, the app's one loud button.
struct PillButton: View {
    let text: String
    var colour = Color.ink
    var words = Color.white
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(text).sized(16, .bold).foregroundStyle(words).padding(.horizontal, 20).frame(minHeight: 48).background(colour, in: .capsule)
        }.buttonStyle(.plain)
    }
}

struct Pressed: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label.opacity(configuration.isPressed ? 0.7 : 1) }
}

/// Sea, harbour wall and the sky for a weather code. `inset` is the status bar's height.
struct Harbour: View {
    let code: Int, isDay: Bool, inset: CGFloat
    var body: some View {
        Canvas { c, size in
            let w = size.width, h = size.height, y = inset + 62
            c.fill(Path(CGRect(origin: .zero, size: size)), with: .color(skyColour(code, isDay)))
            func dot(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat, _ colour: Color) { c.fill(Path(ellipseIn: CGRect(x: x - r, y: y - r, width: r * 2, height: r * 2)), with: .color(colour)) }
            if code <= 2 { dot(w - 74, y + 32, 34, isDay ? .sun : .moon) }
            if code >= 2 {
                let cx = w - 186, cy = y + (code == 2 ? 18 : 0)
                c.fill(Path(roundedRect: CGRect(x: cx, y: cy + 24, width: 150, height: 34), cornerRadius: 17), with: .color(.cloud))
                dot(cx + 48, cy + 28, 27, .cloud)
                dot(cx + 92, cy + 24, 34, .cloud)
            }
            if code >= 51 {
                for i in 0..<5 {
                    let x = w - 164 + CGFloat(i) * 27, top = y + 72 + CGFloat(i % 2) * 9
                    if isSnow(code) { dot(x, top + 6, 4, .white) } else {
                        c.stroke(Path { $0.move(to: CGPoint(x: x, y: top)); $0.addLine(to: CGPoint(x: x - 6, y: top + 17)) }, with: .color(.deep), style: StrokeStyle(lineWidth: 3, lineCap: .round))
                    }
                }
            }
            let all = CGRect(origin: .zero, size: size)
            c.fill(Wave(top: h - 122).path(in: all), with: .color(.sea))
            c.fill(Wave(top: h - 82).path(in: all), with: .color(.deep))
            c.fill(Path(CGRect(x: w * 0.56, y: h - 48, width: w * 0.44, height: 48)), with: .color(.ink))
            c.fill(Path(CGRect(x: w * 0.6, y: h - 60, width: w * 0.37, height: 14)), with: .color(.stone))
        }.accessibilityHidden(true)
    }
}
