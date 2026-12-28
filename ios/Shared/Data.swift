import Foundation

let here = "here"

struct Place: Codable, Hashable, Identifiable {
    var id: String, name: String, region: String, lat: Double, lon: Double
    /// For "My location": the town it's in, once known.
    var near: String? = nil

    var label: String { near ?? name }

    /// The town only still applies if the position is the same to within about 1 km.
    func movedTo(_ lat: Double, _ lon: Double) -> Place {
        var p = self
        p.lat = lat
        p.lon = lon
        if p.airKey != airKey { p.near = nil; p.region = "" }
        return p
    }
}

struct Saved: Codable, Equatable {
    var places: [Place] = []
    var selectedId: String? = nil
    var warningAlerts = false, quakeAlerts = false, quakeMag = 3.0, quakeKm = 200
    var mood = Mood.rude

    var selected: Place? { places.first { $0.id == selectedId } }
}

func forecastUrl(_ p: Place) -> String {
    // Two decimals is about 1 km: enough for weather without sending an exact position.
    String(format: "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f", p.lat, p.lon) +
        "&timezone=auto&wind_speed_unit=mph&forecast_days=7&forecast_hours=49&forecast_minutely_15=24" +
        "&current=temperature_2m,apparent_temperature,weather_code,wind_gusts_10m,wind_direction_10m,relative_humidity_2m,pressure_msl" +
        "&minutely_15=precipitation" +
        "&hourly=temperature_2m,precipitation,weather_code,wind_gusts_10m,cloud_cover,is_day" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,sunrise,sunset"
}

private let session: URLSession = {
    let c = URLSessionConfiguration.ephemeral
    c.timeoutIntervalForRequest = 15
    c.timeoutIntervalForResource = 30
    c.requestCachePolicy = .reloadIgnoringLocalCacheData
    return URLSession(configuration: c)
}()

@Sendable func httpGet(_ url: String) async throws -> String {
    guard let u = URL(string: url) else { throw URLError(.badURL) }
    let (data, response) = try await session.data(from: u)
    let code = (response as? HTTPURLResponse)?.statusCode ?? 0
    if code == 204 { return "" } // success with nothing to report
    guard code == 200 else { throw Unreadable(what: "HTTP \(code)") }
    return String(decoding: data, as: UTF8.self)
}

func decode<T: Decodable>(_ text: String) throws -> T { try JSONDecoder().decode(T.self, from: Data(text.utf8)) }

private struct SearchDto: Decodable {
    struct Hit: Decodable { let id: Int, name: String, latitude: Double, longitude: Double, country: String?, admin1: String?, admin2: String? }
    let results: [Hit]?
}

func parseSearch(_ text: String) throws -> [Place] {
    let dto: SearchDto = try decode(text)
    return (dto.results ?? []).map { h in
        var region: [String] = []
        for part in [h.admin2, h.admin1, h.country].compactMap({ $0 }) where !region.contains(part) { region.append(part) }
        return Place(id: String(h.id), name: h.name, region: region.joined(separator: ", "), lat: h.latitude, lon: h.longitude)
    }
}

func searchUrl(_ query: String) -> String {
    var c = URLComponents(string: "https://geocoding-api.open-meteo.com/v1/search")!
    c.queryItems = [.init(name: "name", value: query), .init(name: "count", value: "10"), .init(name: "language", value: "en")]
    return c.url!.absoluteString.replacingOccurrences(of: "+", with: "%2B")
}

// MARK: Radar

let radarUrl = "https://api.rainviewer.com/public/weather-maps.json"

private struct RadarDto: Decodable {
    struct Past: Decodable { let past: [Frame] }
    struct Frame: Decodable { let time: Int, path: String }
    let host: String, radar: Past
}

struct RadarFrame: Hashable { let timeMs: Int; let tiles: String }
struct Radar: Equatable { let fetchedAt: Int; let frames: [RadarFrame] }

