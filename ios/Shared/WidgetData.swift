import Foundation

enum WidgetKind: String, CaseIterable {
    case keith, week, rain, air, bird, strip

    /// The size, in points, that each picture is designed at. A widget of another size is scaled so that this always fits.
    var size: CGSize { self == .keith || self == .week ? CGSize(width: 358, height: 176) : CGSize(width: 171, height: 176) }
    var showsWarnings: Bool { self == .keith || self == .strip || self == .bird }
    private var tab: String { self == .week ? "week" : self == .air ? "air" : "today" }

    func opens(_ d: WidgetData) -> URL {
        var c = URLComponents(string: "skyline://open")!
        c.queryItems = [.init(name: "place", value: d.place?.id ?? ""), .init(name: "tab", value: showsWarnings && !d.warnings.isEmpty ? "warnings" : tab)]
        return c.url!
    }
}

/// What every widget is drawn from: only things already saved on the phone.
struct WidgetData {
    var place: Place?
    var forecast: Forecast?
    var old = false
    var air: Air?
    var warnings: [Warning] = []
    /// False if a warning could exist that this phone hasn't heard about, when Keith had better not joke.
    var warningsKnown = false
    var mood = Mood.polite
    var nowMs: Int

    /// The most serious warning.
    var top: Warning? { warnings.max { $0.level < $1.level } }
    func period(_ w: Warning) -> String { w.period(nowMs) + (warnings.count > 1 ? ", \(warnings.count - 1) more" : "") }
}

private let oldMs = 2 * 3_600_000

func widgetData(_ store: Store, _ nowMs: Int) async -> WidgetData {
    let saved = await store.saved(), feed = await store.warnings()
    guard let place = saved.selected else { return WidgetData(mood: saved.mood, nowMs: nowMs) }
    let cached = await store.forecast(place.id), air = await store.air()
    return WidgetData(
        place: place, forecast: cached?.at(nowMs), old: cached.map { nowMs - $0.fetchedAt > oldMs } ?? false,
        air: air?.key == place.airKey ? air?.at(nowMs) : nil, warnings: bannerWarnings(feed, place, nowMs),
        warningsKnown: abroad(place) || feed.map { nowMs - $0.fetchedAt <= staleMs && $0.unreadable == 0 } ?? false,
        mood: saved.mood, nowMs: nowMs)
}

/// Fetches what a widget needs and is out of date. False if anything failed; the rest is still saved.
@discardableResult
func refreshForWidgets(_ store: Store, _ kinds: Set<WidgetKind>, _ sources: Sources, _ nowMs: Int) async -> Bool {
    guard let place = await store.saved().selected else { return true }
    func due(_ fetchedAt: Int?, minutes: Int) -> Bool { fetchedAt.map { !(0..<minutes * 60_000).contains(nowMs - $0) } ?? true }
    // The place may be removed while a request is under way, and its weather must not come back.
    func stillSaved() async -> Bool { await store.saved().places.contains { $0.id == place.id } }
    var ok = true

    if kinds.contains(where: \.showsWarnings), due(await store.warnings()?.fetchedAt, minutes: 10) {
        do { await store.saveWarnings(try await sources.warnings(nowMs)) } catch { ok = false }
    }
    if kinds != [.air], due(await store.forecast(place.id)?.fetchedAt, minutes: 10) {
        do {
            let got = CachedForecast(fetchedAt: nowMs, data: try await sources.forecast(place))
            if await stillSaved() { await store.saveForecast(place.id, got) }
        } catch { ok = false }
    }
    let air = await store.air()
    if kinds.contains(.air), due(air?.key == place.airKey ? air?.fetchedAt : nil, minutes: 60) {
        do {
            let got = CachedAir(key: place.airKey, fetchedAt: nowMs, data: try await sources.air(place))
            if await stillSaved() { await store.saveAir(got) }
        } catch { ok = false }
    }
    return ok
}

extension Forecast {
    var degrees: String { "\(temp.whole)°" }
    var isDay: Bool { hours.first?.isDay ?? true }
    private var snowing: Bool { isSnow(code) || hours.prefix(2).contains { isSnow($0.code) } }

    /// An old forecast can run out part-way through the two hours, and then there's no saying what follows.
    var rainLine: String? { rain.count < 8 ? nil : rainHeadline(rain, snow: snowing) }

    var rainFigure: (label: String, big: String) {
        let word = snowing ? "Snow" : "Rain"
        guard rain.count >= 8 else { return ("Next 2 hours", "No data") }
        let wet = rain[0].isWet
        if let change = rainChange(rain) { return (wet ? "\(word) easing around" : "\(word) likely around", change.clock) }
        return ("Next 2 hours", wet ? word : "Dry")
    }
}

/// Nil when he should keep quiet. He never jokes when a warning could be out that this phone hasn't heard about.
func keithSays(_ d: WidgetData) -> String? {
    guard let f = d.forecast, d.warnings.isEmpty else { return nil }
    return todayLines(f).say(d.warningsKnown || d.mood == .silent ? d.mood : .polite, f.now.dayOfYear + f.now.wallHour)
}

func nothing(_ kind: WidgetKind, _ d: WidgetData) -> String {
    guard let place = d.place else { return "Tap to choose a place" }
    return (kind == .air ? "No air reading for " : "No forecast for ") + place.label
}

func describeWidget(_ kind: WidgetKind, _ d: WidgetData) -> String {
    guard let place = d.place else { return nothing(kind, d) }
    let now = d.forecast.map { "\(place.label), \($0.temp.whole) degrees, \(describe($0.code, isDay: $0.isDay).lowercased())" + (d.old ? ", updated \($0.updated.clock)" : "") }
    if kind.showsWarnings, let top = d.top { return ["\(top.title). \(d.period(top))", now].compactMap { $0 }.joined(separator: ". ") }
    if kind == .air {
        return d.air.map { "Air in \(place.label): pollution is \(band($0.index).label), level \($0.index) out of 10" } ?? nothing(kind, d)
    }
    guard let f = d.forecast, let now else { return nothing(kind, d) }
    switch kind {
    case .week: return place.label + ". " + f.days.map { "\($0.date.weekday), \(describe($0.code).lowercased()), high \($0.high.whole), low \($0.low.whole), rain \($0.rainMm.whole) millimetres" }.joined(separator: "; ")
    case .rain: return "\(place.label). " + (f.rainLine ?? "No short-term rain data")
    case .strip: return [now, f.rainLine, "gusts \(f.gust.whole) miles per hour"].compactMap { $0 }.joined(separator: ". ")
    case .keith: return [now, keithSays(d).map { "Keith says: \($0)" }].compactMap { $0 }.joined(separator: ". ")
    default: return now
    }
}

extension Date { var dayOfYear: Int { wallCalendar.ordinality(of: .day, in: .year, for: self) ?? 1 } }
