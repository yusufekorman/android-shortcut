package dev.androidshortcut

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import dev.androidshortcut.data.ShareLinks
import dev.androidshortcut.triggers.TriggerManager
import dev.androidshortcut.ui.AppNav
import dev.androidshortcut.ui.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val openShortcut = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { AppTheme { AppNav(openShortcut) } }
        if (savedInstanceState == null) handleIntent(intent)
        // The listener service may only be started while the app is in the foreground.
        lifecycleScope.launch(Dispatchers.IO) { TriggerManager.sync(this@MainActivity) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_OPEN_SHORTCUT)?.let { openShortcut.value = it; return }
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (android.os.Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        uri ?: return
        lifecycleScope.launch {
            val payload = withContext(Dispatchers.IO) {
                runCatching {
                    when (uri.scheme) {
                        "ashortcut" -> {
                            val d = uri.getQueryParameter("d") ?: return@runCatching ""
                            ShareLinks.decode(d, compressed = uri.getQueryParameter("z") == "1")
                        }
                        "content", "file" -> contentResolver.openInputStream(uri)?.use { s ->
                            s.readBytes().also { if (it.size > 5_000_000) error("Dosya çok büyük") }.toString(Charsets.UTF_8)
                        } ?: ""
                        else -> ""
                    }
                }
            }
            payload.onSuccess { App.instance.pendingImport.value = it }
                .onFailure { Toast.makeText(this@MainActivity, "Kısayol okunamadı: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    companion object {
        const val EXTRA_OPEN_SHORTCUT = "open_shortcut"
    }
}
