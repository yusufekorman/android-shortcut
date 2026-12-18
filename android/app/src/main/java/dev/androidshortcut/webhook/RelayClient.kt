package dev.androidshortcut.webhook

import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Subscribes to the relay (ntfy JSON stream) and reports every message:
 * `GET <server>/<topic1>,<topic2>/json?since=<last id>`. Reconnects with backoff.
 */
class RelayClient(
    private val config: WebhookConfig,
    private val hooks: Set<String>,
    private val lastId: () -> String?,
    private val onMessage: (hook: String, msg: WebhookEvents.RelayMessage) -> Unit,
) {
    @Volatile private var running = false
    @Volatile private var connection: HttpURLConnection? = null
    private var thread: Thread? = null
    @Volatile var status: String = "Bağlanıyor…"
        private set(value) {
            field = value
            WebhookHub.STATUS.value = WebhookHub.STATUS.value.copy(relay = value)
        }

    fun start() {
        if (hooks.isEmpty()) return
        running = true
        thread = Thread(::loop, "webhook-relay").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        connection?.disconnect()
        thread?.interrupt()
    }

    private fun loop() {
        var delay = 2_000L
        val prefix = "${config.relaySecret}-"
        val topics = hooks.joinToString(",") { config.relayTopic(it) }
        while (running) {
            try {
                val since = lastId()?.let { "?since=" + URLEncoder.encode(it, "UTF-8") } ?: ""
                val conn = URL("${config.relayBase}/$topics/json$since").openConnection() as HttpURLConnection
                connection = conn
                conn.connectTimeout = 15_000
                conn.readTimeout = 90_000
                conn.setRequestProperty("Accept", "application/x-ndjson")
                if (config.relayToken.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${config.relayToken}")
                val code = conn.responseCode
                if (code != 200) throw IOException("HTTP $code")
                status = "Bağlı"
                delay = 2_000L
                conn.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (!running) break
                        val msg = WebhookEvents.parseRelayLine(line) ?: continue
                        if (!msg.topic.startsWith(prefix)) continue
                        onMessage(msg.topic.removePrefix(prefix), msg)
                    }
                }
                status = "Bağlantı kapandı, yeniden bağlanıyor…"
            } catch (e: Exception) {
                if (!running) break
                status = "Bağlanamadı (${e.message ?: e.javaClass.simpleName}), yeniden denenecek"
                Log.w(TAG, status)
            } finally {
                connection?.disconnect()
                connection = null
            }
            try {
                Thread.sleep(delay)
            } catch (e: InterruptedException) {
                break
            }
            delay = (delay * 2).coerceAtMost(60_000L)
        }
    }

    companion object {
        private const val TAG = "RelayClient"
    }
}
