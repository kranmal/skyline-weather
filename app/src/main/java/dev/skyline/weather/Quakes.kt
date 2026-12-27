package dev.skyline.weather

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

const val DAY_MS = 86_400_000L
const val NEAR_KM = 300
const val WORLD_MAG = 4.5

@Serializable
data class Quake(
    val id: String, val from: String, val place: String, val mag: Double, val depthKm: Double,
    val lat: Double, val lon: Double, val timeMs: Long, val link: String,
)

/** [missing] names agencies that couldn't be reached or read, so the list may be incomplete. */
@Serializable
data class QuakeFeed(val fetchedAt: Long, val quakes: List<Quake>, val missing: List<String> = emptyList())

fun kmBetween(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
    val dLat = Math.toRadians(bLat - aLat)
    val dLon = Math.toRadians(bLon - aLon)
    val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).pow(2)
    return 2 * 6371 * asin(sqrt(h.coerceAtMost(1.0)))
}

fun Quake.kmFrom(p: Place) = kmBetween(lat, lon, p.lat, p.lon)

/** Agencies give the same quake different ids and slightly different positions. */
private fun sameQuake(aMs: Long, aLat: Double, aLon: Double, b: Quake) = abs(aMs - b.timeMs) <= 60_000 && kmBetween(aLat, aLon, b.lat, b.lon) <= 100

private class Agency(val key: String, val name: String, val url: (Long) -> String, val parse: (String) -> List<Quake>)

private fun emsc(nowMs: Long, days: Int, extra: String) =
    "https://www.seismicportal.eu/fdsnws/event/1/query?format=json&limit=500&start=" +
        Instant.ofEpochMilli(nowMs - days * DAY_MS).truncatedTo(ChronoUnit.SECONDS).toString().removeSuffix("Z") + extra

// Order matters: where two agencies report one quake, the first is kept. BGS names UK places best.
private val agencies = listOf(
    Agency("bgs", "BGS", { "https://earthquakes.bgs.ac.uk/feeds/MhSeismology.xml" }, ::parseBgs),
    // A fixed box around the UK and its neighbours, so no saved place is sent.
    Agency("near", "EMSC", { emsc(it, 30, "&minlat=48&maxlat=62&minlon=-14&maxlon=6") }) { parseEmsc(it, "near") },
    Agency("world", "EMSC", { emsc(it, 7, "&minmag=$WORLD_MAG") }) { parseEmsc(it, "world") },
)

fun interface QuakeSource { suspend fun quakes(old: QuakeFeed?, nowMs: Long): QuakeFeed }

class LiveQuakes(private val get: suspend (String) -> String = ::httpGet) : QuakeSource {
    override suspend fun quakes(old: QuakeFeed?, nowMs: Long): QuakeFeed {
        val missing = mutableListOf<String>()
        var reached = 0
        val all = agencies.flatMap { a ->
            try {
                a.parse(get(a.url(nowMs))).also { reached++ }
            } catch (_: IOException) {
                missing += a.name; old?.quakes.orEmpty().filter { it.from == a.key }
            } catch (_: IllegalArgumentException) {
                missing += a.name; old?.quakes.orEmpty().filter { it.from == a.key }
            }
        }
        if (reached == 0) throw IOException("No earthquake agency could be reached")
        val kept = mutableListOf<Quake>()
        for (e in all) if (nowMs - e.timeMs < 30 * DAY_MS && kept.none { sameQuake(it.timeMs, it.lat, it.lon, e) }) kept += e
        return QuakeFeed(nowMs, kept.sortedByDescending { it.timeMs }, missing.distinct())
    }
}

