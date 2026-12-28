import CoreGraphics

let cardRadius: CGFloat = 12
let staleMs = 60 * 60_000

/// The warnings feed covers the UK only.
func abroad(_ p: Place) -> Bool { !p.region.isEmpty && !p.region.hasSuffix("United Kingdom") }

/// Warnings worth showing for a place. One without an area can't mean a place abroad.
func bannerWarnings(_ feed: WarningFeed?, _ place: Place, _ nowMs: Int) -> [Warning] {
    guard let feed, !abroad(place) else { return [] }
    return feed.current(nowMs).filter {
        let cover = $0.covers(place)
        return cover == .here || cover == .unknown && $0.level >= 3
    }
}

func topWarning(_ feed: WarningFeed?, _ place: Place, _ nowMs: Int) -> Warning? {
    bannerWarnings(feed, place, nowMs).max { $0.level < $1.level }
}
