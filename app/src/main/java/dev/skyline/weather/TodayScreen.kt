package dev.skyline.weather

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun TodayScreen(state: UiState, place: Place, f: Forecast, actions: Actions) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    val warned = topWarning(state, place)?.level ?: 0
    Box(Modifier.fillMaxWidth()) {
        Harbour(f.code, f.hours.first().isDay, WindowInsets.statusBars.getTop(LocalDensity.current))
        Column(Modifier.statusBarsPadding()) {
            Header(state, place, f, actions)
            Row(Modifier.padding(start = 16.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Figure("${f.temp.roundToInt()}°", 124.dp)
                Text(describe(f.code, f.hours.first().isDay), Modifier.weight(1f).padding(start = 12.dp, top = 60.dp), color = Ink, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold)
            }
            var turn by rememberSaveable { mutableIntStateOf(0) }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 50.dp).heightIn(min = 156.dp), Arrangement.spacedBy(6.dp), Alignment.Bottom) {
                Box(Modifier.weight(1f)) {
                    if (warned >= 3) Bubble("Keith has gone inside. Read the warning.")
                    else (if (warned > 0) yellowLines else todayLines(f)).say(state.saved.mood, turn + f.now.dayOfYear)?.let { Bubble(it) { turn++ } }
                }
                if (warned >= 3) Spacer(Modifier.width(156.dp)) else Gull(156.dp)
            }
        }
    }
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        state.problem?.let {
            Text("$it Showing the last forecast saved on this phone.", Modifier.fillMaxWidth().clip(Card).background(Yellow).padding(14.dp), color = Ink)
        }
        WarningBanner(state, place, actions.onTab, always = true)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Title(rainHeadline(f.rain, isSnow(f.code) || f.hours.take(2).any { isSnow(it.code) }))
            if (f.rain.any { it.mm > 0 }) RainChart(f.rain)
        }
        Column {
            Title("Next 12 hours")
            Text("Red line is temperature, bars are rain, and the bottom row is gusts in mph.", color = Muted, fontSize = 14.sp)
            HoursChart(f.hours.take(12))
        }
        Facts(f)
        AirLine(state, place) { actions.onTab(Tab.AIR) }
        nightSky(f)?.let { n ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(Ink).padding(9.dp).clip(CircleShape).background(Color(0xFFF7F1D8).copy(alpha = (0.15 + 0.85 * n.moonLit).toFloat())))
                Column { Text(n.title, fontWeight = FontWeight.Bold); Text(n.detail, color = Muted, fontSize = 14.sp) }
            }
        }
        Button(onClick = { actions.onTab(Tab.WEEK) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(10.dp)) { Text("See the next 7 days", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        Credit("Weather data by Open-Meteo.com", "https://open-meteo.com/")
    }
}

@Composable
private fun Header(state: UiState, place: Place, f: Forecast, actions: Actions) = Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
    Column(Modifier.weight(1f).clickable(onClickLabel = "Change place") { actions.onTab(Tab.PLACES) }.semantics(mergeDescendants = true) { role = Role.Button }.heightIn(min = 48.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PageTitle(place.name, Modifier.weight(1f, fill = false))
            Icon(painterResource(R.drawable.ic_places), contentDescription = "Change place", Modifier.padding(start = 6.dp).size(20.dp), tint = Ink)
        }
        place.near?.let { Text(it, color = Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold) }
        val sameDay = f.updated.toLocalDate() == f.now.toLocalDate()
        Text(if (state.loading) "Updating" else "Updated " + f.updated.format(if (sameDay) clock else DateTimeFormatter.ofPattern("d MMM HH:mm")), color = Ink, fontSize = 14.sp)
    }
    IconButton(onClick = actions.onRefresh, enabled = !state.loading) { Icon(painterResource(R.drawable.ic_refresh), contentDescription = "Refresh", tint = Ink) }
    IconButton(onClick = { actions.onTab(Tab.SETTINGS) }) { Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings", tint = Ink) }
}

@Composable
private fun RainChart(steps: List<RainStep>) {
    val top = maxOf(steps.maxOf { it.mm }, 1.0)
    val spoken = steps.filter { it.mm > 0 }.joinToString { "%s, %.1f millimetres".format(it.start.format(clock), it.mm) }
    Column(Modifier.clearAndSetSemantics { contentDescription = "Rain by quarter-hour: $spoken" }) {
        Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.spacedBy(4.dp), Alignment.Bottom) {
            steps.forEach {
                Box(Modifier.weight(1f).fillMaxHeight((it.mm / top).toFloat().coerceIn(0.02f, 1f)).background(if (it.mm > 0) Sea else Line, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
            }
        }
        HorizontalDivider(color = Ink, thickness = 2.dp)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
            Text("Now", color = Muted, fontSize = 13.sp)
            Text(steps.last().start.plusMinutes(15).format(clock), color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun HoursChart(hours: List<Hour>) {
    val measure = rememberTextMeasurer()
    val bold = TextStyle(color = Ink, fontSize = fixed(15.dp), fontWeight = FontWeight.Bold)
    val small = TextStyle(color = Muted, fontSize = fixed(13.dp))
    val spoken = hours.filterIndexed { i, _ -> i % 2 == 0 }.joinToString("; ") { "%s, %s, %d degrees, rain %.1f millimetres, gusts %d".format(it.time.format(clock), describe(it.code, it.isDay), it.temp.roundToInt(), it.rainMm, it.gust.roundToInt()) }
    Canvas(Modifier.fillMaxWidth().height(190.dp).clearAndSetSemantics { contentDescription = "Next 12 hours: $spoken" }) {
        val u = 1.dp.toPx()
        fun x(i: Int) = 16 * u + i * (size.width - 32 * u) / 11
        val hi = hours.maxOf { it.temp }
        val span = (hi - hours.minOf { it.temp }).coerceAtLeast(4.0)
        fun y(t: Double) = (34 + (hi - t) / span * 40).toFloat() * u
        val base = 142 * u
        val most = hours.maxOf { it.rainMm }.coerceAtLeast(2.0)
        hours.forEachIndexed { i, h -> val b = (h.rainMm / most * 58).toFloat() * u; if (b > 0) drawRect(Sea, Offset(x(i) - 10 * u, base - b), Size(20 * u, b)) }
        drawLine(Ink, Offset(0f, base), Offset(size.width, base), 2 * u)
        drawPath(Path().apply { hours.forEachIndexed { i, h -> if (i == 0) moveTo(x(0), y(h.temp)) else lineTo(x(i), y(h.temp)) } }, Red, style = Stroke(4 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        fun label(t: String, style: TextStyle, i: Int, top: Float) { val m = measure.measure(t, style); drawText(m, topLeft = Offset(x(i) - m.size.width / 2, top)) }
        hours.forEachIndexed { i, h -> if (i % 2 == 0) {
            // Clear of the line on both sides, so a sharp fall or rise doesn't run through the number.
            val reach = 13 * u / (x(1) - x(0))
            val highest = listOfNotNull(hours.getOrNull(i - 1), hours.getOrNull(i + 1)).minOfOrNull { y(h.temp) + (y(it.temp) - y(h.temp)) * reach } ?: y(h.temp)
            label("${h.temp.roundToInt()}°", bold, i, minOf(y(h.temp), highest) - 27 * u)
            label(h.time.format(DateTimeFormatter.ofPattern("HH")), small, i, 146 * u)
            label("${h.gust.roundToInt()}", bold, i, 167 * u)
        } }
    }
}

@Composable
private fun Facts(f: Forecast) {
    val today = f.days.firstOrNull()?.takeIf { it.date == f.now.toLocalDate() }
    val from = f.windFrom?.split("-")?.joinToString("") { it.take(1).uppercase() }
    val all = listOfNotNull(
        f.feels?.let { "Feels like" to "${it.roundToInt()}°" },
        "Gusts" to listOfNotNull("${f.gust.roundToInt()} mph", from).joinToString(" "),
        today?.let { "Rain today" to "%.1f mm".format(it.rainMm) },
        f.humidity?.let { "Humidity" to "${it.roundToInt()}%" },
        f.pressure?.let { "Pressure" to "${it.roundToInt()} hPa" },
        "Cloud" to "${f.hours.first().cloud}%",
        today?.let { "Sunrise" to it.sunrise.format(clock) }, today?.let { "Sunset" to it.sunset.format(clock) },
    )
    val columns = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
    Column {
        all.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                row.forEach { (name, value) ->
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        HorizontalDivider(color = Line, thickness = 2.dp)
                        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(name, color = Muted, fontSize = 14.sp)
                            Text(value, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (row.size < columns) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun WeekScreen(state: UiState, f: Forecast, onBack: () -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
    BackTitle("Next 7 days", onBack)
    if (f.days.isEmpty()) return@Column Text("No daily forecast saved. Refresh when you're online.")
    var picked by rememberSaveable { mutableIntStateOf(0) }
    val d = f.days[picked.coerceIn(f.days.indices)]
    val low = f.days.minOf { it.low }
    val high = f.days.maxOf { it.high }
    val step = 160 / (high - low).coerceAtLeast(6.0)
    fun name(day: Day) = if (day.date == f.now.toLocalDate()) "Today" else day.date.dayOfWeek.getDisplayName(DayStyle.FULL, Locale.UK)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        f.days.forEachIndexed { i, day ->
            val on = day === d
            val text = if (on) Color.White else Ink
            // Fixed sizes, because seven columns can't grow; the chosen day is written out in full below at the reader's own size.
            Column(
                Modifier.weight(1f).height(316.dp).clip(Card).background(if (on) Ink else Color.White).clickable { picked = i }.padding(vertical = 10.dp)
                    .clearAndSetSemantics {
                        role = Role.Button; selected = on
                        contentDescription = "${name(day)}, ${describe(day.code)}, high ${day.high.roundToInt()}, low ${day.low.roundToInt()}, rain %.1f millimetres".format(day.rainMm)
                        onClick { picked = i; true }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(day.date.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.UK).take(3), color = text, fontSize = fixed(15.dp), lineHeight = fixed(20.dp), fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(((high - day.high) * step).dp))
                Text("${day.high.roundToInt()}°", color = text, fontSize = fixed(18.dp), lineHeight = fixed(23.dp), fontWeight = FontWeight.ExtraBold)
                Box(Modifier.width(14.dp).height(((day.high - day.low) * step).coerceAtLeast(6.0).dp).background(Color(0xFFE5523E), CircleShape))
                Text("${day.low.roundToInt()}°", color = text, fontSize = fixed(16.dp), lineHeight = fixed(21.dp))
                Spacer(Modifier.weight(1f))
                Text("%.0f".format(day.rainMm), color = text, fontSize = fixed(15.dp), lineHeight = fixed(20.dp), fontWeight = FontWeight.Bold)
                Text("mm", color = text, fontSize = fixed(13.dp), lineHeight = fixed(18.dp))
            }
        }
    }
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PageTitle("${name(d)}: ${describe(d.code).lowercase()}")
        Text("High ${d.high.roundToInt()}°, low ${d.low.roundToInt()}°, rain %.1f mm.".format(d.rainMm), color = Muted)
        Text("Sunrise ${d.sunrise.format(clock)}, sunset ${d.sunset.format(clock)}.", color = Muted)
    }
    KeithRow(if (state.place?.let { topWarning(state, it) } == null) dayLines(d).say(state.saved.mood, 0) else null)
}
