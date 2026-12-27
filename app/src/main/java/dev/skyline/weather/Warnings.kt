package dev.skyline.weather

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Carries UK Met Office and flood-agency warnings, unchanged, with the boundary of each one. */
const val WARNINGS_URL = "https://feeds.meteoalarm.org/api/v1/warnings/feeds-united-kingdom"
const val MET_OFFICE_URL = "https://www.metoffice.gov.uk/weather/warnings-and-advice/uk-warnings"

@Serializable private data class FeedDto(val warnings: List<JsonElement>)
@Serializable private data class EnvelopeDto(val alert: AlertDto)
@Serializable private data class AlertDto(val identifier: String, val status: String, val msgType: String, val references: String? = null, val info: List<InfoDto> = emptyList())
@Serializable private data class InfoDto(
    val language: String? = null, val event: String, val headline: String? = null, val description: String? = null, val instruction: String? = null,
    val onset: String? = null, val effective: String? = null, val expires: String, val severity: String? = null, val senderName: String? = null, val web: String? = null,
    val area: List<AreaDto> = emptyList(), val parameter: List<ParamDto> = emptyList(),
)
@Serializable private data class AreaDto(val areaDesc: String = "", val polygon: List<String> = emptyList())
@Serializable private data class ParamDto(val valueName: String, val value: String)

@Serializable
data class Warning(
    val id: String,
    /** Earlier versions of this warning that it replaces. */
    val replaces: List<String>,
    /** 2 yellow, 3 amber, 4 red. */
    val level: Int,
    val title: String,
    val headline: String,
    val description: String,
    val advice: String,
    val sender: String,
    val link: String?,
    val areas: String,
    val startsMs: Long,
    val endsMs: Long,
    /** Each boundary as lat, lon, lat, lon... Empty when the issuer gave none. */
    val shapes: List<List<Double>>,
)

@Serializable
data class WarningFeed(val fetchedAt: Long, val warnings: List<Warning>, val unreadable: Int = 0)

enum class Cover { HERE, UNKNOWN, ELSEWHERE }

/** One unreadable warning must not hide the rest, so failures are counted and shown. */
fun parseWarnings(text: String, fetchedAt: Long): WarningFeed {
    var bad = 0
    val alerts = json.decodeFromString<FeedDto>(text).warnings.mapNotNull {
        try {
            json.decodeFromJsonElement<EnvelopeDto>(it).alert
        } catch (_: SerializationException) { bad++; null }
    }.filter { it.status == "Actual" }
    // References look like "sender,identifier,sent", separated by spaces.
    fun AlertDto.replaced() = references.orEmpty().split(Regex("\\s+")).mapNotNull { it.split(",").getOrNull(1) }
    val superseded = alerts.flatMap { it.replaced() }.toSet()
    val live = alerts.filter { it.msgType == "Alert" || it.msgType == "Update" }.filter { it.identifier !in superseded }
    val warnings = live.mapNotNull { a ->
        try {
            val i = a.info.firstOrNull { it.language.orEmpty().startsWith("en", true) } ?: a.info.first()
            Warning(
                id = a.identifier, replaces = a.replaced(), level = i.level(), title = i.event,
                headline = i.headline.orEmpty(), description = i.description.orEmpty().trim(), advice = i.instruction.orEmpty().trim(),
                sender = i.senderName ?: "Official source", link = i.web?.takeIf { it.startsWith("https://") },
                areas = i.area.joinToString(" | ") { it.areaDesc },
                startsMs = ms(i.onset ?: i.effective ?: i.expires), endsMs = ms(i.expires),
                shapes = i.area.flatMap { it.polygon }.map(::shape),
            )
        } catch (_: RuntimeException) { bad++; null }
    }.filter { it.level >= 2 }
    return WarningFeed(fetchedAt, warnings, bad)
}

private fun ms(t: String) = OffsetDateTime.parse(t).toInstant().toEpochMilli()

private fun shape(text: String): List<Double> = text.trim().split(Regex("\\s+")).flatMap { p ->
    val (lat, lon) = p.split(",")
    listOf(lat.toDouble(), lon.toDouble())
}.also { require(it.size >= 6) }

private fun InfoDto.level(): Int =
    parameter.firstOrNull { it.valueName == "awareness_level" }?.value?.substringBefore(";")?.trim()?.toIntOrNull()
        ?: when (severity) { "Extreme" -> 4; "Severe" -> 3; else -> 2 }

fun Warning.covers(lat: Double, lon: Double): Cover = when {
    shapes.isEmpty() -> Cover.UNKNOWN
    shapes.any { inside(it, lat, lon) } -> Cover.HERE
    else -> Cover.ELSEWHERE
}

private fun inside(s: List<Double>, lat: Double, lon: Double): Boolean {
    var hit = false
    val n = s.size / 2
    var j = n - 1
    for (i in 0 until n) {
        val aLat = s[2 * i]; val aLon = s[2 * i + 1]; val bLat = s[2 * j]; val bLon = s[2 * j + 1]
        if ((aLat > lat) != (bLat > lat) && lon < (bLon - aLon) * (lat - aLat) / (bLat - aLat) + aLon) hit = !hit
        j = i
    }
    return hit
}

fun WarningFeed.current(nowMs: Long): List<Warning> =
    warnings.filter { it.endsMs > nowMs }.sortedWith(compareByDescending<Warning> { it.level }.thenBy { it.startsMs })

private val london = ZoneId.of("Europe/London")
private val dayAndTime = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.UK)
fun ukTime(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(london).format(dayAndTime)

fun Warning.period(nowMs: Long): String =
    if (startsMs <= nowMs) "In force until ${ukTime(endsMs)}" else "${ukTime(startsMs)} to ${ukTime(endsMs)}"

// ---- Notifications: deciding what is new ----

@Serializable data class Seen(val id: String, val level: Int, val placeId: String, val keepUntil: Long)
data class Notice(val place: Place, val warning: Warning)

/** Alerts once per warning and place, and again only if a later version is more severe. */
fun newNotices(feed: WarningFeed, places: List<Place>, seen: List<Seen>, nowMs: Long): Pair<List<Notice>, List<Seen>> {
    val kept = seen.filter { it.keepUntil > nowMs }.toMutableList()
    val notices = mutableListOf<Notice>()
    for (w in feed.current(nowMs)) for (p in places) {
        val cover = w.covers(p.lat, p.lon)
        // With no boundary we can't tell who is affected, so only amber and red are worth interrupting for.
        if (cover == Cover.ELSEWHERE || cover == Cover.UNKNOWN && w.level < 3) continue
        val before = kept.filter { it.placeId == p.id && (it.id == w.id || it.id in w.replaces) }.maxOfOrNull { it.level }
        if (before == null || w.level > before) notices += Notice(p, w)
        kept.removeAll { it.placeId == p.id && it.id == w.id }
        kept += Seen(w.id, maxOf(w.level, before ?: 0), p.id, w.endsMs + 7 * 86_400_000L)
    }
    return notices to kept
}
