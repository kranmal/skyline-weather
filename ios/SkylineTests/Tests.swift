import SwiftUI
import XCTest
@testable import Skyline

final class ForecastTests: XCTestCase {
    func testRainAndGustsAreMovedToTheHourTheyDescribe() {
        let first = sample().at(now)!.hours[0]
        XCTAssertEqual(first.time, at("2026-12-24T14:00")); XCTAssertEqual(first.rainMm, 1); XCTAssertEqual(first.gust, 1)
    }
    func testOldCurrentReadingIsReplacedAndPastHoursDropped() {
        let f = sample().at(ms("2026-12-24T17:30"))!
        XCTAssertNil(f.feels); XCTAssertNil(f.windFrom)
        XCTAssertEqual(f.hours[0].time, at("2026-12-24T17:00")); XCTAssertEqual(f.temp, f.hours[0].temp)
    }
    func testPastDaysAreDroppedAndExhaustedDataIsNotShown() {
        XCTAssertEqual(sample().at(ms("2026-12-26T10:00"))!.days[0].date, at("2026-12-26T00:00"))
        XCTAssertNil(sample().at(ms("2026-12-30T10:00")))
    }
    func testQuarterHourStepsStartBeforeTheirTimestamp() {
        let f = sample([9, 0, 0.5] + Array(repeating: 0, count: 21)).at(now)!
        XCTAssertEqual(f.rain[0].start, at("2026-12-24T14:00")); XCTAssertEqual(rainHeadline(f.rain, snow: false), "Rain likely around 14:15")
    }
    func testRainHeadlines() {
        func say(_ mm: Double..., snow: Bool = false) -> String { rainHeadline(mm.enumerated().map { RainStep(start: at("2026-12-24T14:00").plus(minutes: 15 * $0.offset), mm: $0.element) }, snow: snow) }
        XCTAssertEqual(say(0, 0.05, 0), "No rain expected in the next 2 hours")
        XCTAssertEqual(say(1, 0, 1), "Rain for the next 2 hours")
        XCTAssertEqual(say(1, 0, 1, 0), "Rain easing around 14:45")
        XCTAssertEqual(say(0, 1, snow: true), "Snow likely around 14:15")
        XCTAssertEqual(rainHeadline([], snow: false), "No short-term rain data")
    }
    func testMissingValuesAreSkipped() { XCTAssertEqual(sample([0, nil, 0] + Array(repeating: 0, count: 6)).at(now)!.rain.count, 7) }
    func testMoonPhasesMatchKnownDates() {
        XCTAssertGreaterThan(moonLit(at("2026-12-24T01:28")), 0.98) // full moon
        XCTAssertLessThan(moonLit(at("2024-04-08T18:21")), 0.02) // solar eclipse, so new moon
    }
    func testNightSkyWeighsCloudAndMoon() {
        XCTAssertTrue(nightSky(sample(cloud: 100).at(now)!)!.title.hasSuffix("poor for stars"))
        XCTAssertTrue(nightSky(sample(cloud: 0).at(now)!)!.title.hasSuffix("fair for stars")) // clear but full moon
    }
    func testWindDirectionWrapsToNorth() { XCTAssertEqual([350, 10, 225].map(compass), ["north", "north", "south-west"]) }
    func testOnlyARoundedPositionIsSent() {
        let p = Place(id: "x", name: "x", region: "", lat: 51.508531, lon: -0.125743)
        for url in [forecastUrl(p), airUrl(p)] { XCTAssertTrue(url.contains("latitude=51.51&longitude=-0.13&"), url) }
    }
}

