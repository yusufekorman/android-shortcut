package dev.androidshortcut.run

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dev.androidshortcut.App
import dev.androidshortcut.R
import dev.androidshortcut.engine.Json

/** Runs one shortcut in the background (alarms, boot, interval triggers). */
class RunShortcutWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        @Suppress("UNCHECKED_CAST")
        val event = inputData.getString(KEY_EVENT)?.let { Json.parse(it) as? Map<String, Any?> } ?: mapOf("type" to "manual")
        ShortcutRunner.runNow(applicationContext, id, event)
        return Result.success()
    }

    /** Required for expedited work on Android 11 and lower. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val n = NotificationCompat.Builder(applicationContext, App.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Kısayol çalışıyor")
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 34) ForegroundInfo(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else ForegroundInfo(7, n)
    }

    companion object {
        const val KEY_ID = "id"
        const val KEY_EVENT = "event"
    }
}
