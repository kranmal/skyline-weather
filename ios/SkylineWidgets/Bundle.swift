import SwiftUI
import WidgetKit

@main struct SkylineWidgets: WidgetBundle {
    var body: some Widget {
        Picture(kind: .keith, name: "Keith's forecast", detail: "The weather now, with Keith's opinion of it. Shows any weather warning instead.")
        Picture(kind: .week, name: "The week", detail: "Highs, lows and which days are wet.")
        Picture(kind: .rain, name: "Rain soon", detail: "Rain over the next two hours.")
        Picture(kind: .air, name: "Air quality", detail: "The air pollution level now.")
        Picture(kind: .bird, name: "Just Keith", detail: "The temperature and a gull. Shows any weather warning instead.")
        LockScreen()
    }
}

struct Entry: TimelineEntry { let date: Date; let d: WidgetData }

struct Provider: TimelineProvider {
    let kind: WidgetKind

    func placeholder(in: Context) -> Entry { Entry(date: Date(), d: WidgetData(nowMs: nowMs())) }

    func getSnapshot(in: Context, completion: @escaping (Entry) -> Void) {
        Task { completion(Entry(date: Date(), d: await widgetData(.shared, nowMs()))) }
    }

    /// One picture for each quarter of an hour, so the widget moves on by itself between updates.
    func getTimeline(in: Context, completion: @escaping (Timeline<Entry>) -> Void) {
        Task {
            await refreshForWidgets(.shared, [kind], Sources(), nowMs())
            let start = nowMs(), quarter = 15 * 60_000
            var entries: [Entry] = []
            for i in 0...12 {
                let at = i == 0 ? start : (start / quarter + i) * quarter
                entries.append(Entry(date: Date(ms: at), d: await widgetData(.shared, at)))
            }
            // iOS decides when it really happens.
            completion(Timeline(entries: entries, policy: .after(Date(ms: start + 30 * 60_000))))
        }
    }
}

/// `configurationDisplayName` and the rest need a widget type each, or one that takes its kind, as here.
struct Picture: Widget {
    var kind = WidgetKind.keith, name = "", detail = ""
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind.rawValue, provider: Provider(kind: kind)) { e in
            WidgetArt(kind: kind, d: e.d).containerBackground(for: .widget) { Color.mist }.widgetURL(kind.opens(e.d))
        }
        .configurationDisplayName(name).description(detail)
        .supportedFamilies(kind == .keith || kind == .week ? [.systemMedium] : [.systemSmall])
        .contentMarginsDisabled().containerBackgroundRemovable(false)
    }
}

struct LockScreen: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetKind.strip.rawValue, provider: Provider(kind: .strip)) { e in
            Strip(d: e.d).containerBackground(for: .widget) { Color.clear }.widgetURL(WidgetKind.strip.opens(e.d))
                .accessibilityElement(children: .ignore).accessibilityLabel(describeWidget(.strip, e.d))
        }
        .configurationDisplayName("Lock Screen").description("The temperature and the next change in the weather, or any weather warning.")
        .supportedFamilies([.accessoryRectangular, .accessoryInline])
    }
}

private struct Strip: View {
    @Environment(\.widgetFamily) private var family
    let d: WidgetData

    var body: some View {
        let f = d.forecast, top = d.top
        let line = top?.title ?? f.map { $0.rainLine ?? describe($0.code, isDay: $0.isDay) } ?? nothing(.strip, d)
        if family == .accessoryInline {
            Text([f?.degrees, top?.title ?? f.map { describe($0.code, isDay: $0.isDay) } ?? line].compactMap { $0 }.joined(separator: " "))
        } else {
            HStack(spacing: 8) {
                if let f { Text(f.degrees).font(.system(size: 32, weight: .black)).fixedSize() }
                VStack(alignment: .leading, spacing: 0) {
                    Text(line).font(.system(size: 14, weight: .bold)).lineLimit(2)
                    if let f { Text(top.map(d.period) ?? (d.old ? "Updated \(f.updated.clock)" : "Gusts \(f.gust.whole) mph")).font(.system(size: 12)).lineLimit(top == nil ? 1 : 2) }
                    else if let top { Text(d.period(top)).font(.system(size: 12)).lineLimit(2) }
                }.minimumScaleFactor(0.8)
                Spacer(minLength: 0)
            }.frame(maxHeight: .infinity)
        }
    }
}
