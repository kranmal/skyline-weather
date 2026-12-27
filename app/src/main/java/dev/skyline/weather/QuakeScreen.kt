package dev.skyline.weather

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

@Composable
fun QuakesScreen(state: UiState, place: Place, alertsAllowed: Boolean, actions: Actions) {
    var world by rememberSaveable { mutableStateOf(false) }
    val feed = state.quakes
    val list = remember(feed, place, world, state.nowMs) {
        feed?.quakes.orEmpty().filter {
            if (world) it.mag >= WORLD_MAG && state.nowMs - it.timeMs < 7 * DAY_MS
            else it.kmFrom(place) <= NEAR_KM && state.nowMs - it.timeMs < 30 * DAY_MS
        }
    }
    val top = list.maxByOrNull { it.mag }
    val links = LocalUriHandler.current
    val stale = feed != null && state.nowMs - feed.fetchedAt > 3_600_000L
    val doubtful = state.quakesProblem || stale || feed?.missing?.isNotEmpty() == true

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp)) {
        item {
            Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column {
                    PageTitle("Earthquakes")
                    if (feed != null) Text("Checked ${ukTime(feed.fetchedAt)}", color = Muted, fontSize = 14.sp)
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!world, { world = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Near me") }
                    SegmentedButton(world, { world = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("World") }
                }
                if (doubtful) Notice(
                    when {
                        feed == null -> "Couldn't check for earthquakes."
                        state.quakesProblem || stale -> "Can't get the latest earthquakes. This list may be out of date."
                        else -> "Couldn't reach ${feed.missing.joinToString(" or ")}, so some earthquakes may be missing."
                    },
                    actions.onQuakesRetry,
                )
                Text(
                    if (world) "Magnitude $WORLD_MAG and above, last 7 days" else "Within $NEAR_KM km of ${place.label}, last 30 days",
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() },
                )
                if (list.isEmpty()) Text(
                    when {
                        feed == null -> if (state.quakesProblem) "" else "Getting recent earthquakes"
                        doubtful -> "None found so far."
                        else -> "None reported."
                    },
                    color = Muted,
                )
                val turn = Instant.ofEpochMilli(state.nowMs).atZone(ZoneId.of("Europe/London")).dayOfYear
                if (top != null) Strongest(top, if (world) null else top.kmFrom(place).roundToInt(), state, turn) { links.openUri(top.link) }
                else if (feed != null && !doubtful) KeithRow(noQuakeLines.say(state.saved.mood, turn))
            }
        }
        items(list.filter { it !== top }, key = { it.from + it.id }) { e -> QuakeRow(e, if (world) null else e.kmFrom(place).roundToInt(), state.nowMs) { links.openUri(e.link) } }
        item { Alerts(state.saved, alertsAllowed, actions) }
        item {
            Column(Modifier.padding(top = 12.dp)) {
                Credit("Contains British Geological Survey materials © UKRI ${Instant.ofEpochMilli(state.nowMs).atZone(ZoneId.of("Europe/London")).year}", "https://earthquakes.bgs.ac.uk/")
                Credit("EMSC-CSEM SeismicPortal (CC BY 4.0)", "https://www.seismicportal.eu/")
            }
        }
    }
}

@Composable
private fun Strongest(e: Quake, km: Int?, state: UiState, turn: Int, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().clip(Card).background(Color(0xFFF2B8A6)).clickable(onClickLabel = "Open the agency's report", onClick = onClick),
) {
    Canvas(Modifier.matchParentSize()) {
        val u = 1.dp.toPx()
        listOf(60f to 10f, 120f to 7f, 190f to 5f, 270f to 3f).forEachIndexed { i, (radius, width) ->
            drawCircle(Red.copy(alpha = listOf(0.8f, 0.45f, 0.25f, 0.15f)[i]), radius * u, Offset(size.width - 78 * u, size.height - 30 * u), style = Stroke(width * u))
        }
    }
    Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 8.dp)) {
        val mag = "%.1f".format(e.mag)
        Text("Strongest", fontWeight = FontWeight.Bold)
        Figure(mag, 104.dp, Modifier.semantics { contentDescription = "Magnitude $mag" })
        Text(e.place, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.ExtraBold)
        Text(e.about(km, state.nowMs), Modifier.padding(bottom = 8.dp), fontSize = 14.sp)
        if (e.mag < SERIOUS_MAG) KeithRow(quakeLines(e.mag).say(state.saved.mood, turn), hat = true)
    }
}

private fun Quake.about(km: Int?, nowMs: Long) = listOfNotNull(km?.let { "$it km away" }, "${depthKm.roundToInt()} km deep", ago(nowMs - timeMs)).joinToString(", ")

@Composable
private fun QuakeRow(e: Quake, km: Int?, nowMs: Long, onClick: () -> Unit) = Column(Modifier.clickable(onClickLabel = "Open the agency's report", onClick = onClick)) {
    HorizontalDivider(color = Line, thickness = 2.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val mag = "%.1f".format(e.mag)
        Text(mag, Modifier.widthIn(min = 52.dp).semantics { contentDescription = "Magnitude $mag" }, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Column(Modifier.weight(1f)) {
            Text(e.place, fontWeight = FontWeight.SemiBold)
            Text(e.about(km, nowMs), color = Muted, fontSize = 14.sp)
        }
    }
}

@Composable
private fun Alerts(saved: Saved, allowed: Boolean, actions: Actions) = Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    AlertSwitch(
        "Notify me about earthquakes", "Tells you after an agency reports one, often many minutes later. This is not an early warning.",
        saved.quakeAlerts, allowed, actions.onQuakeAlerts,
    )
    if (saved.quakeAlerts) {
        Pick("Magnitude at least", listOf(2.0, 3.0, 4.0, 5.0), saved.quakeMag, { "%.0f".format(it) }) { actions.onQuakeLimits(it, saved.quakeKm) }
        Pick("Within this many km of a saved place", listOf(50, 200, 500, 1000), saved.quakeKm, { "$it" }) { actions.onQuakeLimits(saved.quakeMag, it) }
        if (saved.quakeMag < WORLD_MAG) Text("Outside the UK and nearby countries, only magnitude $WORLD_MAG and above is checked.", color = Muted, fontSize = 14.sp)
    }
    Text("If your phone offers Android's own earthquake alerts, keep them on. They can warn you before shaking arrives; this app can't.", color = Muted, fontSize = 14.sp)
}

@Composable
private fun <T> Pick(title: String, options: List<T>, chosen: T, label: (T) -> String, onPick: (T) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, fontWeight = FontWeight.SemiBold)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, o ->
            SegmentedButton(o == chosen, { onPick(o) }, SegmentedButtonDefaults.itemShape(i, options.size), icon = {}) { Text(label(o)) }
        }
    }
}
