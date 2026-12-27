package dev.skyline.weather

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** [w] and [h] are the smallest layout, in dp. A widget of another size is scaled so that this always fits. */
enum class WidgetKind(val provider: Class<out WeatherWidget>, val w: Int, val h: Int, val tab: Tab) {
    KEITH(KeithWidget::class.java, 358, 176, Tab.TODAY), STRIP(StripWidget::class.java, 358, 80, Tab.TODAY), WEEK(WeekWidget::class.java, 358, 84, Tab.WEEK),
    RAIN(RainWidget::class.java, 171, 176, Tab.TODAY), AIR(AirWidget::class.java, 171, 176, Tab.AIR), BIRD(BirdWidget::class.java, 171, 176, Tab.TODAY);

    val showsWarnings: Boolean get() = this == KEITH || this == STRIP || this == BIRD
}

// Home screens remember these class names, so renaming one would remove that widget from the phone.
class KeithWidget : WeatherWidget()
class StripWidget : WeatherWidget()
class WeekWidget : WeatherWidget()
class RainWidget : WeatherWidget()
class AirWidget : WeatherWidget()
class BirdWidget : WeatherWidget()

abstract class WeatherWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        keepChecking(context)
        redraw(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context)

    /** The last widget of one kind has gone. */
    override fun onDisabled(context: Context) = later {
        val saved = Store(context.filesDir).saved()
        if (!saved.warningAlerts && !saved.quakeAlerts) scheduleChecks(context, false)
    }

    private fun redraw(context: Context) = later { updateWidgets(context) }

    private fun later(work: suspend () -> Unit) {
        val pending: PendingResult? = goAsync()
        widgetScope.launch { try { work() } finally { pending?.finish() } }
    }
}

fun widgetsInUse(context: Context): Map<WidgetKind, IntArray> {
    val manager = AppWidgetManager.getInstance(context) ?: return emptyMap()
    return WidgetKind.entries.associateWith { manager.getAppWidgetIds(ComponentName(context, it.provider)) }.filterValues { it.isNotEmpty() }
}

/** What every widget is drawn from: only things already saved on the phone. */
data class WidgetData(
    val place: Place?, val forecast: Forecast?, val old: Boolean, val air: Air?, val warnings: List<Warning>,
    /** False if a warning could exist that this phone hasn't heard about, when Keith had better not joke. */
    val warningsKnown: Boolean, val mood: Mood, val nowMs: Long,
)

private const val OLD_MS = 2 * 3_600_000L

suspend fun widgetData(store: Store, nowMs: Long): WidgetData {
    val saved = store.saved()
    val place = saved.places.find { it.id == saved.selectedId } ?: saved.places.firstOrNull()
    val cached = place?.let { store.forecast(it.id) }
    val feed = store.warnings()
    return WidgetData(
        place, cached?.at(nowMs), cached != null && nowMs - cached.fetchedAt > OLD_MS,
        store.air()?.takeIf { it.key == place?.airKey }?.at(nowMs),
        if (place == null) emptyList() else bannerWarnings(feed, place, nowMs),
        place != null && abroad(place) || feed != null && nowMs - feed.fetchedAt <= STALE_MS && feed.unreadable == 0,
        saved.mood, nowMs,
    )
}

/** For updates that must outlive the screen or broadcast that asked for them. */
internal val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val turn = Mutex()

/** Updates take turns and each reads the saved data afresh, so a slow one can never put older weather back. */
suspend fun updateWidgets(context: Context, store: Store = Store(context.filesDir), nowMs: Long = System.currentTimeMillis()) = turn.withLock { draw(context, store, nowMs) }

private suspend fun draw(context: Context, store: Store, nowMs: Long) {
    val inUse = widgetsInUse(context)
    if (inUse.isEmpty()) return
    val data = widgetData(store, nowMs)
    val manager = AppWidgetManager.getInstance(context)
    for ((kind, ids) in inUse) for (id in ids) {
        val options = manager.getAppWidgetOptions(id)
        // Held upright, a phone gives a widget its narrowest width and greatest height.
        val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: kind.w
        val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: kind.h
        val views = RemoteViews(context.packageName, R.layout.widget)
        views.setImageViewBitmap(R.id.picture, drawWidget(context, kind, data, w, h))
        views.setContentDescription(R.id.picture, describeWidget(kind, data))
        views.setOnClickPendingIntent(R.id.picture, opens(context, kind, id, data))
        manager.updateAppWidget(id, views)
    }
}

private fun opens(context: Context, kind: WidgetKind, id: Int, data: WidgetData): PendingIntent {
    val tab = if (kind.showsWarnings && data.warnings.isNotEmpty()) Tab.WARNINGS else kind.tab
    // The action keeps each widget's link apart from the others and from notifications.
    val intent = Intent(context, MainActivity::class.java).setAction("widget/$id").putExtra(EXTRA_PLACE, data.place?.id).putExtra(EXTRA_TAB, tab.name)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

private const val FORECAST_AGE_MS = 10 * 60_000L
private const val AIR_AGE_MS = 60 * 60_000L

/** Fetches what the widgets on the home screen need and is out of date. False if anything failed; the rest is still saved. */
suspend fun refreshForWidgets(store: Store, kinds: Set<WidgetKind>, weather: WeatherSource, air: AirSource, warnings: WarningSource, nowMs: Long): Boolean {
    val saved = store.saved()
    val place = saved.places.find { it.id == saved.selectedId } ?: saved.places.firstOrNull() ?: return true
    fun due(fetchedAt: Long?, age: Long) = fetchedAt == null || nowMs - fetchedAt !in 0 until age
    // The place may be removed while a request is under way, and its weather must not come back.
    suspend fun stillSaved() = store.saved().places.any { it.id == place.id }
    var ok = true
    suspend fun attempt(work: suspend () -> Unit) { try { work() } catch (_: IOException) { ok = false } catch (_: IllegalArgumentException) { ok = false } }

    if (kinds.any { it.showsWarnings } && due(store.warnings()?.fetchedAt, FORECAST_AGE_MS)) attempt { store.saveWarnings(warnings.warnings(nowMs)) }
    if (kinds.any { it != WidgetKind.AIR } && due(store.forecast(place.id)?.fetchedAt, FORECAST_AGE_MS)) attempt {
        val got = CachedForecast(nowMs, weather.forecast(place))
        if (stillSaved()) store.saveForecast(place.id, got)
    }
    if (WidgetKind.AIR in kinds && due(store.air()?.takeIf { it.key == place.airKey }?.fetchedAt, AIR_AGE_MS)) attempt {
        val got = CachedAir(place.airKey, nowMs, air.air(place))
        if (stillSaved()) store.saveAir(got)
    }
    return ok
}
