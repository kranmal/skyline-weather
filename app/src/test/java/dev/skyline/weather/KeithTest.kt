package dev.skyline.weather

import androidx.compose.ui.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.time.LocalDateTime

private val realAir: AirDto = json.decodeFromString(AirTest::class.java.getResource("/air.json")!!.readText())

/** 72 hours from midnight on 23 December, so index 38 is 14:00 on the 24th. */
private fun airOf(pm25: (Int) -> Double? = { 5.0 }, ozone: (Int) -> Double? = { 20.0 }, no2: (Int) -> Double? = { 10.0 }): AirDto {
    val n = 72
    return AirDto(0, AirHourly(List(n) { LocalDateTime.parse("2026-12-23T00:00").plusHours(it.toLong()).toString() }, List(n, pm25), List(n) { 5.0 }, List(n, no2), List(n, ozone), List(n) { 1.0 }))
}

class AirTest {
    private val now = ms("2026-12-24T14:08")
    private fun at(d: AirDto) = CachedAir("k", now, d).at(now)

    @Test fun `real reply is read`() {
        val a = at(realAir)!!
        assertEquals(24, a.hours.size); assertEquals("2026-12-24T14:00", a.hours.first().time.toString())
        assertTrue(a.index in 1..10); assertEquals(5, a.readings.size)
    }

    @Test fun `levels follow the official bands`() {
        assertEquals(listOf(1, 2, 3, 4, 9, 10), listOf(11.4, 11.6, 35.0, 36.0, 70.0, 71.0).map { Pollutant.PM25.level(it) })
        assertEquals(listOf(3, 4, 7, 10), listOf(100.0, 101.0, 161.0, 241.0).map { Pollutant.OZONE.level(it) })
        assertEquals(listOf(3, 4, 10), listOf(200.0, 201.0, 601.0).map { Pollutant.NO2.level(it) })
        assertEquals(listOf(Band.LOW, Band.MODERATE, Band.HIGH, Band.VERY_HIGH), listOf(3, 4, 7, 10).map(::band))
    }

    @Test fun `averages and the highest pollutant decide the index`() {
        // One bad hour of particles is diluted over 24; the same hour of nitrogen dioxide counts in full.
        assertEquals(1, at(airOf(pm25 = { if (it == 38) 100.0 else 5.0 }))!!.index)
        assertEquals(4, at(airOf(no2 = { if (it == 38) 210.0 else 10.0 }))!!.index)
        assertEquals(60.0, at(airOf(ozone = { if (it in 31..34) 100.0 else 20.0 }))!!.readings.first { it.pollutant == Pollutant.OZONE }.value, 0.01)
    }

    @Test fun `a missing pollutant gives no index rather than a low one`() {
        assertNull(at(airOf(ozone = { null })))
        assertNotNull(at(airOf(ozone = { if (it == 33) null else 20.0 })))
        assertNull(CachedAir("k", now, airOf()).at(ms("2026-12-30T10:00")))
    }

    @Test fun `cleanest time is in the day, and only when it matters`() {
        assertEquals("2026-12-25T09:00", at(airOf(no2 = { if (it == 57 || it == 58 || it == 51) 5.0 else 120.0 }))!!.cleanest.toString())
        assertNull(at(airOf())!!.cleanest)
    }

    @Test fun `only a rounded position is sent`() = assertTrue("latitude=51.51&longitude=-0.13&" in airUrl(Place("x", "x", "", 51.508531, -0.125743)))
}

class KeithTest {
    private val f = sample(List(24) { 0.0 }).at(ms("2026-12-24T14:08"))!!

    @Test fun `silent says nothing and every other mood always has a line`() {
        for (code in listOf(0, 2, 3, 45, 63, 73, 95)) for (temp in listOf(-3.0, 10.0, 28.0)) {
            val lines = todayLines(f.copy(code = code, temp = temp))
            assertNull(lines.say(Mood.SILENT, 0))
            for (m in Mood.entries - Mood.SILENT) for (turn in -2..5) assertTrue(lines.say(m, turn)!!.isNotBlank())
        }
    }

    @Test fun `rain line gives the time`() = assertTrue("16:00" in todayLines(f.copy(hours = f.hours.mapIndexed { i, h -> h.copy(rainMm = if (i == 2) 1.0 else 0.0) })).say(Mood.POLITE, 0)!!)

