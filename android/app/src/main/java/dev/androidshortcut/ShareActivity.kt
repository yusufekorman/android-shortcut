package dev.androidshortcut

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.androidshortcut.data.StoredShortcut
import dev.androidshortcut.run.ShortcutRunner
import dev.androidshortcut.ui.AppTheme
import dev.androidshortcut.ui.Visuals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Share-sheet target ("Kısayolla çalıştır"): runs the shortcuts with an `on.share()` trigger that
 * accepts the shared content. With several candidates the user picks one.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val streams = streams(intent)
        val mime = intent.type ?: "text/plain"
        val url = text?.let { URL_REGEX.find(it)?.value }
        val kinds = buildSet {
            if (!text.isNullOrBlank()) add("text")
            if (url != null) add("url")
            streams.forEach { add(if ((contentResolver.getType(it) ?: mime).startsWith("image/")) "image" else "file") }
        }
        val candidates = App.instance.repository.all().filter { sc ->
            sc.enabled && sc.ir.triggers.any { t -> t.type == "share" && (t.list("types")?.any { it in kinds } ?: true) }
        }
        if (candidates.isEmpty()) {
            Toast.makeText(this, "Bunu alan kısayol yok. on.share() tetikleyicili bir kısayol ekleyin.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        fun run(sc: StoredShortcut) = lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) { streams.mapNotNull { copy(it, mime) } }
            val event = mapOf(
                "type" to "share",
                "text" to text,
                "url" to url,
                "subject" to intent.getStringExtra(Intent.EXTRA_SUBJECT),
                "mimeType" to mime,
                "files" to files,
            )
            val job = ShortcutRunner.launch(this@ShareActivity, sc.id, event)
            // Stay (invisibly) in the foreground briefly so the shortcut may open apps or ask questions.
            withTimeoutOrNull(3_000) { job.join() }
            finish()
        }

        if (candidates.size == 1) {
            run(candidates.single())
            return
        }
        setContent {
            AppTheme {
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text("Hangi kısayol?") },
                    text = {
                        LazyColumn {
                            items(candidates, key = { it.id }) { sc ->
                                ListItem(
                                    leadingContent = {
                                        Icon(
                                            Visuals.icon(sc.ir.icon), null, tint = Color.White,
                                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Visuals.color(sc.ir.color)).padding(7.dp),
                                        )
                                    },
                                    headlineContent = { Text(sc.ir.name) },
                                    supportingContent = sc.ir.description?.let { d -> { Text(d, maxLines = 1) } },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier.clickable {
                                        setContent {}
                                        run(sc)
                                    },
                                )
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = { TextButton(onClick = { finish() }) { Text("Vazgeç") } },
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun streams(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_STREAM),
        )
        Intent.ACTION_SEND_MULTIPLE -> (
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            ).orEmpty()
        else -> emptyList()
    }

    /** Copies a shared file into the cache (the read permission ends with this activity). */
    private fun copy(uri: Uri, fallbackMime: String): Map<String, Any?>? = runCatching {
        var name = "dosya"
        var size = -1L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        if (size > MAX_FILE) return@runCatching null
        val dir = File(cacheDir, "shared/${System.currentTimeMillis()}").apply { mkdirs() }
        val target = File(dir, name.replace('/', '_'))
        contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
        linkedMapOf<String, Any?>(
            "name" to name,
            "path" to target.absolutePath,
            "size" to target.length().toDouble(),
            "mimeType" to (contentResolver.getType(uri) ?: fallbackMime),
        )
    }.getOrNull()

    companion object {
        private val URL_REGEX = Regex("https?://\\S+")
        private const val MAX_FILE = 50L * 1024 * 1024
    }
}
