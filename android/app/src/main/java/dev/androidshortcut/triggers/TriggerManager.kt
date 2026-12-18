package dev.androidshortcut.triggers

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.androidshortcut.App
import dev.androidshortcut.PinnedShortcuts
import dev.androidshortcut.data.StoredShortcut
import dev.androidshortcut.engine.Cron
import dev.androidshortcut.engine.Json
import dev.androidshortcut.engine.Trigger
import dev.androidshortcut.run.RunShortcutWorker
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Keeps the system in sync with the enabled shortcuts' triggers:
 *  - `time`      → exact alarms (AlarmReceiver)
 *  - `interval`  → periodic WorkManager jobs
 *  - device events (battery, charging, wifi, bluetooth, headphones, screen) and `webhook` → ListenerService
 *  - `notification` → NotificationTriggerService (bound by the system once access is granted)
 *  - `boot`      → BootReceiver
 *  - `location`  → Play services geofences (GeofenceReceiver)
 *  - `share`     → ShareActivity (share sheet)
 */
object TriggerManager {
    val LISTENER_TYPES = setOf("battery", "charging", "wifi", "bluetooth", "headphones", "screen", "webhook")
    private const val PREFS = "triggers"

    fun sync(context: Context) {
        val ctx = context.applicationContext
        val enabled = App.instance.repository.all().filter { it.enabled }
        syncAlarms(ctx, enabled)
        syncIntervals(ctx, enabled)
        runCatching { Geofences.sync(ctx, enabled) }
        dev.androidshortcut.widget.ShortcutsWidget.refresh(ctx)
        dev.androidshortcut.tiles.QuickTiles.refresh(ctx)
        val needsListener = enabled.any { sc -> sc.ir.triggers.any { it.type in LISTENER_TYPES } }
        if (needsListener) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, ListenerService::class.java).setAction(ListenerService.ACTION_REFRESH))
            } catch (e: IllegalStateException) {
                // Android 12+: not allowed from the background (e.g. process started by a worker).
                // The service is started again the next time the app is opened, after boot or on an alarm.
            }
        } else {
            ctx.stopService(Intent(ctx, ListenerService::class.java))
        }
        PinnedShortcuts.updateDynamic(ctx, App.instance.repository.all())
    }

    /** Enabled shortcuts having a trigger of [type] that matches [predicate]. */
    fun matching(type: String, predicate: (Trigger) -> Boolean = { true }): List<StoredShortcut> =
        App.instance.repository.all().filter { sc -> sc.enabled && sc.ir.triggers.any { it.type == type && predicate(it) } }

    fun fire(context: Context, type: String, event: Map<String, Any?>, predicate: (Trigger) -> Boolean = { true }) {
        for (sc in matching(type, predicate)) {
            dev.androidshortcut.run.ShortcutRunner.launch(context, sc.id, mapOf("type" to type) + event)
        }
    }

    // ---------------------------------------------------------------------
    // time triggers
    // ---------------------------------------------------------------------

    private fun syncAlarms(ctx: Context, shortcuts: List<StoredShortcut>) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val active = mutableSetOf<String>()
        for (sc in shortcuts) {
            sc.ir.triggers.forEachIndexed { index, t ->
                if (t.type != "time" && t.type != "cron") return@forEachIndexed
                val key = "${sc.id}#$index"
                active += key
                val next = nextOccurrence(t, ZonedDateTime.now()) ?: return@forEachIndexed
                val pi = alarmIntent(ctx, sc.id, index, t.type, t.str("at") ?: t.str("expr") ?: "", PendingIntent.FLAG_UPDATE_CURRENT) ?: return@forEachIndexed
                val at = next.toInstant().toEpochMilli()
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                }
            }
        }
        val previous = prefs.getStringSet("alarms", emptySet()).orEmpty()
        for (key in previous - active) {
            val (id, index) = key.split("#").let { it[0] to it[1].toInt() }
            alarmIntent(ctx, id, index, "", "", PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }
        }
        prefs.edit().putStringSet("alarms", active).apply()
    }

    private fun alarmIntent(ctx: Context, id: String, index: Int, type: String, at: String, flags: Int): PendingIntent? {
        val intent = Intent(ctx, AlarmReceiver::class.java)
            .setAction("dev.androidshortcut.ALARM:$id#$index")
            .putExtra(AlarmReceiver.EXTRA_ID, id)
            .putExtra(AlarmReceiver.EXTRA_TYPE, type)
            .putExtra(AlarmReceiver.EXTRA_AT, at)
        return PendingIntent.getBroadcast(ctx, (id + index).hashCode(), intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Next time the trigger fires strictly after [now] (+30 s, so a just-fired alarm is not rescheduled for itself). */
    fun nextOccurrence(t: Trigger, now: ZonedDateTime): ZonedDateTime? {
        if (t.type == "cron") return Cron.parseOrNull(t.str("expr") ?: "")?.next(now.plusSeconds(30))
        val at = t.str("at")?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: return null
        val days = t.list("days")?.map { DAYS.getValue(it) }?.toSet()
        val after = now.plusSeconds(30)
        var candidate = after.with(at).withSecond(0).withNano(0)
        if (!candidate.isAfter(after)) candidate = candidate.plusDays(1)
        repeat(8) {
            if (days == null || candidate.dayOfWeek in days) return candidate
            candidate = candidate.plusDays(1)
        }
        return null
    }

    private val DAYS = mapOf(
        "mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY,
        "fri" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY,
    )

    // ---------------------------------------------------------------------
    // interval triggers
    // ---------------------------------------------------------------------

    private fun syncIntervals(ctx: Context, shortcuts: List<StoredShortcut>) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wm = WorkManager.getInstance(ctx)
        val active = mutableSetOf<String>()
        for (sc in shortcuts) {
            sc.ir.triggers.forEachIndexed { index, t ->
                if (t.type != "interval") return@forEachIndexed
                val minutes = (t.num("minutes") ?: 15.0).toLong().coerceAtLeast(15)
                val name = "interval:${sc.id}#$index:$minutes"
                active += name
                val request = PeriodicWorkRequestBuilder<RunShortcutWorker>(minutes, TimeUnit.MINUTES)
                    .setInitialDelay(minutes, TimeUnit.MINUTES)
                    .setInputData(
                        Data.Builder()
                            .putString(RunShortcutWorker.KEY_ID, sc.id)
                            .putString(RunShortcutWorker.KEY_EVENT, Json.stringify(mapOf("type" to "interval", "minutes" to minutes.toDouble())))
                            .build(),
                    )
                    .addTag("interval")
                    .build()
                wm.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, request)
            }
        }
        val previous = prefs.getStringSet("intervals", emptySet()).orEmpty()
        for (name in previous - active) wm.cancelUniqueWork(name)
        prefs.edit().putStringSet("intervals", active).apply()
    }
}
