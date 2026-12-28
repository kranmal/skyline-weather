import SwiftUI

struct TodayScreen: View {
    let model: Model, place: Place, f: Forecast
    @AppStorage("todayTurn") private var turn = 0

    private var warned: Int { topWarning(model.warnings, place, model.now)?.level ?? 0 }

    var body: some View {
        GeometryReader { g in
            ScrollView {
                VStack(spacing: 0) {
                    top(g.safeAreaInsets.top)
                    details.padding(20).background(Color.mist)
                }
            }
            .refreshable { await model.refresh() }
            .ignoresSafeArea(edges: .top)
            // Pulling down shows more sky, not a white gap.
            .background(alignment: .top) { skyColour(f.code, f.hours[0].isDay).frame(height: g.size.height / 2).ignoresSafeArea() }
        }
    }

    private func top(_ inset: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            header
            HStack(spacing: 12) {
                Text("\(f.temp.whole)°").font(.system(size: 124, weight: .black)).tracking(-5).lineLimit(1).minimumScaleFactor(0.6).layoutPriority(1)
                    .frame(height: 128)
                Text(describe(f.code, isDay: f.hours[0].isDay)).sized(20, .heavy).wraps().padding(.top, 60)
                Spacer(minLength: 0)
            }.padding(.leading, 16).padding(.trailing, 20)
            HStack(alignment: .bottom, spacing: 6) {
                if warned >= 3 { Bubble(text: "Keith has gone inside. Read the warning.") }
                else if let line = (warned > 0 ? yellowLines : todayLines(f)).say(model.saved.mood, turn + f.now.dayOfYear) { Bubble(text: line) { turn += 1 } }
                Spacer(minLength: 0)
                if warned >= 3 { Color.clear.frame(width: 156, height: 156) } else { Gull(size: 156) }
            }.padding(.leading, 20).padding(.trailing, 12).padding(.top, 4).padding(.bottom, 50)
        }
        .padding(.top, inset)
        .background { Harbour(code: f.code, isDay: f.hours[0].isDay, inset: inset) }
    }

    private var header: some View {
        HStack(alignment: .top, spacing: 0) {
            Button { model.show(.places) } label: {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) { PageTitle(place.name); Image("ic_places").resizable().frame(width: 20, height: 20) }
                    if let near = place.near { Text(near).sized(17, .bold) }
                    Text(model.loading ? "Updating" : "Updated " + (f.updated.isoDay == f.now.isoDay ? f.updated.clock : dayAndClock.string(from: f.updated))).sized(14)
                }.frame(maxWidth: .infinity, minHeight: 48, alignment: .topLeading).contentShape(.rect)
            }.buttonStyle(.plain).accessibilityHint("Change place")
            IconButton(icon: "ic_refresh", label: "Refresh") { Task { await model.refresh() } }.disabled(model.loading)
            IconButton(icon: "ic_settings", label: "Settings") { model.show(.settings) }
        }.padding(.leading, 20).padding(.trailing, 8).padding(.top, 12)
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 22) {
            if let p = model.problem {
                Text("\(p) Showing the last forecast saved on this phone.").sized(16).wraps().padding(14).frame(maxWidth: .infinity, alignment: .leading).background(Color.sun, in: .rect(cornerRadius: cardRadius))
            }
            WarningBanner(model: model, place: place, always: true)
            VStack(alignment: .leading, spacing: 8) {
                Title(rainHeadline(f.rain, snow: isSnow(f.code) || f.hours.prefix(2).contains { isSnow($0.code) }))
                if f.rain.contains(where: { $0.mm > 0 }) { RainChart(steps: f.rain) }
            }
            VStack(alignment: .leading, spacing: 2) {
                Title("Next 12 hours")
                Text("Red line is temperature, bars are rain, and the bottom row is gusts in mph.").sized(14).foregroundStyle(Color.muted).wraps()
                HoursChart(hours: Array(f.hours.prefix(12)))
            }
            Facts(f: f)
            AirLine(model: model, place: place)
            if let n = nightSky(f) {
                HStack(spacing: 14) {
                    Circle().fill(Color.moon.opacity(0.15 + 0.85 * n.moonLit)).padding(9).background(Color.ink, in: .circle).frame(width: 52, height: 52).accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(n.title).sized(16, .bold).wraps()
                        Text(n.detail).sized(14).foregroundStyle(Color.muted).wraps()
                    }
                }.accessibilityElement(children: .combine)
            }
            Button { model.show(.week) } label: {
                Text("See the next 7 days").sized(16, .bold).foregroundStyle(.white).frame(maxWidth: .infinity, minHeight: 52).background(Color.ink, in: .rect(cornerRadius: 10))
            }.buttonStyle(Pressed())
            Credit(text: "Weather data by Open-Meteo.com", url: "https://open-meteo.com/")
        }
    }
}

