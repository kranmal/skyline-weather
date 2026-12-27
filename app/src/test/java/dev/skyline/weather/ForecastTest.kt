package dev.skyline.weather

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

fun ms(t: String) = LocalDateTime.parse(t).toInstant(ZoneOffset.UTC).toEpochMilli()

/** 49 hours from 14:00 on 24 Dec 2026; hourly rain and gust values equal their index so shifts are visible. */
fun sample(quarters: List<Double?> = List(24) { 0.0 }, cloud: Int = 100): CachedForecast {
    val start = LocalDateTime.parse("2026-12-24T14:00")
    val n = 49
    val days = (0L..6L).map { start.toLocalDate().plusDays(it) }
    return CachedForecast(
        ms("2026-12-24T14:08"),
        ForecastDto(
            0, CurrentDto(13.4, 11.4, 3, 20.4, 315.0),
            QuarterDto(quarters.indices.map { start.plusMinutes(15L * it).toString() }, quarters),
            HourlyDto(
                (0 until n).map { start.plusHours(it.toLong()).toString() }, List(n) { 10.0 + it % 8 }, List(n) { it.toDouble() },
                List(n) { listOf(3, 61, 65, 80, 3, 2, 0, 0)[it % 8] }, List(n) { it.toDouble() }, List(n) { cloud }, List(n) { if (it < 2) 1 else 0 },
            ),
            DailyDto(days.map { it.toString() }, List(7) { listOf(61, 3, 0, 2, 71, 95, 51)[it] }, List(7) { 10.0 + it }, List(7) { 3.0 + it }, List(7) { it.toDouble() }, days.map { "${it}T08:05" }, days.map { "${it}T15:55" }),
        ),
    )
}

class ForecastTest {
    private val fetched = ms("2026-12-24T14:08")

    @Test fun `rain and gusts are moved to the hour they describe`() {
        val first = sample().at(fetched)!!.hours.first()
        assertEquals("2026-12-24T14:00", first.time.toString())
        assertEquals(1.0, first.rainMm, 0.0)
        assertEquals(1.0, first.gust, 0.0)
    }

    @Test fun `old current reading is replaced and past hours dropped`() {
        val f = sample().at(ms("2026-12-24T17:30"))!!
        assertNull(f.feels)
        assertNull(f.windFrom)
        assertEquals("2026-12-24T17:00", f.hours.first().time.toString())
        assertEquals(f.hours.first().temp, f.temp, 0.0)
    }

    @Test fun `past days are dropped and exhausted data is not shown`() {
        assertEquals("2026-12-26", sample().at(ms("2026-12-26T10:00"))!!.days.first().date.toString())
        assertNull(sample().at(ms("2026-12-30T10:00")))
    }

    @Test fun `quarter-hour steps start before their timestamp and begin with now`() {
        val f = sample(listOf(9.0, 0.0, 0.5) + List(21) { 0.0 }).at(fetched)!!
        assertEquals("2026-12-24T14:00", f.rain.first().start.toString())
        assertEquals("Rain likely around 14:15", rainHeadline(f.rain, false))
    }

    @Test fun `rain headlines`() {
        val t = LocalDateTime.parse("2026-12-24T14:00")
        fun say(vararg mm: Double, snow: Boolean = false) = rainHeadline(mm.mapIndexed { i, v -> RainStep(t.plusMinutes(15L * i), v) }, snow)
        assertEquals("No rain expected in the next 2 hours", say(0.0, 0.05, 0.0))
        assertEquals("Rain for the next 2 hours", say(1.0, 0.0, 1.0))
        assertEquals("Rain easing around 14:45", say(1.0, 0.0, 1.0, 0.0))
        assertEquals("Snow likely around 14:15", say(0.0, 1.0, snow = true))
        assertEquals("No short-term rain data", rainHeadline(emptyList(), false))
    }

    @Test fun `missing values are skipped`() {
        assertEquals(7, sample(listOf(0.0, null, 0.0) + List(6) { 0.0 }).at(fetched)!!.rain.size)
    }

    @Test fun `moon phases match known dates`() {
        assertTrue(moonLit(LocalDateTime.parse("2026-12-24T01:28")) > 0.98) // full moon
        assertTrue(moonLit(LocalDateTime.parse("2024-04-08T18:21")) < 0.02) // solar eclipse, so new moon
    }

    @Test fun `night sky weighs cloud and moon`() {
        assertTrue(nightSky(sample(cloud = 100).at(fetched)!!)!!.title.endsWith("poor for stars"))
        assertTrue(nightSky(sample(cloud = 0).at(fetched)!!)!!.title.endsWith("fair for stars")) // clear but full moon
    }

    @Test fun `wind direction wraps to north`() {
        assertEquals("north", compass(350.0)); assertEquals("north", compass(10.0)); assertEquals("south-west", compass(225.0))
    }

    @Test fun `only a rounded position is sent`() {
        val url = forecastUrl(Place("x", "x", "", 51.508531, -0.125743))
        assertTrue(url.contains("latitude=51.51&longitude=-0.13&"))
    }
}
