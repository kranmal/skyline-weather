import Foundation

let dayMs = 86_400_000
let nearKm = 300.0
let worldMag = 4.5

struct Quake: Codable, Hashable, Identifiable {
    var id: String, from: String, place: String, mag: Double, depthKm: Double, lat: Double, lon: Double, timeMs: Int, link: String
}

/// `missing` names agencies that couldn't be reached or read, so the list may be incomplete.
struct QuakeFeed: Codable { var fetchedAt: Int; var quakes: [Quake]; var missing: [String] = [] }

struct Unreadable: LocalizedError { let what: String; var errorDescription: String? { what } }

func kmBetween(_ aLat: Double, _ aLon: Double, _ bLat: Double, _ bLon: Double) -> Double {
    let r = Double.pi / 180
    let h = pow(sin((bLat - aLat) * r / 2), 2) + cos(aLat * r) * cos(bLat * r) * pow(sin((bLon - aLon) * r / 2), 2)
    return 2 * 6371 * asin(min(1, h).squareRoot())
}

extension Quake { func km(from p: Place) -> Double { kmBetween(lat, lon, p.lat, p.lon) } }

/// Agencies give the same quake different ids and slightly different positions.
private func sameQuake(_ aMs: Int, _ aLat: Double, _ aLon: Double, _ b: Quake) -> Bool {
    abs(aMs - b.timeMs) <= 60_000 && kmBetween(aLat, aLon, b.lat, b.lon) <= 100
}

private struct Agency {
    let key: String, name: String
    let url: (Int) -> String
    let parse: (String) throws -> [Quake]
}

private let emscStart = formatter("yyyy-MM-dd'T'HH:mm:ss", locale: "en_US_POSIX")
private func emsc(_ nowMs: Int, days: Int, _ extra: String) -> String {
    "https://www.seismicportal.eu/fdsnws/event/1/query?format=json&limit=500&start=" + emscStart.string(from: Date(ms: nowMs - days * dayMs)) + extra
}

// Order matters: where two agencies report one quake, the first is kept. BGS names UK places best.
private let agencies = [
    Agency(key: "bgs", name: "BGS", url: { _ in "https://earthquakes.bgs.ac.uk/feeds/MhSeismology.xml" }, parse: parseBgs),
    // A fixed box around the UK and its neighbours, so no saved place is sent.
    Agency(key: "near", name: "EMSC", url: { emsc($0, days: 30, "&minlat=48&maxlat=62&minlon=-14&maxlon=6") }, parse: { try parseEmsc($0, "near") }),
    Agency(key: "world", name: "EMSC", url: { emsc($0, days: 7, "&minmag=\(worldMag)") }, parse: { try parseEmsc($0, "world") }),
]

func liveQuakes(old: QuakeFeed?, nowMs: Int, get: (String) async throws -> String = httpGet) async throws -> QuakeFeed {
    var missing: [String] = [], reached = 0, all: [Quake] = []
    for a in agencies {
        do {
            all += try a.parse(try await get(a.url(nowMs)))
            reached += 1
        } catch {
            try Task.checkCancellation()
            if !missing.contains(a.name) { missing.append(a.name) }
            all += (old?.quakes ?? []).filter { $0.from == a.key }
        }
    }
    if reached == 0 { throw Unreadable(what: "No earthquake agency could be reached") }
    var kept: [Quake] = []
    for e in all where nowMs - e.timeMs < 30 * dayMs && !kept.contains(where: { sameQuake($0.timeMs, $0.lat, $0.lon, e) }) { kept.append(e) }
    return QuakeFeed(fetchedAt: nowMs, quakes: kept.sorted { $0.timeMs > $1.timeMs }, missing: missing)
}

private let bgsTime = formatter("d MMM yyyy HH:mm:ss", locale: "en_US_POSIX")

