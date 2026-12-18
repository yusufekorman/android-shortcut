package dev.androidshortcut.webhook

import dev.androidshortcut.engine.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder

/** A parsed HTTP request (just enough of HTTP/1.1 for webhooks). */
data class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: String,
)

class HttpError(val status: Int, message: String) : Exception(message)

/** Response of the local webhook server. */
data class HttpReply(
    val status: Int,
    val body: String,
    val contentType: String = "application/json; charset=utf-8",
    val headers: Map<String, String> = emptyMap(),
) {
    companion object {
        fun json(status: Int, value: Any?) = HttpReply(status, dev.androidshortcut.engine.Json.stringify(value))

        private val RESPONSE_KEYS = setOf("status", "body", "headers")

        /**
         * Turns a shortcut's `return` value into the HTTP response:
         *  - null → 200 {"ok":true}; a string → text/plain; other values → JSON
         *  - `{ status?, body?, headers? }` → full control
         */
        fun fromReturn(value: Any?): HttpReply {
            if (value is Map<*, *> && value.isNotEmpty() && value.keys.all { it in RESPONSE_KEYS } &&
                (value["status"] == null || value["status"] is Number) && (value["headers"] == null || value["headers"] is Map<*, *>)
            ) {
                val status = (value["status"] as? Number)?.toInt()?.takeIf { it in 100..599 } ?: 200
                val headers = (value["headers"] as? Map<*, *>)?.entries
                    ?.associate { (k, v) -> k.toString() to dev.androidshortcut.engine.Js.toStr(v) }
                    ?.filterKeys { it.lowercase() !in setOf("content-length", "connection", "transfer-encoding") }
                    .orEmpty()
                val body = value["body"]
                val base = if (body == null) HttpReply(status, "") else fromReturn(body).copy(status = status)
                val type = headers.entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }?.value
                return base.copy(contentType = type ?: base.contentType, headers = headers.filterKeys { !it.equals("content-type", ignoreCase = true) })
            }
            return when (value) {
                null -> json(200, mapOf("ok" to true))
                is String -> HttpReply(200, value, "text/plain; charset=utf-8")
                else -> json(200, value)
            }
        }
    }
}

object WebhookEvents {
    const val MAX_BODY = 64 * 1024
    private const val MAX_HEADER = 16 * 1024
    val HOOK_NAME = Regex("^[a-z0-9][a-z0-9_-]{0,39}$")

    /** Reads one request from [input]. Throws [HttpError] for malformed or oversized requests. */
    fun readRequest(input: InputStream): HttpRequest {
        val stream = if (input is BufferedInputStream) input else BufferedInputStream(input)
        val head = readHead(stream)
        val lines = head.split("\r\n")
        val parts = lines.first().split(" ")
        if (parts.size < 3 || !parts[2].startsWith("HTTP/")) throw HttpError(400, "Geçersiz istek satırı")
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            if (line.isEmpty()) continue
            val i = line.indexOf(':')
            if (i <= 0) throw HttpError(400, "Geçersiz başlık")
            headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            throw HttpError(411, "Content-Length gerekli")
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0) throw HttpError(400, "Geçersiz Content-Length")
        if (length > MAX_BODY) throw HttpError(413, "Gövde en fazla 64 KB olabilir")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = stream.read(body, read, length - read)
            if (n < 0) throw HttpError(400, "Gövde eksik")
            read += n
        }
        val target = parts[1]
        val q = target.indexOf('?')
        val path = if (q >= 0) target.substring(0, q) else target
        val query = if (q >= 0) parseQuery(target.substring(q + 1)) else emptyMap()
        return HttpRequest(parts[0].uppercase(), decode(path), query, headers, String(body, Charsets.UTF_8))
    }

    private fun readHead(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        var matched = 0
        val end = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (matched < 4) {
            val b = stream.read()
            if (b < 0) throw HttpError(400, "Bağlantı erken kapandı")
            out.write(b)
            if (out.size() > MAX_HEADER) throw HttpError(431, "Başlıklar çok büyük")
            matched = if (b.toByte() == end[matched]) matched + 1 else if (b.toByte() == end[0]) 1 else 0
        }
        return out.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r\n\r\n")
    }

    fun parseQuery(q: String): Map<String, String> = q.split('&').filter { it.isNotEmpty() }.associate { pair ->
        val i = pair.indexOf('=')
        if (i < 0) decode(pair) to "" else decode(pair.substring(0, i)) to decode(pair.substring(i + 1))
    }

    private fun decode(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** Hook name for `/hook/<name>` (also accepts `/<name>`), or null. */
    fun hookFromPath(path: String): String? {
        val name = path.trim('/').removePrefix("hook/").takeIf { '/' !in it } ?: return null
        return name.takeIf { HOOK_NAME.matches(it) }
    }

    /** Constant-time token check: `?token=` or `Authorization: Bearer`. */
    fun authorized(req: HttpRequest, token: String): Boolean {
        val given = req.query["token"] ?: req.headers["authorization"]?.removePrefix("Bearer ")?.trim() ?: return false
        return java.security.MessageDigest.isEqual(given.toByteArray(), token.toByteArray())
    }

    /** The `event` object passed to `run(event)`. */
    fun event(hook: String, body: String, source: String, method: String = "POST", query: Map<String, String> = emptyMap(), headers: Map<String, String> = emptyMap()): Map<String, Any?> =
        mapOf(
            "type" to "webhook",
            "hook" to hook,
            "body" to body,
            "json" to parseJsonOrNull(body),
            "method" to method,
            "query" to LinkedHashMap<String, Any?>(query.filterKeys { it != "token" }),
            "headers" to LinkedHashMap<String, Any?>(headers.filterKeys { it != "authorization" }),
            "source" to source,
        )

    private fun parseJsonOrNull(body: String): Any? {
        val t = body.trim()
        if (t.isEmpty() || (t[0] != '{' && t[0] != '[')) return null
        return runCatching { Json.parse(t) }.getOrNull()
    }

    /** A message of an ntfy JSON stream line, or null for open/keepalive/other events. */
    data class RelayMessage(val id: String, val topic: String, val message: String, val title: String?)

    fun parseRelayLine(line: String): RelayMessage? {
        if (line.isBlank()) return null
        val obj = runCatching { Json.parse(line) }.getOrNull() as? Map<*, *> ?: return null
        if (obj["event"] != "message") return null
        val id = obj["id"] as? String ?: return null
        val topic = obj["topic"] as? String ?: return null
        return RelayMessage(id, topic, obj["message"] as? String ?: "", obj["title"] as? String)
    }
}