    @Test fun `a day with light rain is never called dry`() {
        val d = f.days.first().copy(code = 61, rainMm = 0.4)
        for (m in Mood.entries - Mood.SILENT) assertFalse("dry" in dayLines(d).say(m, 0)!!.lowercase())
    }

    @Test fun `logbook records fresh weather once`() {
        val snowy = f.copy(code = 73, temp = -2.0)
        val got = newStamps(emptyList(), London, snowy)
        assertEquals(setOf("FROST", "SNOW"), got.map { it.stamp }.toSet())
        assertEquals("24 December 2026", got.first().day())
        assertTrue(newStamps(got, London, snowy).isEmpty())
        assertTrue(newStamps(emptyList(), London, snowy.copy(feels = null)).isEmpty())
    }

    @Test fun `logbook quake needs size and distance`() {
        fun q(mag: Double, lat: Double) = listOf(Quake("a", "bgs", "x", mag, 5.0, lat, -0.13, ms("2026-12-20T10:00"), "https://x"))
        assertEquals("3.2", quakeStamp(emptyList(), listOf(London), q(3.2, 51.9))!!.value)
        assertNull(quakeStamp(emptyList(), listOf(London), q(2.9, 51.9))); assertNull(quakeStamp(emptyList(), listOf(London), q(4.0, 53.5)))
    }