final class WarningTests: XCTestCase {
    func testRealFeedIsReadCompletely() throws {
        let feed = try parseWarnings(fixture("uk-feed.json"), now)
        XCTAssertEqual(feed.unreadable, 0)
        let ice = try XCTUnwrap(feed.warnings.first { $0.title == "Yellow ice warning" })
        XCTAssertEqual(ice.level, 2); XCTAssertEqual(ice.sender, "UK Met Office")
        XCTAssertEqual(ice.covers(Place(id: "e", name: "Edinburgh", region: "", lat: 55.95, lon: -3.19)), .here)
        XCTAssertEqual(ice.covers(london), .elsewhere)
        XCTAssertFalse(feed.current(now).contains(ice)) // expired on 21 December but still in the feed
    }
    func testWordingAndUKTimes() throws {
        let w = try feedOf(alert("a")).warnings[0]
        XCTAssertEqual(w.title, "Yellow wind warning"); XCTAssertEqual(w.period(now), "In force until Thu 24 Dec 21:00")
        XCTAssertEqual(w.period(ms("2026-12-24T10:00")), "Thu 24 Dec 12:00 to Thu 24 Dec 21:00")
        let summer = try feedOf(alert("b", onset: "2026-07-01T12:00:00+00:00", expires: "2026-07-01T20:00:00+00:00")).warnings[0]
        XCTAssertEqual(summer.period(ms("2026-07-01T13:00")), "In force until Wed 1 Jul 21:00")
    }
    func testCancelledReplacedAndTestWarningsAreDropped() throws {
        XCTAssertEqual(try feedOf(alert("v1"), alert("v2", type: "Update", refs: "met,v1,2026-12-24T10:00:00+00:00")).warnings.map(\.id), ["v2"])
        XCTAssertTrue(try feedOf(alert("v1"), alert("c", type: "Cancel", refs: "met,v1,2026")).warnings.isEmpty)
        XCTAssertTrue(try feedOf(alert("t", status: "Test")).warnings.isEmpty)
    }
    func testUnreadableWarningsAreCountedWithoutLosingTheOthers() throws {
        let f = try feedOf("{\"alert\":{\"identifier\":\"x\"}}", alert("bad", polygon: "nonsense"), alert("ok"))
        XCTAssertEqual(f.unreadable, 2); XCTAssertEqual(f.warnings.map(\.id), ["ok"])
    }
    func testMissingBoundaryIsUnknown() throws { XCTAssertEqual(try feedOf(alert("a", polygon: nil)).warnings[0].covers(london), .unknown) }
    func testNotifiesOnceAndAgainOnlyWhenWorse() throws {
        let places = [london, leeds]
        let (first, seen1) = newNotices(try feedOf(alert("v1")), places, [], now)
        XCTAssertEqual(first.map(\.place.name), ["London"])
        XCTAssertTrue(newNotices(try feedOf(alert("v1")), places, seen1, now).0.isEmpty)
        let (same, seen2) = newNotices(try feedOf(alert("v2", type: "Update", refs: "met,v1,2026")), places, seen1, now)
        XCTAssertTrue(same.isEmpty)
        let (worse, seen3) = newNotices(try feedOf(alert("v3", level: 3, type: "Update", refs: "met,v2,2026")), places, seen2, now)
        XCTAssertEqual(worse.count, 1)
        XCTAssertTrue(newNotices(try feedOf(alert("v3", level: 3)), places, seen3, now).0.isEmpty)
    }
    func testUnmappedWarningsInterruptOnlyWhenSerious() throws {
        XCTAssertTrue(newNotices(try feedOf(alert("y", polygon: nil)), [london], [], now).0.isEmpty)
        XCTAssertEqual(newNotices(try feedOf(alert("r", level: 4, polygon: nil)), [london], [], now).0.count, 1)
    }
    func testRadarIndexBecomesOrderedTiles() throws {
        let r = try parseRadar(#"{"host":"https://h","radar":{"past":[{"time":20,"path":"/b"},{"time":10,"path":"/a"}],"nowcast":[]}}"#, 0)
        XCTAssertEqual(r.frames.map(\.timeMs), [10_000, 20_000]); XCTAssertEqual(r.frames[0].tiles, "https://h/a/512/{z}/{x}/{y}/2/1_1.png")
    }
}

final class QuakeTests: XCTestCase {
    private let home = Saved(places: [london, leeds], selectedId: "1", quakeAlerts: true)
    private func emscOne(_ type: String = "ke") -> String { #"{"features":[{"properties":{"unid":"u1","time":"2026-12-23T18:25:31.0Z","flynn_region":"BRISTOL CHANNEL REGION, U.K.","lat":51.75,"lon":-4.2,"depth":8.0,"evtype":"\#(type)","mag":2.6}}]}"# }

    func testRealFeedsAreRead() throws {
        let bgs = try parseBgs(fixture("bgs.xml")), e = bgs[0]
        XCTAssertEqual(bgs.count, 47); XCTAssertEqual(e.place, "Cynheidre, Carmarth"); XCTAssertEqual(e.mag, 2.5); XCTAssertEqual(e.depthKm, 8)
        XCTAssertEqual(e.timeMs, ms("2026-12-23T18:25:25")); XCTAssertTrue(e.link.hasPrefix("https://earthquakes.bgs.ac.uk/"))
        let world = try parseEmsc(fixture("emsc.json"), "world")
        XCTAssertEqual(world.count, 116); XCTAssertEqual(world[0].place, "Southwest Indian Ridge")
        XCTAssertTrue(try parseEmsc("", "world").isEmpty); XCTAssertTrue(try parseEmsc(emscOne("kx"), "near").isEmpty) // an explosion
    }
    func testQuakeReportedByBothAppearsOnceFromBGS() async throws {
        let bgs = try fixture("bgs.xml"), one = emscOne()
        let feed = try await liveQuakes(old: nil, nowMs: now) { $0.contains("bgs") ? bgs : one }
        XCTAssertEqual(feed.quakes.filter { (ms("2026-12-23T18:25:00")...ms("2026-12-23T18:26:00")).contains($0.timeMs) }.count, 1)
        XCTAssertEqual(feed.quakes[0].from, "bgs"); XCTAssertTrue(feed.missing.isEmpty)
        XCTAssertTrue(feed.quakes.allSatisfy { now - $0.timeMs < 30 * dayMs })
    }
    func testOneAgencyFailingKeepsItsOldQuakesAndIsNamed() async throws {
        let bgs = try fixture("bgs.xml")
        let old = try await liveQuakes(old: nil, nowMs: now) { $0.contains("bgs") ? bgs : "" }
        let feed = try await liveQuakes(old: old, nowMs: now) { if $0.contains("bgs") { throw Offline() }; return "" }
        XCTAssertEqual(feed.quakes, old.quakes); XCTAssertEqual(feed.missing, ["BGS"])
        let busy = try await liveQuakes(old: old, nowMs: now) { $0.contains("bgs") ? "<html>busy</html>" : "" }
        XCTAssertEqual(busy.missing, ["BGS"])
        do { _ = try await liveQuakes(old: old, nowMs: now) { _ in throw Offline() }; XCTFail("should throw") } catch {}
    }
    func testRequestsNeverContainASavedPlace() async throws {
        var urls: [String] = []
        _ = try await liveQuakes(old: nil, nowMs: now) { urls.append($0); return $0.contains("bgs") ? "<rss></rss>" : "" }
        XCTAssertTrue(urls.contains("https://www.seismicportal.eu/fdsnws/event/1/query?format=json&limit=500&start=2026-12-17T14:08:00&minmag=4.5"), "\(urls)")
        XCTAssertFalse(urls.contains { $0.contains("51.5") })
    }
    func testDistance() { XCTAssertEqual(kmBetween(51.5074, -0.1278, 48.8566, 2.3522), 344, accuracy: 3) }
    func testAlertsRespectSizeDistanceAndAge() {
        func say(_ e: Quake) -> [String] { newQuakeNotices(QuakeFeed(fetchedAt: now, quakes: [e]), home, [], now).0.map(\.place.name) }
        XCTAssertEqual(say(quake("a", 3, "2026-12-24T13:00")), ["London"]); XCTAssertEqual(say(quake("a", 3, "2026-12-24T13:00", 53.7, -1.5)), ["Leeds"])
        XCTAssertEqual(say(quake("a", 2.9, "2026-12-24T13:00")), []); XCTAssertEqual(say(quake("a", 7, "2026-12-24T13:00", 48.85, 2.35)), []); XCTAssertEqual(say(quake("a", 5, "2026-12-23T13:00")), [])
    }
    func testAlertsOnceEvenWhenReplacedAndWhenUpgraded() {
        func run(_ e: Quake, _ seen: [SeenQuake]) -> ([QuakeNotice], [SeenQuake]) { newQuakeNotices(QuakeFeed(fetchedAt: now, quakes: [e]), home, seen, now) }
        var first = quake("u1", 2.8, "2026-12-24T13:00:05", from: "near")
        let (none, seen0) = run(first, []); XCTAssertTrue(none.isEmpty)
        first.mag = 3.1
        let (up, seen1) = run(first, seen0); XCTAssertEqual(up.count, 1)
        XCTAssertTrue(run(quake("b9", 3.2, "2026-12-24T13:00:00", 51.62, -0.25), seen1).0.isEmpty)
    }
}

final class AirTests: XCTestCase {
    private func air(_ d: AirDto) -> Air? { CachedAir(key: "k", fetchedAt: now, data: d).at(now) }

