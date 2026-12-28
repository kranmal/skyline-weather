import Foundation

/// `stamp` is a `Stamp` name, kept as text so an entry from another version can't damage the file.
struct LogEntry: Codable, Hashable { var stamp: String; var date: String; var place: String; var value: String }

enum Stamp: String, CaseIterable {
    case frost = "FROST", gust = "GUST", fog = "FOG", heat = "HEAT", pour = "POUR", quake = "QUAKE", snow = "SNOW", stars = "STARS", thunder = "THUNDER"

    private var words: (title: String, how: String, quip: String) {
        switch self {
        case .frost: ("Freezing", "0° or colder", "Your windscreen looked better.")
        case .gust: ("50 mph gust", "Gusts of 50 mph or more", "I went backwards for a mile.")
        case .fog: ("Thick fog", "Fog at one of your places", "Best you've ever looked.")
        case .heat: ("Heatwave", "30° or hotter", "I had four ice creams. None were mine.")
        case .pour: ("Downpour", "Heavy rain", "You looked like a dropped flannel.")
        case .quake: ("Quake nearby", "Magnitude 3 or more within 100 km", "Wasn't me.")
        case .snow: ("Snow", "Snow falling", "I blended in. You didn't.")
        case .stars: ("Starry night", "Clear, with hardly any moon", "Very nice. No chips, though.")
        case .thunder: ("Thunder", "A thunderstorm", "I hid. I'm not ashamed.")
        }
    }
    var title: String { words.title }
    var how: String { words.how }

    /// Earthquakes here may be large, so that one is never a joke.
    func line(_ entry: LogEntry?, _ mood: Mood) -> String {
        guard let entry else { return "Not seen yet. \(how)." }
        if mood == .dry || mood == .rude { return self == .quake ? "Magnitude \(entry.value)." : words.quip }
        return "\(how)."
    }
}

private func seenIn(_ f: Forecast) -> [(Stamp, String)] {
    // Only a fresh reading counts; an old forecast is not weather anyone sat through.
    guard f.feels != nil, let hour = f.hours.first else { return [] }
    var s: [(Stamp, String)] = []
    if f.temp <= 0 { s.append((.frost, "\(f.temp.whole)°")) }
    if f.gust >= 50 { s.append((.gust, "\(f.gust.whole)")) }
    if f.code == 45 || f.code == 48 { s.append((.fog, "0 m")) }
    if f.temp >= 30 { s.append((.heat, "\(f.temp.whole)°")) }
    if f.code == 65 || f.code == 82 { s.append((.pour, "Wet")) }
    if isSnow(f.code) { s.append((.snow, "Brr")) }
    if !hour.isDay && hour.cloud <= 10 && f.code <= 1 && moonLit(f.now) < 0.1 { s.append((.stars, "\(hour.cloud)%")) }
    if f.code >= 95 { s.append((.thunder, "Boom")) }
    return s
}

func newStamps(_ have: [LogEntry], _ place: Place, _ f: Forecast) -> [LogEntry] {
    seenIn(f).filter { s in !have.contains { $0.stamp == s.0.rawValue } }
        .map { LogEntry(stamp: $0.0.rawValue, date: f.now.isoDay, place: place.label, value: $0.1) }
}

private let londonDay = formatter("yyyy-MM-dd", zone: TimeZone(identifier: "Europe/London")!, locale: "en_US_POSIX")

func quakeStamp(_ have: [LogEntry], _ places: [Place], _ quakes: [Quake]) -> LogEntry? {
    if have.contains(where: { $0.stamp == Stamp.quake.rawValue }) { return nil }
    for q in quakes where q.mag >= 3 {
        if let p = places.first(where: { q.km(from: $0) <= 100 }) {
            return LogEntry(stamp: Stamp.quake.rawValue, date: londonDay.string(from: Date(ms: q.timeMs)), place: p.label, value: String(format: "%.1f", q.mag))
        }
    }
    return nil
}

private let longDate = formatter("d MMMM yyyy")
extension LogEntry { var day: String { parseDay(date).map(longDate.string) ?? date } }