    @Test fun `settings saved by version 0 point 3 still load`() {
        val old = json.decodeFromString<Saved>("""{"places":[{"id":"1","name":"London","region":"","lat":51.5,"lon":-0.1}],"selectedId":"1","quakeAlerts":true}""")
        assertEquals(Mood.RUDE, old.mood); assertEquals(1, old.places.size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeithScreensTest : AppTestBase() {
    private fun start(): WeatherViewModel { val vm = launch(); see("Where do you"); vm.select(London); see("Next 12 hours"); return vm }

    @Test fun `air shows on Today and in full`() {
        air = { airOf(pm25 = { 8.0 }, ozone = { 54.0 }, no2 = { if (it in 42..45) 210.0 else 22.0 }) }
        start(); see("Air pollution is low"); see("Moderate from about 18:00")
        rule.onNodeWithText("Air").performClick(); see("Air in London"); shot("20-air")
        rule.onNodeWithText("Cleanest time to go out").performScrollTo(); rule.onNodeWithText("Official health advice on GOV.UK").performScrollTo(); shot("21-air-lower")
    }

    @Test fun `high air pollution has no jokes and points to advice`() {
        air = { airOf(ozone = { 170.0 }) }
        start().show(Tab.AIR); see("Check the official health advice"); shot("22-air-high")
        rule.onAllNodesWithText("smelled better bins", substring = true).assertCountEquals(0)
    }

    @Test fun `failed air check says so and can be retried`() {
        val vm = start(); vm.show(Tab.AIR); see("Couldn't check the air quality")
        air = { airOf() }; rule.onNodeWithText("Retry").performClick(); see("out of 10")
    }

    @Test fun `retry works while the last result is still being saved`() {
        quakes = { QuakeFeed(now, emptyList(), listOf("BGS")) }
        air = { airOf(ozone = { 170.0 }) }
        val vm = start(); see("Air pollution is high")
        runBlocking { fileLock.lock() } // no save can finish
        try {
            vm.show(Tab.QUAKES); see("Couldn't reach BGS")
            quakes = { QuakeFeed(now, emptyList()) }; vm.loadQuakes(force = true); see("None reported.")
            feed = { feedOf(alert("a", 3, title = "Amber wind warning")) }; vm.loadWarnings()
            until { vm.state.value.warnings!!.warnings.size == 1 }
            feed = { feedOf() }; vm.loadWarnings()
            until { vm.state.value.warnings!!.warnings.isEmpty() }
            air = { airOf(ozone = { 110.0 }) }; vm.loadAir(force = true)
            until { vm.state.value.air!!.data.hourly.ozone[0] == 110.0 }
            air = { airOf() }; vm.loadAir(force = true)
            until { vm.state.value.air!!.data.hourly.ozone[0] == 20.0 }
        } finally { fileLock.unlock() }
        until { runBlocking { store.quakes()?.missing?.isEmpty() == true && store.air()?.data?.hourly?.ozone?.first() == 20.0 } }
    }

    private fun pullDown() = rule.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.8f, durationMillis = 400) }

    @Test fun `pulling down refreshes`() {
        var checks = 0; quakes = { checks++; QuakeFeed(now, emptyList()) }
        val vm = start(); val before = source.calls
        source.gates["1"] = CompletableDeferred()
        pullDown(); until { source.calls == before + 1 && vm.state.value.refreshing }
        source.gates.remove("1")!!.complete(Unit); until { !vm.state.value.refreshing }
        vm.show(Tab.QUAKES); see("None reported."); val had = checks
        pullDown(); until { checks == had + 1 && !vm.state.value.refreshing }
    }

    @Test fun `my location shows the town, and forgets it after moving`() {
        fix = 53.80 to -1.55; named = { _, _ -> Named("Leeds", null) }
        val vm = launch(); see("Where do you"); vm.useMyLocation()
        see("Next 12 hours"); see("My location"); see("Leeds"); see("No warnings for Leeds"); shot("33-my-location")
        until { runBlocking { store.saved().places.single().near == "Leeds" } }
        rule.onNodeWithContentDescription("Change place").performClick(); see("Leeds"); shot("34-places-here")
        fix = 48.86 to 2.35; named = { _, _ -> null }; vm.show(Tab.TODAY); vm.refresh()
        until { vm.state.value.place!!.lat == 48.86 && !vm.state.value.refreshing }
        rule.onAllNodesWithText("Leeds", substring = true).assertCountEquals(0)
        named = { _, _ -> Named("Paris", "France") }; vm.refresh(); see("Paris"); see("Warnings cover the UK only")
    }

    @Test fun `air for one place is never shown for another`() {
        air = { if (it.id == "1") airOf(ozone = { 170.0 }) else throw IOException() }
        val vm = start(); see("Air pollution is high"); vm.select(Leeds)
        see("Couldn't check the air quality"); rule.onAllNodesWithText("Air pollution is high").assertCountEquals(0)
    }

    @Test fun `rudeness is saved and silence is silent`() {
        val vm = start(); val rude = todayLines(vm.state.value.forecast!!).say(Mood.RUDE, 358)!!
        see(rude); rule.onNodeWithContentDescription("Settings").performClick()
        see("How rude is Keith?"); shot("23-settings")
        rule.onNodeWithText("Silent").performScrollTo().performClick()
        until { runBlocking { store.saved().mood == Mood.SILENT } }
        rule.onNodeWithContentDescription("Back to today").performClick(); see("Next 12 hours")
        rule.onAllNodesWithText(rude).assertCountEquals(0); shot("24-silent")
    }

    @Test fun `amber warning sends Keith inside and yellow stops the jokes`() {
        feed = { feedOf(alert("a", 3, title = "Amber wind warning")) }
        val vm = start(); see("Keith has gone inside"); shot("25-amber")
        feed = { feedOf(alert("a", title = "Yellow wind warning")) }; vm.refresh(); see("Read that, not me")
    }

    @Test fun `logbook fills from quakes and survives a restart`() {
        quakes = { QuakeFeed(now, listOf(Quake("a", "bgs", "Harrow", 3.4, 5.0, 51.6, -0.3, now - 3_600_000, "https://x"))) }
        val vm = start(); vm.show(Tab.QUAKES); see("Strongest"); shot("26-quake-small")
        vm.show(Tab.LOGBOOK); see("1 of 9"); shot("27-logbook")
        until { runBlocking { store.logbook().single().stamp == "QUAKE" } }
    }

    @Test @Config(fontScale = 1.6f) fun `new screens fit large text`() {
        air = { airOf() }; val vm = start(); shot("28-today-large")
        vm.show(Tab.WEEK); see("Sunrise"); shot("29-week-large"); vm.show(Tab.AIR); see("Air in"); shot("30-air-large")
        vm.show(Tab.LOGBOOK); see("of 9"); shot("31-logbook-large"); vm.show(Tab.SETTINGS); see("How rude"); shot("32-settings-large")
    }
}
