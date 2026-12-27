package dev.skyline.weather

import android.app.Application
import android.content.Context
import androidx.work.*
import kotlinx.coroutines.flow.first
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.job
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
import java.io.File
import java.io.IOException

/** Stands in for the real check, so no test uses the network. */
class IdleWorker(c: Context, p: WorkerParameters) : Worker(c, p) { override fun doWork() = Result.success() }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetTest {
    @get:Rule val folder = TemporaryFolder()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val now = ms("2026-12-24T14:08")
    private val rainy = listOf(0.0, 0.0, 0.0, 0.2, 0.6, 1.1, 1.4, 0.9, 0.4) + List(15) { 0.0 }
    private val air = json.decodeFromString<AirDto>(WidgetTest::class.java.getResource("/air.json")!!.readText())
    private val store by lazy { Store(folder.root) }

    private fun fill(warnings: WarningFeed? = WarningFeed(now, emptyList()), mood: Mood = Mood.RUDE) = runBlocking {
        store.save(Saved(listOf(London), "1", mood = mood))
        store.saveForecast("1", sample(rainy)); store.saveAir(CachedAir(London.airKey, now, air))
        warnings?.let { store.saveWarnings(it) }
    }
    private fun data(at: Long = now) = runBlocking { widgetData(store, at) }
    private fun shot(name: String, kind: WidgetKind, d: WidgetData, w: Int = kind.w, h: Int = kind.h) {
        val f = File("build/screens/w-$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { drawWidget(app, kind, d, w, h).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `every widget draws in every state and size`() {
        fill(); val d = data()
        for (k in WidgetKind.entries) {
            val n = k.name.lowercase()
            shot(n, k, d); shot("$n-tall", k, d, k.w * 9 / 10, k.h * 13 / 10); shot("$n-small", k, d, k.w * 3 / 4, k.h * 3 / 4)
            assertTrue(describeWidget(k, d), "London" in describeWidget(k, d))
        }
        fill(feedOf(alert("a", 3, title = "Amber wind warning"))); for (k in WidgetKind.entries) shot("${k.name.lowercase()}-amber", k, data())
        fill(feedOf(alert("a"), alert("b"))); for (k in WidgetKind.entries) shot("${k.name.lowercase()}-yellow", k, data())
        val none = WidgetData(null, null, false, null, emptyList(), false, Mood.RUDE, now)
        for (k in WidgetKind.entries) { shot("${k.name.lowercase()}-empty", k, none); assertEquals("Tap to choose a place", describeWidget(k, none)) }
    }

    @Test fun `Keith is quiet in a warning and polite when warnings are unknown`() {
        fill(); assertTrue(keithSays(data())!! in (0..9).map { todayLines(data().forecast!!).say(Mood.RUDE, it) })
        fill(feedOf(alert("a"))); assertNull(keithSays(data())); assertTrue("Yellow wind warning" in describeWidget(WidgetKind.KEITH, data()))
        fill(WarningFeed(now - 2 * 3_600_000, emptyList())); assertEquals(todayLines(data().forecast!!).say(Mood.POLITE, 0), keithSays(data()))
        fill(mood = Mood.SILENT); assertNull(keithSays(data()))
    }

    @Test fun `an old forecast says when it was updated and never guesses at rain`() {
        fill(); val d = data(ms("2026-12-24T19:20"))
        assertTrue("updated 14:08" in describeWidget(WidgetKind.STRIP, d))
        assertEquals("Next 2 hours" to "No data", d.forecast!!.rainFigure()); shot("rain-old", WidgetKind.RAIN, d); shot("keith-old", WidgetKind.KEITH, d)
        assertNull(data(ms("2026-12-30T10:00")).forecast)
    }

    @Test fun `rain figure`() {
        fun fig(vararg mm: Double) = sample(mm.toList() + List(24 - mm.size) { mm.last() }).at(now)!!.rainFigure()
        assertEquals("Next 2 hours" to "Dry", fig(0.0)); assertEquals("Next 2 hours" to "Rain", fig(0.5))
        assertEquals("Rain easing around" to "14:15", fig(0.5, 0.5, 0.0)); assertEquals("Rain likely around" to "14:15", fig(0.0, 0.0, 0.5))
    }

    @Test fun `a warning without an area is not shown abroad`() {
        val feed = feedOf(alert("a", 3, polygon = null))
        assertEquals(1, bannerWarnings(feed, London, now).size); assertEquals(0, bannerWarnings(feed, London.copy(region = "France"), now).size)
    }

    @Test fun `refresh fetches only what is needed, and one failure keeps the rest`() = runBlocking {
        val source = FakeSource(); var airs = 0; var feeds = 0
        suspend fun go(vararg k: WidgetKind, at: Long = now, airFails: Boolean = false) =
            refreshForWidgets(store, k.toSet(), source, { airs++; if (airFails) throw IOException(); air }, { feeds++; WarningFeed(it, emptyList()) }, at)
        assertTrue(go(WidgetKind.KEITH)); assertEquals(0, source.calls) // no place yet
        store.save(Saved(listOf(London), "1"))
        assertTrue(go(WidgetKind.WEEK)); assertEquals(listOf(1, 0, 0), listOf(source.calls, airs, feeds))
        assertTrue(go(WidgetKind.WEEK, at = now + 60_000)); assertEquals(1, source.calls)
        assertFalse(go(WidgetKind.KEITH, WidgetKind.AIR, at = now + 900_000, airFails = true))
        assertEquals(now + 900_000, store.forecast("1")!!.fetchedAt); assertNotNull(store.warnings()); assertNull(store.air())
    }

    @Test fun `a place removed during a refresh stays removed`() = runBlocking {
        store.save(Saved(listOf(London), "1"))
        val source = object : WeatherSource {
            override suspend fun forecast(place: Place): ForecastDto { store.save(Saved()); return sample().data }
            override suspend fun search(query: String) = emptyList<Place>()
        }
        refreshForWidgets(store, setOf(WidgetKind.WEEK), source, { air }, { WarningFeed(it, emptyList()) }, now)
        assertNull(store.forecast("1"))
    }

    @Test fun `a widget on the home screen is filled in and opens the right screen`() = runBlocking {
        fill()
        WorkManager.initialize(app, Configuration.Builder().setWorkerFactory(object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) = IdleWorker(appContext, workerParameters)
        }).build())
        val shadow = shadowOf(AppWidgetManager.getInstance(app))
        val id = shadow.createWidget(AirWidget::class.java, R.layout.widget)
        val keith = shadow.createWidget(KeithWidget::class.java, R.layout.widget)
        assertEquals(setOf(WidgetKind.AIR, WidgetKind.KEITH), widgetsInUse(app).keys)
        suspend fun scheduled() = WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow("warnings").first { it.isNotEmpty() }.single().state
        assertNotEquals(WorkInfo.State.CANCELLED, scheduled())
        scheduleChecks(app, false) // alerts off, but the widgets still need it
        assertNotEquals(WorkInfo.State.CANCELLED, scheduled())
        widgetScope.coroutineContext.job.children.forEach { it.join() } // Android's own first update
        assertEquals("Tap to choose a place", shadow.getViewFor(id).findViewById<ImageView>(R.id.picture).contentDescription)
        updateWidgets(app, store, now)
        val view = shadow.getViewFor(id)
        assertTrue("Air in London" in view.findViewById<ImageView>(R.id.picture).contentDescription)
        view.findViewById<ImageView>(R.id.picture).performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals("AIR", opened.getStringExtra(EXTRA_TAB)); assertEquals("1", opened.getStringExtra(EXTRA_PLACE))
        fill(feedOf(alert("a", 3))); updateWidgets(app, store, now)
        shadow.getViewFor(keith).findViewById<ImageView>(R.id.picture).performClick()
        assertEquals("WARNINGS", shadowOf(app).nextStartedActivity.getStringExtra(EXTRA_TAB))
    }
}
