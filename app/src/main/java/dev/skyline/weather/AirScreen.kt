package dev.skyline.weather

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private const val OLD_AIR_MS = 6 * 3_600_000L
const val AIR_ADVICE_URL = "https://www.gov.uk/government/publications/health-effects-of-air-pollution"

// The official scale's own green, yellow, red and purple, darkened where white text sits on them.
private fun Band.colour() = when (this) { Band.LOW -> Color(0xFF2B7D4B); Band.MODERATE -> Yellow; Band.HIGH -> Color(0xFFC22F1D); Band.VERY_HIGH -> Color(0xFF6F3796) }
private fun Band.text() = if (this == Band.MODERATE) Ink else Color.White
internal fun Band.wash() = when (this) { Band.LOW -> Color(0xFFBFE0C6); Band.MODERATE -> Color(0xFFFBE3A0); Band.HIGH -> Color(0xFFF2B8A6); Band.VERY_HIGH -> Color(0xFFD9C3E8) }

@Composable
private fun airNow(state: UiState, place: Place): Air? = remember(state.air, state.nowMs, place) { state.air?.takeIf { it.key == place.airKey }?.at(state.nowMs) }

@Composable
fun AirLine(state: UiState, place: Place, onOpen: () -> Unit) {
    val air = airNow(state, place)
    if (air == null && !state.airProblem) return
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 56.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (air == null) return@Row Text("Couldn't check the air quality", fontWeight = FontWeight.Bold)
        val now = band(air.index)
        Box(Modifier.size(52.dp).background(now.colour(), CircleShape), Alignment.Center) { Text("${air.index}", color = now.text(), fontSize = fixed(26.dp), fontWeight = FontWeight.Black) }
        Column {
            Text("Air pollution is ${now.label}", fontWeight = FontWeight.Bold)
            val worse = air.hours.firstOrNull { band(it.index) > now }
            Text(if (worse != null) "${band(worse.index).label.replaceFirstChar { it.uppercase() }} from about ${worse.time.format(clock)}" else "Level ${air.index} out of 10", color = Muted, fontSize = 14.sp)
        }
    }
}

@Composable
fun AirScreen(state: UiState, place: Place, onRetry: () -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    val air = airNow(state, place)
    if (air == null) {
        Column(Modifier.statusBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PageTitle("Air in ${place.label}")
            if (state.airProblem) Notice("Couldn't check the air quality.", onRetry)
            else if (state.air?.key == place.airKey) Notice("There's no complete air quality reading here right now.", onRetry)
            else Text("Getting the air quality", color = Muted)
        }
        return@Column
    }
    val now = band(air.index)
    Box(Modifier.fillMaxWidth().background(now.wash())) {
        Column(Modifier.statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 16.dp)) {
            PageTitle("Air in ${place.label}")
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Figure("${air.index}", 118.dp)
                Column(Modifier.padding(start = 14.dp, bottom = 16.dp)) {
                    Text(now.label.replaceFirstChar { it.uppercase() }, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    Text("out of 10", fontSize = 14.sp)
                }
            }
            if (air.index < SERIOUS_AIR) KeithRow(airLines(air.index).say(state.saved.mood, air.now.dayOfYear), 116.dp) else Spacer(Modifier.height(16.dp))
        }
    }
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (state.airProblem || state.nowMs - state.air!!.fetchedAt > OLD_AIR_MS) Notice("Can't get the latest air quality. This may be out of date.", onRetry)
        if (air.index > 3) Text("Air pollution is ${now.label}, mostly from ${air.readings.maxBy { it.level * 1000 + it.value / it.pollutant.lowTop }.pollutant.label.lowercase().replace("pm", "PM")}. Check the official health advice, linked below, especially if you have a heart or lung condition.", fontWeight = FontWeight.SemiBold)
        Column {
            Title("Next 24 hours")
            HoursBars(air.hours)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Title("Cleanest time to go out")
            val best = air.cleanest
            Text(
                if (best == null) "Much the same all day."
                else best.format(clock) + " to " + best.plusHours(2).format(clock) + if (best.toLocalDate() == air.now.toLocalDate()) " today" else " tomorrow",
                fontSize = 18.sp, fontWeight = FontWeight.Bold,
            )
            Text("Between 07:00 and 21:00, going by the forecast for each hour.", color = Muted, fontSize = 14.sp)
        }
        Column {
            Title("What's in it", Modifier.padding(bottom = 8.dp))
            air.readings.forEach { r ->
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    HorizontalDivider(color = Line, thickness = 2.dp)
                    Row(Modifier.fillMaxWidth().padding(top = 9.dp), Arrangement.SpaceBetween) {
                        Text(r.pollutant.label, Modifier.weight(1f)); Text("${r.value.roundToInt()} µg/m³", fontWeight = FontWeight.Bold)
                    }
                    Box(Modifier.padding(top = 6.dp, bottom = 9.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(Track)) {
                        Box(Modifier.fillMaxWidth((r.value / r.pollutant.lowTop).toFloat().coerceIn(0.01f, 1f)).fillMaxHeight().background(band(r.level).colour(), CircleShape))
                    }
                }
            }
            Text("A full bar is the top of the \"low\" band. Particles are 24-hour averages and ozone is an 8-hour average, as in the UK's official index.", color = Muted, fontSize = 14.sp)
        }
        Text("Modelled for your area, not measured on your street.", color = Muted, fontSize = 14.sp)
        Column {
            Credit("Official health advice on GOV.UK", AIR_ADVICE_URL)
            Credit("Air quality by Open-Meteo.com, using CAMS ENSEMBLE data", "https://open-meteo.com/en/docs/air-quality-api")
        }
    }
}

@Composable
private fun HoursBars(hours: List<AirHour>) {
    val bars = hours.chunked(2).map { pair -> pair.first().time to pair.maxOf { it.index } }
    val top = maxOf(4, bars.maxOf { it.second })
    val spoken = bars.joinToString { (t, n) -> "${t.format(clock)}, level $n" }
    Column(Modifier.clearAndSetSemantics { contentDescription = "Air quality index: $spoken" }) {
        Row(Modifier.fillMaxWidth().height(104.dp).padding(top = 8.dp), Arrangement.spacedBy(4.dp), Alignment.Bottom) {
            bars.forEach { (_, n) ->
                Text(
                    "$n", Modifier.weight(1f).fillMaxHeight(n.toFloat() / top).background(band(n).colour(), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).padding(top = 2.dp),
                    color = band(n).text(), fontSize = fixed(14.dp), lineHeight = fixed(18.dp), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                )
            }
        }
        HorizontalDivider(color = Ink, thickness = 2.dp)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            bars.chunked(3).forEach { Text(it.first().first.format(clock), Modifier.weight(it.size.toFloat()), color = Muted, fontSize = fixed(13.dp), maxLines = 1) }
        }
    }
}
