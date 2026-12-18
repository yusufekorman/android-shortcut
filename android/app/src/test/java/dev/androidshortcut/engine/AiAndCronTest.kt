package dev.androidshortcut.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class AiAndCronTest {
    private fun fixture(name: String): String = javaClass.classLoader!!.getResource("fixtures/$name")!!.readText()

    /** Scripted model: returns the queued responses in order and records each request body. */
    class FakeAi(private val replies: ArrayDeque<Map<String, Any?>>, private val blocked: Set<String> = emptySet()) : AiBackend {
        val requests = mutableListOf<Map<String, Any?>>()
        val urls = mutableListOf<String?>()
        override val defaultModel = "default/model"
        override fun toolAllowed(name: String) = name !in blocked
        override suspend fun chat(body: Map<String, Any?>, baseUrl: String?, apiKey: String?): Map<String, Any?> {
            // copy: the agent keeps appending to the same message list
            requests += Json.parse(Json.stringify(body)) as Map<String, Any?>
            urls += baseUrl
            return replies.removeFirst()
        }
    }

    class AiHost(override val ai: AiBackend, private val values: Map<String, Any?>) : Host {
        val calls = mutableListOf<Pair<String, List<Any?>>>()
        override fun supports(fn: String) = true
        override suspend fun call(fn: String, args: List<Any?>): Any? {
            calls += fn to args
            return values[fn]
        }
    }

    private fun toolCall(id: String, name: String, args: String) =
        mapOf("id" to id, "type" to "function", "function" to mapOf("name" to name, "arguments" to args))

    private fun reply(content: String?, vararg calls: Map<String, Any?>) =
        mapOf("choices" to listOf(mapOf("message" to mapOf("role" to "assistant", "content" to content, "tool_calls" to calls.toList().ifEmpty { null }))))

    @Test
    fun toolLoopRunsBuiltinAndScriptTools() = runTest {
        val ir = IrParser.parse(fixture("ai.json"))
        assertEquals(listOf("AI_URL"), ir.env)
        assertEquals(listOf("device.batteryLevel", "notify"), ir.aiTools)
        val ai = FakeAi(
            ArrayDeque(
                listOf(
                    reply(null, toolCall("c1", "device_batteryLevel", "{}"), toolCall("c2", "hava_durumu", "{\"sehir\":\"İzmir\"}")),
                    reply(null, toolCall("c3", "notify", "{\"title\":\"Pil 55\"}")),
                    reply("Pil %55, İzmir 21°"),
                    reply("```json\n{\"puan\": 7}\n```"),
                ),
            ),
        )
        val host = AiHost(ai, mapOf("env.get" to "http://x/v1", "device.batteryLevel" to 55.0))
        val result = Execution.run(ir, host, InterpreterTest.MemoryStore(), mapOf("type" to "cron"))
        assertTrue(result.error ?: "", result.ok)
        assertEquals("Pil %55, İzmir 21°", result.returnValue)
        assertTrue(result.logs.toString(), result.logs.contains("7"))

        // host saw the env read, the battery query and the notification with positional args
        assertEquals(listOf("env.get", "device.batteryLevel", "notify"), host.calls.map { it.first })
        assertEquals(listOf("Pil 55"), host.calls[2].second)

        val first = ai.requests[0]
        assertEquals("test/model", first["model"])
        assertEquals("http://x/v1", ai.urls[0])
        val toolNames = (first["tools"] as List<*>).map { ((it as Map<*, *>)["function"] as Map<*, *>)["name"] }
        assertEquals(listOf("device_batteryLevel", "notify", "hava_durumu"), toolNames)
        val notifySchema = (((first["tools"] as List<*>)[1] as Map<*, *>)["function"] as Map<*, *>)["parameters"] as Map<*, *>
        assertEquals(listOf("title"), notifySchema["required"])

        // tool results were sent back in order with their ids
        val msgs = ai.requests[1]["messages"] as List<*>
        val toolMsgs = msgs.filterIsInstance<Map<*, *>>().filter { it["role"] == "tool" }
        assertEquals(listOf("c1", "c2"), toolMsgs.map { it["tool_call_id"] })
        assertEquals("55", toolMsgs[0]["content"])
        assertEquals("{\"sehir\":\"İzmir\",\"derece\":21}", toolMsgs[1]["content"])
        assertEquals("system", (msgs[0] as Map<*, *>)["role"])

        // ai.ask: default model, json mode
        val ask = ai.requests[3]
        assertEquals("default/model", ask["model"])
        assertEquals(mapOf("type" to "json_object"), ask["response_format"])
        assertFalse(ask.containsKey("tools"))
    }

    @Test
    fun blockedToolsAreNotOfferedAndErrorsAreReported() = runTest {
        val ir = IrParser.parse(fixture("ai.json"))
        val ai = FakeAi(
            ArrayDeque(listOf(reply(null, toolCall("c1", "notify", "{}")), mapOf("error" to mapOf("message" to "rate limited")))),
            blocked = setOf("notify"),
        )
        val result = Execution.run(ir, AiHost(ai, emptyMap()), InterpreterTest.MemoryStore(), mapOf("type" to "manual"))
        assertFalse(result.ok)
        assertEquals("Yapay zekâ hatası: rate limited", result.error)
        val names = (ai.requests[0]["tools"] as List<*>).map { ((it as Map<*, *>)["function"] as Map<*, *>)["name"] }
        assertEquals(listOf("device_batteryLevel", "hava_durumu"), names)
        val toolMsg = (ai.requests[1]["messages"] as List<*>).filterIsInstance<Map<*, *>>().last()
        assertTrue(toolMsg["content"].toString(), toolMsg["content"].toString().contains("Unknown tool"))
    }

    private val zone = ZoneId.of("Europe/Istanbul")
    private fun at(s: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(s), zone)
    private fun next(expr: String, from: String) = Cron.parse(expr).next(at(from))?.toLocalDateTime().toString()

    @Test
    fun cronMatchesTheCompiler() {
        // same cases as packages/android-shortcut/test/compiler.test.ts
        assertEquals("2026-03-02T10:15", next("*/15 * * * *", "2026-03-02T10:07:30"))
        assertEquals("2026-03-09T08:30", next("30 8 * * mon-fri", "2026-03-06T09:00"))
        assertEquals("2026-02-01T00:00", next("0 0 1 * *", "2026-01-31T12:00"))
        assertEquals("2028-02-29T12:00", next("0 12 29 2 *", "2026-03-01T00:00"))
        assertEquals("2026-03-06T09:00", next("0 9 13 * 5", "2026-03-01T00:00"))
        assertEquals("2026-03-08T09:00", next("0 9 * * 7", "2026-03-02T00:00"))
        assertEquals("2026-03-02T00:00", next("@daily", "2026-03-01T23:59"))
        assertEquals("Pzt–Cum 08:30", Cron.describe("30 8 * * mon-fri"))
        assertEquals("Her 15 dakikada", Cron.describe("*/15 * * * *"))
        assertEquals(null, Cron.parseOrNull("61 * * * *"))
    }
}
