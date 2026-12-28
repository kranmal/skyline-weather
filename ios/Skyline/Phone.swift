import BackgroundTasks
import CoreLocation
import UserNotifications
import WidgetKit

/// `country` is nil in the UK.
struct Named { let town: String; let country: String? }

/// Apple's own place lookup. It's given a position rounded to about 1 km.
@MainActor func nameOf(_ lat: Double, _ lon: Double) async -> Named? {
    let geocoder = CLGeocoder()
    let limit = Task { try await Task.sleep(for: .seconds(10)); geocoder.cancelGeocode() }
    defer { limit.cancel() }
    let spot = CLLocation(latitude: (lat * 100).rounded() / 100, longitude: (lon * 100).rounded() / 100)
    guard let found = try? await geocoder.reverseGeocodeLocation(spot, preferredLocale: Locale(identifier: "en_GB")).first,
          let town = found.locality ?? found.subLocality ?? found.subAdministrativeArea ?? found.administrativeArea else { return nil }
    return Named(town: town, country: found.isoCountryCode == "GB" ? nil : found.country ?? found.isoCountryCode)
}

/// One approximate position at a time. Nothing is followed in the background.
@MainActor final class PhoneLocator: NSObject, @preconcurrency CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private var fix: CheckedContinuation<CLLocation?, Never>?
    private var decision: CheckedContinuation<Void, Never>?

    /// Nil when location is off or no fix arrives in time.
    static func locate() async -> (Double, Double)? {
        let me = PhoneLocator()
        guard me.allowed else { return nil }
        let found = await me.once()
        return found.map { ($0.coordinate.latitude, $0.coordinate.longitude) }
    }

    /// Asks the first time, then answers with what was decided.
    static func permitted() async -> Bool {
        let me = PhoneLocator()
        if me.manager.authorizationStatus == .notDetermined {
            await withCheckedContinuation { me.decision = $0; me.manager.delegate = me; me.manager.requestWhenInUseAuthorization() }
        }
        return me.allowed
    }

    private var allowed: Bool { [.authorizedWhenInUse, .authorizedAlways].contains(manager.authorizationStatus) }

    private func once() async -> CLLocation? {
        manager.desiredAccuracy = kCLLocationAccuracyReduced
        manager.delegate = self
        let limit = Task { try await Task.sleep(for: .seconds(15)); finish(manager.location) }
        defer { limit.cancel() }
        return await withCheckedContinuation { fix = $0; manager.requestLocation() }
    }

    private func finish(_ l: CLLocation?) { fix?.resume(returning: l); fix = nil }

    func locationManager(_ m: CLLocationManager, didUpdateLocations l: [CLLocation]) { finish(l.last) }
    func locationManager(_ m: CLLocationManager, didFailWithError error: Error) { finish(m.location) }
    func locationManagerDidChangeAuthorization(_ m: CLLocationManager) {
        guard m.authorizationStatus != .notDetermined else { return }
        decision?.resume()
        decision = nil
    }
}

/// Background checks for warnings and earthquakes. iOS decides when they run, and may leave hours between them.
enum Checks {
    static let id = "io.github.kranmal.skyline.check"

    static func canNotify() async -> Bool {
        let s = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        return s == .authorized || s == .provisional || s == .ephemeral
    }

    /// A changed setting is also checked straight away.
    @MainActor static func schedule(_ on: Bool) {
        guard on else { BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: id); return }
        next()
        Task { await run() }
    }

    static func next() {
        let r = BGAppRefreshTaskRequest(identifier: id)
        r.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(r)
    }

    static func keepGoing(_ store: Store = .shared) async {
        let s = await store.saved()
        if s.warningAlerts || s.quakeAlerts { next() }
    }

    static func run(_ store: Store = .shared, _ sources: Sources = Sources()) async {
        await clearOld()
        // Without permission nothing would be shown, so nothing must be recorded as seen.
        guard await canNotify() else { return }
        let saved = await store.saved()
        // Separate, so one failing feed never holds back the other's alerts.
        async let w: Void? = saved.warningAlerts ? try? checkWarnings(store, sources, nowMs()) : nil
        async let q: Void? = saved.quakeAlerts ? try? checkQuakes(store, sources, nowMs()) : nil
        _ = await (w, q)
        WidgetCenter.shared.reloadAllTimelines()
    }

    private static func checkWarnings(_ store: Store, _ sources: Sources, _ now: Int) async throws {
        let feed = try await sources.warnings(now)
        await store.saveWarnings(feed)
        let (notices, seen) = newNotices(feed, await store.saved().places, await store.seen(), now)
        for n in notices {
            await post("\(n.place.id)/\(n.warning.id)", n.place, .warnings, urgent: n.warning.level >= 3, thread: "warnings",
                       "\(n.warning.title): \(n.place.spoken)", "\(n.warning.period(now)). \(n.warning.headline)\n\(n.warning.sender)", until: n.warning.endsMs)
        }
        await store.saveSeen(seen)
    }

    private static func checkQuakes(_ store: Store, _ sources: Sources, _ now: Int) async throws {
        let feed = try await sources.quakes(await store.quakes(), now)
        await store.saveQuakes(feed)
        let (notices, seen) = newQuakeNotices(feed, await store.saved(), await store.seenQuakes(), now)
        for n in notices {
            await post("quake/\(n.quake.id)", n.place, .quakes, urgent: true, thread: "quakes",
                       String(format: "Magnitude %.1f earthquake", n.quake.mag),
                       "\(n.quake.place), \(n.km) km from \(n.place.spoken), \(ago(now - n.quake.timeMs)). Reported by \(n.quake.agency).", until: now + dayMs)
        }
        await store.saveSeenQuakes(seen)
    }

    private static func post(_ key: String, _ place: Place, _ to: Screen, urgent: Bool, thread: String, _ title: String, _ body: String, until: Int) async {
        let c = UNMutableNotificationContent()
        c.title = title
        c.body = body
        c.sound = .default
        c.threadIdentifier = thread
        c.relevanceScore = urgent ? 1 : 0.5
        c.userInfo = ["place": place.id, "screen": to.rawValue, "until": until]
        try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: key, content: c, trigger: nil))
    }

    /// Takes away notices for warnings that have ended.
    private static func clearOld() async {
        let centre = UNUserNotificationCenter.current()
        let now = nowMs()
        let old = await centre.deliveredNotifications().filter { ($0.request.content.userInfo["until"] as? Int ?? .max) < now }.map(\.request.identifier)
        centre.removeDeliveredNotifications(withIdentifiers: old)
    }
}

extension Place { var spoken: String { id == here ? "your last known location" : name } }
extension Quake { var agency: String { from == "bgs" ? "BGS" : "EMSC" } }
