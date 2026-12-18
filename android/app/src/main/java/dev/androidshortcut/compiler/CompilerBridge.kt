package dev.androidshortcut.compiler

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

data class Diagnostic(val message: String, val line: Int, val column: Int)

data class CompileOutcome(
    val irJson: String?,
    val errors: List<Diagnostic>,
    val warnings: List<Diagnostic>,
) {
    val ok get() = irJson != null && errors.isEmpty()
}

/**
 * Runs the TypeScript → shortcut compiler (the same bundle the npm package ships,
 * `assets/compiler.js`) inside an off-screen WebView.
 */
class CompilerBridge(private val context: Context) {
    private var webView: WebView? = null
    private val ready = CompletableDeferred<Unit>()
    private val mutex = Mutex()
    private var started = false

    /** Loads the compiler. Safe to call repeatedly. */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun warmUp() = withContext(Dispatchers.Main) {
        if (!started) {
            started = true
            try {
                val script = withContext(Dispatchers.IO) { context.assets.open("compiler.js").bufferedReader().readText() }
                val wv = WebView(context.applicationContext)
                wv.settings.javaScriptEnabled = true
                wv.settings.allowFileAccess = false
                wv.settings.allowContentAccess = false
                wv.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        if (ready.isCompleted) return
                        view.evaluateJavascript("$script\n;typeof AndroidShortcutCompiler") { type ->
                            if (type?.contains("object") == true) ready.complete(Unit)
                            else ready.completeExceptionally(IllegalStateException("Derleyici yüklenemedi"))
                        }
                    }
                }
                wv.loadDataWithBaseURL("about:blank", "<html><body></body></html>", "text/html", "utf-8", null)
                webView = wv
            } catch (e: Exception) {
                ready.completeExceptionally(e)
            }
        }
        ready.await()
    }

    suspend fun compile(source: String): CompileOutcome = mutex.withLock {
        warmUp()
        val raw = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                webView!!.evaluateJavascript("AndroidShortcutCompiler.compileToJson(${JSONObject.quote(source)})") { cont.resume(it) }
            }
        }
        // evaluateJavascript returns the result JSON-encoded: a JS string literal holding our JSON.
        val json = JSONObject(JSONTokener(raw).nextValue() as String)
        fun diags(key: String) = json.optJSONArray(key)?.let { arr ->
            (0 until arr.length()).map { i -> arr.getJSONObject(i).let { Diagnostic(it.getString("message"), it.optInt("line", 1), it.optInt("column", 1)) } }
        } ?: emptyList()
        CompileOutcome(
            irJson = if (json.optBoolean("ok")) json.getJSONObject("shortcut").toString() else null,
            errors = diags("errors"),
            warnings = diags("warnings"),
        )
    }

    fun destroy() {
        webView?.destroy()
        webView = null
    }
}
