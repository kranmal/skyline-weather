package dev.skyline.weather

import org.junit.Assert.*
import org.junit.Test

private const val SQUARE = "51,-1 52,-1 52,1 51,1 51,-1"

fun alert(
    id: String, level: Int = 2, polygon: String? = SQUARE, type: String = "Alert", refs: String? = null, status: String = "Actual",
    onset: String = "2026-12-24T12:00:00+00:00", expires: String = "2026-12-24T21:00:00+00:00", title: String = "Yellow wind warning",
) = """{"alert":{"identifier":"$id","status":"$status","msgType":"$type",${refs?.let { "\"references\":\"$it\"," } ?: ""}"info":[{"language":"en-GB","event":"$title",
"headline":"Strong winds may cause some disruption","description":"Gusts of 50 to 60 mph.","instruction":"Tie down loose items.","onset":"$onset","expires":"$expires","senderName":"UK Met Office",
"web":"https://www.metoffice.gov.uk/","area":[{"areaDesc":"London & South East England"${polygon?.let { ",\"polygon\":[\"$it\"]" } ?: ""}}],"parameter":[{"valueName":"awareness_level","value":"$level; X; Y"}]}]}}"""

fun feedOf(vararg alerts: String, at: Long = ms("2026-12-24T14:08")) = parseWarnings("""{"warnings":[${alerts.joinToString(",")}]}""", at)

class WarningsTest {
    private val now = ms("2026-12-24T14:08")
    private val london = Place("1", "London", "England, United Kingdom", 51.51, -0.13)
    private val leeds = Place("2", "Leeds", "England, United Kingdom", 53.80, -1.55)

    @Test fun `real UK feed is read completely and areas match the map`() {
        val feed = parseWarnings(javaClass.getResource("/uk-feed.json")!!.readText(), now)
        assertEquals(0, feed.unreadable)
        val ice = feed.warnings.first { it.title == "Yellow ice warning" }
        assertEquals(2, ice.level)
        assertEquals("UK Met Office", ice.sender)
        assertEquals(Cover.HERE, ice.covers(55.95, -3.19)) // Edinburgh
        assertEquals(Cover.ELSEWHERE, ice.covers(51.51, -0.13)) // London
        assertFalse(ice in feed.current(now)) // expired on 21 December but still in the feed
    }

    @Test fun `the whole warning keeps its wording and UK times`() {
        val w = feedOf(alert("a")).warnings.single()
        assertEquals("Yellow wind warning", w.title)
        assertEquals("In force until Thu 24 Dec 21:00", w.period(now))
        assertEquals("Thu 24 Dec 12:00 to Thu 24 Dec 21:00", w.period(ms("2026-12-24T10:00")))
        val summer = feedOf(alert("b", onset = "2026-07-01T12:00:00+00:00", expires = "2026-07-01T20:00:00+00:00")).warnings.single()
        assertEquals("In force until Wed 1 Jul 21:00", summer.period(ms("2026-07-01T13:00")))
    }

    @Test fun `cancelled, replaced and test warnings are dropped`() {
        assertEquals(listOf("v2"), feedOf(alert("v1"), alert("v2", type = "Update", refs = "met,v1,2026-12-24T10:00:00+00:00")).warnings.map { it.id })
        assertTrue(feedOf(alert("v1"), alert("c", type = "Cancel", refs = "met,v1,2026")).warnings.isEmpty())
        assertTrue(feedOf(alert("t", status = "Test")).warnings.isEmpty())
    }

    @Test fun `one unreadable warning is counted without losing the others`() {
        val f = feedOf("""{"alert":{"identifier":"x"}}""", alert("bad", polygon = "nonsense"), alert("ok"))
        assertEquals(2, f.unreadable)
        assertEquals("ok", f.warnings.single().id)
    }

    @Test fun `a missing boundary is unknown, not elsewhere`() = assertEquals(Cover.UNKNOWN, feedOf(alert("a", polygon = null)).warnings.single().covers(51.5, 0.0))

    @Test fun `notifies once for the right place and again only when it gets worse`() {
        val places = listOf(london, leeds)
        val (first, seen1) = newNotices(feedOf(alert("v1")), places, emptyList(), now)
        assertEquals(listOf("London"), first.map { it.place.name })
        assertTrue(newNotices(feedOf(alert("v1")), places, seen1, now).first.isEmpty())
        val ref = "met,v1,2026"
        val (same, seen2) = newNotices(feedOf(alert("v2", type = "Update", refs = ref)), places, seen1, now)
        assertTrue(same.isEmpty())
        val (worse, seen3) = newNotices(feedOf(alert("v3", level = 3, type = "Update", refs = "met,v2,2026")), places, seen2, now)
        assertEquals(1, worse.size)
        assertTrue(newNotices(feedOf(alert("v3", level = 3)), places, seen3, now).first.isEmpty())
    }

    @Test fun `unmapped warnings interrupt only when amber or red`() {
        assertTrue(newNotices(feedOf(alert("y", polygon = null)), listOf(london), emptyList(), now).first.isEmpty())
        assertEquals(1, newNotices(feedOf(alert("r", level = 4, polygon = null)), listOf(london), emptyList(), now).first.size)
    }

    @Test fun `radar index becomes ordered tile addresses`() {
        val r = parseRadar("""{"host":"https://h","radar":{"past":[{"time":20,"path":"/b"},{"time":10,"path":"/a"}],"nowcast":[]}}""", 0)
        assertEquals(listOf(10_000L, 20_000L), r.frames.map { it.timeMs })
        assertEquals("https://h/a/512/{z}/{x}/{y}/2/1_1.png", r.frames[0].tiles)
    }
}
