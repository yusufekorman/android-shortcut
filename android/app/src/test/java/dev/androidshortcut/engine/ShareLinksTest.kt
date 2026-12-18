package dev.androidshortcut.engine

import dev.androidshortcut.data.ShareLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class ShareLinksTest {
    private fun query(link: String): Map<String, String> =
        URI(link).rawQuery.split("&").associate { it.substringBefore("=") to it.substringAfter("=") }

    @Test
    fun decodesLinksProducedByTheCli() {
        val link = javaClass.classLoader!!.getResource("fixtures/cli-link.txt")!!.readText().trim()
        val q = query(link)
        val json = ShareLinks.decode(q.getValue("d"), q["z"] == "1")
        val ir = IrParser.parse(json)
        assertEquals("Pil uyarısı", ir.name)
        assertEquals(listOf("battery", "charging"), ir.triggers.map { it.type })
        assertTrue(ir.source!!.contains("export default shortcut"))
    }

    @Test
    fun roundTrip() {
        val json = """{"format":"android-shortcut","version":1,"name":"Çay ☕","actions":[]}"""
        val q = query(ShareLinks.encode(json))
        assertEquals(json, ShareLinks.decode(q.getValue("d"), q["z"] == "1"))
    }
}