private val bgsItem = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
private val bgsText = Regex("""Origin date/time: (.+?) ; Location: (.*?) ; Lat/long: *(-?[\d.]+), *(-?[\d.]+) ; Depth: *(-?[\d.]+) km ; Magnitude: *(-?[\d.]+)""")
private val bgsLink = Regex("<link>https?://(.*?)</link>")
// Spelled out because "Sep" is "Sept" in some versions of Java and Android.
private val bgsTime: DateTimeFormatter = DateTimeFormatterBuilder()
    .appendPattern("d ")
    .appendText(ChronoField.MONTH_OF_YEAR, listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec").withIndex().associate { (i, m) -> i + 1L to m })
    .appendPattern(" yyyy HH:mm:ss").toFormatter(Locale.ROOT)

fun parseBgs(xml: String): List<Quake> {
    require("<rss" in xml) { "Not a BGS feed" }
    return bgsItem.findAll(xml).map { item ->
        val m = requireNotNull(bgsText.find(item.groupValues[1])) { "Unexpected BGS entry" }
        val (time, place, lat, lon, depth) = m.destructured
        val at = try {
            LocalDateTime.parse(time.substringAfter(", "), bgsTime).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (e: java.time.DateTimeException) { throw IllegalArgumentException(e) }
        val link = "https://" + (bgsLink.find(item.groupValues[1])?.groupValues?.get(1) ?: "earthquakes.bgs.ac.uk/")
        Quake(link, "bgs", tidy(place.replace("&amp;", "&").replace(",", ", ")), m.groupValues[6].toDouble(), depth.toDouble(), lat.toDouble(), lon.toDouble(), at, link)
    }.toList()
}


@Serializable private data class EmscDto(val features: List<JsonElement>)
@Serializable private data class EmscFeature(val properties: EmscQuake)
@Serializable private data class EmscQuake(val unid: String, val time: String, @SerialName("flynn_region") val region: String, val lat: Double, val lon: Double, val depth: Double = 0.0, val evtype: String = "ke", val mag: Double)

fun parseEmsc(text: String, key: String): List<Quake> {
    if (text.isBlank()) return emptyList() // how the service says "none"
    return json.decodeFromString<EmscDto>(text).features.map { json.decodeFromJsonElement<EmscFeature>(it).properties }
        .filter { it.evtype.endsWith("e") } // leaves out explosions, quarry blasts and the like
        .map {
            val at = try { Instant.parse(it.time).toEpochMilli() } catch (e: java.time.DateTimeException) { throw IllegalArgumentException(e) }
            Quake(it.unid, key, tidy(it.region), it.mag, abs(it.depth), it.lat, it.lon, at, "https://www.seismicportal.eu/eventdetails.html?unid=${it.unid}")
        }
}

private val small = setOf("of", "the", "and", "near", "off")

/** Both agencies write names in capitals. */
internal fun tidy(name: String): String = name.trim().lowercase(Locale.UK).split(Regex("\\s+")).mapIndexed { i, w ->
    if (i > 0 && w in small) w else buildString { w.forEachIndexed { j, c -> append(if (j == 0 || w[j - 1] in ".-(/") c.titlecaseChar() else c) } }
}.joinToString(" ")

fun ago(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(0)
    return when {
        min < 60 -> "$min min ago"
        min < 48 * 60 -> "${min / 60} h ago"
        else -> "${min / 1440} days ago"
    }
}

// ---- Notifications ----

@Serializable data class SeenQuake(val timeMs: Long, val lat: Double, val lon: Double)
data class QuakeNotice(val place: Place, val quake: Quake, val km: Int)

/** One alert per quake, for the nearest saved place. Matched by time and position, since agencies' ids differ. */
fun newQuakeNotices(feed: QuakeFeed, saved: Saved, seen: List<SeenQuake>, nowMs: Long): Pair<List<QuakeNotice>, List<SeenQuake>> {
    val fresh = feed.quakes.filter { nowMs - it.timeMs < DAY_MS && it.mag >= saved.quakeMag }
    val notices = fresh.filter { e -> seen.none { sameQuake(it.timeMs, it.lat, it.lon, e) } }.mapNotNull { e ->
        val place = saved.places.minByOrNull { e.kmFrom(it) } ?: return@mapNotNull null
        val km = e.kmFrom(place)
        if (km <= saved.quakeKm) QuakeNotice(place, e, km.toInt()) else null
    }
    return notices to seen.filter { nowMs - it.timeMs < 3 * DAY_MS } + notices.map { SeenQuake(it.quake.timeMs, it.quake.lat, it.quake.lon) }
}
