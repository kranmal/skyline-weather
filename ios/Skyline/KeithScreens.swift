import SwiftUI

struct SettingsScreen: View {
    let model: Model
    var body: some View {
        let mood = model.saved.mood
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                BackTitle(text: "How rude is Keith?") { model.show(.today) }
                KeithRow(line: mood.sample, size: 156).padding(.leading, 16).padding(.top, 16).padding(.trailing, 4).padding(.bottom, 25).frame(minHeight: 224, alignment: .bottom)
                    .background { Color.overcast.overlay(alignment: .bottom) { Color.stone.frame(height: 34) } }.clipShape(.rect(cornerRadius: cardRadius))
                VStack(spacing: 8) {
                    ForEach(Mood.allCases, id: \.self) { m in
                        let on = m == mood
                        Button { model.setMood(m) } label: {
                            HStack(spacing: 12) {
                                Text(m.label).sized(18, .heavy)
                                Text(m.detail).sized(14).multilineTextAlignment(.trailing).frame(maxWidth: .infinity, alignment: .trailing)
                            }.foregroundStyle(on ? .white : Color.ink).padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 60)
                                .background(on ? Color.ink : .mist, in: .rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).stroke(Color.ink, lineWidth: 2) }.contentShape(.rect)
                        }.buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
                    }
                }
                Color.line.frame(height: 2)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Always serious").sized(16, .bold)
                    Text("Weather warnings, earthquakes of magnitude 4 and above, and high air pollution never get a joke, whatever you choose here. Notifications are always plain.").sized(15).foregroundStyle(Color.muted).wraps()
                }
            }.padding(.horizontal, 20).padding(.vertical, 12)
        }
    }
}

private extension Stamp {
    var colour: Color {
        switch self {
        case .frost: Color(0xBFD9EE); case .gust: .overcast; case .fog: Color(0xCBD5D9); case .heat: Color(0xF7A98F); case .pour: Color(0x83B7BC)
        case .quake: Color(0xF2B8A6); case .snow: .white; case .stars: Color(0x9AA1D2); case .thunder: .sun
        }
    }
}

struct LogbookScreen: View {
    let model: Model
    @State private var picked: Stamp?

    var body: some View {
        let got = Dictionary(model.logbook.map { ($0.stamp, $0) }, uniquingKeysWith: { a, _ in a })
        let chosen = picked ?? Stamp.allCases.first { got[$0.rawValue] != nil } ?? .frost
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 2) {
                    PageTitle("Logbook")
                    Text("\(got.count) of \(Stamp.allCases.count) kinds of weather seen at your places.").sized(16).wraps()
                    Text("It fills in when you open the app while the weather is happening.").sized(14).foregroundStyle(Color.muted).wraps()
                }
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                    ForEach(Stamp.allCases, id: \.self) { s in tile(s, got[s.rawValue], s == chosen) }
                }
                if let e = got[chosen.rawValue] { Text("\(chosen.title): \(e.day), \(e.place)").sized(16, .bold).wraps() }
                KeithRow(line: chosen.line(got[chosen.rawValue], model.saved.mood))
            }.padding(.horizontal, 20).padding(.vertical, 12)
        }
    }

    private func tile(_ s: Stamp, _ e: LogEntry?, _ on: Bool) -> some View {
        Button { picked = s } label: {
            VStack(spacing: 6) {
                Text(e?.value ?? "?").font(.system(size: 28, weight: .black)).lineLimit(1).minimumScaleFactor(0.6)
                Text(s.title).font(.system(size: 14, weight: .bold)).multilineTextAlignment(.center)
            }
            .foregroundStyle(e == nil ? Color.muted : .ink).padding(.horizontal, 6).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 118)
            .background(e == nil ? .mist : s.colour, in: .rect(cornerRadius: 10))
            .overlay {
                let edge = RoundedRectangle(cornerRadius: 10)
                if on { edge.strokeBorder(Color.alarm, lineWidth: 4) } else if e == nil { edge.strokeBorder(Color(0x6F8791), lineWidth: 2) }
            }.contentShape(.rect)
        }.buttonStyle(.plain).accessibilityValue(e == nil ? "Not seen yet" : "Seen").accessibilityAddTraits(on ? .isSelected : [])
    }
}
