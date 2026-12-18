package dev.androidshortcut

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import dev.androidshortcut.run.ShortcutRunner
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Invisible activity behind home-screen shortcuts and `ashortcut://run/<id>` links.
 * Stays alive (max. 3 s) so the shortcut may open apps/pages, then finishes; the run continues.
 */
class RunShortcutActivity : Activity() {
    private val scope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        val id = data?.lastPathSegment
        val via = data?.getQueryParameter("via") ?: "homescreen"
        if (id == null || App.instance.repository.find(id) == null) {
            Toast.makeText(this, "Kısayol bulunamadı", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val job = ShortcutRunner.launch(this, id, mapOf("type" to "manual", "via" to via))
        scope.launch {
            withTimeoutOrNull(3_000) { job.join() }
            finish()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
