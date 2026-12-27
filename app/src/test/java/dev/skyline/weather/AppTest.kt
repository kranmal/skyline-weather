package dev.skyline.weather

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException

internal val London = Place("1", "London", "England, United Kingdom", 51.51, -0.13)
internal val Leeds = Place("2", "Leeds", "England, United Kingdom", 53.80, -1.55)
private val wet = listOf(0.0, 0.0, 0.0, 0.2, 0.6, 1.1, 1.4, 0.9, 0.5) + List(15) { 0.0 }

internal class FakeSource : WeatherSource {
    var down = false
    var calls = 0
    val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
    override suspend fun forecast(place: Place): ForecastDto {
        calls++
        gates[place.id]?.await()
        if (down) throw IOException("offline")
        val s = sample(wet).data
        return if (place.id == "2") s.copy(current = s.current.copy(temp = 3.0)) else s
    }
    override suspend fun search(query: String) = if (down) throw IOException("offline") else listOf(London, Leeds).filter { it.name.startsWith(query, true) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class AppTestBase {
    @get:Rule val rule = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    internal val source = FakeSource()
    protected var now = ms("2026-12-24T14:08")
    protected var fix: Pair<Double, Double>? = null
    protected lateinit var store: Store

    @Before fun setUp() { store = Store(folder.root) }

    protected var feed: () -> WarningFeed = { WarningFeed(now, emptyList()) }
    protected var radar: () -> Radar = { Radar(now, (12 downTo 0).map { RadarFrame(now - it * 600_000L, "https://x/$it") }) }
    protected var quakes: () -> QuakeFeed = { QuakeFeed(now, emptyList()) }
    protected var air: (Place) -> AirDto = { throw IOException("no air") }
    protected var named: suspend (Double, Double) -> Named? = { _, _ -> null }
    protected val scheduled = mutableListOf<Boolean>()
    protected val mappedQuakes = mutableListOf<List<Quake>>()
    protected var allowed = true
    protected val mapped = mutableListOf<RadarFrame?>()

    protected fun launch(): WeatherViewModel {
        val vm = WeatherViewModel(source, store, { fix }, { feed() }, { radar() }, { _, _ -> quakes() }, { air(it) }, { scheduled += it }, { now }, { a, b -> named(a, b) })
        rule.setContent {
            val s = vm.state.collectAsState()
            val actions = Actions(vm::show, vm::refresh, vm::search, { vm.select(it) }, vm::remove, vm::useMyLocation, vm::setWarningAlerts, { vm.loadRadar(true) }, vm::setQuakeAlerts, vm::setQuakeLimits, { vm.loadQuakes(true) }, { vm.loadAir(true) }, vm::setMood)
            AppTheme { AppScreen(s.value, actions, allowed) { _, frame, q, m -> mapped += frame; mappedQuakes += q; Box(m) } }
        }
        return vm
    }
    /** Lets the main thread run while waiting; a plain waitUntil on non-UI state never would. */
    protected fun until(check: () -> Boolean) = rule.waitUntil(5000) { rule.waitForIdle(); check() }
    protected fun see(text: String) = rule.waitUntil(5000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    protected fun shot(name: String) {
        rule.waitForIdle()
        val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    protected fun pick(name: String) {
        rule.onNode(hasSetTextAction()).performTextInput(name)
        see("United Kingdom")
        rule.onNodeWithText("England, United Kingdom").performClick()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest : AppTestBase() {
    @Test fun `first run, search, forecast, week, saved places`() {
        launch()
        see("Where do you want weather for?"); shot("1-first-run")
        pick("Lon")
        see("Rain likely around 14:30"); shot("2-today")
        rule.onNodeWithText("Tonight's sky", substring = true).performScrollTo(); shot("3-today-lower")
        rule.onNodeWithText("See the next 7 days").performScrollTo().performClick()
        see("Sunrise"); shot("4-week")
        rule.onNodeWithText("Today").performClick(); rule.onNodeWithContentDescription("Change place").performClick()
        rule.onNodeWithContentDescription("Remove London").assertExists(); shot("5-places")
    }

    @Test fun `offline shows the saved forecast and says so`() {
        val vm = launch(); see("Where do you"); pick("Lon"); see("13°")
        source.down = true; now += 20 * 60_000
        vm.refresh()
        see("Showing the last forecast"); shot("6-offline")
        rule.onNodeWithText("13°").assertExists()
    }

    @Test @Config(fontScale = 1.6f) fun `large text still fits`() {
        val vm = launch(); see("Where do you"); vm.select(London); see("Rain likely"); shot("7-large-text")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BehaviourTest : AppTestBase() {
    @Test fun `offline with nothing saved offers a retry`() {
        val vm = launch(); see("Where do you")
        source.down = true
        vm.select(London)
        see("Try again")
        source.down = false
        rule.onNodeWithText("Try again").performClick()
        see("Rain likely")
    }

    @Test fun `a slow reply for one place never overwrites another`() {
        val vm = launch(); see("Where do you")
        val gate = CompletableDeferred<Unit>().also { source.gates["1"] = it }
        vm.select(London); until { source.calls == 1 }
        vm.select(Leeds); see("3°")
        gate.complete(Unit); rule.waitForIdle()
        assertEquals("Leeds", vm.state.value.place?.name)
        assertEquals(3.0, vm.state.value.forecast!!.temp, 0.0)
    }

    @Test fun `resume refetches only after 15 minutes`() {
        val vm = launch(); see("Where do you"); vm.select(London); see("Rain likely")
        until { !vm.state.value.loading }
        vm.tick(); rule.waitForIdle(); Thread.sleep(200); rule.waitForIdle()
        assertEquals(1, source.calls)
        now += 16 * 60_000; vm.tick()
        until { source.calls == 2 }
    }

    @Test fun `no location fix explains what to do`() {
        val vm = launch(); see("Where do you")
        rule.onNodeWithText("Use my location").performClick()
        see("Couldn't find your location")
        fix = 51.5 to -0.1
        vm.useMyLocation(); see("My location")
    }

    @Test fun `removing the last place returns to the picker`() {
        val vm = launch(); see("Where do you"); vm.select(London); see("Rain likely")
        vm.remove(London); see("Where do you")
    }
}
