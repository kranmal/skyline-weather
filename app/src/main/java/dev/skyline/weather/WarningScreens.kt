package dev.skyline.weather

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

internal fun levelColour(level: Int) = when { level >= 4 -> Color(0xFFFF8A7A); level == 3 -> Color(0xFFFF9F43); else -> Yellow }
private fun levelName(level: Int) = when { level >= 4 -> "Red"; level == 3 -> "Amber"; else -> "Yellow" }

internal const val STALE_MS = 60 * 60_000L

@Composable
private fun sorted(state: UiState, place: Place): Map<Cover, List<Warning>> = remember(state.warnings, state.nowMs, place) {
    state.warnings?.current(state.nowMs).orEmpty().groupBy { it.covers(place.lat, place.lon) }
}

/** Warnings worth showing for [place], worst first. The feed covers the UK only, so one without an area can't mean a place abroad. */
fun bannerWarnings(feed: WarningFeed?, place: Place, nowMs: Long): List<Warning> = if (abroad(place)) emptyList() else feed?.current(nowMs).orEmpty().filter {
    val cover = it.covers(place.lat, place.lon)
    cover == Cover.HERE || cover == Cover.UNKNOWN && it.level >= 3
}

@Composable
private fun bannerList(state: UiState, place: Place): List<Warning> = remember(state.warnings, state.nowMs, place) { bannerWarnings(state.warnings, place, state.nowMs) }

@Composable
fun topWarning(state: UiState, place: Place): Warning? = bannerList(state, place).maxByOrNull { it.level }

internal fun abroad(place: Place) = place.region.isNotEmpty() && !place.region.endsWith("United Kingdom")

/** "No warnings" is only ever said on the strength of a recent, complete check. */
@Composable
private fun warningTitle(state: UiState, place: Place): String {
    val found = sorted(state, place)
    val here = found[Cover.HERE].orEmpty()
    val feed = state.warnings
    return when {
        abroad(place) -> "Warnings cover the UK only"
        feed == null -> if (state.warningsProblem) "Couldn't check for warnings" else "Checking for warnings"
        here.isNotEmpty() -> "${here.size} ${if (here.size == 1) "warning" else "warnings"} for ${place.label}"
        state.nowMs - feed.fetchedAt > STALE_MS || feed.unreadable > 0 || found[Cover.UNKNOWN].orEmpty().isNotEmpty() -> "No warnings found for ${place.label}, but the check is incomplete"
        else -> "No warnings for ${place.label}"
    }
}

/** With [always], says so when there are none, which is also the way in to the warnings screen. */
@Composable
fun WarningBanner(state: UiState, place: Place, onTab: (Tab) -> Unit, always: Boolean) {
    val list = bannerList(state, place)
    val top = list.maxByOrNull { it.level }
    if (top == null) {
        if (always) Row(
            Modifier.fillMaxWidth().clip(Card).background(Color.White).clickable(role = Role.Button) { onTab(Tab.WARNINGS) }.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_warnings), contentDescription = null, tint = Ink)
            Text(warningTitle(state, place), fontWeight = FontWeight.SemiBold)
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(levelColour(top.level)).clickable(role = Role.Button) { onTab(Tab.WARNINGS) }.padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_warnings), contentDescription = null, tint = Ink)
        Column {
            Text(top.title, color = Ink, fontWeight = FontWeight.Bold)
            Text(top.period(state.nowMs) + if (list.size > 1) ". ${list.size - 1} more" else "", color = Ink, fontSize = 14.sp)
        }
    }
}

@Composable
fun WarningsScreen(state: UiState, place: Place, alertsAllowed: Boolean, actions: Actions) {
    val found = sorted(state, place)
    val here = found[Cover.HERE].orEmpty()
    val unknown = found[Cover.UNKNOWN].orEmpty()
    val elsewhere = found[Cover.ELSEWHERE].orEmpty()
    val feed = state.warnings
    val abroad = abroad(place)
    val stale = feed != null && state.nowMs - feed.fetchedAt > STALE_MS

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Column {
            BackTitle(warningTitle(state, place)) { actions.onTab(Tab.TODAY) }
            if (feed != null) Text("Checked ${ukTime(feed.fetchedAt)}", color = Muted, fontSize = 14.sp)
        }
        if (state.warningsProblem || stale) Notice(if (feed == null) "Check your connection, or see the Met Office website." else "Can't get the latest warnings. This list may be out of date.") { actions.onRefresh() }
        if (feed != null && feed.unreadable > 0) Text("${feed.unreadable} of today's warnings couldn't be read. See the Met Office website for the full list.", fontWeight = FontWeight.SemiBold)

        if (!abroad) here.forEach { key(it.id) { WarningCard(it, state.nowMs) } }
        if (unknown.isNotEmpty()) {
            Text("May affect you", fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            Text("These came without an exact area. Check the places listed.", color = Muted, fontSize = 14.sp)
            unknown.forEach { key(it.id) { WarningCard(it, state.nowMs) } }
        }

        AlertSwitch(
            "Notify me about warnings", "For all your saved places. Checked about every 15 minutes, sometimes less often to save battery.",
            state.saved.warningAlerts, alertsAllowed, actions.onAlerts,
        )
        if (elsewhere.isNotEmpty()) {
            Text("Elsewhere in the UK", fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            elsewhere.take(12).forEach {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.padding(top = 5.dp).size(12.dp).background(levelColour(it.level), RoundedCornerShape(3.dp)).semantics { stateDescription = levelName(it.level) })
                    Column {
                        Text(it.title)
                        if (it.areas !in it.title) Text(it.areas, color = Muted, fontSize = 14.sp)
                    }
                }
            }
            if (elsewhere.size > 12) Text("And ${elsewhere.size - 12} more.", color = Muted)
        }
        if (here.isNotEmpty() && state.saved.mood != Mood.SILENT) Text("Keith has gone inside. He doesn't joke about warnings.", color = Muted)
        Column {
            Credit("See all warnings on the Met Office website", MET_OFFICE_URL)
            Credit("Warnings from EUMETNET MeteoAlarm (CC BY 4.0)", "https://meteoalarm.org/")
        }
    }
}

