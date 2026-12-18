package dev.androidshortcut.webhook

import android.util.Log
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Tiny HTTP server for webhooks from the same network:
 * `POST http://<phone-ip>:<port>/hook/<name>?token=<token>` → 202 `{"ok":true,"matched":n}`.
 */
class LocalWebhookServer(
    private val port: Int,
    private val token: String,
    /** Fires matching shortcuts; returns how many matched. */
    private val onHook: (hook: String, req: HttpRequest) -> Int,
) {
    private var server: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(4)
    @Volatile var error: String? = null
        private set(value) {
            field = value
            WebhookHub.STATUS.value = WebhookHub.STATUS.value.copy(serverError = value)
        }

    fun start() {
        Thread({
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(port))
                server = s
                while (!s.isClosed) {
                    val client = s.accept()
                    pool.execute { handle(client) }
                }
            } catch (e: IOException) {
                if (server?.isClosed != true) {
                    error = "Port $port açılamadı: ${e.message}"
                    Log.w(TAG, error!!)
                }
            }
        }, "webhook-server").apply { isDaemon = true }.start()
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        pool.shutdownNow()
    }

    private fun handle(socket: Socket) = socket.use {
        socket.soTimeout = 10_000
        val (status, body) = try {
            val req = WebhookEvents.readRequest(socket.getInputStream())
            route(req)
        } catch (e: HttpError) {
            e.status to """{"ok":false,"error":${quote(e.message)}}"""
        } catch (e: Exception) {
            400 to """{"ok":false,"error":"istek okunamadı"}"""
        }
        val bytes = body.toByteArray()
        val out = socket.getOutputStream()
        out.write(
            ("HTTP/1.1 $status ${REASONS[status] ?: "Status"}\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Connection: close\r\n\r\n").toByteArray(),
        )
        out.write(bytes)
        out.flush()
    }

    private fun route(req: HttpRequest): Pair<Int, String> {
        if (req.method == "OPTIONS") return 204 to ""
        val hook = WebhookEvents.hookFromPath(req.path)
            ?: return 404 to """{"ok":false,"error":"adres /hook/<isim> olmalı"}"""
        if (!WebhookEvents.authorized(req, token)) return 401 to """{"ok":false,"error":"token geçersiz"}"""
        val matched = onHook(hook, req)
        return if (matched == 0) {
            404 to """{"ok":false,"error":"'$hook' webhook'unu dinleyen etkin kısayol yok"}"""
        } else {
            202 to """{"ok":true,"matched":$matched}"""
        }
    }

    private fun quote(s: String?) = org.json.JSONObject.quote(s ?: "")

    companion object {
        private const val TAG = "LocalWebhookServer"
        private val REASONS = mapOf(
            202 to "Accepted", 204 to "No Content", 400 to "Bad Request", 401 to "Unauthorized", 404 to "Not Found",
            411 to "Length Required", 413 to "Payload Too Large", 431 to "Request Header Fields Too Large",
        )
    }
}
