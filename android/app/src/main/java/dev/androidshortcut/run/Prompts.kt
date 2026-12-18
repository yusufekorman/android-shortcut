package dev.androidshortcut.run

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.androidshortcut.App
import dev.androidshortcut.PromptActivity
import dev.androidshortcut.R
import dev.androidshortcut.engine.ScriptError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A question a running shortcut asks the user (chooseFromMenu, askForInput, confirm, alert). */
data class PromptRequest(
    val id: Int,
    val kind: Kind,
    val shortcutName: String,
    val title: String,
    val message: String? = null,
    val options: List<String> = emptyList(),
    val default: String? = null,
    val inputType: String = "text",
    val placeholder: String? = null,
) {
    enum class Kind { MENU, INPUT, CONFIRM, ALERT }

    /** Value when cancelled, dismissed or timed out. */
    val cancelValue: Any? get() = if (kind == Kind.CONFIRM) false else null
}

/**
 * Shows prompts and suspends the run until they are answered. The dialog opens directly when the
 * app may start activities (visible, or "display over other apps" granted); otherwise a
 * notification opens it when tapped.
 */
object Prompts {
    const val TIMEOUT_MS = 5 * 60 * 1000L
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, Pair<PromptRequest, CompletableDeferred<Any?>>>()

    /** Ids of unanswered prompts; PromptActivity closes itself when its id disappears. */
    val open = MutableStateFlow<Set<Int>>(emptySet())

    fun newId() = nextId.getAndIncrement()

    fun get(id: Int): PromptRequest? = pending[id]?.first

    fun answer(id: Int, value: Any?) {
        pending[id]?.second?.complete(value)
    }

    suspend fun ask(context: Context, request: PromptRequest): Any? {
        val deferred = CompletableDeferred<Any?>()
        pending[request.id] = request to deferred
        open.update { it + request.id }
        try {
            show(context.applicationContext, request)
            return withTimeoutOrNull(TIMEOUT_MS) { deferred.await() } ?: request.cancelValue
        } finally {
            pending.remove(request.id)
            open.update { it - request.id }
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_BASE + request.id)
        }
    }

    private suspend fun show(context: Context, request: PromptRequest) = withContext(Dispatchers.Main) {
        val intent = Intent(context, PromptActivity::class.java)
            .putExtra(PromptActivity.EXTRA_ID, request.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        if (App.instance.isInForeground || Settings.canDrawOverlays(context)) {
            try {
                context.startActivity(intent)
                return@withContext
            } catch (e: SecurityException) {
                // blocked from the background: fall back to the notification
            }
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            throw ScriptError("Soru gösterilemedi: bildirim izni veya \"Diğer uygulamaların üzerinde göster\" izni gerekli")
        }
        val pi = PendingIntent.getActivity(context, NOTIFICATION_BASE + request.id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, App.CHANNEL_ACTIONS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("“${request.shortcutName}” yanıt bekliyor")
            .setContentText(request.title)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setTimeoutAfter(TIMEOUT_MS)
            .build()
        @SuppressLint("MissingPermission")
        NotificationManagerCompat.from(context).notify(NOTIFICATION_BASE + request.id, n)
    }

    private const val NOTIFICATION_BASE = 50_000
}