func parseRadar(_ text: String, _ fetchedAt: Int) throws -> Radar {
    let dto: RadarDto = try decode(text)
    guard dto.host.hasPrefix("https://") else { throw Unreadable(what: "radar host") }
    // 512 px tiles, colour scheme 2 (the only one still offered), smoothed, snow shown separately.
    return Radar(fetchedAt: fetchedAt, frames: dto.radar.past.sorted { $0.time < $1.time }.map {
        RadarFrame(timeMs: $0.time * 1000, tiles: "\(dto.host)\($0.path)/512/{z}/{x}/{y}/2/1_1.png")
    })
}

// MARK: Sources

/// Everything the app reads from the internet. Tests swap these for canned answers.
struct Sources: Sendable {
    var forecast: @Sendable (Place) async throws -> ForecastDto = { try decode(try await httpGet(forecastUrl($0))) }
    var search: @Sendable (String) async throws -> [Place] = { try parseSearch(try await httpGet(searchUrl($0))) }
    var warnings: @Sendable (Int) async throws -> WarningFeed = { try parseWarnings(try await httpGet(warningsUrl), $0) }
    var radar: @Sendable (Int) async throws -> Radar = { try parseRadar(try await httpGet(radarUrl), $0) }
    var air: @Sendable (Place) async throws -> AirDto = { try decode(try await httpGet(airUrl($0))) }
    var quakes: @Sendable (QuakeFeed?, Int) async throws -> QuakeFeed = { try await liveQuakes(old: $0, nowMs: $1) }
}

// MARK: Store

/// Small JSON files, written atomically, shared by the app and its widgets. A damaged file counts as missing.
actor Store {
    static let group = "group.io.github.kranmal.skyline"
    static let shared: Store = {
        let fm = FileManager.default
        let base = fm.containerURL(forSecurityApplicationGroupIdentifier: group) ?? fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return Store(base.appending(path: "Skyline", directoryHint: .isDirectory))
    }()

    private let dir: URL
    init(_ dir: URL) {
        self.dir = dir
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    }

    func saved() -> Saved { read("places.json") ?? Saved() }
    func save(_ s: Saved) { write("places.json", s) }
    func forecast(_ id: String) -> CachedForecast? { read("forecast-\(id).json") }
    func saveForecast(_ id: String, _ f: CachedForecast) { write("forecast-\(id).json", f) }
    func deleteForecast(_ id: String) { delete("forecast-\(id).json") }
    func air() -> CachedAir? { read("air.json") }
    func saveAir(_ a: CachedAir) { write("air.json", a) }
    func deleteAir() { delete("air.json") }
    func logbook() -> [LogEntry] { read("logbook.json") ?? [] }
    func saveLogbook(_ l: [LogEntry]) { write("logbook.json", l) }
    func warnings() -> WarningFeed? { read("warnings.json") }
    func saveWarnings(_ f: WarningFeed) { write("warnings.json", f) }
    func quakes() -> QuakeFeed? { read("quakes.json") }
    func saveQuakes(_ f: QuakeFeed) { write("quakes.json", f) }
    func seenQuakes() -> [SeenQuake] { read("quakes-seen.json") ?? [] }
    func saveSeenQuakes(_ s: [SeenQuake]) { write("quakes-seen.json", s) }
    func seen() -> [Seen] { read("warnings-seen.json") ?? [] }
    func saveSeen(_ s: [Seen]) { write("warnings-seen.json", s) }

    private func read<T: Decodable>(_ name: String) -> T? {
        (try? Data(contentsOf: dir.appending(path: name))).flatMap { try? JSONDecoder().decode(T.self, from: $0) }
    }
    private func write<T: Encodable>(_ name: String, _ value: T) {
        // Readable while the phone is locked (after the first unlock), so Lock Screen widgets keep working.
        try? JSONEncoder().encode(value).write(to: dir.appending(path: name), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }
    private func delete(_ name: String) { try? FileManager.default.removeItem(at: dir.appending(path: name)) }
}
