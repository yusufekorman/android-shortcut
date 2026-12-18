package dev.androidshortcut.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterpreterTest {
    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("fixtures/$name")!!.readText()

    class MemoryStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun set(key: String, json: String) { map[key] = json }
        override fun remove(key: String) { map.remove(key) }
    }

    class FakeHost(private val responses: Map<String, Any?>) : Host {
        val calls = mutableListOf<Pair<String, List<Any?>>>()
        override fun supports(fn: String) = true
        override suspend fun call(fn: String, args: List<Any?>): Any? {
            calls += fn to args
            return responses[fn]
        }
    }

    @Test
    fun semanticsMatchJavaScript() = runTest {
        val ir = IrParser.parse(fixture("semantics.json"))
        val result = Execution.run(ir, FakeHost(emptyMap()), MemoryStore(), mapOf("type" to "manual"))
        assertTrue(result.error ?: "", result.ok)
        val actual = result.logs + "return ${Js.toStr(result.returnValue)}"
        val expected = fixture("semantics.expected.txt").trimEnd().lines()
        expected.zip(actual).forEach { (e, a) -> assertEquals(e, a) }
        assertEquals(expected.size, actual.size)
    }

    @Test
    fun actionsReachHostWithArguments() = runTest {
        val ir = IrParser.parse(fixture("actions.json"))
        assertEquals(listOf("battery", "manual"), ir.triggers.map { it.type })
        val host = FakeHost(
            mapOf(
                "device.batteryLevel" to 12,
                "device.isCharging" to false,
                "http.get" to mapOf("ok" to true, "status" to 200, "json" to mapOf("message" to "merhaba")),
            ),
        )
        val result = Execution.run(ir, host, MemoryStore(), mapOf("type" to "battery", "level" to 12))
        assertTrue(result.error ?: "", result.ok)
        assertEquals(
            listOf("device.batteryLevel", "device.isCharging", "notify", "vibrate", "http.get", "notify", "toast"),
            host.calls.map { it.first },
        )
        assertEquals(listOf("Pil düşük", "%12", mapOf("silent" to true)), host.calls[2].second)
        assertEquals(200.0, host.calls[3].second[0])
        assertEquals(listOf("API", "merhaba"), host.calls[5].second)
        assertEquals(listOf("battery event 12"), host.calls[6].second)
    }

    @Test
    fun runtimeErrorsReportLine() = runTest {
        val json = """
            {"format":"android-shortcut","version":1,"name":"x","triggers":[{"type":"manual"}],"permissions":[],
             "actions":[{"k":"let","name":"a","value":{"k":"lit","v":null},"line":3},
                        {"k":"expr","expr":{"k":"get","obj":{"k":"var","name":"a"},"prop":{"k":"lit","v":"b"}},"line":4}]}
        """.trimIndent()
        val result = Execution.run(IrParser.parse(json), FakeHost(emptyMap()), MemoryStore(), emptyMap())
        assertFalse(result.ok)
        assertEquals(4, result.line)
        assertTrue(result.error!!, result.error!!.contains("null"))
    }

    @Test
    fun infiniteLoopsAreStopped() = runTest {
        val json = """
            {"format":"android-shortcut","version":1,"name":"x","permissions":[],
             "actions":[{"k":"while","cond":{"k":"lit","v":true},"body":[],"line":1}]}
        """.trimIndent()
        val result = Execution.run(IrParser.parse(json), FakeHost(emptyMap()), MemoryStore(), emptyMap(), limits = Limits(maxSteps = 10_000))
        assertFalse(result.ok)
        assertTrue(result.error!!, result.error!!.contains("sınır"))
    }

    @Test
    fun rejectsNewerFormat() {
        try {
            IrParser.parse("""{"format":"android-shortcut","version":99,"name":"x","actions":[]}""")
            throw AssertionError("expected failure")
        } catch (e: IrFormatException) {
            assertTrue(e.message!!.contains("güncelleyin"))
        }
    }
}
