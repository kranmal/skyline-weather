package dev.skyline.weather

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.IOException

enum class Tab(val label: String, val icon: Int, val inMenu: Boolean = true) {
    TODAY("Today", R.drawable.ic_today), RADAR("Radar", R.drawable.ic_radar), AIR("Air", R.drawable.ic_air),
    QUAKES("Quakes", R.drawable.ic_quakes), LOGBOOK("Logbook", R.drawable.ic_logbook),
    // Opened from Today: the menu has room for five.
    WEEK("7 days", R.drawable.ic_today, false), WARNINGS("Alerts", R.drawable.ic_warnings, false),
    PLACES("Places", R.drawable.ic_places, false), SETTINGS("Settings", R.drawable.ic_settings, false),
}
data class UiState(
    val tab: Tab = Tab.TODAY,
    val nowMs: Long = 0,
    val ready: Boolean = false,
    val saved: Saved = Saved(),
    val forecast: Forecast? = null,
    val loading: Boolean = false,
    /** Someone asked for a refresh and it hasn't finished. */
    val refreshing: Boolean = false,
    val problem: String? = null,
    val query: String = "",
    val results: List<Place> = emptyList(),
    val searchNote: String? = null,
    val warnings: WarningFeed? = null,
    val warningsProblem: Boolean = false,
    val radar: Radar? = null,
    val radarProblem: Boolean = false,
    val quakes: QuakeFeed? = null,
    val quakesProblem: Boolean = false,
    val air: CachedAir? = null,
    val airProblem: Boolean = false,
    val logbook: List<LogEntry> = emptyList(),
) {
    val place: Place? get() = saved.places.find { it.id == saved.selectedId }
}

