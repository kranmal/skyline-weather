import SwiftUI
import WidgetKit

enum Screen: String, CaseIterable {
    case today, radar, air, quakes, logbook
    // Opened from Today: the bar has room for five.
    case week, warnings, places, settings

    static let menu: [Screen] = [.today, .radar, .air, .quakes, .logbook]

    var label: String {
        switch self {
        case .week: "7 days"
        case .warnings: "Alerts"
        default: rawValue.capitalized
        }
    }
    var icon: String { self == .week ? "ic_today" : "ic_\(rawValue)" }
}

private let freshMs = 15 * 60_000
private let retryMs = 5 * 60_000
private let airFreshMs = 60 * 60_000

@Observable @MainActor
final class Model {
    var screen = Screen.today
    private(set) var now = 0
    private(set) var ready = false
    private(set) var saved = Saved()
    private(set) var forecast: Forecast?
    private(set) var loading = false
    private(set) var problem: String?
    private(set) var query = ""
    private(set) var results: [Place] = []
    private(set) var searchNote: String?
    private(set) var warnings: WarningFeed?
    private(set) var warningsProblem = false
    private(set) var radar: Radar?
    private(set) var radarProblem = false
    private(set) var quakes: QuakeFeed?
    private(set) var quakesProblem = false
    private(set) var air: CachedAir?
    private(set) var airProblem = false
    private(set) var logbook: [LogEntry] = []

    var place: Place? { saved.selected }

    @ObservationIgnored private let sources: Sources
    @ObservationIgnored private let store: Store
    @ObservationIgnored private let locate: @MainActor () async -> (Double, Double)?
    @ObservationIgnored private let name: @MainActor (Double, Double) async -> Named?
    @ObservationIgnored private let schedule: @MainActor (Bool) -> Void
    @ObservationIgnored private let clock: () -> Int

    @ObservationIgnored private var starting: Task<Void, Never>?
    @ObservationIgnored private var loadJob: Task<Void, Never>?
    @ObservationIgnored private var searchJob: Task<Void, Never>?
    @ObservationIgnored private var warningsJob: Task<Void, Never>?
    @ObservationIgnored private var radarJob: Task<Void, Never>?
    @ObservationIgnored private var quakesJob: Task<Void, Never>?
    @ObservationIgnored private var airJob: Task<Void, Never>?
    @ObservationIgnored private var nameJob: Task<Void, Never>?
    @ObservationIgnored private var airTriedKey: String?
    @ObservationIgnored private var lastAirTry = 0
    @ObservationIgnored private var cached: CachedForecast?
    @ObservationIgnored private var lastTry = 0
    @ObservationIgnored private var lastWarningsTry = 0

    init(sources: Sources = Sources(), store: Store = .shared,
         locate: @escaping @MainActor () async -> (Double, Double)? = { await PhoneLocator.locate() },
         name: @escaping @MainActor (Double, Double) async -> Named? = { await nameOf($0, $1) },
         schedule: @escaping @MainActor (Bool) -> Void = { Checks.schedule($0) },
         clock: @escaping () -> Int = nowMs) {
        self.sources = sources
        self.store = store
        self.locate = locate
        self.name = name
        self.schedule = schedule
        self.clock = clock
        starting = Task {
            saved = await store.saved()
            warnings = await store.warnings()
            quakes = await store.quakes()
            air = await store.air()
            logbook = await store.logbook()
            now = clock()
            ready = true
            loadWarnings()
            load(force: false)
        }
    }

    private func recent(_ since: Int, _ within: Int) -> Bool { (0..<within).contains(clock() - since) }

    /// Called when the app comes to the front and every minute while it stays there.
    func tick() {
        guard ready else { return }
        now = clock()
        if !loading {
            if !recent(lastTry, retryMs) { load(force: false) } else { forecast = cached?.at(now) }
        }
        if !recent(lastWarningsTry, retryMs) { loadWarnings() }
        loadFor(screen)
        loadAir()
    }

    /// Returns when everything asked for has finished, so the pull-to-refresh spinner is honest.
    func refresh() async {
        let withQuakes = screen == .quakes
        load(force: true)
        loadWarnings()
        loadAir(force: true)
        if withQuakes { loadQuakes(force: true) }
        await loadJob?.value
        await warningsJob?.value
        await airJob?.value
        if withQuakes { await quakesJob?.value }
    }

