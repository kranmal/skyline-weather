package dev.skyline.weather

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.cos

val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** WMO weather codes, as used by Open-Meteo. */
fun describe(code: Int, isDay: Boolean = true): String = when (code) {
    0 -> if (isDay) "Sunny" else "Clear"
    1 -> if (isDay) "Mostly sunny" else "Mostly clear"
    2 -> "Part cloudy"
    3 -> "Cloudy"
    45, 48 -> "Fog"
    51, 53, 55 -> "Drizzle"
    56, 57, 66, 67 -> "Freezing rain"
    61 -> "Light rain"
    63 -> "Rain"
    65 -> "Heavy rain"
    71, 73, 77 -> "Snow"
    75 -> "Heavy snow"
    80, 81 -> "Showers"
    82 -> "Heavy showers"
    85, 86 -> "Snow showers"
    95, 96, 99 -> "Thunderstorms"
    else -> "Unknown"
}

fun isSnow(code: Int) = code in 71..77 || code == 85 || code == 86

private const val WET_MM = 0.1

val RainStep.isWet: Boolean get() = mm >= WET_MM

/** When rain starts, or ends if it's already raining; null if neither is in sight. */
fun rainChange(steps: List<RainStep>): LocalDateTime? =
    if (!steps.first().isWet) steps.firstOrNull { it.isWet }?.start
    // One dry quarter-hour is only a gap, so the end needs everything after it to be dry.
    else steps.getOrNull(steps.indexOfLast { it.isWet } + 1)?.start

/** Deliberately says "around": UK quarter-hour rain is a model estimate, not a minute-by-minute reading. */
fun rainHeadline(steps: List<RainStep>, snow: Boolean): String {
    if (steps.isEmpty()) return "No short-term rain data"
    val word = if (snow) "Snow" else "Rain"
    val change = rainChange(steps)?.format(clock)
    return if (!steps.first().isWet) if (change == null) "No ${word.lowercase()} expected in the next 2 hours" else "$word likely around $change"
    else if (change == null) "$word for the next 2 hours" else "$word easing around $change"
}

/** Fraction of the moon's face that is lit, 0 (new) to 1 (full). Good to within a few percent. */
fun moonLit(at: LocalDateTime): Double {
    val days = (at.toEpochSecond(ZoneOffset.UTC) - LocalDateTime.of(2000, 1, 6, 18, 14).toEpochSecond(ZoneOffset.UTC)) / 86400.0
    return (1 - cos(2 * PI * days / 29.530588853)) / 2
}

data class NightSky(val title: String, val detail: String, val moonLit: Double)

fun nightSky(f: Forecast): NightSky? {
    val today = f.days.firstOrNull() ?: return null
    val beforeDawn = f.now < today.sunrise
    val start = if (beforeDawn) f.now else maxOf(f.now, today.sunset)
    val end = if (beforeDawn) today.sunrise else f.days.getOrNull(1)?.sunrise ?: return null
    val night = f.hours.filter { it.time.plusHours(1) > start && it.time < end }
    if (night.isEmpty()) return null
    val cloud = night.map { it.cloud }.average().toInt()
    val lit = moonLit(start)
    val moon = when {
        lit > 0.97 -> "Full moon"
        lit < 0.03 -> "New moon"
        else -> "Moon ${(lit * 100).toInt()}% lit"
    }
    val rating = when {
        cloud > 70 -> "poor for stars"
        cloud < 30 && lit < 0.4 -> "good for stars"
        else -> "fair for stars"
    }
    return NightSky("Tonight's sky: $rating", "$moon, $cloud% cloud on average.", lit)
}
