package dev.androidshortcut.webhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WebhookNetworkTest {
    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun post(url: String, body: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream).bufferedReader().readText()
        return code to text
    }

    @Test
    fun localServerFiresHooks() {
        val port = freePort()
        val got = CopyOnWriteArrayList<Pair<String, String>>()
        val server = LocalWebhookServer(port, "tok") { hook, req ->
            got += hook to req.body
            if (hook == "kapi") HttpReply.fromReturn(mapOf("status" to 201.0, "body" to "Hoş geldin", "headers" to mapOf("X-Kim" to "Ali")))
            else HttpReply.json(404, mapOf("ok" to false))
        }
        server.start()
        try {
            Thread.sleep(300)
            val base = "http://127.0.0.1:$port"
            assertEquals(201 to "Hoş geldin", post("$base/hook/kapi?token=tok", """{"kim":"Ali"}"""))
            val c = URL("$base/hook/kapi?token=tok").openConnection() as HttpURLConnection
            assertEquals("Ali", c.getHeaderField("X-Kim"))
            assertEquals("text/plain; charset=utf-8", c.contentType)
            assertEquals(401, post("$base/hook/kapi?token=yanlis", "x").first)
            assertEquals(404, post("$base/hook/yok?token=tok", "x").first)
            assertEquals(404, post("$base/baska/yol?token=tok", "x").first)
            assertEquals(listOf("kapi" to """{"kim":"Ali"}""", "kapi" to "", "yok" to "x"), got.toList())
        } finally {
            server.stop()
        }
    }

    @Test
    fun relayClientReadsNtfyStreamAndResumesFromLastId() {
        val requests = CopyOnWriteArrayList<String>()
        val stream = ("""{"id":"o","time":1,"event":"open","topic":"sec-kapi,sec-isik"}""" + "\n" +
            """{"id":"m1","time":1,"event":"message","topic":"sec-kapi","message":"{\"kim\":\"Ali\"}"}""" + "\n" +
            """{"id":"k","time":1,"event":"keepalive","topic":"sec-kapi"}""" + "\n" +
            """{"id":"m2","time":1,"event":"message","topic":"sec-isik","message":"ac","title":"lamba"}""" + "\n")
        val http = ServerSocket(0)
        Thread {
            while (!http.isClosed) {
                val socket = runCatching { http.accept() }.getOrNull() ?: break
                socket.use {
                    val req = WebhookEvents.readRequest(it.getInputStream())
                    requests += req.path + (if (req.query.isEmpty()) "" else "?" + req.query.entries.joinToString("&") { e -> "${e.key}=${e.value}" }) +
                        " auth=" + req.headers["authorization"]
                    it.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/x-ndjson\r\nConnection: close\r\n\r\n" + stream).toByteArray())
                }
            }
        }.apply { isDaemon = true }.start()
        val got = CopyOnWriteArrayList<String>()
        val latch = CountDownLatch(3)
        var last: String? = null
        val config = WebhookConfig(relayEnabled = true, relayServer = "http://127.0.0.1:${http.localPort}/", relaySecret = "sec", relayToken = "rt")
        val client = RelayClient(config, linkedSetOf("kapi", "isik"), { last }) { hook, msg ->
            last = msg.id
            got += "$hook:${msg.message}"
            latch.countDown()
        }
        client.start()
        try {
            assertTrue("messages expected", latch.await(10, TimeUnit.SECONDS))
            assertEquals(listOf("kapi:{\"kim\":\"Ali\"}", "isik:ac", "kapi:{\"kim\":\"Ali\"}"), got.take(3))
            assertEquals("/sec-kapi,sec-isik/json auth=Bearer rt", requests[0])
            assertEquals("/sec-kapi,sec-isik/json?since=m2 auth=Bearer rt", requests[1]) // reconnect resumes after the last message
        } finally {
            client.stop()
            http.close()
        }
    }
}