    /// Finds the town for "My location". Without an answer it stays unnamed, and the next load tries again.
    private func nameHere() {
        guard let spot = saved.places.first(where: { $0.id == here }), spot.near == nil else { return }
        nameJob?.cancel()
        nameJob = Task {
            guard let got = await name(spot.lat, spot.lon), !Task.isCancelled else { return }
            await changeSaved { s in
                for i in s.places.indices where s.places[i].id == here && s.places[i].airKey == spot.airKey {
                    s.places[i].near = got.town
                    s.places[i].region = got.country ?? ""
                }
            }
        }
    }

    func show(_ to: Screen) {
        screen = to
        loadFor(to)
    }

    private func loadFor(_ screen: Screen) {
        if screen == .radar { loadRadar() }
        if screen == .radar || screen == .quakes { loadQuakes() }
    }

    func loadWarnings() {
        guard warningsJob == nil else { return }
        lastWarningsTry = clock()
        warningsJob = Task {
            defer { warningsJob = nil }
            do {
                let feed = try await sources.warnings(clock())
                warnings = feed
                warningsProblem = false
                now = clock()
                await store.saveWarnings(feed)
            } catch { warningsProblem = true }
        }
    }

    func loadRadar(force: Bool = false) {
        if radarJob != nil || !force && radar.map({ recent($0.fetchedAt, retryMs) }) == true { return }
        radarJob = Task {
            defer { radarJob = nil }
            do {
                radar = try await sources.radar(clock())
                radarProblem = false
            } catch { radarProblem = true }
        }
    }

    func loadQuakes(force: Bool = false) {
        if quakesJob != nil || !force && quakes.map({ recent($0.fetchedAt, retryMs) }) == true { return }
        quakesJob = Task {
            defer { quakesJob = nil }
            do {
                let feed = try await sources.quakes(quakes, clock())
                quakes = feed
                quakesProblem = false
                now = clock()
                await store.saveQuakes(feed)
                await log([quakeStamp(logbook, saved.places, feed.quakes)].compactMap { $0 })
            } catch { quakesProblem = true }
        }
    }

    func loadAir(force: Bool = false) {
        guard let place else { return }
        let key = place.airKey
        let changed = key != airTriedKey
        if !changed && (airJob != nil || !force && recent(lastAirTry, retryMs)) { return }
        if !force, let air, air.key == key, recent(air.fetchedAt, airFreshMs) { return }
        airJob?.cancel()
        airTriedKey = key
        lastAirTry = clock()
        if changed { airProblem = false }
        airJob = Task {
            do {
                let got = CachedAir(key: key, fetchedAt: clock(), data: try await sources.air(place))
                if Task.isCancelled { return }
                air = got
                airProblem = false
                now = clock()
                await store.saveAir(got)
            } catch { if Task.isCancelled { return }; airProblem = true }
            if !Task.isCancelled { airJob = nil }
        }
    }

    private func log(_ entries: [LogEntry]) async {
        let new = entries.filter { e in !logbook.contains { $0.stamp == e.stamp } }
        if new.isEmpty { return }
        logbook += new
        await store.saveLogbook(logbook)
    }

    func setMood(_ mood: Mood) { Task { await changeSaved { $0.mood = mood } } }
    func setWarningAlerts(_ on: Bool) { changeAlerts { $0.warningAlerts = on } }
    func setQuakeAlerts(_ on: Bool) { changeAlerts { $0.quakeAlerts = on } }
    func setQuakeLimits(_ mag: Double, _ km: Int) { changeAlerts { $0.quakeMag = mag; $0.quakeKm = km } }

    private func changeAlerts(_ change: @escaping (inout Saved) -> Void) {
        Task {
            await changeSaved(change)
            // Only after saving: the first background check reads these settings.
            schedule(saved.warningAlerts || saved.quakeAlerts)
        }
    }

    /// From a notification or a widget, possibly before saved places have been read.
    func open(_ placeId: String, _ to: Screen) {
        Task {
            await starting?.value
            if let p = saved.places.first(where: { $0.id == placeId }), p.id != place?.id { await choose(p, force: false) }
            show(to)
        }
    }

