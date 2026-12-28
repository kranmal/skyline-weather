import SwiftUI

/// One Home Screen widget, drawn at its design size and scaled to fit the space it's given.
struct WidgetArt: View {
    let kind: WidgetKind, d: WidgetData

    var body: some View {
        GeometryReader { g in
            let u = min(g.size.width / kind.size.width, g.size.height / kind.size.height)
            let w = g.size.width / u, h = g.size.height / u
            picture(w, h).frame(width: w, height: h).foregroundStyle(Color.ink).scaleEffect(u, anchor: .topLeading)
        }
        .clipped()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(describeWidget(kind, d))
    }

    @ViewBuilder private func picture(_ w: CGFloat, _ h: CGFloat) -> some View {
        if kind.showsWarnings, let top = d.top { warned(top, w, h) }
        else if kind == .air, let a = d.air { air(a, w, h) }
        else if kind != .air, let f = d.forecast {
            switch kind {
            case .keith: keith(f, w, h)
            case .week: week(f, w)
            case .rain: rain(f)
            default: bird(f, w, h)
            }
        } else { empty(w, h) }
    }

    private func harbour(_ wall: CGFloat, _ w: CGFloat, _ h: CGFloat) -> some View {
        ZStack(alignment: .bottomTrailing) {
            skyColour(d.forecast?.code ?? 3, d.forecast?.isDay ?? true)
            Wave(top: h - 58).fill(Color.sea)
            Wave(top: h - 30).fill(Color.deep)
            Color.ink.frame(width: w - wall, height: 26)
        }
    }

    private func gull(_ size: CGFloat, _ x: CGFloat, _ y: CGFloat) -> some View { Gull(size: size).offset(x: x, y: y) }

