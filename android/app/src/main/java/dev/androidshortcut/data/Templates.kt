package dev.androidshortcut.data

import android.content.Context

data class Template(val id: String, val description: String, val content: String)

/** TypeScript templates bundled from `packages/android-shortcut/templates`. */
object Templates {
    fun list(context: Context): List<Template> = context.assets.list("templates").orEmpty()
        .filter { it.endsWith(".ts") }
        .sorted()
        .map { file ->
            val raw = context.assets.open("templates/$file").bufferedReader().readText()
            val meta = Regex("^// @template\\s+(\\S+)\\s+[—-]\\s+(.+)$", RegexOption.MULTILINE).find(raw)
            Template(
                id = meta?.groupValues?.get(1) ?: file.removeSuffix(".ts"),
                description = meta?.groupValues?.get(2)?.trim() ?: "",
                content = raw.replace(Regex("^// @template.*\\n", RegexOption.MULTILINE), ""),
            )
        }
        .sortedBy { if (it.id == "blank") "" else it.id }

    fun instantiate(t: Template, name: String) = t.content.replace("__NAME__", name.replace("\"", "\\\""))

    val TITLES = mapOf(
        "blank" to "Boş kısayol",
        "battery-alert" to "Pil uyarısı",
        "morning-routine" to "Sabah rutini",
        "wifi-home" to "Eve gelince",
        "headphones-music" to "Kulaklık → müzik",
        "night-mode" to "Gece modu",
        "notification-forward" to "Bildirim iletici",
        "daily-counter" to "Günlük sayaç",
        "webhook" to "Webhook ile çalıştır",
        "quick-menu" to "Hızlı menü",
        "arrive-home" to "Eve varınca (konum)",
        "share-link" to "Sonra oku (paylaş)",
        "ai-assistant" to "Yapay zekâ asistanı",
        "cron-digest" to "Günlük özet (cron + yapay zekâ)",
    )
}
