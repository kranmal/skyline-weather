import Foundation

/// Carries UK Met Office and flood-agency warnings, unchanged, with the boundary of each one.
let warningsUrl = "https://feeds.meteoalarm.org/api/v1/warnings/feeds-united-kingdom"
let metOfficeUrl = "https://www.metoffice.gov.uk/weather/warnings-and-advice/uk-warnings"

private struct Lossy<T: Decodable>: Decodable {
    let value: T?
    init(from decoder: Decoder) { value = try? T(from: decoder) }
}
private struct FeedDto: Decodable { let warnings: [Lossy<EnvelopeDto>] }
private struct EnvelopeDto: Decodable { let alert: AlertDto }
private struct AlertDto: Decodable {
    let identifier: String, status: String, msgType: String, references: String?, info: [InfoDto]?
    // References look like "sender,identifier,sent", separated by spaces.
    var replaced: [String] {
        (references ?? "").split(whereSeparator: \.isWhitespace).compactMap { $0.split(separator: ",", omittingEmptySubsequences: false)[safe: 1].map(String.init) }
    }
}
private struct InfoDto: Decodable {
    struct Area: Decodable { let areaDesc: String?, polygon: [String]? }
    struct Param: Decodable { let valueName: String, value: String }
    let language: String?, event: String, headline: String?, description: String?, instruction: String?
    let onset: String?, effective: String?, expires: String, severity: String?, senderName: String?, web: String?
    let area: [Area]?, parameter: [Param]?

    var level: Int {
        if let v = parameter?.first(where: { $0.valueName == "awareness_level" })?.value.split(separator: ";").first,
           let n = Int(v.trimmingCharacters(in: .whitespaces)) { return n }
        return switch severity { case "Extreme": 4; case "Severe": 3; default: 2 }
    }
}

struct Warning: Codable, Hashable, Identifiable {
    var id: String
    /// Earlier versions of this warning that it replaces.
    var replaces: [String]
    /// 2 yellow, 3 amber, 4 red.
    var level: Int
    var title: String, headline: String, description: String, advice: String, sender: String, link: String?, areas: String
    var startsMs: Int, endsMs: Int
    /// Each boundary as lat, lon, lat, lon... Empty when the issuer gave none.
    var shapes: [[Double]]
}

struct WarningFeed: Codable { var fetchedAt: Int; var warnings: [Warning]; var unreadable: Int = 0 }

enum Cover { case here, unknown, elsewhere }

/// One unreadable warning must not hide the rest, so failures are counted and shown.
func parseWarnings(_ text: String, _ fetchedAt: Int) throws -> WarningFeed {
    let all = try JSONDecoder().decode(FeedDto.self, from: Data(text.utf8)).warnings
    var bad = all.filter { $0.value == nil }.count
    let alerts = all.compactMap(\.value?.alert).filter { $0.status == "Actual" }
    let superseded = Set(alerts.flatMap(\.replaced))
    let warnings: [Warning] = alerts.filter { ($0.msgType == "Alert" || $0.msgType == "Update") && !superseded.contains($0.identifier) }.compactMap { a in
        do {
            let infos = a.info ?? []
            guard let i = infos.first(where: { ($0.language ?? "").lowercased().hasPrefix("en") }) ?? infos.first else { throw Unreadable(what: "No details") }
            let trim = { (s: String?) in (s ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
            return Warning(
                id: a.identifier, replaces: a.replaced, level: i.level, title: i.event, headline: i.headline ?? "",
                description: trim(i.description), advice: trim(i.instruction), sender: i.senderName ?? "Official source",
                link: i.web.flatMap { $0.hasPrefix("https://") ? $0 : nil }, areas: (i.area ?? []).map { $0.areaDesc ?? "" }.joined(separator: " | "),
                startsMs: try isoMs(i.onset ?? i.effective ?? i.expires), endsMs: try isoMs(i.expires),
                shapes: try (i.area ?? []).flatMap { $0.polygon ?? [] }.map(shape)
            )
        } catch { bad += 1; return nil }
    }.filter { $0.level >= 2 }
    return WarningFeed(fetchedAt: fetchedAt, warnings: warnings, unreadable: bad)
}

private func shape(_ text: String) throws -> [Double] {
    let out = try text.split(whereSeparator: \.isWhitespace).flatMap { p -> [Double] in
        let pair = p.split(separator: ",").compactMap { Double($0) }
        guard pair.count >= 2 else { throw Unreadable(what: "Bad boundary") }
        return Array(pair.prefix(2))
    }
    guard out.count >= 6 else { throw Unreadable(what: "Bad boundary") }
    return out
}

private func inside(_ s: [Double], _ lat: Double, _ lon: Double) -> Bool {
    var hit = false
    let n = s.count / 2
    var j = n - 1
    for i in 0..<n {
        let aLat = s[2 * i], aLon = s[2 * i + 1], bLat = s[2 * j], bLon = s[2 * j + 1]
        if (aLat > lat) != (bLat > lat) && lon < (bLon - aLon) * (lat - aLat) / (bLat - aLat) + aLon { hit.toggle() }
        j = i
    }
    return hit
}

private let ukTimeFormat = formatter("EEE d MMM HH:mm", zone: TimeZone(identifier: "Europe/London")!)
func ukTime(_ ms: Int) -> String { ukTimeFormat.string(from: Date(ms: ms)) }

extension Warning {
    func covers(_ p: Place) -> Cover { shapes.isEmpty ? .unknown : shapes.contains { inside($0, p.lat, p.lon) } ? .here : .elsewhere }
    func period(_ nowMs: Int) -> String { startsMs <= nowMs ? "In force until \(ukTime(endsMs))" : "\(ukTime(startsMs)) to \(ukTime(endsMs))" }
}

extension WarningFeed {
    func current(_ nowMs: Int) -> [Warning] {
        warnings.filter { $0.endsMs > nowMs }.sorted { $0.level != $1.level ? $0.level > $1.level : $0.startsMs < $1.startsMs }
    }
}

// MARK: Notifications: deciding what is new

struct Seen: Codable, Hashable { var id: String, level: Int, placeId: String, keepUntil: Int }
struct Notice { let place: Place; let warning: Warning }

/// Alerts once per warning and place, and again only if a later version is more severe.
func newNotices(_ feed: WarningFeed, _ places: [Place], _ seen: [Seen], _ nowMs: Int) -> ([Notice], [Seen]) {
    var kept = seen.filter { $0.keepUntil > nowMs }
    var notices: [Notice] = []
    for w in feed.current(nowMs) {
        for p in places {
            let cover = w.covers(p)
            // With no boundary we can't tell who is affected, so only amber and red are worth interrupting for.
            if cover == .elsewhere || cover == .unknown && w.level < 3 { continue }
            let before = kept.filter { $0.placeId == p.id && ($0.id == w.id || w.replaces.contains($0.id)) }.map(\.level).max()
            if before == nil || w.level > before! { notices.append(Notice(place: p, warning: w)) }
            kept.removeAll { $0.placeId == p.id && $0.id == w.id }
            kept.append(Seen(id: w.id, level: max(w.level, before ?? 0), placeId: p.id, keepUntil: w.endsMs + 7 * dayMs))
        }
    }
    return (notices, kept)
}