private let dayAndClock = formatter("d MMM HH:mm")
private let hourOnly = formatter("HH", locale: "en_US_POSIX")

private struct RainChart: View {
    let steps: [RainStep]
    var body: some View {
        let top = max(steps.map(\.mm).max() ?? 1, 1)
        VStack(spacing: 0) {
            HStack(alignment: .bottom, spacing: 4) {
                ForEach(steps, id: \.start) { s in
                    UnevenRoundedRectangle(topLeadingRadius: 3, topTrailingRadius: 3).fill(s.mm > 0 ? Color.sea : .line).frame(height: 64 * min(max(s.mm / top, 0.02), 1))
                }
            }.frame(height: 64, alignment: .bottom)
            Color.ink.frame(height: 2)
            HStack { Text("Now"); Spacer(); Text(steps.last!.start.plus(minutes: 15).clock) }.sized(13).foregroundStyle(Color.muted).padding(.top, 4)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Rain by quarter-hour: " + steps.filter { $0.mm > 0 }.map { String(format: "%@, %.1f millimetres", $0.start.clock, $0.mm) }.joined(separator: ", "))
    }
}

private struct HoursChart: View {
    let hours: [Hour]
    var body: some View {
        Canvas { c, size in
            let hi = hours.map(\.temp).max() ?? 0
            let span = max(hi - (hours.map(\.temp).min() ?? 0), 4)
            let most = max(hours.map(\.rainMm).max() ?? 0, 2)
            let base: CGFloat = 142
            func x(_ i: Int) -> CGFloat { 16 + CGFloat(i) * (size.width - 32) / 11 }
            func y(_ t: Double) -> CGFloat { 34 + (hi - t) / span * 40 }
            for (i, h) in hours.enumerated() where h.rainMm > 0 {
                let b = h.rainMm / most * 58
                c.fill(Path(CGRect(x: x(i) - 10, y: base - b, width: 20, height: b)), with: .color(.sea))
            }
            c.fill(Path(CGRect(x: 0, y: base - 1, width: size.width, height: 2)), with: .color(.ink))
            c.stroke(Path { $0.addLines(hours.enumerated().map { CGPoint(x: x($0), y: y($1.temp)) }) }, with: .color(.alarm), style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
            func label(_ t: String, _ bold: Bool, _ i: Int, _ top: CGFloat) {
                c.draw(Text(t).font(.system(size: bold ? 15 : 13, weight: bold ? .bold : .regular)).foregroundStyle(bold ? Color.ink : .muted), at: CGPoint(x: x(i), y: top), anchor: .top)
            }
            for (i, h) in hours.enumerated() where i % 2 == 0 {
                // Clear of the line on both sides, so a sharp fall or rise doesn't run through the number.
                let reach = 13 / (x(1) - x(0)), mine = y(h.temp)
                let highest = [hours[safe: i - 1], hours[safe: i + 1]].compactMap { $0 }.map { mine + (y($0.temp) - mine) * reach }.min() ?? mine
                label("\(h.temp.whole)°", true, i, min(mine, highest) - 27)
                label(hourOnly.string(from: h.time), false, i, 146)
                label("\(h.gust.whole)", true, i, 167)
            }
        }
        .frame(height: 190)
        .accessibilityElement()
        .accessibilityLabel("Next 12 hours: " + hours.enumerated().filter { $0.offset % 2 == 0 }.map { _, h in
            String(format: "%@, %@, %d degrees, rain %.1f millimetres, gusts %d", h.time.clock, describe(h.code, isDay: h.isDay), h.temp.whole, h.rainMm, h.gust.whole)
        }.joined(separator: "; "))
    }
}

private struct Facts: View {
    let f: Forecast
    @Environment(\.dynamicTypeSize) private var type