    func testRealReplyIsRead() throws {
        let a = try XCTUnwrap(air(decode(fixture("air.json"))))
        XCTAssertEqual(a.hours.count, 24); XCTAssertEqual(a.hours[0].time, at("2026-12-24T14:00")); XCTAssertTrue((1...10).contains(a.index)); XCTAssertEqual(a.readings.count, 5)
    }
    func testLevelsFollowTheOfficialBands() {
        XCTAssertEqual([11.4, 11.6, 35, 36, 70, 71].map(Pollutant.pm25.level), [1, 2, 3, 4, 9, 10])
        XCTAssertEqual([100, 101, 161, 241].map(Pollutant.ozone.level), [3, 4, 7, 10]); XCTAssertEqual([200, 201, 601].map(Pollutant.no2.level), [3, 4, 10])
        XCTAssertEqual([3, 4, 7, 10].map(band), [.low, .moderate, .high, .veryHigh])
    }
    func testAveragesAndHighestPollutantDecide() {
        // One bad hour of particles is diluted over 24; the same hour of nitrogen dioxide counts in full.
        XCTAssertEqual(air(airOf(pm25: { $0 == 38 ? 100 : 5 }))!.index, 1); XCTAssertEqual(air(airOf(no2: { $0 == 38 ? 210 : 10 }))!.index, 4)
        XCTAssertEqual(air(airOf(ozone: { (31...34).contains($0) ? 100 : 20 }))!.readings.first { $0.pollutant == .ozone }!.value, 60, accuracy: 0.01)
    }
    func testMissingPollutantGivesNoIndex() {
        XCTAssertNil(air(airOf(ozone: { _ in nil }))); XCTAssertNotNil(air(airOf(ozone: { $0 == 33 ? nil : 20 })))
        XCTAssertNil(CachedAir(key: "k", fetchedAt: now, data: airOf()).at(ms("2026-12-30T10:00")))
    }
    func testCleanestTimeIsInTheDayAndOnlyWhenItMatters() {
        XCTAssertEqual(air(airOf(no2: { [57, 58, 51].contains($0) ? 5 : 120 }))!.cleanest, at("2026-12-25T09:00")); XCTAssertNil(air(airOf())!.cleanest)
    }
}

final class KeithTests: XCTestCase {
    private let f = sample().at(now)!
    private let moods = Mood.allCases.filter { $0 != .silent }

