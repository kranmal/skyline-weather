import SwiftUI

private let oldAirMs = 6 * 3_600_000

@MainActor private func airNow(_ m: Model, _ place: Place) -> Air? { m.air.flatMap { $0.key == place.airKey ? $0.at(m.now) : nil } }

struct AirLine: View {
    let model: Model, place: Place
    var body: some View {
        let air = airNow(model, place)
        if air != nil || model.airProblem {
            Button { model.show(.air) } label: {
                HStack(spacing: 14) {
                    if let air {
                        let now = band(air.index)
                        Text("\(air.index)").font(.system(size: 26, weight: .black)).foregroundStyle(now.text).frame(width: 52, height: 52).background(now.colour, in: .circle)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Air pollution is \(now.label)").sized(16, .bold)
                            let worse = air.hours.first { band($0.index) > now }
                            Text(worse.map { "\(band($0.index).label.capitalisedFirst) from about \($0.time.clock)" } ?? "Level \(air.index) out of 10").sized(14).foregroundStyle(Color.muted)
                        }
                    } else { Text("Couldn't check the air quality").sized(16, .bold) }
                    Spacer(minLength: 0)
                }.multilineTextAlignment(.leading).frame(minHeight: 56).contentShape(.rect)
            }.buttonStyle(Pressed()).accessibilityElement(children: .combine)
        }
    }
}

struct AirScreen: View {
    let model: Model, place: Place

    var body: some View {
        if let air = airNow(model, place) { full(air) } else {
            Page(model: model) {
                PageTitle("Air in \(place.label)")
                if model.airProblem { RetryNotice(text: "Couldn't check the air quality.") { model.loadAir(force: true) } }
                else if model.air?.key == place.airKey { RetryNotice(text: "There's no complete air quality reading here right now.") { model.loadAir(force: true) } }
                else { Text("Getting the air quality").sized(16).foregroundStyle(Color.muted) }
            }
        }
    }

    private func full(_ air: Air) -> some View {
        let now = band(air.index)
        return GeometryReader { g in
            ScrollView {
                VStack(spacing: 0) {
                    VStack(alignment: .leading, spacing: 0) {
                        PageTitle("Air in \(place.label)")
                        HStack(alignment: .bottom, spacing: 14) {
                            Text("\(air.index)").font(.system(size: 118, weight: .black)).tracking(-4).frame(height: 122)
                            VStack(alignment: .leading, spacing: 0) { Text(now.label.capitalisedFirst).sized(24, .heavy); Text("out of 10").sized(14) }.padding(.bottom, 16)
                        }.accessibilityElement(children: .combine)
                        if air.index < seriousAir { KeithRow(line: airLines(air.index).say(model.saved.mood, air.now.dayOfYear), size: 116) } else { Color.clear.frame(height: 16) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 20).padding(.trailing, 8).padding(.top, g.safeAreaInsets.top + 12).background(now.wash)
                    details(air, now).padding(20).background(Color.mist)
                }
            }
            .refreshable { await model.refresh() }
            .ignoresSafeArea(edges: .top)
            .background(alignment: .top) { now.wash.frame(height: g.size.height / 2).ignoresSafeArea() }
        }
    }

    @ViewBuilder private func details(_ air: Air, _ now: Band) -> some View {
        VStack(alignment: .leading, spacing: 22) {
            if model.airProblem || model.now - (model.air?.fetchedAt ?? 0) > oldAirMs {
                RetryNotice(text: "Can't get the latest air quality. This may be out of date.") { model.loadAir(force: true) }
            }
            if air.index > 3, let worst = air.readings.max(by: { score($0) < score($1) }) {
                Text("Air pollution is \(now.label), mostly from \(worst.pollutant.label.lowercased().replacingOccurrences(of: "pm", with: "PM")). Check the official health advice, linked below, especially if you have a heart or lung condition.").sized(16, .semibold).wraps()
            }
            VStack(alignment: .leading, spacing: 0) { Title("Next 24 hours"); HoursBars(hours: air.hours) }
            VStack(alignment: .leading, spacing: 4) {
                Title("Cleanest time to go out")
                Text(air.cleanest.map { "\($0.clock) to \($0.plus(hours: 2).clock) " + ($0.isoDay == air.now.isoDay ? "today" : "tomorrow") } ?? "Much the same all day.").sized(18, .bold)
                Text("Between 07:00 and 21:00, going by the forecast for each hour.").sized(14).foregroundStyle(Color.muted).wraps()
            }
            VStack(alignment: .leading, spacing: 0) {
                Title("What's in it").padding(.bottom, 8)
                ForEach(air.readings, id: \.pollutant) { r in
                    VStack(spacing: 0) {
                        Color.line.frame(height: 2)
                        HStack { Text(r.pollutant.label).sized(16); Spacer(); Text("\(r.value.whole) µg/m³").sized(16, .bold) }.padding(.top, 9)
                        Capsule().fill(Color.track).frame(height: 8).overlay(alignment: .leading) {
                            GeometryReader { g in Capsule().fill(band(r.level).colour).frame(width: g.size.width * min(max(r.value / Double(r.pollutant.lowTop), 0.02), 1)) }
                        }.padding(.top, 6).padding(.bottom, 9)
                    }.accessibilityElement(children: .combine)
                }
                Text("A full bar is the top of the \"low\" band. Particles are 24-hour averages and ozone is an 8-hour average, as in the UK's official index.").sized(14).foregroundStyle(Color.muted).wraps()
            }
            Text("Modelled for your area, not measured on your street.").sized(14).foregroundStyle(Color.muted).wraps()
            VStack(alignment: .leading, spacing: 0) {
                Credit(text: "Official health advice on GOV.UK", url: "https://www.gov.uk/government/publications/health-effects-of-air-pollution")
                Credit(text: "Air quality by Open-Meteo.com, using CAMS ENSEMBLE data", url: "https://open-meteo.com/en/docs/air-quality-api")
            }
        }.frame(maxWidth: .infinity, alignment: .leading)
    }

    private func score(_ r: Reading) -> Double { Double(r.level) * 1000 + r.value / Double(r.pollutant.lowTop) }
}

private struct HoursBars: View {
    let hours: [AirHour]
    var body: some View {
        let bars = stride(from: 0, to: hours.count, by: 2).map { i in (time: hours[i].time, level: hours[i..<min(i + 2, hours.count)].map(\.index).max()!) }
        let top = max(4, bars.map(\.level).max() ?? 4)
        VStack(spacing: 0) {
            HStack(alignment: .bottom, spacing: 4) {
                ForEach(bars, id: \.time) { b in
                    Text("\(b.level)").font(.system(size: 14, weight: .bold)).foregroundStyle(band(b.level).text).padding(.top, 2)
                        .frame(maxWidth: .infinity).frame(height: 96 * CGFloat(b.level) / CGFloat(top), alignment: .top)
                        .background(band(b.level).colour, in: UnevenRoundedRectangle(topLeadingRadius: 4, topTrailingRadius: 4))
                }
            }.frame(height: 104, alignment: .bottom)
            Color.ink.frame(height: 2)
            HStack(spacing: 0) {
                ForEach(Array(stride(from: 0, to: bars.count, by: 3)), id: \.self) { i in
                    Text(bars[i].time.clock).font(.system(size: 13)).foregroundStyle(Color.muted).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                }
            }.padding(.top, 4)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Air quality index: " + bars.map { "\($0.time.clock), level \($0.level)" }.joined(separator: ", "))
    }
}