func parseBgs(_ xml: String) throws -> [Quake] {
    guard xml.contains("<rss") else { throw Unreadable(what: "Not a BGS feed") }
    let bgsItem = #/<item>(.*?)</item>/#.dotMatchesNewlines()
    let bgsText = #/Origin date/time: (.+?) ; Location: (.*?) ; Lat/long: *(-?[\d.]+), *(-?[\d.]+) ; Depth: *(-?[\d.]+) km ; Magnitude: *(-?[\d.]+)/#
    let bgsLink = #/<link>https?://(.*?)</link>/#
    return try xml.matches(of: bgsItem).map { item in
        let text = item.output.1
        guard let m = text.firstMatch(of: bgsText)?.output, let lat = Double(m.3), let lon = Double(m.4), let depth = Double(m.5), let mag = Double(m.6),
              let at = bgsTime.date(from: String(m.1.split(separator: ", ", maxSplits: 1).last ?? "")) else { throw Unreadable(what: "Unexpected BGS entry") }
        let link = "https://" + (text.firstMatch(of: bgsLink).map { String($0.output.1) } ?? "earthquakes.bgs.ac.uk/")
        let place = m.2.replacingOccurrences(of: "&amp;", with: "&").replacingOccurrences(of: ",", with: ", ")
        return Quake(id: link, from: "bgs", place: tidy(place), mag: mag, depthKm: depth, lat: lat, lon: lon, timeMs: at.ms, link: link)
    }
}

private struct EmscDto: Decodable {
    struct Feature: Decodable { let properties: Props }
    struct Props: Decodable { let unid: String, time: String, flynn_region: String, lat: Double, lon: Double, depth: Double?, evtype: String?, mag: Double }
    let features: [Feature]
}

func parseEmsc(_ text: String, _ key: String) throws -> [Quake] {
    if text.allSatisfy(\.isWhitespace) { return [] } // how the service says "none"
    return try JSONDecoder().decode(EmscDto.self, from: Data(text.utf8)).features.map(\.properties)
        .filter { ($0.evtype ?? "ke").hasSuffix("e") } // leaves out explosions, quarry blasts and the like
        .map {
            Quake(id: $0.unid, from: key, place: tidy($0.flynn_region), mag: $0.mag, depthKm: abs($0.depth ?? 0), lat: $0.lat, lon: $0.lon,
                  timeMs: try isoMs($0.time), link: "https://www.seismicportal.eu/eventdetails.html?unid=\($0.unid)")
        }
}

private let iso = ISO8601DateFormatter()
/// Reads an ISO time with an offset and any number of decimal places.
func isoMs(_ text: String) throws -> Int {
    let m = text.firstMatch(of: #/\.\d+/#)
    guard let date = iso.date(from: m.map { text.replacingCharacters(in: $0.range, with: "") } ?? text) else { throw Unreadable(what: "Unexpected time") }
    return date.ms + Int((m.flatMap { Double("0" + $0.output) } ?? 0) * 1000)
}

private let small: Set = ["of", "the", "and", "near", "off"]

/// Both agencies write names in capitals.
func tidy(_ name: String) -> String {
    name.lowercased().split(whereSeparator: \.isWhitespace).enumerated().map { i, w in
        if i > 0 && small.contains(String(w)) { return String(w) }
        var out = "", start = true
        for c in w {
            out += start ? c.uppercased() : String(c)
            start = ".-(/".contains(c)
        }
        return out
    }.joined(separator: " ")
}

func ago(_ ms: Int) -> String {
    let min = max(0, ms / 60_000)
    if min < 60 { return "\(min) min ago" }
    if min < 48 * 60 { return "\(min / 60) h ago" }
    return "\(min / 1440) days ago"
}

// MARK: Notifications

struct SeenQuake: Codable, Hashable { var timeMs: Int, lat: Double, lon: Double }
struct QuakeNotice { let place: Place; let quake: Quake; let km: Int }

/// One alert per quake, for the nearest saved place. Matched by time and position, since agencies' ids differ.
func newQuakeNotices(_ feed: QuakeFeed, _ saved: Saved, _ seen: [SeenQuake], _ nowMs: Int) -> ([QuakeNotice], [SeenQuake]) {
    let notices: [QuakeNotice] = feed.quakes.compactMap { e in
        guard nowMs - e.timeMs < dayMs, e.mag >= saved.quakeMag, !seen.contains(where: { sameQuake($0.timeMs, $0.lat, $0.lon, e) }),
              let place = saved.places.min(by: { e.km(from: $0) < e.km(from: $1) }) else { return nil }
        let km = e.km(from: place)
        return km <= Double(saved.quakeKm) ? QuakeNotice(place: place, quake: e, km: Int(km)) : nil
    }
    return (notices, seen.filter { nowMs - $0.timeMs < 3 * dayMs } + notices.map { SeenQuake(timeMs: $0.quake.timeMs, lat: $0.quake.lat, lon: $0.quake.lon) })
}
