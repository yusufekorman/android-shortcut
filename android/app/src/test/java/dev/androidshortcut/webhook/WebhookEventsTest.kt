package dev.androidshortcut.webhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WebhookEventsTest {
    private fun req(raw: String) = WebhookEvents.readRequest(raw.replace("\n", "\r\n").byteInputStream())

    @Test
    fun parsesPostWithBodyQueryAndHeaders() {
        val body = """{"kim":"Ayşe"}"""
        val r = WebhookEvents.readRequest(
            ("POST /hook/kapi-zili?token=abc&x=1%202 HTTP/1.1\r\nHost: 192.168.1.5\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${body.toByteArray().size}\r\n\r\n$body").byteInputStream(),
        )
        assertEquals("POST", r.method)
        assertEquals("kapi-zili", WebhookEvents.hookFromPath(r.path))
        assertEquals(mapOf("token" to "abc", "x" to "1 2"), r.query)
        assertEquals("application/json", r.headers["content-type"])
        assertEquals(body, r.body)

        val event = WebhookEvents.event("kapi-zili", r.body, "local", r.method, r.query, r.headers)
        assertEquals(mapOf("kim" to "Ayşe"), event["json"])
        assertEquals(mapOf("x" to "1 2"), event["query"]) // token is not exposed to the script
    }

    @Test
    fun checksToken() {
        val ok = req("GET /hook/a?token=s3cret HTTP/1.1\nHost: x\n\n")
        assertTrue(WebhookEvents.authorized(ok, "s3cret"))
        assertFalse(WebhookEvents.authorized(ok, "other"))
        val bearer = req("POST /hook/a HTTP/1.1\nAuthorization: Bearer s3cret\nContent-Length: 0\n\n")
        assertTrue(WebhookEvents.authorized(bearer, "s3cret"))
        assertFalse(WebhookEvents.authorized(req("POST /hook/a HTTP/1.1\n\n"), "s3cret"))
    }

    @Test
    fun rejectsBadRequests() {
        fun status(raw: String) = try {
            req(raw); 0
        } catch (e: HttpError) {
            e.status
        }
        assertEquals(400, status("NOPE\n\n"))
        assertEquals(413, status("POST /hook/a HTTP/1.1\nContent-Length: 999999\n\n"))
        assertEquals(411, status("POST /hook/a HTTP/1.1\nTransfer-Encoding: chunked\n\n"))
        assertNull(WebhookEvents.hookFromPath("/hook/Kapı"))
        assertNull(WebhookEvents.hookFromPath("/hook/a/b"))
        assertEquals("abc", WebhookEvents.hookFromPath("/abc"))
    }

    @Test
    fun plainTextBodyHasNoJson() {
        assertNull(WebhookEvents.event("a", "merhaba", "relay")["json"])
        assertNull(WebhookEvents.event("a", "{bozuk", "relay")["json"])
    }

    @Test
    fun parsesNtfyStream() {
        assertNull(WebhookEvents.parseRelayLine("""{"id":"x","time":1,"event":"open","topic":"s-a"}"""))
        assertNull(WebhookEvents.parseRelayLine("""{"id":"y","time":1,"event":"keepalive","topic":"s-a"}"""))
        assertNull(WebhookEvents.parseRelayLine("not json"))
        val m = WebhookEvents.parseRelayLine("""{"id":"z1","time":1,"event":"message","topic":"s-kapi","message":"{\"kim\":\"Ali\"}","title":"t"}""")
            ?: return fail("message expected")
        assertEquals("z1", m.id)
        assertEquals("s-kapi", m.topic)
        assertEquals("""{"kim":"Ali"}""", m.message)
        assertEquals("t", m.title)
    }
}
