import Foundation

struct AirDto: Codable {
    var utcOffsetSeconds: Int, hourly: AirHourly
    enum CodingKeys: String, CodingKey { case utcOffsetSeconds = "utc_offset_seconds", hourly }
}

struct AirHourly: Codable {
    var time: [String], pm25: [Double?], pm10: [Double?], no2: [Double?], ozone: [Double?], so2: [Double?]
    enum CodingKeys: String, CodingKey { case time, pm25 = "pm2_5", pm10, no2 = "nitrogen_dioxide", ozone, so2 = "sulphur_dioxide" }
}

/// `key` is the rounded position, so "My location" never shows another town's air after a move.
struct CachedAir: Codable { var key: String; var fetchedAt: Int; var data: AirDto }

extension Place { var airKey: String { String(format: "latitude=%.2f&longitude=%.2f", lat, lon) } }

/// Yesterday is included because the index uses averages of up to 24 hours.
func airUrl(_ p: Place) -> String {
    "https://air-quality-api.open-meteo.com/v1/air-quality?\(p.airKey)&timezone=auto&past_days=1&forecast_days=3&hourly=pm2_5,pm10,nitrogen_dioxide,ozone,sulphur_dioxide"
}

/// UK Daily Air Quality Index. `tops` are the highest whole µg/m³ for levels 1 to 9, from GOV.UK (read December 2026).
/// `hours` is the averaging period. Sulphur dioxide officially uses 15 minutes; hourly is the finest available here.
enum Pollutant: CaseIterable {
    case pm25, pm10, no2, ozone, so2

    var label: String {
        switch self {
        case .pm25: "Fine particles (PM2.5)"
        case .pm10: "Coarse particles (PM10)"
        case .no2: "Nitrogen dioxide"
        case .ozone: "Ozone"
        case .so2: "Sulphur dioxide"
        }
    }
    var hours: Int { switch self { case .pm25, .pm10: 24; case .ozone: 8; case .no2, .so2: 1 } }
    func values(_ h: AirHourly) -> [Double?] {
        switch self { case .pm25: h.pm25; case .pm10: h.pm10; case .no2: h.no2; case .ozone: h.ozone; case .so2: h.so2 }
    }
    private var tops: [Int] {
        switch self {
        case .pm25: [11, 23, 35, 41, 47, 53, 58, 64, 70]
        case .pm10: [16, 33, 50, 58, 66, 75, 83, 91, 100]
        case .no2: [67, 134, 200, 267, 334, 400, 467, 534, 600]
        case .ozone: [33, 66, 100, 120, 140, 160, 187, 213, 240]
        case .so2: [88, 177, 266, 354, 443, 532, 710, 887, 1064]
        }
    }
    var lowTop: Int { tops[2] }
    func level(_ value: Double) -> Int { (tops.firstIndex { value.whole <= $0 } ?? 9) + 1 }
}

enum Band: String, Comparable {
    case low, moderate, high, veryHigh = "very high"
    private var rank: Int { switch self { case .low: 0; case .moderate: 1; case .high: 2; case .veryHigh: 3 } }
    static func < (a: Band, b: Band) -> Bool { a.rank < b.rank }
}
func band(_ index: Int) -> Band { index <= 3 ? .low : index <= 6 ? .moderate : index <= 9 ? .high : .veryHigh }

struct Reading: Hashable { let pollutant: Pollutant; let value: Double; let level: Int }
struct AirHour: Hashable { let time: Wall; let index: Int; let strength: Double }
struct Air {
    var now: Wall
    var readings: [Reading]
    /// Never empty.
    var hours: [AirHour]
    /// Start of the cleanest two daytime hours; nil if there's little in it.
    var cleanest: Wall?
    var index: Int { hours[0].index }
}

extension CachedAir {
    /// What is known from `nowMs` on, or nil if the data has run out or a pollutant is missing: a partial index could read too low.
    func at(_ nowMs: Int) -> Air? {
        let now = Date.wall(nowMs, offset: data.utcOffsetSeconds)
        let times = data.hourly.time.compactMap(parseWall)
        guard times.count == data.hourly.time.count, let first = times.lastIndex(where: { $0 <= now }), times[first].plus(hours: 1) > now else { return nil }

        func readings(_ i: Int) -> [Reading]? {
            var all: [Reading] = []
            for p in Pollutant.allCases {
                let v = p.values(data.hourly)
                guard i < v.count else { return nil }
                let span = v[max(0, i - p.hours + 1)...i].compactMap { $0 }
                if Double(span.count) < Double(p.hours) * 0.75 { return nil }
                let mean = span.reduce(0, +) / Double(span.count)
                all.append(Reading(pollutant: p, value: mean, level: p.level(mean)))
            }
            return all
        }
        guard let current = readings(first) else { return nil }
        var hours: [AirHour] = []
        for i in first..<min(first + 24, times.count) {
            guard let rs = readings(i) else { break }
            // The index moves slowly because of its averages, so the unaveraged hour decides which time is cleanest.
            let strength = Pollutant.allCases.map { ($0.values(data.hourly)[i] ?? 0) / Double($0.lowTop) }.max()!
            hours.append(AirHour(time: times[i], index: rs.map(\.level).max()!, strength: strength))
        }
        let pairs = zip(hours, hours.dropFirst()).filter { (7...19).contains($0.0.time.wallHour) }.map { ($0.time, ($0.strength + $1.strength) / 2) }
        let best = pairs.min { $0.1 < $1.1 }
        let worst = pairs.map(\.1).max() ?? 0
        return Air(now: now, readings: current, hours: hours, cleanest: best.flatMap { worst - $0.1 >= 0.05 ? $0.0 : nil })
    }
}