    func testSilentSaysNothingAndOthersAlwaysHaveALine() {
        for code in [0, 2, 3, 45, 63, 73, 95] { for temp in [-3.0, 10, 28] {
            var g = f; g.code = code; g.temp = temp
            XCTAssertNil(todayLines(g).say(.silent, 0))
            for m in moods { for turn in -2...5 { XCTAssertFalse(todayLines(g).say(m, turn)!.isEmpty) } }
        } }
    }
    func testRainLineGivesTheTime() {
        var g = f
        g.hours = f.hours.enumerated().map { i, h in Hour(time: h.time, temp: h.temp, rainMm: i == 2 ? 1 : 0, code: h.code, gust: h.gust, cloud: h.cloud, isDay: h.isDay) }
        XCTAssertTrue(todayLines(g).say(.polite, 0)!.contains("16:00"))
    }
    func testLightRainIsNeverCalledDry() {
        let d = f.days[0], wet = Day(date: d.date, code: 61, low: d.low, high: d.high, rainMm: 0.4, sunrise: d.sunrise, sunset: d.sunset)
        for m in moods { XCTAssertFalse(dayLines(wet).say(m, 0)!.lowercased().contains("dry")) }
    }
    func testLogbookRecordsFreshWeatherOnce() {
        var snowy = f; snowy.code = 73; snowy.temp = -2
        let got = newStamps([], london, snowy)
        XCTAssertEqual(Set(got.map(\.stamp)), ["FROST", "SNOW"]); XCTAssertTrue(newStamps(got, london, snowy).isEmpty)
        snowy.feels = nil; XCTAssertTrue(newStamps([], london, snowy).isEmpty)
    }
    func testLogbookQuakeNeedsSizeAndDistance() {
        XCTAssertEqual(quakeStamp([], [london], [quake("a", 3.2, "2026-12-20T10:00", 51.9)])!.value, "3.2")
        XCTAssertNil(quakeStamp([], [london], [quake("a", 2.9, "2026-12-20T10:00", 51.9)])); XCTAssertNil(quakeStamp([], [london], [quake("a", 4, "2026-12-20T10:00", 53.5)]))
    }
}

final class WidgetTests: XCTestCase {
    private func data(_ nowMs: Int = now, place: Place = london, mood: Mood = .rude, cached: CachedForecast = sample(), air: AirDto? = airOf(), warnings: WarningFeed? = WarningFeed(fetchedAt: now, warnings: [])) async -> WidgetData {
        let s = newStore()
        await s.save(Saved(places: [place], selectedId: place.id, mood: mood)); await s.saveForecast(place.id, cached)
        if let air { await s.saveAir(CachedAir(key: place.airKey, fetchedAt: now, data: air)) }
        if let warnings { await s.saveWarnings(warnings) }
        return await widgetData(s, nowMs)
    }

