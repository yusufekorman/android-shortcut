package dev.androidshortcut.data

import android.content.Context
import dev.androidshortcut.engine.KeyValueStore

/** Backing store for `storage.get/set` — shared by all shortcuts. */
class PrefsStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("shortcut_storage", Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun set(key: String, json: String) { prefs.edit().putString(key, json).apply() }
    override fun remove(key: String) { prefs.edit().remove(key).apply() }
}