class WeatherViewModel(
    private val source: WeatherSource,
    private val store: Store,
    private val locator: Locator,
    private val warningSource: WarningSource,
    private val radarSource: RadarSource,
    private val quakeSource: QuakeSource,
    private val airSource: AirSource,
    private val schedule: (Boolean) -> Unit,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val namer: PlaceNamer = PlaceNamer { _, _ -> null },
) : ViewModel() {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var warningsJob: Job? = null
    private var radarJob: Job? = null
    private var quakesJob: Job? = null
    private var airJob: Job? = null
    private var refreshJob: Job? = null
    private var nameJob: Job? = null
    private var airTriedKey: String? = null
    private var lastAirTry = 0L
    private var cached: CachedForecast? = null
    private var lastTry = 0L
    private var lastWarningsTry = 0L

    init {
        viewModelScope.launch {
            _state.update { it.copy(saved = store.saved(), warnings = store.warnings(), quakes = store.quakes(), air = store.air(), logbook = store.logbook(), nowMs = clockMs(), ready = true) }
            loadWarnings()
            load(force = false)
        }
    }

    /** Called when the app comes to the front and every minute while it stays there. */
    fun tick() {
        if (!_state.value.ready) return
        val now = clockMs()
        _state.update { it.copy(nowMs = now) }
        if (loadJob?.isActive != true) {
            if (now - lastTry >= RETRY_MS) load(force = false)
            else _state.update { it.copy(forecast = cached?.at(now)) }
        }
        if (now - lastWarningsTry >= RETRY_MS) loadWarnings()
        loadFor(_state.value.tab)
        loadAir()
    }

    fun refresh() {
        val quakes = _state.value.tab == Tab.QUAKES
        load(force = true)
        loadWarnings()
        loadAir(force = true)
        if (quakes) loadQuakes(force = true)
        refreshJob?.cancel()
        _state.update { it.copy(refreshing = true) }
        refreshJob = viewModelScope.launch {
            listOfNotNull(loadJob, warningsJob, airJob, quakesJob.takeIf { quakes }).joinAll()
            _state.update { it.copy(refreshing = false) }
        }
    }

    /** Finds the town for "My location". Without an answer it stays unnamed, and the next load tries again. */
    private fun nameHere() {
        val here = _state.value.saved.places.find { it.id == HERE } ?: return
        if (here.near != null) return
        nameJob?.cancel()
        nameJob = viewModelScope.launch {
            val got = namer.name(here.lat, here.lon) ?: return@launch
            changeSaved { s -> s.copy(places = s.places.map { if (it.id == HERE && it.airKey == here.airKey) it.copy(near = got.town, region = got.country.orEmpty()) else it }) }
        }
    }

    fun show(tab: Tab) {
        _state.update { it.copy(tab = tab) }
        loadFor(tab)
    }

    private fun loadFor(tab: Tab) {
        if (tab == Tab.RADAR) loadRadar()
        if (tab == Tab.RADAR || tab == Tab.QUAKES) loadQuakes()
    }

    /** The three feeds fail alike: keep what was there and say it's out of date. */
    private fun fetch(onFail: (UiState) -> UiState, work: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            _state.update(onFail)
        } catch (_: IllegalArgumentException) {
            _state.update(onFail)
        }
    }

    /** Saving is kept out of the loading job: a Retry tapped while the last result was being written would be ignored. */
    private fun keep(work: suspend () -> Unit) = fetch({ it }, work)

    fun loadWarnings() {
        if (warningsJob?.isActive == true) return
        lastWarningsTry = clockMs()
        warningsJob = fetch({ it.copy(warningsProblem = true) }) {
            val feed = warningSource.warnings(clockMs())
            _state.update { it.copy(warnings = feed, warningsProblem = false, nowMs = clockMs()) }
            keep { store.saveWarnings(feed) }
        }
    }

    fun loadRadar(force: Boolean = false) {
        val have = _state.value.radar
        if (radarJob?.isActive == true || !force && have != null && clockMs() - have.fetchedAt in 0 until RETRY_MS) return
        radarJob = fetch({ it.copy(radarProblem = true) }) {
            val radar = radarSource.radar(clockMs())
            _state.update { it.copy(radar = radar, radarProblem = false) }
        }
    }

    fun loadQuakes(force: Boolean = false) {
        val have = _state.value.quakes
        if (quakesJob?.isActive == true || !force && have != null && clockMs() - have.fetchedAt in 0 until RETRY_MS) return
        quakesJob = fetch({ it.copy(quakesProblem = true) }) {
            val feed = quakeSource.quakes(have, clockMs())
            _state.update { it.copy(quakes = feed, quakesProblem = false, nowMs = clockMs()) }
            keep {
                store.saveQuakes(feed)
                log(listOfNotNull(quakeStamp(_state.value.logbook, _state.value.saved.places, feed.quakes)))
            }
        }
    }

    fun loadAir(force: Boolean = false) {
        val place = _state.value.place ?: return
        val key = place.airKey
        val now = clockMs()
        val changed = key != airTriedKey
        if (!changed && (airJob?.isActive == true || !force && now - lastAirTry in 0 until RETRY_MS)) return
        val have = _state.value.air?.takeIf { it.key == key }
        if (!force && have != null && now - have.fetchedAt in 0 until AIR_FRESH_MS) return
        airJob?.cancel()
        airTriedKey = key
        lastAirTry = now
        if (changed) _state.update { it.copy(airProblem = false) }
        airJob = fetch({ it.copy(airProblem = true) }) {
            val got = CachedAir(key, clockMs(), airSource.air(place))
            _state.update { it.copy(air = got, airProblem = false, nowMs = clockMs()) }
            keep { store.saveAir(got) }
        }
    }

    private suspend fun log(entries: List<LogEntry>) {
        if (entries.isEmpty()) return
        _state.update { it.copy(logbook = it.logbook + entries) }
        try { store.saveLogbook(_state.value.logbook) } catch (_: IOException) { } // it will be seen again
    }

    fun setMood(mood: Mood) {
        viewModelScope.launch { changeSaved { it.copy(mood = mood) } }
    }

    fun setWarningAlerts(on: Boolean) = changeAlerts { it.copy(warningAlerts = on) }
    fun setQuakeAlerts(on: Boolean) = changeAlerts { it.copy(quakeAlerts = on) }
    fun setQuakeLimits(mag: Double, km: Int) = changeAlerts { it.copy(quakeMag = mag, quakeKm = km) }

    private fun changeAlerts(change: (Saved) -> Saved) {
        viewModelScope.launch {
            changeSaved(change)
            // Only after saving: the first background check runs at once and reads these settings.
            schedule(_state.value.saved.let { it.warningAlerts || it.quakeAlerts })
        }
    }

    /** From a notification, possibly before saved places have been read. */
    fun openAlert(placeId: String, tab: Tab) {
        viewModelScope.launch {
            val place = _state.first { it.ready }.saved.places.find { it.id == placeId }
            if (place != null && place.id != _state.value.place?.id) select(place)
            show(tab)
        }
    }
    private fun load(force: Boolean) {
        val place = _state.value.place ?: return
        loadJob?.cancel()
        if (place.id == HERE) nameHere()
        lastTry = clockMs()
        loadAir()
        loadJob = viewModelScope.launch {
            val saved = store.forecast(place.id)
            cached = saved
            _state.update { it.copy(forecast = saved?.at(clockMs()), nowMs = clockMs(), problem = null) }
            if (!force && saved != null && clockMs() - saved.fetchedAt in 0 until FRESH_MS) {
                _state.update { it.copy(loading = false) }
                return@launch
            }
            _state.update { it.copy(loading = true) }
            try {
                val target = if (place.id == HERE) relocate(place) else place
                val got = CachedForecast(clockMs(), source.forecast(target))
                cached = got
                store.saveForecast(place.id, got)
                val shown = got.at(clockMs())
                _state.update { it.copy(forecast = shown, loading = false) }
                if (target.airKey != place.airKey) loadAir() // moved since last time
                if (shown != null) log(newStamps(_state.value.logbook, target, shown))
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                fail("Can't reach the weather service.")
            } catch (e: IllegalArgumentException) {
                fail("The weather service sent something this app can't read.")
            }
        }
    }

    private fun fail(message: String) = _state.update { it.copy(loading = false, problem = message) }

    private suspend fun relocate(old: Place): Place {
        val (lat, lon) = locator.locate() ?: return old
        changeSaved { s -> s.copy(places = s.places.map { if (it.id == HERE) it.movedTo(lat, lon) else it }) }
        nameHere()
        return _state.value.saved.places.find { it.id == HERE } ?: old.movedTo(lat, lon)
    }

    fun useMyLocation() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, searchNote = null) }
            val fix = locator.locate()
            _state.update { it.copy(loading = false) }
            if (fix == null) {
                _state.update { it.copy(searchNote = "Couldn't find your location. Check that location is on, or search for a place.") }
            } else {
                val before = _state.value.saved.places.find { it.id == HERE } ?: Place(HERE, "My location", "", fix.first, fix.second)
                select(before.movedTo(fix.first, fix.second), force = true)
            }
        }
    }

    fun locationDenied() = _state.update { it.copy(searchNote = "Location is off for this app. You can search for a place instead.") }

    fun select(place: Place, force: Boolean = false) {
        searchJob?.cancel()
        loadJob?.cancel() // or a late reply could fill in the previous place's weather
        _state.update { it.copy(tab = Tab.TODAY, forecast = null, problem = null, query = "", results = emptyList(), searchNote = null) }
        viewModelScope.launch {
            changeSaved { s ->
                val places = when {
                    place.id == HERE -> listOf(place) + s.places.filter { it.id != HERE }
                    s.places.any { it.id == place.id } -> s.places
                    else -> s.places + place
                }
                s.copy(places = places, selectedId = place.id)
            }
            load(force)
        }
    }

    fun remove(place: Place) {
        val wasSelected = _state.value.saved.selectedId == place.id
        if (wasSelected) loadJob?.cancel()
        viewModelScope.launch {
            changeSaved { s ->
                val left = s.places.filter { it.id != place.id }
                s.copy(places = left, selectedId = if (wasSelected) left.firstOrNull()?.id else s.selectedId)
            }
            store.deleteForecast(place.id)
            if (_state.value.air?.key == place.airKey) {
                _state.update { it.copy(air = null) }
                store.deleteAir()
            }
            if (wasSelected) {
                _state.update { it.copy(forecast = null, loading = false, problem = null) }
                load(force = false)
            }
        }
    }

    private suspend fun changeSaved(change: (Saved) -> Saved) {
        _state.update { it.copy(saved = change(it.saved)) }
        try { store.save(_state.value.saved) } catch (_: IOException) { fail("Couldn't save your places on this phone.") }
    }

    fun search(query: String) {
        _state.update { it.copy(query = query, searchNote = null) }
        searchJob?.cancel()
        if (query.trim().length < 2) {
            _state.update { it.copy(results = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(350)
            try {
                val hits = source.search(query.trim())
                _state.update { it.copy(results = hits, searchNote = if (hits.isEmpty()) "No places found. Check the spelling." else null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(results = emptyList(), searchNote = "Search isn't working. Check your connection.") }
            }
        }
    }

    companion object {
        private const val FRESH_MS = 15 * 60_000L
        private const val RETRY_MS = 5 * 60_000L
        private const val AIR_FRESH_MS = 60 * 60_000L
        val Factory = viewModelFactory {
            initializer {
                val app: Application = checkNotNull(this[APPLICATION_KEY])
                WeatherViewModel(OpenMeteo(), Store(app.filesDir), PhoneLocator(app), UkWarnings(), RainViewer(), LiveQuakes(), OpenMeteoAir(), { scheduleChecks(app, it) }, namer = PhoneNamer(app))
            }
        }
    }
}
