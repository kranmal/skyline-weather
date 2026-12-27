package dev.skyline.weather

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.util.concurrent.TimeUnit

const val EXTRA_PLACE = "warningPlace"
const val EXTRA_TAB = "tab"
private const val WORK = "warnings"

/**
 * Checks warnings and earthquakes, and brings home screen widgets up to date. Android runs this about every 15 minutes at best, and less often when saving battery.
 * Android stores this class name with the schedule, so renaming it would silently stop checks on phones that already have the app.
 */
class WarningWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = Store(applicationContext.filesDir)
        val saved = store.saved()
        val now = System.currentTimeMillis()
        // Separate, so one failing feed never holds back the other's alerts.
        val warningsOk = !saved.warningAlerts || succeeds { checkWarnings(applicationContext, store, UkWarnings(), now) }
        val quakesOk = !saved.quakeAlerts || succeeds { checkQuakes(applicationContext, store, LiveQuakes(), now) }
        val kinds = widgetsInUse(applicationContext).keys
        val widgetsOk = kinds.isEmpty() || refreshForWidgets(store, kinds, OpenMeteo(), OpenMeteoAir(), UkWarnings(), now)
        updateWidgets(applicationContext, store)
        return if (warningsOk && quakesOk && widgetsOk) Result.success() else Result.retry()
    }

    private suspend fun succeeds(check: suspend () -> Unit): Boolean =
        try { check(); true } catch (_: IOException) { false } catch (_: IllegalArgumentException) { false }
}

suspend fun checkWarnings(context: Context, store: Store, source: WarningSource, nowMs: Long) {
    // Without permission nothing would be shown, so nothing must be recorded as seen.
    if (!canNotify(context)) return
    val feed = source.warnings(nowMs)
    store.saveWarnings(feed)
    val (notices, seen) = newNotices(feed, store.saved().places, store.seen(), nowMs)
    notices.forEach { n ->
        val severe = n.warning.level >= 3
        val body = "${n.warning.period(nowMs)}. ${n.warning.headline}"
        post(
            context, "${n.place.id}/${n.warning.id}", n.place, Tab.WARNINGS,
            if (severe) "severe" else "yellow", if (severe) "Amber and red warnings" else "Yellow warnings", severe,
            R.drawable.ic_warnings, "${n.warning.title}: ${n.place.spoken()}", body, "$body\n${n.warning.sender}", n.warning.endsMs - nowMs,
        )
    }
    store.saveSeen(seen)
}

suspend fun checkQuakes(context: Context, store: Store, source: QuakeSource, nowMs: Long) {
    if (!canNotify(context)) return
    val feed = source.quakes(store.quakes(), nowMs)
    store.saveQuakes(feed)
    val (notices, seen) = newQuakeNotices(feed, store.saved(), store.seenQuakes(), nowMs)
    notices.forEach { n ->
        val body = "${n.quake.place}, ${n.km} km from ${n.place.spoken()}, ${ago(nowMs - n.quake.timeMs)}."
        post(
            context, "quake/${n.quake.id}", n.place, Tab.QUAKES, "quakes", "Earthquakes near your places", true,
            R.drawable.ic_quakes, "Magnitude %.1f earthquake".format(n.quake.mag), body, "$body Reported by ${n.quake.agency()}.", DAY_MS,
        )
    }
    store.saveSeenQuakes(seen)
}

private fun Place.spoken() = if (id == HERE) "your last known location" else name
fun Quake.agency() = if (from == "bgs") "BGS" else "EMSC"

fun scheduleChecks(context: Context, on: Boolean) {
    val work = WorkManager.getInstance(context)
    // Widgets need the same schedule, so it stays while there are any.
    if (!on && widgetsInUse(context).isEmpty()) { work.cancelUniqueWork(WORK); return }
    // Replaces the schedule so a changed setting is checked straight away.
    work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, checks())
}

/** Starts the schedule for widgets, leaving one that is already running alone. */
fun keepChecking(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, checks())
}

private fun checks() = PeriodicWorkRequestBuilder<WarningWorker>(15, TimeUnit.MINUTES)
    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()

fun canNotify(context: Context): Boolean =
    (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

@SuppressLint("MissingPermission") // both checks call canNotify first
private fun post(
    context: Context, key: String, place: Place, tab: Tab, channel: String, channelName: String, urgent: Boolean,
    icon: Int, title: String, body: String, fullBody: String, lastsMs: Long,
) {
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(channel, channelName, if (urgent) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT),
    )
    val open = PendingIntent.getActivity(
        context, key.hashCode(),
        Intent(context, MainActivity::class.java).putExtra(EXTRA_PLACE, place.id).putExtra(EXTRA_TAB, tab.name)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    NotificationManagerCompat.from(context).notify(
        key, 1,
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon).setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(fullBody))
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(lastsMs.coerceAtLeast(1)).build(),
    )
}