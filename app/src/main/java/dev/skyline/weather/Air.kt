package dev.skyline.weather

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
data class AirDto(@SerialName("utc_offset_seconds") val utcOffsetSeconds: Int, val hourly: AirHourly)

@Serializable
data class AirHourly(
    val time: List<String>,
    @SerialName("pm2_5") val pm25: List<Double?>,
    val pm10: List<Double?>,
    @SerialName("nitrogen_dioxide") val no2: List<Double?>,
    @SerialName("ozone") val ozone: List<Double?>,
    @SerialName("sulphur_dioxide") val so2: List<Double?>,
)

/** [key] is the rounded position, so "My location" never shows another town's air after a move. */
@Serializable
data class CachedAir(val key: String, val fetchedAt: Long, val data: AirDto)

val Place.airKey: String get() = "latitude=%.2f&longitude=%.2f".format(Locale.ROOT, lat, lon)

// Yesterday is included because the index uses averages of up to 24 hours.
fun airUrl(p: Place) = "https://air-quality-api.open-meteo.com/v1/air-quality?${p.airKey}" +
    "&timezone=auto&past_days=1&forecast_days=3&hourly=pm2_5,pm10,nitrogen_dioxide,ozone,sulphur_dioxide"

fun interface AirSource { suspend fun air(place: Place): AirDto }
class OpenMeteoAir : AirSource { override suspend fun air(place: Place): AirDto = json.decodeFromString(httpGet(airUrl(place))) }

/**
 * UK Daily Air Quality Index. [tops] are the highest whole µg/m³ for levels 1 to 9, from GOV.UK (read December 2026).
 * [hours] is the averaging period. Sulphur dioxide officially uses 15 minutes; hourly is the finest available here.
 */
enum class Pollutant(val label: String, val hours: Int, val values: (AirHourly) -> List<Double?>, private vararg val tops: Int) {
    PM25("Fine particles (PM2.5)", 24, { it.pm25 }, 11, 23, 35, 41, 47, 53, 58, 64, 70),
    PM10("Coarse particles (PM10)", 24, { it.pm10 }, 16, 33, 50, 58, 66, 75, 83, 91, 100),
    NO2("Nitrogen dioxide", 1, { it.no2 }, 67, 134, 200, 267, 334, 400, 467, 534, 600),
    OZONE("Ozone", 8, { it.ozone }, 33, 66, 100, 120, 140, 160, 187, 213, 240),
    SO2("Sulphur dioxide", 1, { it.so2 }, 88, 177, 266, 354, 443, 532, 710, 887, 1064);

    val lowTop: Int get() = tops[2]
    fun level(value: Double): Int = tops.indexOfFirst { value.roundToInt() <= it }.let { if (it < 0) 10 else it + 1 }
}

enum class Band(val label: String) { LOW("low"), MODERATE("moderate"), HIGH("high"), VERY_HIGH("very high") }
fun band(index: Int) = when { index <= 3 -> Band.LOW; index <= 6 -> Band.MODERATE; index <= 9 -> Band.HIGH; else -> Band.VERY_HIGH }

data class Reading(val pollutant: Pollutant, val value: Double, val level: Int)
data class AirHour(val time: LocalDateTime, val index: Int, val strength: Double)
data class Air(val now: LocalDateTime, val readings: List<Reading>, val hours: List<AirHour>, /** Start of the cleanest two daytime hours; null if there's little in it. */ val cleanest: LocalDateTime?) {
    val index: Int get() = hours.first().index
}

/** What is known from [nowMs] on, or null if the data has run out or a pollutant is missing: a partial index could read too low. */
fun CachedAir.at(nowMs: Long): Air? {
    val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), ZoneOffset.ofTotalSeconds(data.utcOffsetSeconds))
    val times = data.hourly.time.map { LocalDateTime.parse(it) }
    val first = times.indexOfLast { it <= now }
    if (first < 0 || times[first].plusHours(1) <= now) return null

    fun readings(i: Int): List<Reading>? = Pollutant.entries.map { p ->
        val span = p.values(data.hourly).subList((i - p.hours + 1).coerceAtLeast(0), i + 1).filterNotNull()
        if (span.size < p.hours * 0.75) return null
        val mean = span.average()
        Reading(p, mean, p.level(mean))
    }
    val current = readings(first) ?: return null
    val hours = (first until minOf(first + 24, times.size)).asSequence().map { i -> i to readings(i) }.takeWhile { it.second != null }.map { (i, rs) ->
        // The index moves slowly because of its averages, so the unaveraged hour decides which time is cleanest.
        val strength = Pollutant.entries.maxOf { (it.values(data.hourly)[i] ?: 0.0) / it.lowTop }
        AirHour(times[i], rs!!.maxOf { it.level }, strength)
    }.toList()
    val pairs = hours.zipWithNext().filter { (a, _) -> a.time.hour in 7..19 }.map { (a, b) -> a.time to (a.strength + b.strength) / 2 }
    val best = pairs.minByOrNull { it.second }
    val worst = pairs.maxOfOrNull { it.second }
    return Air(now, current, hours, best?.takeIf { worst!! - it.second >= 0.05 }?.first)
}
