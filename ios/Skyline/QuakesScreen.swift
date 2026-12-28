import SwiftUI

struct QuakesScreen: View {
    let model: Model, place: Place
    @State private var world = false

    var body: some View {
        let feed = model.quakes, now = model.now
        let list = (feed?.quakes ?? []).filter {
            world ? $0.mag >= worldMag && now - $0.timeMs < 7 * dayMs : $0.km(from: place) <= Double(nearKm) && now - $0.timeMs < 30 * dayMs
        }
        let top = list.max { $0.mag < $1.mag }
        let stale = feed.map { now - $0.fetchedAt > 3_600_000 } ?? false
        let doubtful = model.quakesProblem || stale || feed?.missing.isEmpty == false
        let turn = nowMs().dayInLondon
        Page(model: model, spacing: 16) {
            VStack(alignment: .leading, spacing: 2) {
                PageTitle("Earthquakes")
                if let feed { Text("Checked \(ukTime(feed.fetchedAt))").sized(14).foregroundStyle(Color.muted) }
            }
            Pick(title: nil, options: [false, true], chosen: world, label: { $0 ? "World" : "Near me" }) { world = $0 }
            if doubtful {
                RetryNotice(text: feed == nil ? "Couldn't check for earthquakes."
                    : model.quakesProblem || stale ? "Can't get the latest earthquakes. This list may be out of date."
                    : "Couldn't reach \(feed!.missing.joined(separator: " or ")), so some earthquakes may be missing.") { model.loadQuakes(force: true) }
            }
            Text(world ? "Magnitude \(String(format: "%.1f", worldMag)) and above, last 7 days" : "Within \(nearKm.whole) km of \(place.label), last 30 days").sized(16, .semibold).wraps().accessibilityAddTraits(.isHeader)
            if list.isEmpty {
                let note = feed == nil ? (model.quakesProblem ? "" : "Getting recent earthquakes") : doubtful ? "None found so far." : "None reported."
                if !note.isEmpty { Text(note).sized(16).foregroundStyle(Color.muted) }
            }
            if let top { strongest(top, turn) } else if feed != nil && !doubtful { KeithRow(line: noQuakeLines.say(model.saved.mood, turn)) }
            LazyVStack(spacing: 0) {
                ForEach(list.filter { $0 != top }, id: \.key) { e in
                    Link(destination: page(e)) { row(e) }.buttonStyle(Pressed()).accessibilityHint("Open the agency's report")
                }
            }
            alerts
            VStack(alignment: .leading, spacing: 0) {
                Credit(text: "Contains British Geological Survey materials © UKRI \(Calendar.current.component(.year, from: Date()).formatted(.number.grouping(.never)))", url: "https://earthquakes.bgs.ac.uk/")
                Credit(text: "EMSC-CSEM SeismicPortal (CC BY 4.0)", url: "https://www.seismicportal.eu/")
            }
        }
    }

    private func page(_ e: Quake) -> URL { URL(string: e.link) ?? URL(string: "https://www.seismicportal.eu/")! }

    private func about(_ e: Quake) -> String {
        [world ? nil : "\(e.km(from: place).whole) km away", "\(e.depthKm.whole) km deep", ago(model.now - e.timeMs)].compactMap { $0 }.joined(separator: ", ")
    }

