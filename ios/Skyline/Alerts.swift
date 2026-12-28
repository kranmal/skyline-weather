import SwiftUI

private func levelName(_ l: Int) -> String { l >= 4 ? "Red" : l == 3 ? "Amber" : "Yellow" }

/// "No warnings" is only ever said on the strength of a recent, complete check.
@MainActor private func warningTitle(_ m: Model, _ place: Place) -> String {
    if abroad(place) { return "Warnings cover the UK only" }
    guard let feed = m.warnings else { return m.warningsProblem ? "Couldn't check for warnings" : "Checking for warnings" }
    let current = feed.current(m.now)
    let here = current.filter { $0.covers(place) == .here }.count
    if here > 0 { return "\(here) \(here == 1 ? "warning" : "warnings") for \(place.label)" }
    if m.now - feed.fetchedAt > staleMs || feed.unreadable > 0 || current.contains(where: { $0.covers(place) == .unknown }) {
        return "No warnings found for \(place.label), but the check is incomplete"
    }
    return "No warnings for \(place.label)"
}

/// With `always`, says so when there are none, which is also the way in to the warnings screen.
struct WarningBanner: View {
    let model: Model, place: Place, always: Bool
    var body: some View {
        let list = bannerWarnings(model.warnings, place, model.now)
        if let top = topWarning(model.warnings, place, model.now) {
            row(levelColour(top.level)) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(top.title).sized(16, .bold).wraps()
                    Text(top.period(model.now) + (list.count > 1 ? ". \(list.count - 1) more" : "")).sized(14).wraps()
                }
            }
        } else if always { row(.white) { Text(warningTitle(model, place)).sized(16, .semibold).wraps() } }
    }

    private func row(_ colour: Color, @ViewBuilder _ words: () -> some View) -> some View {
        let words = words()
        return Button { model.show(.warnings) } label: {
            HStack(spacing: 12) { Image("ic_warnings").accessibilityHidden(true); words }.multilineTextAlignment(.leading)
                .padding(14).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).background(colour, in: .rect(cornerRadius: cardRadius))
        }.buttonStyle(Pressed())
    }
}

struct WarningsScreen: View {
    let model: Model, place: Place

    var body: some View {
        let groups = Dictionary(grouping: model.warnings?.current(model.now) ?? []) { $0.covers(place) }
        let here = abroad(place) ? [] : groups[.here] ?? [], unknown = groups[.unknown] ?? [], elsewhere = groups[.elsewhere] ?? []
        let feed = model.warnings
        Page(model: model) {
            VStack(alignment: .leading, spacing: 0) {
                BackTitle(text: warningTitle(model, place)) { model.show(.today) }
                if let feed { Text("Checked \(ukTime(feed.fetchedAt))").sized(14).foregroundStyle(Color.muted) }
            }
            if model.warningsProblem || feed.map({ model.now - $0.fetchedAt > staleMs }) == true {
                RetryNotice(text: feed == nil ? "Check your connection, or see the Met Office website." : "Can't get the latest warnings. This list may be out of date.") { Task { await model.refresh() } }
            }
            if let n = feed?.unreadable, n > 0 { Text("\(n) of today's warnings couldn't be read. See the Met Office website for the full list.").sized(16, .semibold).wraps() }
            ForEach(here, id: \.id) { WarningCard(w: $0, now: model.now) }
            if !unknown.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    Text("May affect you").sized(16, .semibold).accessibilityAddTraits(.isHeader)
                    Text("These came without an exact area. Check the places listed.").sized(14).foregroundStyle(Color.muted).wraps()
                }
                ForEach(unknown, id: \.id) { WarningCard(w: $0, now: model.now) }
            }
            AlertSwitch(title: "Notify me about warnings", detail: "For all your saved places. Your iPhone decides when to check in the background, so alerts can be hours late.",
                        on: model.saved.warningAlerts) { model.setWarningAlerts($0) }
            if !elsewhere.isEmpty {
                Text("Elsewhere in the UK").sized(16, .semibold).accessibilityAddTraits(.isHeader)
                ForEach(elsewhere.prefix(12), id: \.id) { w in
                    HStack(alignment: .top, spacing: 12) {
                        RoundedRectangle(cornerRadius: 3).fill(levelColour(w.level)).frame(width: 12, height: 12).padding(.top, 4).accessibilityLabel(levelName(w.level))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(w.title).sized(16).wraps()
                            if !w.title.contains(w.areas) { Text(w.areas).sized(14).foregroundStyle(Color.muted).wraps() }
                        }
                    }.accessibilityElement(children: .combine)
                }
                if elsewhere.count > 12 { Text("And \(elsewhere.count - 12) more.").sized(16).foregroundStyle(Color.muted) }
            }
            if !here.isEmpty && model.saved.mood != .silent { Text("Keith has gone inside. He doesn't joke about warnings.").sized(16).foregroundStyle(Color.muted).wraps() }
            VStack(alignment: .leading, spacing: 0) {
                Credit(text: "See all warnings on the Met Office website", url: metOfficeUrl)
                Credit(text: "Warnings from EUMETNET MeteoAlarm (CC BY 4.0)", url: "https://meteoalarm.org/")
            }
        }
    }
}

