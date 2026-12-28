import SwiftUI

/// Pages that scroll, start below the status bar and refresh when pulled.
struct Page<Content: View>: View {
    let model: Model
    var spacing: CGFloat = 18
    @ViewBuilder let content: Content
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: spacing) { content }
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 20).padding(.vertical, 12)
        }
        .refreshable { await model.refresh() }
        .scrollDismissesKeyboard(.immediately)
    }
}

struct AppView: View {
    let model: Model

    var body: some View {
        // With nowhere saved there is nothing to show but the place picker.
        let shown: Screen = model.ready && model.place == nil ? .places : model.screen
        VStack(spacing: 0) {
            Group {
                if !model.ready { Color.clear }
                else if let place = model.place { page(shown, place) }
                else { PlacesScreen(model: model) }
            }.frame(maxWidth: .infinity, maxHeight: .infinity)
            if model.place != nil { MenuBar(shown: shown) { model.show($0) } }
        }
        .background(Color.mist.ignoresSafeArea())
        .foregroundStyle(Color.ink)
        .tint(.ink)
    }

    @ViewBuilder private func page(_ shown: Screen, _ place: Place) -> some View {
        switch shown {
        case .places: PlacesScreen(model: model)
        case .radar: RadarScreen(model: model, place: place)
        case .logbook: LogbookScreen(model: model)
        case .settings: SettingsScreen(model: model)
        case .air: AirScreen(model: model, place: place)
        case .quakes: QuakesScreen(model: model, place: place)
        case .warnings: WarningsScreen(model: model, place: place)
        case .week, .today:
            if let f = model.forecast {
                if shown == .week { WeekScreen(model: model, f: f) } else { TodayScreen(model: model, place: place, f: f) }
            } else { waiting(place) }
        }
    }

    /// A missing forecast must not hide a warning, or the way to another place.
    private func waiting(_ place: Place) -> some View {
        Page(model: model) {
            HStack { PageTitle(place.name); Spacer(); Button("Change place") { model.show(.places) }.sized(16, .bold).frame(minHeight: 44) }
            WarningBanner(model: model, place: place, always: false)
            VStack(spacing: 16) {
                if let p = model.problem {
                    Text(p).sized(16).multilineTextAlignment(.center)
                    PillButton(text: "Try again") { Task { await model.refresh() } }
                } else {
                    ProgressView()
                    Text("Getting the weather for \(place.label)").sized(16).multilineTextAlignment(.center)
                }
            }.frame(maxWidth: .infinity).padding(.vertical, 120)
        }
    }
}

private struct MenuBar: View {
    let shown: Screen
    let show: (Screen) -> Void
    var body: some View {
        HStack(spacing: 0) {
            ForEach(Screen.menu, id: \.self) { s in
                let on = shown == s || s == .today && !Screen.menu.contains(shown)
                Button { show(s) } label: {
                    VStack(spacing: 4) {
                        Image(s.icon).frame(width: 58, height: 30).background(on ? Color.stone : .clear, in: .capsule)
                        // Five labels can't all grow; the large content viewer shows them bigger instead.
                        Text(s.label).font(.system(size: 12, weight: on ? .bold : .medium)).lineLimit(1).minimumScaleFactor(0.8)
                    }
                    .foregroundStyle(on ? Color.sun : Color(0xC4D5DB)).frame(maxWidth: .infinity).padding(.top, 9).padding(.bottom, 4).contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
                .accessibilityShowsLargeContentViewer { Label(s.label, image: s.icon) }
            }
        }
        .padding(.horizontal, 6)
        .background(Color.ink.ignoresSafeArea(edges: .bottom))
        .accessibilityElement(children: .contain).accessibilityAddTraits(.isTabBar)
    }
}

struct PlacesScreen: View {
    @Bindable var model: Model
    private var searching: Bool { !model.query.trimmingCharacters(in: .whitespaces).isEmpty }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 8) {
                VStack(alignment: .leading, spacing: 14) {
                    if model.place == nil { PageTitle("Where do you want weather for?") } else { BackTitle(text: "Places") { model.show(.today) } }
                    TextField("", text: Binding(get: { model.query }, set: { model.search($0) }), prompt: Text("Search for a town or city").foregroundStyle(Color.muted))
                        .sized(17).textInputAutocapitalization(.words).autocorrectionDisabled().submitLabel(.search)
                        .padding(.horizontal, 16).frame(minHeight: 52).background(.white, in: .rect(cornerRadius: cardRadius))
                        .overlay { RoundedRectangle(cornerRadius: cardRadius).stroke(Color.muted, lineWidth: 1) }
                        .accessibilityLabel("Search for a town or city")
                    Button { model.useMyLocation() } label: {
                        Text(model.loading ? "Working" : "Use my location").sized(16, .bold).frame(maxWidth: .infinity, minHeight: 48)
                            .overlay { RoundedRectangle(cornerRadius: 24).stroke(Color.ink, lineWidth: 1.5) }.contentShape(.rect)
                    }.buttonStyle(Pressed()).disabled(model.loading)
                    if let note = model.searchNote { Text(note).sized(16, .semibold).wraps() }
                }.padding(.bottom, 12)
                if searching {
                    ForEach(model.results, id: \.id) { p in PlaceRow(place: p, current: false, pick: { model.select(p) }) }
                } else {
                    ForEach(model.saved.places, id: \.id) { p in PlaceRow(place: p, current: p.id == model.saved.selected?.id, pick: { model.select(p) }, remove: { model.remove(p) }) }
                }
            }.padding(.horizontal, 20).padding(.vertical, 12)
        }.scrollDismissesKeyboard(.immediately)
    }
}

private struct PlaceRow: View {
    let place: Place, current: Bool
    let pick: () -> Void
    var remove: (() -> Void)?
    var body: some View {
        HStack(spacing: 0) {
            Button(action: pick) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(place.name).sized(16, .semibold)
                    let region = [place.near, place.region.isEmpty ? nil : place.region].compactMap { $0 }.joined(separator: ", ")
                    if !region.isEmpty { Text(region).sized(14).foregroundStyle(current ? Color.ink : .muted) }
                }.multilineTextAlignment(.leading).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 64, alignment: .leading).contentShape(.rect)
            }.buttonStyle(.plain).accessibilityAddTraits(current ? .isSelected : [])
            if let remove { Button("Remove", action: remove).sized(15, .semibold).frame(minHeight: 44).padding(.horizontal, 16).accessibilityLabel("Remove \(place.name)") }
        }.padding(.leading, 16).background(current ? Color.sun : .white, in: .rect(cornerRadius: cardRadius))
    }
}