    private func strongest(_ e: Quake, _ turn: Int) -> some View {
        Link(destination: page(e)) {
            VStack(alignment: .leading, spacing: 0) {
                Text("Strongest").sized(16, .bold)
                Text(String(format: "%.1f", e.mag)).font(.system(size: 104, weight: .black)).tracking(-4).frame(height: 108).accessibilityLabel(String(format: "Magnitude %.1f", e.mag))
                Text(e.place).sized(18, .heavy).wraps()
                Text(about(e)).sized(14).wraps().padding(.bottom, 8)
                if e.mag < seriousMag { KeithRow(line: quakeLines(e.mag).say(model.saved.mood, turn), hat: true) }
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, 16).padding(.trailing, 4).padding(.top, 12).padding(.bottom, 8)
            .background {
                Canvas { c, size in
                    for (r, width, alpha) in [(60.0, 10.0, 0.8), (120, 7, 0.45), (190, 5, 0.25), (270, 3, 0.15)] {
                        c.stroke(Path(ellipseIn: CGRect(x: size.width - 78 - r, y: size.height - 30 - r, width: r * 2, height: r * 2)), with: .color(.alarm.opacity(alpha)), lineWidth: width)
                    }
                }.background(Color(0xF2B8A6))
            }
            .clipShape(.rect(cornerRadius: cardRadius))
        }.buttonStyle(Pressed()).accessibilityElement(children: .combine).accessibilityHint("Open the agency's report")
    }

    private func row(_ e: Quake) -> some View {
        VStack(spacing: 0) {
            Color.line.frame(height: 2)
            HStack(spacing: 16) {
                Text(String(format: "%.1f", e.mag)).sized(28, .black).frame(minWidth: 52, alignment: .leading).accessibilityLabel(String(format: "Magnitude %.1f", e.mag))
                VStack(alignment: .leading, spacing: 2) { Text(e.place).sized(16, .semibold).wraps(); Text(about(e)).sized(14).foregroundStyle(Color.muted).wraps() }
                Spacer(minLength: 0)
            }.multilineTextAlignment(.leading).padding(.vertical, 12)
        }.contentShape(.rect).accessibilityElement(children: .combine)
    }

    private var alerts: some View {
        let s = model.saved
        return VStack(alignment: .leading, spacing: 12) {
            AlertSwitch(title: "Notify me about earthquakes", detail: "Tells you after an agency reports one, often hours later, because your iPhone decides when to check. This is not an early warning.",
                        on: s.quakeAlerts) { model.setQuakeAlerts($0) }
            if s.quakeAlerts {
                Pick(title: "Magnitude at least", options: [2.0, 3, 4, 5], chosen: s.quakeMag, label: { String(format: "%.0f", $0) }) { model.setQuakeLimits($0, s.quakeKm) }
                Pick(title: "Within this many km of a saved place", options: [50, 200, 500, 1000], chosen: s.quakeKm, label: { "\($0)" }) { model.setQuakeLimits(s.quakeMag, $0) }
                if s.quakeMag < worldMag { Text("Outside the UK and nearby countries, only magnitude \(String(format: "%.1f", worldMag)) and above is checked.").sized(14).foregroundStyle(Color.muted).wraps() }
            }
            Text("Where there's an official earthquake warning service, use that too. It can warn you before shaking arrives; this app can't.").sized(14).foregroundStyle(Color.muted).wraps()
        }.padding(.top, 8)
    }
}

private extension Quake { var key: String { from + id } }
private extension Int { var dayInLondon: Int {
    var c = Calendar(identifier: .gregorian)
    c.timeZone = TimeZone(identifier: "Europe/London")!
    return c.ordinality(of: .day, in: .year, for: Date(ms: self)) ?? 1
} }

struct Pick<T: Hashable>: View {
    let title: String?, options: [T], chosen: T
    let label: (T) -> String
    let pick: (T) -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let title { Text(title).sized(16, .semibold).wraps() }
            HStack(spacing: 0) {
                ForEach(options, id: \.self) { o in
                    let on = o == chosen
                    Button { pick(o) } label: {
                        Text(label(o)).sized(15, .bold).foregroundStyle(on ? .white : Color.ink).frame(maxWidth: .infinity, minHeight: 44).background(on ? Color.ink : .clear, in: .capsule).contentShape(.rect)
                    }.buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : []).accessibilityHint(title ?? "")
                }
            }.background(.white, in: .capsule).overlay { Capsule().stroke(Color.ink, lineWidth: 1.5) }
        }
    }
}
