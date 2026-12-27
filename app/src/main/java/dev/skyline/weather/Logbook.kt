package dev.skyline.weather

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** [stamp] is a [Stamp] name, kept as text so an entry from another version can't damage the file. */
@Serializable
data class LogEntry(val stamp: String, val date: String, val place: String, val value: String)

enum class Stamp(val title: String, val how: String, private val quip: String) {
    FROST("Freezing", "0° or colder", "Your windscreen looked better."),
    GUST("50 mph gust", "Gusts of 50 mph or more", "I went backwards for a mile."),
    FOG("Thick fog", "Fog at one of your places", "Best you've ever looked."),
    HEAT("Heatwave", "30° or hotter", "I had four ice creams. None were mine."),
    POUR("Downpour", "Heavy rain", "You looked like a dropped flannel."),
    QUAKE("Quake nearby", "Magnitude 3 or more within 100 km", "Wasn't me."),
    SNOW("Snow", "Snow falling", "I blended in. You didn't."),
    STARS("Starry night", "Clear, with hardly any moon", "Very nice. No chips, though."),
    THUNDER("Thunder", "A thunderstorm", "I hid. I'm not ashamed.");

    /** Earthquakes here may be large, so that one is never a joke. */
    fun line(entry: LogEntry?, mood: Mood): String = when {
        entry == null -> "Not seen yet. $how."
        mood == Mood.DRY || mood == Mood.RUDE -> if (this == QUAKE) "Magnitude ${entry.value}." else quip
        else -> "$how."
    }
}

private fun seenIn(f: Forecast): Map<Stamp, String> = buildMap {
    // Only a fresh reading counts; an old forecast is not weather anyone sat through.
    if (f.feels == null) return@buildMap
    val hour = f.hours.first()
    if (f.temp <= 0) put(Stamp.FROST, "${f.temp.roundToInt()}°")
    if (f.gust >= 50) put(Stamp.GUST, "${f.gust.roundToInt()}")
    if (f.code == 45 || f.code == 48) put(Stamp.FOG, "0 m")
    if (f.temp >= 30) put(Stamp.HEAT, "${f.temp.roundToInt()}°")
    if (f.code == 65 || f.code == 82) put(Stamp.POUR, "Wet")
    if (isSnow(f.code)) put(Stamp.SNOW, "Brr")
    if (!hour.isDay && hour.cloud <= 10 && f.code <= 1 && moonLit(f.now) < 0.1) put(Stamp.STARS, "${hour.cloud}%")
    if (f.code >= 95) put(Stamp.THUNDER, "Boom")
}

fun newStamps(have: List<LogEntry>, place: Place, f: Forecast): List<LogEntry> =
    seenIn(f).filter { (s, _) -> have.none { it.stamp == s.name } }.map { (s, v) -> LogEntry(s.name, f.now.toLocalDate().toString(), place.label, v) }

fun quakeStamp(have: List<LogEntry>, places: List<Place>, quakes: List<Quake>): LogEntry? {
    if (have.any { it.stamp == Stamp.QUAKE.name }) return null
    return quakes.filter { it.mag >= 3 }.firstNotNullOfOrNull { q ->
        places.firstOrNull { q.kmFrom(it) <= 100 }?.let {
            LogEntry(Stamp.QUAKE.name, Instant.ofEpochMilli(q.timeMs).atZone(ZoneId.of("Europe/London")).toLocalDate().toString(), it.label, "%.1f".format(q.mag))
        }
    }
}

private val longDate = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)
fun LogEntry.day(): String = LocalDate.parse(date).format(longDate)