    func testKeithIsQuietInAWarningAndPoliteWhenUnsure() async throws {
        let warned = await data(warnings: try feedOf(alert("a"))); XCTAssertNil(keithSays(warned)); XCTAssertEqual(warned.top?.title, "Yellow wind warning")
        let unsure = await data(warnings: nil); XCTAssertFalse(unsure.warningsKnown); XCTAssertEqual(keithSays(unsure), todayLines(unsure.forecast!).say(.polite, 0))
        let silent = await data(mood: .silent, warnings: nil); XCTAssertNil(keithSays(silent))
        let sure = await data(); XCTAssertTrue(sure.warningsKnown); XCTAssertNotNil(keithSays(sure))
    }
    func testOldForecastSaysSo() async {
        let d = await data(ms("2026-12-24T19:30"))
        XCTAssertTrue(d.old); XCTAssertTrue(describeWidget(.keith, d).contains("updated 14:08"), describeWidget(.keith, d))
        XCTAssertEqual(d.forecast!.rainFigure.big, "No data"); XCTAssertNil(d.forecast!.rainLine)
    }
    func testRainFigure() async {
        func figure(_ q: [Double?]) async -> [String] { let r = await data(cached: sample(q + Array(repeating: q.last!, count: 20))).forecast!.rainFigure; return [r.label, r.big] }
        let dry = await figure([0]), wet = await figure([1]), soon = await figure([0, 0, 1]), easing = await figure([1, 1, 0])
        XCTAssertEqual(dry, ["Next 2 hours", "Dry"]); XCTAssertEqual(wet, ["Next 2 hours", "Rain"])
        XCTAssertEqual(soon, ["Rain likely around", "14:15"]); XCTAssertEqual(easing, ["Rain easing around", "14:15"])
    }
    func testWarningWithoutAreaIsNotShownAbroad() async throws {
        let feed = try feedOf(alert("a", level: 4, polygon: nil))
        let here = await data(warnings: feed), away = await data(place: paris, warnings: feed)
        XCTAssertEqual(here.warnings.count, 1); XCTAssertTrue(away.warnings.isEmpty); XCTAssertTrue(away.warningsKnown)
    }
    func testRefreshFetchesOnlyWhatIsNeededAndKeepsTheRest() async {
        let s = newStore(); await s.save(Saved(places: [london], selectedId: "1"))
        var src = Sources()
        src.forecast = { _ in sample().data }; src.warnings = { _ in throw Offline() }; src.air = { _ in XCTFail("not needed"); throw Offline() }
        let ok = await refreshForWidgets(s, [.keith], src, now); XCTAssertFalse(ok)
        let saved = await s.forecast("1"); XCTAssertNotNil(saved)
        src.forecast = { _ in XCTFail("still fresh"); throw Offline() }; src.warnings = { WarningFeed(fetchedAt: $0, warnings: []) }
        let again = await refreshForWidgets(s, [.keith], src, now + 60_000); XCTAssertTrue(again)
        src.warnings = { _ in XCTFail("not needed"); throw Offline() }; src.air = { _ in airOf() }
        let air = await refreshForWidgets(s, [.air], src, now + 3_600_000); XCTAssertTrue(air)
        let none = await refreshForWidgets(newStore(), Set(WidgetKind.allCases), src, now); XCTAssertTrue(none)
    }
    func testPlaceRemovedDuringRefreshStaysRemoved() async {
        let s = newStore(); await s.save(Saved(places: [london], selectedId: "1"))
        var src = Sources(); src.forecast = { _ in await s.save(Saved()); return sample().data }
        await refreshForWidgets(s, [.week], src, now)
        let back = await s.forecast("1"); XCTAssertNil(back)
    }
    func testLinksAndDescriptions() async throws {
        let d = await data(), w = await data(warnings: try feedOf(alert("a")))
        for k in WidgetKind.allCases { XCTAssertTrue(describeWidget(k, d).contains("London"), k.rawValue) }
        XCTAssertEqual(WidgetKind.week.opens(d).absoluteString, "skyline://open?place=1&tab=week"); XCTAssertEqual(WidgetKind.bird.opens(w).absoluteString, "skyline://open?place=1&tab=warnings")
        for k in WidgetKind.allCases { let tab = URLComponents(url: k.opens(w), resolvingAgainstBaseURL: false)!.queryItems![1].value!; XCTAssertNotNil(Screen(rawValue: tab)) }
    }

