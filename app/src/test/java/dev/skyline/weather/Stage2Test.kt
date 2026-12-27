package dev.skyline.weather

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Stage2ScreensTest : AppTestBase() {
    private fun start(place: Place = London): WeatherViewModel {
        val vm = launch(); see("Where do you"); vm.select(place); see("Next 12 hours"); return vm
    }

    @Test fun `warning shows on Today and opens in full`() {
        feed = { feedOf(alert("a", 3, title = "Amber wind warning"), alert("b", polygon = "56,-5 57,-5 57,-3 56,-3 56,-5", title = "Yellow snow warning")) }
        start()
        see("Amber wind warning"); shot("8-today-warning")
        rule.onNodeWithText("Amber wind warning").performClick()
        see("1 warning for London")
        rule.onNodeWithText("Elsewhere in the UK").assertExists(); shot("9-warnings")
        rule.onNodeWithText("Details and what to do").performClick()
        see("Tie down loose items"); shot("10-warning-open")
    }

    @Test fun `no warnings is said only after a good check`() {
        feed = { throw IOException("offline") }
        val vm = start(); vm.show(Tab.WARNINGS)
        see("Couldn't check for warnings"); shot("11-warnings-failed")
        rule.onAllNodesWithText("No warnings", substring = true).assertCountEquals(0)
        feed = { WarningFeed(now, emptyList()) }
        rule.onNodeWithText("Retry").performClick()
        see("No warnings for London")
        feed = { throw IOException("offline") }; now += 2 * 3_600_000L; vm.tick()
        see("but the check is incomplete"); see("may be out of date")
    }

    @Test fun `warning still shows when the forecast is down`() {
        feed = { feedOf(alert("a")) }
        val vm = launch(); see("Where do you"); source.down = true; vm.select(London)
        see("Try again"); see("Yellow wind warning")
    }

    @Test fun `places abroad are not told there are no warnings`() {
        val vm = start(Place("9", "Paris", "Ile-de-France, France", 48.85, 2.35)); vm.show(Tab.WARNINGS)
        see("Warnings cover the UK only")
    }

    @Test fun `alerts switch is saved and shows when the phone blocks it`() {
        allowed = false
        val vm = start(); vm.show(Tab.WARNINGS); see("Notify me")
        rule.onNodeWithText("Notify me about warnings").performScrollTo().performClick()
        see("Blocked in your phone's settings")
        until { runBlocking { store.saved().warningAlerts } }
        vm.select(Leeds); vm.remove(London)
        until { runBlocking { store.saved().let { it.places.size == 1 && it.warningAlerts } } }
    }

    @Test fun `radar opens on the latest picture and can go back`() {
        val vm = start(); rule.onNodeWithText("Radar").performClick()
        see("0 min ago"); shot("12-radar")
        assertEquals("https://x/0", mapped.last()!!.tiles)
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(6f) }
        see("1 h 0 min ago"); assertEquals("https://x/6", mapped.last()!!.tiles)
        radar = { throw IOException("offline") }; vm.loadRadar(true); see("Can't get newer pictures")
    }

    @Test fun `opening from a notification goes to that place's warnings`() {
        feed = { feedOf(alert("a")) }
        val vm = start(); vm.select(Leeds); until { vm.state.value.place?.id == "2" }
        vm.openAlert("1", Tab.WARNINGS); see("1 warning for London")
    }

    @Test @Config(fontScale = 1.6f) fun `menu and warning fit large text`() {
        feed = { feedOf(alert("a", 3, title = "Amber wind warning")) }
        start().show(Tab.WARNINGS); see("1 warning for"); shot("13-warnings-large")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationTest {
    @get:Rule val folder = TemporaryFolder()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val now = ms("2026-12-24T14:08")

    @Test fun `background check notifies once, and records nothing without permission`() = runBlocking {
        val store = Store(folder.root)
        store.save(Saved(listOf(London, Leeds), "1", true))
        val source = WarningSource { feedOf(alert("a", 3, title = "Amber wind warning")) }
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java))

        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        checkWarnings(app, store, source, now)
        assertEquals(0, shown.size()); assertTrue(store.seen().isEmpty())

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        checkWarnings(app, store, source, now)
        val n = shown.allNotifications.single()
        assertEquals("severe", n.channelId)
        assertEquals("Amber wind warning: London", n.extras.getString("android.title"))
        assertEquals("1", shadowOf(n.contentIntent).savedIntent.getStringExtra(EXTRA_PLACE))

        shown.setNotificationsEnabled(true); app.getSystemService(NotificationManager::class.java).cancelAll()
        checkWarnings(app, store, source, now + 900_000)
        assertEquals(0, shown.size())
    }

    @Test fun `reading while saving never loses the save`() = runBlocking {
        val store = Store(folder.root)
        repeat(200) { n ->
            val reader = launch(Dispatchers.IO) { Store(folder.root).saved() }
            store.save(Saved(selectedId = "$n"))
            reader.join()
            assertEquals("$n", store.saved().selectedId)
        }
    }
}