    private var all: [(String, String)] {
        let today = f.days.first.flatMap { $0.date.isoDay == f.now.isoDay ? $0 : nil }
        let from = f.windFrom.map { $0.split(separator: "-").map { $0.prefix(1).uppercased() }.joined() }
        var out: [(String, String)] = []
        if let v = f.feels { out.append(("Feels like", "\(v.whole)°")) }
        out.append(("Gusts", ["\(f.gust.whole) mph", from].compactMap { $0 }.joined(separator: " ")))
        if let today { out.append(("Rain today", String(format: "%.1f mm", today.rainMm))) }
        if let v = f.humidity { out.append(("Humidity", "\(v.whole)%")) }
        if let v = f.pressure { out.append(("Pressure", "\(v.whole) hPa")) }
        out.append(("Cloud", "\(f.hours[0].cloud)%"))
        if let today { out += [("Sunrise", today.sunrise.clock), ("Sunset", today.sunset.clock)] }
        return out
    }

    var body: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 22), count: type >= .accessibility1 ? 1 : 2), spacing: 0) {
            ForEach(all, id: \.0) { name, value in
                VStack(spacing: 0) {
                    Color.line.frame(height: 2)
                    HStack { Text(name).sized(14).foregroundStyle(Color.muted); Spacer(); Text(value).sized(16, .bold) }.lineLimit(1).minimumScaleFactor(0.8).padding(.vertical, 9)
                }.accessibilityElement(children: .combine)
            }
        }
    }
}

struct WeekScreen: View {
    let model: Model, f: Forecast
    @State private var picked = 0

    private func name(_ d: Day) -> String { d.date.isoDay == f.now.isoDay ? "Today" : d.date.weekday }

    var body: some View {
        Page(model: model) {
            BackTitle(text: "Next 7 days") { model.show(.today) }
            if f.days.isEmpty { Text("No daily forecast saved. Refresh when you're online.").sized(16) } else { week }
        }
    }

    @ViewBuilder private var week: some View {
        let d = f.days[min(picked, f.days.count - 1)]
        let high = f.days.map(\.high).max()!, step = 160 / max(high - f.days.map(\.low).min()!, 6)
        HStack(spacing: 4) {
            ForEach(Array(f.days.enumerated()), id: \.offset) { i, day in
                let on = day == d
                Button { picked = i } label: {
                    // Fixed sizes, because seven columns can't grow; the chosen day is written out in full below at the reader's own size.
                    VStack(spacing: 0) {
                        Text(day.date.shortWeekday.prefix(3)).font(.system(size: 15, weight: .bold))
                        Color.clear.frame(height: (high - day.high) * step)
                        Text("\(day.high.whole)°").font(.system(size: 18, weight: .heavy))
                        Capsule().fill(Color(0xE5523E)).frame(width: 14, height: max((day.high - day.low) * step, 6))
                        Text("\(day.low.whole)°").font(.system(size: 16))
                        Spacer(minLength: 0)
                        Text(String(format: "%.0f", day.rainMm)).font(.system(size: 15, weight: .bold))
                        Text("mm").font(.system(size: 13))
                    }
                    .foregroundStyle(on ? .white : Color.ink).padding(.vertical, 10).frame(maxWidth: .infinity).frame(height: 316)
                    .background(on ? Color.ink : .white, in: .rect(cornerRadius: cardRadius)).contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(String(format: "%@, %@, high %d, low %d, rain %.1f millimetres", name(day), describe(day.code), day.high.whole, day.low.whole, day.rainMm))
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        VStack(alignment: .leading, spacing: 4) {
            PageTitle("\(name(d)): \(describe(d.code).lowercased())")
            Text(String(format: "High %d°, low %d°, rain %.1f mm.", d.high.whole, d.low.whole, d.rainMm)).sized(16).foregroundStyle(Color.muted)
            Text("Sunrise \(d.sunrise.clock), sunset \(d.sunset.clock).").sized(16).foregroundStyle(Color.muted)
        }
        KeithRow(line: model.place.flatMap { topWarning(model.warnings, $0, model.now) } == nil ? dayLines(d).say(model.saved.mood, 0) : nil)
    }
}
