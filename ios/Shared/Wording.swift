import Foundation

/// A place's own wall-clock time, held as if it were UTC. Always format and compare it with the helpers here.
typealias Wall = Date

private let utc = TimeZone(identifier: "UTC")!
let wallCalendar: Calendar = {
    var c = Calendar(identifier: .gregorian)
    c.timeZone = utc
    c.locale = Locale(identifier: "en_GB")
    return c
}()

func formatter(_ pattern: String, zone: TimeZone = TimeZone(identifier: "UTC")!, locale: String = "en_GB") -> DateFormatter {
    let f = DateFormatter()
    f.locale = Locale(identifier: locale)
    f.calendar = wallCalendar
    f.timeZone = zone
    f.dateFormat = pattern
    return f
}

private let clockFormat = formatter("HH:mm", locale: "en_US_POSIX")
private let wallMinute = formatter("yyyy-MM-dd'T'HH:mm", locale: "en_US_POSIX")
private let wallDay = formatter("yyyy-MM-dd", locale: "en_US_POSIX")
private let weekdayFormat = formatter("EEEE")
private let shortWeekdayFormat = formatter("EEE")

func parseWall(_ s: String) -> Wall? { wallMinute.date(from: s) }
func parseDay(_ s: String) -> Wall? { wallDay.date(from: s) }

extension Date {
    init(ms: Int) { self.init(timeIntervalSince1970: Double(ms) / 1000) }
    var ms: Int { Int((timeIntervalSince1970 * 1000).rounded()) }
    static func wall(_ ms: Int, offset: Int) -> Wall { Date(ms: ms + offset * 1000) }

    var clock: String { clockFormat.string(from: self) }
    var isoDay: String { wallDay.string(from: self) }
    var weekday: String { weekdayFormat.string(from: self) }
    var shortWeekday: String { shortWeekdayFormat.string(from: self) }
    var wallHour: Int { wallCalendar.component(.hour, from: self) }
    var startOfWallDay: Wall { wallCalendar.startOfDay(for: self) }
    func plus(minutes: Int) -> Date { addingTimeInterval(Double(minutes) * 60) }
    func plus(hours: Int) -> Date { addingTimeInterval(Double(hours) * 3600) }
}

func nowMs() -> Int { Date().ms }

extension Array {
    subscript(safe i: Int) -> Element? { indices.contains(i) ? self[i] : nil }
}

extension Double {
    /// Half rounds up, so -0.5 reads as 0.
    var whole: Int { Int((self + 0.5).rounded(.down)) }
}

func floorMod(_ a: Int, _ n: Int) -> Int { ((a % n) + n) % n }

/// WMO weather codes, as used by Open-Meteo.
func describe(_ code: Int, isDay: Bool = true) -> String {
    switch code {
    case 0: isDay ? "Sunny" : "Clear"
    case 1: isDay ? "Mostly sunny" : "Mostly clear"
    case 2: "Part cloudy"
    case 3: "Cloudy"
    case 45, 48: "Fog"
    case 51, 53, 55: "Drizzle"
    case 56, 57, 66, 67: "Freezing rain"
    case 61: "Light rain"
    case 63: "Rain"
    case 65: "Heavy rain"
    case 71, 73, 77: "Snow"
    case 75: "Heavy snow"
    case 80, 81: "Showers"
    case 82: "Heavy showers"
    case 85, 86: "Snow showers"
    case 95, 96, 99: "Thunderstorms"
    default: "Unknown"
    }
}

func isSnow(_ code: Int) -> Bool { (71...77).contains(code) || code == 85 || code == 86 }

extension RainStep { var isWet: Bool { mm >= 0.1 } }

/// When rain starts, or ends if it's already raining; nil if neither is in sight.
func rainChange(_ steps: [RainStep]) -> Wall? {
    guard let first = steps.first else { return nil }
    if !first.isWet { return steps.first { $0.isWet }?.start }
    // One dry quarter-hour is only a gap, so the end needs everything after it to be dry.
    return steps[safe: steps.lastIndex { $0.isWet }! + 1]?.start
}

/// Deliberately says "around": UK quarter-hour rain is a model estimate, not a minute-by-minute reading.
func rainHeadline(_ steps: [RainStep], snow: Bool) -> String {
    guard let first = steps.first else { return "No short-term rain data" }
    let word = snow ? "Snow" : "Rain"
    let change = rainChange(steps)?.clock
    if !first.isWet {
        return change.map { "\(word) likely around \($0)" } ?? "No \(word.lowercased()) expected in the next 2 hours"
    }
    return change.map { "\(word) easing around \($0)" } ?? "\(word) for the next 2 hours"
}

/// Fraction of the moon's face that is lit, 0 (new) to 1 (full). Good to within a few percent.
func moonLit(_ at: Wall) -> Double {
    let days = (at.timeIntervalSince1970 - parseWall("2000-01-06T18:14")!.timeIntervalSince1970) / 86400
    return (1 - cos(2 * .pi * days / 29.530588853)) / 2
}

struct NightSky: Equatable { let title: String; let detail: String; let moonLit: Double }

func nightSky(_ f: Forecast) -> NightSky? {
    guard let today = f.days.first else { return nil }
    let beforeDawn = f.now < today.sunrise
    let start = beforeDawn ? f.now : max(f.now, today.sunset)
    guard let end = beforeDawn ? today.sunrise : f.days[safe: 1]?.sunrise else { return nil }
    let night = f.hours.filter { $0.time.plus(hours: 1) > start && $0.time < end }
    if night.isEmpty { return nil }
    let cloud = night.map(\.cloud).reduce(0, +) / night.count
    let lit = moonLit(start)
    let moon = lit > 0.97 ? "Full moon" : lit < 0.03 ? "New moon" : "Moon \(Int(lit * 100))% lit"
    let rating = cloud > 70 ? "poor for stars" : cloud < 30 && lit < 0.4 ? "good for stars" : "fair for stars"
    return NightSky(title: "Tonight's sky: \(rating)", detail: "\(moon), \(cloud)% cloud on average.", moonLit: lit)
}