    private func load(force: Bool) {
        guard let place else { return }
        loadJob?.cancel()
        if place.id == here { nameHere() }
        lastTry = clock()
        loadAir()
        loading = true
        loadJob = Task {
            let old = await store.forecast(place.id)
            if Task.isCancelled { return }
            cached = old
            now = clock()
            forecast = old?.at(now)
            problem = nil
            if !force, let old, recent(old.fetchedAt, freshMs) { loading = false; return }
            do {
                let target = place.id == here ? await relocate(place) : place
                if Task.isCancelled { return }
                let got = CachedForecast(fetchedAt: clock(), data: try await sources.forecast(target))
                if Task.isCancelled { return }
                cached = got
                now = clock()
                forecast = got.at(now)
                loading = false
                await store.saveForecast(place.id, got)
                if target.airKey != place.airKey { loadAir() } // moved since last time
                if let forecast { await log(newStamps(logbook, target, forecast)) }
            } catch {
                if Task.isCancelled { return }
                loading = false
                problem = error is DecodingError ? "The weather service sent something this app can't read." : "Can't reach the weather service."
            }
        }
    }

    private func relocate(_ old: Place) async -> Place {
        guard let (lat, lon) = await locate(), !Task.isCancelled else { return old }
        await changeSaved { s in for i in s.places.indices where s.places[i].id == here { s.places[i] = s.places[i].movedTo(lat, lon) } }
        nameHere()
        return saved.places.first { $0.id == here } ?? old.movedTo(lat, lon)
    }

    /// Asks for permission first if it hasn't been decided.
    func useMyLocation() {
        loadJob?.cancel()
        searchNote = nil
        loading = true
        loadJob = Task {
            let allowed = await PhoneLocator.permitted()
            let fix = allowed ? await locate() : nil
            if Task.isCancelled { return }
            loading = false
            guard allowed else { searchNote = "Location is off for this app. You can search for a place instead, or turn it on in Settings."; return }
            guard let (lat, lon) = fix else { searchNote = "Couldn't find your location. Check that location is on, or search for a place."; return }
            let before = saved.places.first { $0.id == here } ?? Place(id: here, name: "My location", region: "", lat: lat, lon: lon)
            select(before.movedTo(lat, lon), force: true)
        }
    }

    func select(_ place: Place, force: Bool = false) { Task { await choose(place, force: force) } }

    private func choose(_ place: Place, force: Bool) async {
        searchJob?.cancel()
        loadJob?.cancel() // or a late reply could fill in the previous place's weather
        screen = .today
        forecast = nil
        cached = nil
        problem = nil
        query = ""
        results = []
        searchNote = nil
        await changeSaved { s in
            if place.id == here { s.places = [place] + s.places.filter { $0.id != here } }
            else if !s.places.contains(where: { $0.id == place.id }) { s.places.append(place) }
            s.selectedId = place.id
        }
        load(force: force)
        WidgetCenter.shared.reloadAllTimelines()
    }

    func remove(_ gone: Place) {
        let wasSelected = saved.selectedId == gone.id
        if wasSelected { loadJob?.cancel() }
        Task {
            await changeSaved { s in
                s.places.removeAll { $0.id == gone.id }
                if wasSelected { s.selectedId = s.places.first?.id }
            }
            await store.deleteForecast(gone.id)
            if air?.key == gone.airKey { air = nil; airTriedKey = nil; await store.deleteAir() }
            if wasSelected {
                forecast = nil
                cached = nil
                loading = false
                problem = nil
                load(force: false)
            }
            WidgetCenter.shared.reloadAllTimelines()
        }
    }

    private func changeSaved(_ change: (inout Saved) -> Void) async {
        change(&saved)
        await store.save(saved)
    }

    func search(_ text: String) {
        guard text != query else { return }
        query = text
        searchNote = nil
        searchJob?.cancel()
        let wanted = text.trimmingCharacters(in: .whitespaces)
        if wanted.count < 2 { results = []; return }
        searchJob = Task {
            try? await Task.sleep(for: .milliseconds(350))
            if Task.isCancelled { return }
            do {
                let hits = try await sources.search(wanted)
                if Task.isCancelled { return }
                results = hits
                searchNote = hits.isEmpty ? "No places found. Check the spelling." : nil
            } catch {
                if Task.isCancelled { return }
                results = []
                searchNote = "Search isn't working. Check your connection."
            }
        }
    }
}
