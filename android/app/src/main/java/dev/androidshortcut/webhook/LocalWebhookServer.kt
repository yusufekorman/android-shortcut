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
    /** Runs the matching shortcuts and builds the response (may block until the run finishes). */
    private val onHook: (hook: String, req: HttpRequest) -> HttpReply,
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
        val reply = try {
            val req = WebhookEvents.readRequest(socket.getInputStream())
            route(req)
        } catch (e: HttpError) {
            HttpReply(e.status, """{"ok":false,"error":${quote(e.message)}}""")
        } catch (e: Exception) {
            HttpReply(400, """{"ok":false,"error":"istek okunamadı"}""")
        }
        val bytes = reply.body.toByteArray()
        val out = socket.getOutputStream()
        val extra = reply.headers.entries.joinToString("") { (k, v) -> "${k.filter { it > ' ' && it != ':' }}: ${v.replace(Regex("[\r\n]"), " ")}\r\n" }
        out.write(
            ("HTTP/1.1 ${reply.status} ${REASONS[reply.status] ?: "Status"}\r\n" +
                "Content-Type: ${reply.contentType}\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\n" + extra +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8),
        )
        out.write(bytes)
        out.flush()
    }

    private fun route(req: HttpRequest): HttpReply {
        if (req.method == "OPTIONS") return HttpReply(204, "")
        val hook = WebhookEvents.hookFromPath(req.path)
            ?: return HttpReply(404, """{"ok":false,"error":"adres /hook/<isim> olmalı"}""")
        if (!WebhookEvents.authorized(req, token)) return HttpReply(401, """{"ok":false,"error":"token geçersiz"}""")
        return onHook(hook, req)
    }

    private fun quote(s: String?) = org.json.JSONObject.quote(s ?: "")

    companion object {
        private const val TAG = "LocalWebhookServer"
        private val REASONS = mapOf(
            200 to "OK", 201 to "Created", 202 to "Accepted", 204 to "No Content", 500 to "Internal Server Error", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found",
            411 to "Length Required", 413 to "Payload Too Large", 431 to "Request Header Fields Too Large",
        )
    }
}