@Composable
fun AlertSwitch(title: String, detail: String, wanted: Boolean, allowed: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White).toggleable(wanted && allowed, role = Role.Switch, onValueChange = onChange).padding(16.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(if (wanted && !allowed) "Blocked in your phone's settings. Turn on to fix." else detail, color = Muted, fontSize = 14.sp)
    }
    Switch(wanted && allowed, onCheckedChange = null)
}

@Composable
fun Notice(text: String, onRetry: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Yellow).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f).padding(vertical = 14.dp), color = Ink)
    TextButton(onClick = onRetry) { Text("Retry", color = Ink, fontWeight = FontWeight.Bold) }
}

@Composable
private fun WarningCard(w: Warning, nowMs: Long) {
    var open by rememberSaveable { mutableStateOf(false) }
    val links = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White)) {
        Column(Modifier.fillMaxWidth().background(levelColour(w.level)).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(w.title, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading(); stateDescription = levelName(w.level) })
            Text(w.period(nowMs), color = Ink, fontSize = 14.sp)
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (w.headline.isNotEmpty()) Text(w.headline, fontWeight = FontWeight.SemiBold)
            if (open) {
                if (w.description.isNotEmpty()) Text(w.description)
                if (w.advice.isNotEmpty()) {
                    Text("What to do", fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    Text(w.advice)
                }
                Text(w.areas, color = Muted, fontSize = 14.sp)
            }
            OutlinedButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (open) "Show less" else "Details and what to do", color = Ink) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(w.sender, Modifier.weight(1f), color = Muted, fontSize = 14.sp)
                w.link?.let { TextButton(onClick = { links.openUri(it) }) { Text("Original") } }
            }
        }
    }
}

@Composable
fun RadarScreen(state: UiState, place: Place, onRetry: () -> Unit, map: @Composable (Place, RadarFrame?, List<Quake>, Modifier) -> Unit) {
    val frames = state.radar?.frames.orEmpty()
    // Null means "the latest", so new frames keep appearing until an earlier time is picked.
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    val index = frames.indexOfFirst { it.timeMs == picked }.takeIf { it >= 0 } ?: frames.lastIndex
    val frame = frames.getOrNull(index)
    var rain by rememberSaveable { mutableStateOf(true) }
    var quakes by rememberSaveable { mutableStateOf(true) }
    val recent = remember(state.quakes, state.nowMs, quakes) { if (quakes) state.quakes?.quakes.orEmpty().filter { state.nowMs - it.timeMs < 7 * DAY_MS } else emptyList() }
    Column {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(place.id, place.lat, place.lon) { map(place, frame.takeIf { rain }, recent, Modifier.fillMaxSize()) }
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val colours = FilterChipDefaults.filterChipColors(containerColor = Color.White, labelColor = Ink, selectedContainerColor = Ink, selectedLabelColor = Color.White)
                FilterChip(rain, { rain = !rain }, { Text("Rain") }, colors = colours)
                FilterChip(quakes, { quakes = !quakes }, { Text("Earthquakes") }, colors = colours)
            }
        }
        Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 12.dp)) {
            if (topWarning(state, place) == null) radarLines.say(state.saved.mood, Instant.ofEpochMilli(state.nowMs).atZone(ZoneId.systemDefault()).dayOfYear)?.let { Text("\"$it\"", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold) }
            if (frame == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (state.radarProblem || state.radar != null) "Can't get the rain radar." else "Getting the rain radar", Modifier.weight(1f))
                    if (state.radarProblem || state.radar != null) TextButton(onClick = onRetry) { Text("Try again") }
                }
            } else {
                val minutes = ((state.nowMs - frame.timeMs) / 60_000).coerceAtLeast(0)
                val time = Instant.ofEpochMilli(frame.timeMs).atZone(ZoneId.systemDefault()).format(clock)
                Text("Rain at $time, " + if (minutes < 60) "$minutes min ago" else "${minutes / 60} h ${minutes % 60} min ago", fontWeight = FontWeight.SemiBold)
                if (state.radarProblem) Text("Can't get newer pictures.", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                if (frames.size > 1) Slider(
                    value = index.toFloat(),
                    onValueChange = { v -> val i = v.roundToInt().coerceIn(frames.indices); picked = if (i == frames.lastIndex) null else frames[i].timeMs },
                    valueRange = 0f..frames.lastIndex.toFloat(), steps = (frames.size - 2).coerceAtLeast(0),
                    modifier = Modifier.semantics { stateDescription = time },
                )
                Text("Blue is lighter rain, yellow to red is heavier. This shows past rain, not a forecast. Red circles are earthquakes from the last 7 days.", color = Muted, fontSize = 13.sp)
            }
            Credit("Radar by RainViewer", "https://www.rainviewer.com/")
        }
    }
}
