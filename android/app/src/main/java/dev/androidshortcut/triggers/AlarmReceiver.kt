package dev.androidshortcut.triggers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.androidshortcut.App
import dev.androidshortcut.run.ShortcutRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Fires `on.time(...)` and `on.cron(...)` triggers, then schedules the next occurrence. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val at = intent.getStringExtra(EXTRA_AT) ?: ""
        val event = if (intent.getStringExtra(EXTRA_TYPE) == "cron") mapOf("type" to "cron", "expr" to at) else mapOf("type" to "time", "at" to at)
        ShortcutRunner.enqueue(context, id, event)
        val pending = goAsync()
        App.instance.scope.launch(Dispatchers.IO) {
            try {
                TriggerManager.sync(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_AT = "at"
        const val EXTRA_TYPE = "type"
    }
}
