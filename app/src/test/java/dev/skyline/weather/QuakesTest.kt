package dev.skyline.weather

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

private fun quake(id: String, mag: Double, at: String, lat: Double = 51.6, lon: Double = -0.2, from: String = "bgs", place: String = "Test Town") =
    Quake(id, from, place, mag, 8.0, lat, lon, ms(at), "https://x/$id")

class QuakesTest {
    private val now = ms("2026-12-24T14:08")
    private fun file(n: String) = javaClass.getResource("/$n")!!.readText()
    private val home = Saved(listOf(Place("1", "London", "", 51.51, -0.13), Place("2", "Leeds", "", 53.80, -1.55)), "1", quakeAlerts = true)

    @Test fun `real BGS feed is read`() {
        val list = parseBgs(file("bgs.xml"))
        assertEquals(47, list.size)
        val e = list.first()
        assertEquals("Cynheidre, Carmarth", e.place); assertEquals(2.5, e.mag, 0.0); assertEquals(8.0, e.depthKm, 0.0)
        assertEquals(ms("2026-12-23T18:25:25"), e.timeMs); assertTrue(e.link.startsWith("https://earthquakes.bgs.ac.uk/"))
    }

    @Test fun `real EMSC feed is read`() {
        val list = parseEmsc(file("emsc.json"), "world")
        assertEquals(116, list.size)
        assertEquals("Southwest Indian Ridge", list.first().place)
        assertTrue(parseEmsc("", "world").isEmpty())
    }

    private fun emscOne(type: String = "ke") = """{"features":[{"properties":{"unid":"u1","time":"2026-12-23T18:25:31.0Z","flynn_region":"BRISTOL CHANNEL REGION, U.K.","lat":51.75,"lon":-4.2,"depth":8.0,"evtype":"$type","mag":2.6}}]}"""

    @Test fun `a quake reported by both agencies appears once, from BGS`() = runBlocking {
        val feed = LiveQuakes { if ("bgs" in it) file("bgs.xml") else emscOne() }.quakes(null, now)
        assertEquals(1, feed.quakes.count { it.timeMs in ms("2026-12-23T18:25:00")..ms("2026-12-23T18:26:00") })
        assertEquals("bgs", feed.quakes.first().from); assertTrue(feed.missing.isEmpty())
        assertTrue(feed.quakes.all { now - it.timeMs < 30 * DAY_MS })
    }

    @Test fun `explosions are left out`() = assertTrue(parseEmsc(emscOne("kx"), "near").isEmpty())

    @Test fun `one agency failing keeps its old quakes and is named`() = runBlocking {
        val old = LiveQuakes { if ("bgs" in it) file("bgs.xml") else "" }.quakes(null, now)
        val feed = LiveQuakes { if ("bgs" in it) throw IOException() else "" }.quakes(old, now)
        assertEquals(old.quakes, feed.quakes); assertEquals(listOf("BGS"), feed.missing)
        assertEquals(listOf("BGS"), LiveQuakes { if ("bgs" in it) "<html>busy</html>" else "" }.quakes(old, now).missing)
        assertThrows(IOException::class.java) { runBlocking { LiveQuakes { throw IOException() }.quakes(old, now) } }; Unit
    }

    @Test fun `requests never contain a saved place`() = runBlocking {
        val urls = mutableListOf<String>()
        LiveQuakes { urls += it; if ("bgs" in it) "<rss></rss>" else "" }.quakes(null, now)
        assertEquals("https://www.seismicportal.eu/fdsnws/event/1/query?format=json&limit=500&start=2026-12-17T14:08:00&minmag=4.5", urls[2])
        assertFalse(urls.any { "51.5" in it })
    }

    @Test fun `distance is right`() = assertEquals(344.0, kmBetween(51.5074, -0.1278, 48.8566, 2.3522), 3.0)

    @Test fun `alerts respect size, distance and age, for the nearest place`() {
        fun say(e: Quake) = newQuakeNotices(QuakeFeed(now, listOf(e)), home, emptyList(), now).first
        assertEquals("London", say(quake("a", 3.0, "2026-12-24T13:00")).single().place.name)
        assertEquals("Leeds", say(quake("a", 3.0, "2026-12-24T13:00", 53.7, -1.5)).single().place.name)
        assertTrue(say(quake("a", 2.9, "2026-12-24T13:00")).isEmpty())
        assertTrue(say(quake("a", 7.0, "2026-12-24T13:00", 48.85, 2.35)).isEmpty())
        assertTrue(say(quake("a", 5.0, "2026-12-23T13:00")).isEmpty())
    }

