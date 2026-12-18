package dev.androidshortcut.run

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import dev.androidshortcut.App
import dev.androidshortcut.MainActivity
import dev.androidshortcut.R
import dev.androidshortcut.data.PrefsStore
import dev.androidshortcut.data.RunRecord
import dev.androidshortcut.engine.Execution
import dev.androidshortcut.engine.Json
import dev.androidshortcut.engine.RunResult
import dev.androidshortcut.host.AndroidHost
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

object ShortcutRunner {
    private val _running = MutableStateFlow<Set<String>>(emptySet())

    /** IDs of shortcuts currently running (for the UI). */
    val running: StateFlow<Set<String>> = _running.asStateFlow()

    /** Starts a run in the app process (UI, home-screen shortcut, listener service). */
    fun launch(context: Context, id: String, event: Map<String, Any?>): Job =
        App.instance.scope.launch { runNow(context.applicationContext, id, event) }

    /** Runs via WorkManager so the process is kept alive (alarms, boot, intervals). */
    fun enqueue(context: Context, id: String, event: Map<String, Any?>) {
        val request = OneTimeWorkRequestBuilder<RunShortcutWorker>()
            .setInputData(Data.Builder().putString(RunShortcutWorker.KEY_ID, id).putString(RunShortcutWorker.KEY_EVENT, Json.stringify(event)).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag("run")
            .build()
        WorkManager.getInstance(context).enqueue(request)
    }

    /**
     * Executes the shortcut and records the result. Background (non-manual) runs of a disabled
     * shortcut are ignored. Returns null if the shortcut no longer exists.
     */
    suspend fun runNow(context: Context, id: String, event: Map<String, Any?>, depth: Int = 0): RunResult? {
        val repo = App.instance.repository
        val sc = repo.find(id) ?: return null
        val trigger = event["type"] as? String ?: "manual"
        if (!sc.enabled && trigger != "manual") return null

        _running.update { it + id }
        val result = try {
            Execution.run(sc.ir, AndroidHost(context, sc.ir.name, depth, sc.id), PrefsStore(context), event)
        } finally {
            _running.update { it - id }
        }
        repo.addRun(
            RunRecord(
                shortcutId = id, name = sc.ir.name, at = System.currentTimeMillis(), trigger = trigger,
                ok = result.ok, error = result.error, line = result.line, logs = result.logs, durationMs = result.durationMs,
            ),
        )
        if (!result.ok && depth == 0 && !(App.instance.isInForeground && trigger == "manual")) notifyFailure(context, id, sc.ir.name, result)
        return result
    }

    @SuppressLint("MissingPermission")
    private fun notifyFailure(context: Context, id: String, name: String, result: RunResult) {
        val open = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SHORTCUT, id)
        val n = NotificationCompat.Builder(context, App.CHANNEL_ERRORS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("“$name” başarısız")
            .setContentText((if (result.line > 0) "Satır ${result.line}: " else "") + (result.error ?: ""))
            .setStyle(NotificationCompat.BigTextStyle().bigText((if (result.line > 0) "Satır ${result.line}: " else "") + (result.error ?: "")))
            .setContentIntent(PendingIntent.getActivity(context, id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id.hashCode(), n) }
    }
}