    private func keith(_ f: Forecast, _ w: CGFloat, _ h: CGFloat) -> some View {
        let today = f.days.first.flatMap { $0.date == f.now.startOfWallDay ? $0 : nil }
        return ZStack(alignment: .topLeading) {
            harbour(w - 152, w, h)
            gull(128, w - 136, h - 147)
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 8) {
                    Text(f.degrees).font(.system(size: 60, weight: .black)).tracking(-2).fixedSize()
                    VStack(alignment: .leading, spacing: 0) {
                        Text(d.place?.label ?? "").font(.system(size: 15, weight: .bold))
                        Text(describe(f.code, isDay: f.isDay)).font(.system(size: 14))
                        Text(d.old ? "Updated \(f.updated.clock)" : today.map { "\($0.low.whole)° to \($0.high.whole)°" } ?? "").font(.system(size: 14))
                    }.lineLimit(1).minimumScaleFactor(0.72)
                }.frame(height: 66).frame(maxWidth: w - 120, alignment: .leading)
                Spacer(minLength: 4)
                if let line = keithSays(d) {
                    Text(line).font(.system(size: 15, weight: .bold)).lineLimit(4).minimumScaleFactor(0.72)
                        .frame(maxWidth: 152, alignment: .leading).fixedSize(horizontal: false, vertical: false)
                        .padding(.horizontal, 13).padding(.vertical, 9).background(.white, in: .rect(cornerRadius: 15)).frame(maxHeight: 90, alignment: .bottom)
                }
            }.padding(.leading, 14).padding(.top, 6).padding(.bottom, 12)
        }
    }

    private func bird(_ f: Forecast, _ w: CGFloat, _ h: CGFloat) -> some View {
        ZStack(alignment: .topLeading) {
            harbour(30, w, h)
            gull(118, w - 120, h - 137)
            Text(f.degrees).font(.system(size: 48, weight: .black)).tracking(-1).padding(.leading, 14).padding(.top, 6)
        }
    }

    /// Amber and red send Keith inside; for yellow he stays out but says nothing.
    private func warned(_ top: Warning, _ w: CGFloat, _ h: CGFloat) -> some View {
        let wide = kind == .keith
        let s: CGFloat = wide ? 92 : 74
        return ZStack(alignment: .topLeading) {
            harbour(wide ? w - 152 : 30, w, h)
            // On a small widget the warning needs the room more than he does.
            if top.level < 3 && wide { gull(s, w - s - 6, h - 23 - s * 0.95) }
            VStack(alignment: .leading, spacing: 2) {
                Text(top.title).font(.system(size: wide ? 18 : 16, weight: .bold)).lineLimit(wide ? 1 : 2)
                Text(d.period(top)).font(.system(size: wide ? 14 : 13)).lineLimit(wide ? 1 : 3)
            }
            .minimumScaleFactor(0.72).padding(.horizontal, 14).padding(.vertical, 10).frame(width: w - 28, alignment: .leading)
            .background(levelColour(top.level), in: .rect(cornerRadius: 14)).padding(14)
            if let f = d.forecast {
                Text(wide ? "\(f.degrees) in \(d.place?.label ?? "")" : f.degrees).font(.system(size: 15, weight: .bold)).foregroundStyle(.white).lineLimit(1)
                    .frame(width: wide ? w - 180 : 60, height: 26, alignment: .leading).offset(x: wide ? 16 : 44, y: h - 26)
            }
        }
    }

    private func week(_ f: Forecast, _ w: CGFloat) -> some View {
        let low = f.days.map(\.low).min() ?? 0, high = f.days.map(\.high).max() ?? 1
        let span = max(high - low, 1)
        return VStack(spacing: 6) {
            HStack {
                Text(d.place?.label ?? "").font(.system(size: 14, weight: .bold)).lineLimit(1)
                Spacer()
                Text(d.old ? "Updated \(f.updated.clock)" : "Next \(f.days.count) days").font(.system(size: 13)).foregroundStyle(Color.muted)
            }.padding(.horizontal, 6)
            HStack(spacing: 0) {
                ForEach(f.days, id: \.date) { day in
                    let top = (high - day.high) / span * 34, tall = max((day.high - day.low) / span * 34, 8)
                    VStack(spacing: 0) {
                        Text(day.date.shortWeekday).font(.system(size: 14, weight: .bold))
                        Text("\(day.high.whole)°").font(.system(size: 20, weight: .black))
                        ZStack(alignment: .top) { Capsule().fill(Color.track); Capsule().fill(Color.sun).frame(height: tall).offset(y: min(top, 34 - tall)) }.frame(width: 8, height: 34).padding(.vertical, 4)
                        Text("\(day.low.whole)°").font(.system(size: 14)).foregroundStyle(Color.muted)
                        Capsule().fill(day.rainMm >= 1 ? Color.sea : Color(0xD5E2E6)).frame(width: 24, height: 6).padding(.top, 5)
                    }.lineLimit(1).minimumScaleFactor(0.7).frame(maxWidth: .infinity)
                }
            }
        }.padding(.horizontal, 10).padding(.vertical, 10).frame(maxWidth: .infinity, maxHeight: .infinity).background(.white)
    }

    private func rain(_ f: Forecast) -> some View {
        let figure = f.rainFigure
        let most = max(f.rain.map(\.mm).max() ?? 1, 1)
        return VStack(alignment: .leading, spacing: 0) {
            Text(d.place?.label ?? "").font(.system(size: 14, weight: .bold))
            Text(figure.label).font(.system(size: 14)).foregroundStyle(Color.muted)
            Text(figure.big).font(.system(size: 34, weight: .black)).tracking(-1)
            Spacer(minLength: 4)
            if f.rain.count >= 8 {
                GeometryReader { g in
                    HStack(alignment: .bottom, spacing: 4) {
                        ForEach(f.rain, id: \.start) { r in
                            RoundedRectangle(cornerRadius: 2).fill(r.mm > 0 ? Color.sea : .line).frame(height: max(r.mm / most * g.size.height, 2))
                        }
                    }.frame(height: g.size.height, alignment: .bottom)
                }
                Color.ink.frame(height: 2)
                HStack { Text(f.rain[0].start.clock); Spacer(); Text(f.rain[f.rain.count - 1].start.plus(minutes: 15).clock) }.font(.system(size: 13)).foregroundStyle(Color.muted).padding(.top, 3)
            }
        }.lineLimit(1).minimumScaleFactor(0.72).padding(14).padding(.bottom, -4).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading).background(.white)
    }

    private func air(_ a: Air, _ w: CGFloat, _ h: CGFloat) -> some View {
        let now = band(a.index)
        return ZStack(alignment: .topLeading) {
            now.wash
            if a.index < seriousAir { gull(90, w - 86, h - 86) }
            VStack(alignment: .leading, spacing: 0) {
                Text("Air in \(d.place?.label ?? "")").font(.system(size: 14))
                Text("\(a.index)").font(.system(size: 78, weight: .black)).tracking(-3).frame(height: 78)
                Spacer(minLength: 0)
                Text(now.label.capitalisedFirst).font(.system(size: 18, weight: .black)).frame(maxWidth: a.index < seriousAir ? 82 : w - 28, alignment: .leading)
            }.lineLimit(1).minimumScaleFactor(0.72).padding(14)
        }
    }

    private func empty(_ w: CGFloat, _ h: CGFloat) -> some View {
        ZStack(alignment: .topLeading) {
            Color.mist
            gull(96, w - 100, h - 100)
            Text(nothing(kind, d)).font(.system(size: 15, weight: .bold)).lineLimit(3).padding(16)
        }
    }
}
