package dev.androidshortcut.triggers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.androidshortcut.App
import dev.androidshortcut.run.ShortcutRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Re-registers triggers after boot / app update and runs `on.boot()` shortcuts. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        App.instance.scope.launch(Dispatchers.IO) {
            try {
                TriggerManager.sync(context)
                if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
                    TriggerManager.matching("boot").forEach { ShortcutRunner.enqueue(context, it.id, mapOf("type" to "boot")) }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
