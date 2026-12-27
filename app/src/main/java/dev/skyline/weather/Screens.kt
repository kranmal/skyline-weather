package dev.skyline.weather

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class Actions(
    val onTab: (Tab) -> Unit,
    val onRefresh: () -> Unit,
    val onSearch: (String) -> Unit,
    val onSelect: (Place) -> Unit,
    val onRemove: (Place) -> Unit,
    val onUseLocation: () -> Unit,
    val onAlerts: (Boolean) -> Unit,
    val onRadarRetry: () -> Unit,
    val onQuakeAlerts: (Boolean) -> Unit,
    val onQuakeLimits: (Double, Int) -> Unit,
    val onQuakesRetry: () -> Unit,
    val onAirRetry: () -> Unit,
    val onMood: (Mood) -> Unit,
)

@Composable
fun AppScreen(state: UiState, actions: Actions, alertsAllowed: Boolean, map: @Composable (Place, RadarFrame?, List<Quake>, Modifier) -> Unit) {
    val place = state.place
    // With nowhere saved there is nothing to show but the place picker.
    val shown = if (state.ready && place == null) Tab.PLACES else state.tab
    val home = { actions.onTab(Tab.TODAY) }
    BackHandler(enabled = shown != Tab.TODAY && place != null, home)

    Scaffold(
        containerColor = Mist,
        bottomBar = {
            // Dark behind the phone's own buttons even before there is a menu, so they stay visible.
            if (place == null) Spacer(Modifier.fillMaxWidth().background(Ink).windowInsetsBottomHeight(WindowInsets.navigationBars))
            else NavigationBar(containerColor = Ink) {
                val colours = NavigationBarItemDefaults.colors(
                    selectedIconColor = Yellow, selectedTextColor = Yellow, indicatorColor = Stone,
                    unselectedIconColor = Color(0xFFC4D5DB), unselectedTextColor = Color(0xFFC4D5DB),
                )
                Tab.entries.filter { it.inMenu }.forEach { t ->
                    NavigationBarItem(
                        selected = shown == t || t == Tab.TODAY && !shown.inMenu, onClick = { actions.onTab(t) }, colors = colours,
                        icon = { Icon(painterResource(t.icon), contentDescription = null) },
                        // Five labels can't all grow; beyond this size the last letters would be cut off.
                        label = { Text(t.label, fontSize = snug(12.dp, 1.05f), maxLines = 1, softWrap = false) },
                    )
                }
            }
        },
    ) { inner ->
        val side = LocalLayoutDirection.current
        val f = state.forecast
        // Today and Air colour the area behind the status bar themselves.
        val edge = shown == Tab.AIR || shown == Tab.TODAY && f != null
        Box(Modifier.padding(inner.calculateStartPadding(side), 0.dp, inner.calculateEndPadding(side), inner.calculateBottomPadding()).fillMaxSize().then(if (edge) Modifier else Modifier.statusBarsPadding())) {
            when {
                !state.ready -> Unit
                shown == Tab.PLACES || place == null -> PlacesScreen(state, actions.onSearch, actions.onSelect, actions.onRemove, actions.onUseLocation, home)
                shown == Tab.RADAR -> RadarScreen(state, place, actions.onRadarRetry, map)
                shown == Tab.LOGBOOK -> LogbookScreen(state.logbook, state.saved.mood)
                shown == Tab.SETTINGS -> SettingsScreen(state.saved.mood, actions.onMood, home)
                else -> Pull(state.refreshing, actions.onRefresh, edge) { when {
                shown == Tab.AIR -> AirScreen(state, place, actions.onAirRetry)
                shown == Tab.QUAKES -> QuakesScreen(state, place, alertsAllowed, actions)
                shown == Tab.WARNINGS -> WarningsScreen(state, place, alertsAllowed, actions)
                f == null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    // A missing forecast must not hide a warning, or the way to another place.
                    Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        PageTitle(place.name, Modifier.weight(1f))
                        TextButton(onClick = { actions.onTab(Tab.PLACES) }) { Text("Change place") }
                    }
                    Box(Modifier.padding(horizontal = 20.dp)) { WarningBanner(state, place, actions.onTab, always = false) }
                    Waiting(state, actions.onRefresh)
                }
                shown == Tab.WEEK -> WeekScreen(state, f, home)
                else -> TodayScreen(state, place, f, actions)
                } }
            }
        }
    }
}
/** Pull down to refresh. The refresh button on Today does the same for anyone who can't make the gesture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Pull(refreshing: Boolean, onRefresh: () -> Unit, underStatusBar: Boolean, content: @Composable BoxScope.() -> Unit) {
    val pull = rememberPullToRefreshState()
    PullToRefreshBox(
        refreshing, onRefresh, Modifier.fillMaxSize(), pull,
        indicator = {
            PullToRefreshDefaults.Indicator(pull, refreshing, Modifier.align(Alignment.TopCenter).then(if (underStatusBar) Modifier.statusBarsPadding() else Modifier), containerColor = Color.White, color = Ink)
        },
        content = content,
    )
}

@Composable
private fun Waiting(state: UiState, onRefresh: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(32.dp, 140.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
) {
    if (state.problem == null) {
        CircularProgressIndicator()
        Text("Getting the weather for ${state.place?.label}")
    } else {
        Text(state.problem)
        Button(onClick = onRefresh) { Text("Try again") }
    }
}

@Composable
private fun PlacesScreen(state: UiState, onSearch: (String) -> Unit, onSelect: (Place) -> Unit, onRemove: (Place) -> Unit, onUseLocation: () -> Unit, onBack: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (state.place == null) PageTitle("Where do you want weather for?") else BackTitle("Places", onBack)
                OutlinedTextField(
                    state.query, onSearch, Modifier.fillMaxWidth(), label = { Text("Search for a town or city") },
                    singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
                OutlinedButton(onClick = onUseLocation, enabled = !state.loading, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (state.loading) "Working" else "Use my location")
                }
                state.searchNote?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = FontWeight.SemiBold) }
            }
        }
        if (state.query.isNotBlank()) items(state.results, key = { "r" + it.id }) { PlaceRow(it, false, { onSelect(it) }, null) }
        else items(state.saved.places, key = { it.id }) { p -> PlaceRow(p, p.id == state.saved.selectedId, { onSelect(p) }, { onRemove(p) }) }
    }
}

@Composable
private fun PlaceRow(p: Place, current: Boolean, onClick: () -> Unit, onRemove: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (current) Yellow else Color.White).clickable(onClick = onClick).padding(start = 16.dp).heightIn(min = 64.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
        Text(p.name, fontWeight = FontWeight.SemiBold)
        val where = listOfNotNull(p.near, p.region.ifEmpty { null }).joinToString(", ")
        if (where.isNotEmpty()) Text(where, color = if (current) Ink else Muted, fontSize = 14.sp)
    }
    if (onRemove != null) TextButton(onClick = onRemove, modifier = Modifier.semantics { contentDescription = "Remove ${p.name}" }) { Text("Remove", color = Ink) }
}