/// Turning one on asks to send notifications first. If that was refused before, it opens the phone's settings.
struct AlertSwitch: View {
    let title: String, detail: String, on: Bool
    let change: (Bool) -> Void
    @State private var allowed = true
    @Environment(\.scenePhase) private var phase
    @Environment(\.openURL) private var openURL

    var body: some View {
        Toggle(isOn: Binding(get: { on && allowed }, set: { want in Task { await set(want) } })) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).sized(16, .semibold).wraps()
                Text(on && !allowed ? "Blocked in your phone's settings. Turn on to fix." : detail).sized(14).foregroundStyle(Color.muted).wraps()
            }
        }
        .tint(.deep).padding(16).background(.white, in: .rect(cornerRadius: cardRadius))
        .task(id: phase) { allowed = await Checks.canNotify() }
    }

    private func set(_ want: Bool) async {
        if want {
            let centre = UNUserNotificationCenter.current()
            let status = await centre.notificationSettings().authorizationStatus
            if status == .denied { change(true); openURL(URL(string: UIApplication.openNotificationSettingsURLString)!); return }
            if status == .notDetermined { _ = try? await centre.requestAuthorization(options: [.alert, .sound]) }
        }
        allowed = await Checks.canNotify()
        change(want && allowed)
    }
}

/// Something went wrong, with a way to try again.
struct RetryNotice: View {
    let text: String
    let retry: () -> Void
    var body: some View {
        HStack {
            Text(text).sized(16).wraps().padding(.vertical, 14)
            Spacer(minLength: 8)
            Button("Retry", action: retry).sized(16, .bold).frame(minWidth: 44, minHeight: 44).padding(.trailing, 14)
        }.padding(.leading, 14).background(Color.sun, in: .rect(cornerRadius: cardRadius))
    }
}

private struct WarningCard: View {
    let w: Warning, now: Int
    @State private var open = false
    var body: some View {
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 2) {
                Text(w.title).sized(20, .bold).wraps().accessibilityAddTraits(.isHeader).accessibilityValue(levelName(w.level))
                Text(w.period(now)).sized(14).wraps()
            }.padding(.horizontal, 16).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading).background(levelColour(w.level))
            VStack(alignment: .leading, spacing: 10) {
                if !w.headline.isEmpty { Text(w.headline).sized(16, .semibold).wraps() }
                if open {
                    if !w.description.isEmpty { Text(w.description).sized(16).wraps() }
                    if !w.advice.isEmpty {
                        Text("What to do").sized(16, .semibold).accessibilityAddTraits(.isHeader)
                        Text(w.advice).sized(16).wraps()
                    }
                    Text(w.areas).sized(14).foregroundStyle(Color.muted).wraps()
                }
                Button { open.toggle() } label: {
                    Text(open ? "Show less" : "Details and what to do").sized(16, .semibold).frame(maxWidth: .infinity, minHeight: 48)
                        .overlay { RoundedRectangle(cornerRadius: 24).stroke(Color.muted, lineWidth: 1) }.contentShape(.rect)
                }.buttonStyle(Pressed())
                HStack {
                    Text(w.sender).sized(14).foregroundStyle(Color.muted).wraps()
                    Spacer()
                    if let link = w.link.flatMap(URL.init(string:)) { Link("Original", destination: link).sized(16, .bold).frame(minHeight: 44) }
                }
            }.padding(16)
        }.background(.white).clipShape(.rect(cornerRadius: 14))
    }
}
