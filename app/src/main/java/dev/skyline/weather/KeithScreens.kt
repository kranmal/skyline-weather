package dev.skyline.weather

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(mood: Mood, onMood: (Mood) -> Unit, onBack: () -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
    BackTitle("How rude is Keith?", onBack)
    Box(Modifier.fillMaxWidth().clip(Card).background(Overcast)) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(34.dp).background(Stone))
        KeithRow(mood.sample, 156.dp, modifier = Modifier.heightIn(min = 224.dp).padding(start = 16.dp, top = 16.dp, bottom = 25.dp, end = 4.dp))
    }
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Mood.entries.forEach { m ->
            val on = m == mood
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) Ink else Mist).border(2.dp, Ink, RoundedCornerShape(10.dp))
                    .selectable(on, role = Role.RadioButton) { onMood(m) }.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                val text = if (on) Color.White else Ink
                Text(m.label, color = text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                Text(m.detail, Modifier.weight(1f), color = text, fontSize = 14.sp, textAlign = TextAlign.End)
            }
        }
    }
    HorizontalDivider(color = Line, thickness = 2.dp)
    Column {
        Text("Always serious", fontWeight = FontWeight.Bold)
        Text("Weather warnings, earthquakes of magnitude 4 and above, and high air pollution never get a joke, whatever you choose here. Notifications are always plain.", color = Muted, fontSize = 15.sp)
    }
}

private fun Stamp.colour() = when (this) {
    Stamp.FROST -> Color(0xFFBFD9EE); Stamp.GUST -> Overcast; Stamp.FOG -> Color(0xFFCBD5D9); Stamp.HEAT -> Color(0xFFF7A98F); Stamp.POUR -> Color(0xFF83B7BC)
    Stamp.QUAKE -> Color(0xFFF2B8A6); Stamp.SNOW -> Color.White; Stamp.STARS -> Color(0xFF9AA1D2); Stamp.THUNDER -> Yellow
}

@Composable
fun LogbookScreen(entries: List<LogEntry>, mood: Mood) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    val got = remember(entries) { Stamp.entries.associateWith { s -> entries.find { it.stamp == s.name } } }
    val count = got.values.count { it != null }
    Column {
        PageTitle("Logbook")
        Text("$count of ${Stamp.entries.size} kinds of weather seen at your places.")
        Text("It fills in when you open the app while the weather is happening.", color = Muted, fontSize = 14.sp)
    }
    var picked by rememberSaveable { mutableStateOf(Stamp.entries.firstOrNull { got[it] != null } ?: Stamp.FROST) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Stamp.entries.chunked(3).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                row.forEach { s ->
                    val entry = got[s]
                    val shape = RoundedCornerShape(10.dp)
                    val edge = when { s == picked -> Modifier.border(4.dp, Red, shape); entry == null -> Modifier.border(2.dp, Color(0xFF6F8791), shape); else -> Modifier }
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(shape).background(if (entry == null) Mist else s.colour()).then(edge)
                            .selectable(s == picked, role = Role.Button) { picked = s }.semantics { stateDescription = if (entry == null) "Not seen yet" else "Seen" }
                            .heightIn(min = 118.dp).padding(horizontal = 6.dp, vertical = 10.dp),
                        Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                    ) {
                        Text(entry?.value ?: "?", color = if (entry == null) Muted else Ink, fontSize = fixed(28.dp), lineHeight = fixed(32.dp), fontWeight = FontWeight.Black, maxLines = 1)
                        Text(s.title, color = if (entry == null) Muted else Ink, fontSize = snug(14.dp, 1.2f), lineHeight = snug(18.dp, 1.2f), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
    got[picked]?.let { Text("${picked.title}: ${it.day()}, ${it.place}", fontWeight = FontWeight.Bold) }
    KeithRow(picked.line(got[picked], mood))
}
