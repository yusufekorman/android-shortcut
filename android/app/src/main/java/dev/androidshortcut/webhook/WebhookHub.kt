package dev.androidshortcut.webhook

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.androidshortcut.triggers.TriggerManager
import kotlinx.coroutines.flow.MutableStateFlow

/** Runs the local server and the relay client for the webhook triggers in use (owned by ListenerService). */
class WebhookHub(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var signature: String? = null
    private var server: LocalWebhookServer? = null
    private var relay: RelayClient? = null

    /** Starts/stops/restarts as needed. [hooks] = hook names of enabled shortcuts. */
    fun update(hooks: Set<String>) {
        val config = WebhookConfig.load(context)
        val sig = if (hooks.isEmpty()) null else "$config|${hooks.sorted()}"
        if (sig == signature) return
        stop()
        signature = sig
        if (sig == null) return
        STATUS.value = Status(null, if (config.relayEnabled) "Bağlanıyor…" else null)
        if (config.localEnabled) {
            server = LocalWebhookServer(config.port, config.token) { hook, req ->
                fire(hook, WebhookEvents.event(hook, req.body, "local", req.method, req.query, req.headers))
            }.also { it.start() }
        }
        if (config.relayEnabled && config.relayBase.isNotEmpty()) {
            relay = RelayClient(config, hooks, { WebhookConfig.lastRelayId(context) }) { hook, msg ->
                WebhookConfig.setLastRelayId(context, msg.id)
                val headers = msg.title?.let { mapOf("title" to it) } ?: emptyMap()
                fire(hook, WebhookEvents.event(hook, msg.message, "relay", headers = headers))
            }.also { it.start() }
        }
    }

    private fun fire(hook: String, event: Map<String, Any?>): Int {
        val matches = TriggerManager.matching("webhook") { it.str("hook") == hook }
        if (matches.isNotEmpty()) handler.post { TriggerManager.fire(context, "webhook", event - "type") { it.str("hook") == hook } }
        return matches.size
    }

    fun stop() {
        server?.stop()
        relay?.stop()
        server = null
        relay = null
        signature = null
        STATUS.value = Status(null, null)
    }

    data class Status(val serverError: String?, val relay: String?)

    companion object {
        val STATUS = MutableStateFlow(Status(null, null))
    }
}