    /// Draws every widget in its main states. Set TEST_RUNNER_SHOTS to a folder to keep the picture.
    @MainActor func testPictures() async throws {
        let rain: [Double?] = [0, 0, 0.2, 0.6, 1.4, 0.8, 0.3, 0.1] + Array(repeating: 0, count: 16)
        var sunny = sample(rain); sunny.data.current.code = 1
        var long = london; long.near = "Llanfairpwllgwyngyll"
        let states: [WidgetData] = [
            await data(), await data(mood: .polite, cached: sunny), await data(ms("2026-12-24T19:30")),
            await data(air: airOf(ozone: { _ in 170 }), warnings: try feedOf(alert("a"))), await data(place: long, warnings: try feedOf(alert("a", level: 3, title: "Amber thunderstorm warning"), alert("b"))),
            WidgetData(nowMs: now),
        ]
        let view = VStack(alignment: .leading, spacing: 10) {
            ForEach(states.indices, id: \.self) { i in HStack(spacing: 10) {
                ForEach(WidgetKind.allCases.filter { $0 != .strip }, id: \.self) { k in
                    WidgetArt(kind: k, d: states[i]).frame(width: k.size.width, height: k.size.height * 0.96).clipShape(.rect(cornerRadius: 22))
                }
            } }
        }.padding(10).background(.gray)
        let r = ImageRenderer(content: view); r.scale = 1.5
        let png = try XCTUnwrap(r.uiImage?.pngData())
        if let dir = ProcessInfo.processInfo.environment["SHOTS"] { try png.write(to: URL(filePath: dir).appending(path: "widgets.png")) }
    }
}
