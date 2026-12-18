package dev.androidshortcut.triggers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.androidshortcut.App
import dev.androidshortcut.run.ShortcutRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Fires `on.time(...)` triggers, then schedules the next occurrence. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val at = intent.getStringExtra(EXTRA_AT) ?: ""
        ShortcutRunner.enqueue(context, id, mapOf("type" to "time", "at" to at))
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
    }
}
