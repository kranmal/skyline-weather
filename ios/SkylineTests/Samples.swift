import XCTest
@testable import Skyline

func at(_ t: String) -> Wall { parseWall(String(t.prefix(16)))! }
func ms(_ t: String) -> Int { try! isoMs((t.count == 16 ? t + ":00" : t) + "Z") }
let now = ms("2026-12-24T14:08")
let london = Place(id: "1", name: "London", region: "England, United Kingdom", lat: 51.51, lon: -0.13)
let leeds = Place(id: "2", name: "Leeds", region: "England, United Kingdom", lat: 53.80, lon: -1.55)
let paris = Place(id: "9", name: "Paris", region: "Ile-de-France, France", lat: 48.85, lon: 2.35)

struct Offline: Error {}
private final class Marker {}
func fixture(_ name: String) throws -> String {
    let url = try XCTUnwrap(Bundle(for: Marker.self).url(forResource: name, withExtension: nil) ?? Bundle(for: Marker.self).url(forResource: name, withExtension: nil, subdirectory: "Fixtures"))
    return try String(contentsOf: url, encoding: .utf8)
}

private let minute = formatter("yyyy-MM-dd'T'HH:mm", locale: "en_US_POSIX")

/// 49 hours from 14:00 on 24 Dec 2026; hourly rain and gust values equal their index so shifts are visible.
func sample(_ quarters: [Double?] = Array(repeating: 0, count: 24), cloud: Int = 100) -> CachedForecast {
    let start = at("2026-12-24T14:00"), n = 0..<49
    let days = (0..<7).map { String(minute.string(from: start.plus(hours: 24 * $0)).prefix(10)) }
    return CachedForecast(fetchedAt: now, data: ForecastDto(
        utcOffsetSeconds: 0, current: CurrentDto(temp: 13.4, feels: 11.4, code: 3, gust: 20.4, direction: 315),
        quarterHours: QuarterDto(time: quarters.indices.map { minute.string(from: start.plus(minutes: 15 * $0)) }, precipitation: quarters),
        hourly: HourlyDto(
            time: n.map { minute.string(from: start.plus(hours: $0)) }, temp: n.map { 10 + Double($0 % 8) }, precipitation: n.map { Double($0) },
            code: n.map { [3, 61, 65, 80, 3, 2, 0, 0][$0 % 8] }, gust: n.map { Double($0) }, cloud: n.map { _ in cloud }, isDay: n.map { $0 < 2 ? 1 : 0 }),
        daily: DailyDto(time: days, code: [61, 3, 0, 2, 71, 95, 51], high: (0..<7).map { 10 + Double($0) }, low: (0..<7).map { 3 + Double($0) }, rain: (0..<7).map { Double($0) },
                        sunrise: days.map { $0 + "T08:05" }, sunset: days.map { $0 + "T15:55" })))
}

/// 72 hours from midnight on 23 December, so index 38 is 14:00 on the 24th.
func airOf(pm25: (Int) -> Double? = { _ in 5 }, ozone: (Int) -> Double? = { _ in 20 }, no2: (Int) -> Double? = { _ in 10 }) -> AirDto {
    let n = 0..<72, start = at("2026-12-23T00:00")
    return AirDto(utcOffsetSeconds: 0, hourly: AirHourly(time: n.map { minute.string(from: start.plus(hours: $0)) }, pm25: n.map(pm25), pm10: n.map { _ in 5 }, no2: n.map(no2), ozone: n.map(ozone), so2: n.map { _ in 1 }))
}

func alert(_ id: String, level: Int = 2, polygon: String? = "51,-1 52,-1 52,1 51,1 51,-1", type: String = "Alert", refs: String? = nil, status: String = "Actual",
           onset: String = "2026-12-24T12:00:00+00:00", expires: String = "2026-12-24T21:00:00+00:00", title: String = "Yellow wind warning") -> String {
    """
    {"alert":{"identifier":"\(id)","status":"\(status)","msgType":"\(type)",\(refs.map { "\"references\":\"\($0)\"," } ?? "")"info":[{"language":"en-GB","event":"\(title)",
    "headline":"Strong winds may cause some disruption","description":"Gusts of 50 to 60 mph.","instruction":"Tie down loose items.","onset":"\(onset)","expires":"\(expires)","senderName":"UK Met Office",
    "web":"https://www.metoffice.gov.uk/","area":[{"areaDesc":"London & South East England"\(polygon.map { ",\"polygon\":[\"\($0)\"]" } ?? "")}],"parameter":[{"valueName":"awareness_level","value":"\(level); X; Y"}]}]}}
    """
}
func feedOf(_ alerts: String...) throws -> WarningFeed { try parseWarnings("{\"warnings\":[\(alerts.joined(separator: ","))]}", now) }

func quake(_ id: String, _ mag: Double, _ t: String, _ lat: Double = 51.6, _ lon: Double = -0.2, from: String = "bgs", place: String = "Test Town") -> Quake {
    Quake(id: id, from: from, place: place, mag: mag, depthKm: 8, lat: lat, lon: lon, timeMs: ms(t), link: "https://x/\(id)")
}
func newStore() -> Store { Store(FileManager.default.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)) }