    @Test fun `alerts once even when the other agency's report replaces it, and when upgraded`() {
        val first = quake("u1", 2.8, "2026-12-24T13:00:05", from = "near")
        val (none, seen0) = newQuakeNotices(QuakeFeed(now, listOf(first)), home, emptyList(), now)
        assertTrue(none.isEmpty())
        val (up, seen1) = newQuakeNotices(QuakeFeed(now, listOf(first.copy(mag = 3.1))), home, seen0, now)
        assertEquals(1, up.size)
        assertTrue(newQuakeNotices(QuakeFeed(now, listOf(quake("b9", 3.2, "2026-12-24T13:00:00", 51.62, -0.25))), home, seen1, now).first.isEmpty())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuakeScreensTest : AppTestBase() {
    private val sample = listOf(
        quake("a", 4.1, "2026-12-24T12:08", place = "Harrow, Greater London"), quake("b", 2.5, "2026-12-20T18:25", 51.9, -2.0, place = "Cheltenham, Glos"),
        quake("c", 6.3, "2026-12-23T02:00", -20.0, -70.0, "world", "Tarapaca, Chile"), quake("d", 4.8, "2026-12-22T09:00", 38.0, 142.0, "world", "Near East Coast of Honshu, Japan"),
    )
    private fun start(): WeatherViewModel {
        val vm = launch(); see("Where do you"); vm.select(London); see("Next 12 hours"); return vm
    }

    @Test fun `list, world view and links`() {
        quakes = { QuakeFeed(now, sample) }
        start(); rule.onNodeWithText("Quakes").performClick()
        see("Harrow"); shot("14-quakes"); rule.onAllNodesWithText("Tarapaca", substring = true).assertCountEquals(0)
        rule.onNodeWithText("World").performClick(); see("Tarapaca"); shot("15-quakes-world")
        rule.onAllNodesWithText("Cheltenham", substring = true).assertCountEquals(0)
    }

    @Test fun `none reported is said only after a full check`() {
        val vm = start(); quakes = { throw IOException() }; vm.show(Tab.QUAKES)
        see("Couldn't check for earthquakes"); rule.onAllNodesWithText("None reported.").assertCountEquals(0)
        quakes = { QuakeFeed(now, emptyList(), listOf("BGS")) }; rule.onNodeWithText("Retry").performClick()
        see("Couldn't reach BGS"); rule.onAllNodesWithText("None reported.").assertCountEquals(0)
        quakes = { QuakeFeed(now, emptyList()) }; rule.onNodeWithText("Retry").performClick(); see("None reported.")
    }

    @Test fun `alert settings are saved before checks are scheduled`() {
        val vm = start(); vm.show(Tab.QUAKES); see("Notify me about earthquakes")
        rule.onNodeWithText("Notify me about earthquakes").performScrollTo().performClick()
        see("Magnitude at least"); rule.onNodeWithText("4").performScrollTo().performClick(); rule.onNodeWithText("500").performScrollTo().performClick()
        shot("16-quake-alerts")
        until { runBlocking { store.saved() }.let { it.quakeAlerts && it.quakeMag == 4.0 && it.quakeKm == 500 } }
        until { scheduled.lastOrNull() == true }
        vm.setWarningAlerts(true); vm.setQuakeAlerts(false); until { scheduled.size >= 5 }; assertTrue(scheduled.last())
        vm.setWarningAlerts(false); until { scheduled.last() == false }
    }

    @Test fun `map layers can be switched`() {
        quakes = { QuakeFeed(now, sample) }
        start(); rule.onNodeWithText("Radar").performClick(); until { mappedQuakes.last().size == 4 }; shot("17-map-chips")
        rule.onNodeWithText("Earthquakes").performClick(); until { mappedQuakes.last().isEmpty() }
        assertNotNull(mapped.last()); rule.onNodeWithText("Rain").performClick(); until { mapped.last() == null }
    }

    @Test @Config(fontScale = 1.6f) fun `quakes fit large text`() { quakes = { QuakeFeed(now, sample) }; start().show(Tab.QUAKES); see("Harrow"); shot("18-quakes-large") }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QuakeNotificationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `notifies once with place, distance and the right screen`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val now = ms("2026-12-24T14:08")
        val store = Store(folder.root); store.save(Saved(listOf(London), "1", quakeAlerts = true))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val source = QuakeSource { _, t -> QuakeFeed(t, listOf(quake("a", 3.4, "2026-12-24T13:28", place = "Harrow"))) }
        checkQuakes(app, store, source, now); 
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java))
        val n = shown.allNotifications.single()
        assertEquals("Magnitude 3.4 earthquake", n.extras.getString("android.title"))
        assertEquals("Harrow, 11 km from London, 40 min ago.", n.extras.getString("android.text"))
        assertEquals("QUAKES", shadowOf(n.contentIntent).savedIntent.getStringExtra(EXTRA_TAB))
        app.getSystemService(NotificationManager::class.java).cancelAll()
        checkQuakes(app, store, source, now + 900_000); assertEquals(0, shown.size())
    }
}
