import Foundation

/// Open-Meteo's response, stored as received so the cache never depends on our own model.
struct ForecastDto: Codable {
    var utcOffsetSeconds: Int
    var current: CurrentDto
    var quarterHours: QuarterDto
    var hourly: HourlyDto
    var daily: DailyDto

    enum CodingKeys: String, CodingKey {
        case utcOffsetSeconds = "utc_offset_seconds", current, quarterHours = "minutely_15", hourly, daily
    }
}

struct CurrentDto: Codable {
    var temp: Double, feels: Double, code: Int, gust: Double, direction: Double
    var humidity: Double?, pressure: Double?

    enum CodingKeys: String, CodingKey {
        case temp = "temperature_2m", feels = "apparent_temperature", code = "weather_code", gust = "wind_gusts_10m"
        case direction = "wind_direction_10m", humidity = "relative_humidity_2m", pressure = "pressure_msl"
    }
}

struct QuarterDto: Codable { var time: [String]; var precipitation: [Double?] }

struct HourlyDto: Codable {
    var time: [String], temp: [Double?], precipitation: [Double?], code: [Int?], gust: [Double?], cloud: [Int?], isDay: [Int?]

    enum CodingKeys: String, CodingKey {
        case time, temp = "temperature_2m", precipitation, code = "weather_code", gust = "wind_gusts_10m", cloud = "cloud_cover", isDay = "is_day"
    }
}

struct DailyDto: Codable {
    var time: [String], code: [Int?], high: [Double?], low: [Double?], rain: [Double?], sunrise: [String], sunset: [String]

    enum CodingKeys: String, CodingKey {
        case time, code = "weather_code", high = "temperature_2m_max", low = "temperature_2m_min", rain = "precipitation_sum", sunrise, sunset
    }
}

struct CachedForecast: Codable { var fetchedAt: Int; var data: ForecastDto }

struct RainStep: Hashable { let start: Wall; let mm: Double }
struct Hour: Hashable { let time: Wall; let temp: Double; let rainMm: Double; let code: Int; let gust: Double; let cloud: Int; let isDay: Bool }
struct Day: Hashable { let date: Wall; let code: Int; let low: Double; let high: Double; let rainMm: Double; let sunrise: Wall; let sunset: Wall }

struct Forecast {
    var now: Wall
    var updated: Wall
    var temp: Double
    /// Nil once the reading is too old to describe "now"; `temp` then comes from the hourly forecast.
    var feels: Double?
    var gust: Double
    var windFrom: String?
    var code: Int
    var rain: [RainStep]
    /// Never empty.
    var hours: [Hour]
    var days: [Day]
    var humidity: Double?
    var pressure: Double?
}

private let currentValidMs = 90 * 60_000

extension CachedForecast {
    /// Returns what is still true at `nowMs`, or nil if the cached data has run out.
    func at(_ nowMs: Int) -> Forecast? {
        let now = Date.wall(nowMs, offset: data.utcOffsetSeconds)

        // Rain and gust values cover the period BEFORE their timestamp, so each hour takes the next entry's.
        let h = data.hourly
        let hours: [Hour] = h.time.indices.dropLast().compactMap { i in
            guard let time = parseWall(h.time[i]), time.plus(hours: 1) > now,
                  let temp = h.temp[safe: i] ?? nil, let code = h.code[safe: i] ?? nil,
                  let gust = h.gust[safe: i + 1] ?? nil, let cloud = h.cloud[safe: i] ?? nil else { return nil }
            return Hour(time: time, temp: temp, rainMm: (h.precipitation[safe: i + 1] ?? nil) ?? 0, code: code, gust: gust, cloud: cloud, isDay: (h.isDay[safe: i] ?? nil) == 1)
        }
        guard let first = hours.first else { return nil }

        let q = data.quarterHours
        let rain: [RainStep] = q.time.indices.compactMap { i in
            guard let mm = q.precipitation[safe: i] ?? nil, let end = parseWall(q.time[i]), end > now else { return nil }
            return RainStep(start: end.plus(minutes: -15), mm: mm)
        }

        let d = data.daily
        let days: [Day] = d.time.indices.compactMap { i in
            guard let date = parseDay(d.time[i]), date >= now.startOfWallDay, let code = d.code[safe: i] ?? nil,
                  let low = d.low[safe: i] ?? nil, let high = d.high[safe: i] ?? nil,
                  let rise = d.sunrise[safe: i].flatMap(parseWall), let set = d.sunset[safe: i].flatMap(parseWall) else { return nil }
            return Day(date: date, code: code, low: low, high: high, rainMm: (d.rain[safe: i] ?? nil) ?? 0, sunrise: rise, sunset: set)
        }

        let fresh = nowMs - fetchedAt < currentValidMs
        let c = data.current
        return Forecast(
            now: now, updated: .wall(fetchedAt, offset: data.utcOffsetSeconds),
            temp: fresh ? c.temp : first.temp, feels: fresh ? c.feels : nil, gust: fresh ? c.gust : first.gust,
            windFrom: fresh ? compass(c.direction) : nil, code: fresh ? c.code : first.code,
            rain: Array(rain.prefix(8)), hours: hours, days: days,
            humidity: fresh ? c.humidity : nil, pressure: fresh ? c.pressure : nil
        )
    }
}

func compass(_ degrees: Double) -> String {
    ["north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"][floorMod((degrees / 45).whole, 8)]
}
