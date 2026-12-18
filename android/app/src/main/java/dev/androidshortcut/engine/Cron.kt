package dev.androidshortcut.engine

import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * 5-field cron expressions ("minute hour day-of-month month day-of-week").
 * Mirrors `packages/android-shortcut/src/cron.ts`: `*`, ranges, steps, lists,
 * month/day names, macros; day-of-week 0 and 7 are Sunday; when both day
 * fields are restricted, either may match.
 */
class Cron private constructor(
    val minutes: Set<Int>,
    val hours: Set<Int>,
    val days: Set<Int>,
    val months: Set<Int>,
    val weekdays: Set<Int>,
    private val dayRestricted: Boolean,
    private val weekdayRestricted: Boolean,
) {
    /** Next time strictly after [after] (seconds dropped) that matches, or null within ~5 years. */
    fun next(after: ZonedDateTime): ZonedDateTime? {
        var d = after.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
        val limit = after.plusYears(5)
        while (d.isBefore(limit)) {
            if (d.monthValue !in months) { d = d.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).plusMonths(1); continue }
            if (!dayMatches(d)) { d = d.truncatedTo(ChronoUnit.DAYS).plusDays(1); continue }
            if (d.hour !in hours) { d = d.truncatedTo(ChronoUnit.HOURS).plusHours(1); continue }
            if (d.minute !in minutes) { d = d.plusMinutes(1); continue }
            return d
        }
        return null
    }

    private fun dayMatches(d: ZonedDateTime): Boolean {
        val dom = d.dayOfMonth in days
        val dow = (d.dayOfWeek.value % 7) in weekdays // java: Mon=1..Sun=7 → Sun=0
        return if (dayRestricted && weekdayRestricted) dom || dow else dom && dow
    }

    companion object {
        private val MACROS = mapOf(
            "@yearly" to "0 0 1 1 *", "@annually" to "0 0 1 1 *", "@monthly" to "0 0 1 * *",
            "@weekly" to "0 0 * * 0", "@daily" to "0 0 * * *", "@midnight" to "0 0 * * *", "@hourly" to "0 * * * *",
        )
        private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        private val DAYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")

        fun normalize(expr: String): String = expr.trim().lowercase().replace(Regex("\\s+"), " ").let { MACROS[it] ?: it }

        fun parse(expr: String): Cron {
            val parts = normalize(expr).split(" ")
            require(parts.size == 5) { "cron ifadesi 5 alan olmalı" }
            val minutes = field(parts[0], 0, 59, null, 0)
            val hours = field(parts[1], 0, 23, null, 0)
            val days = field(parts[2], 1, 31, null, 0)
            val months = field(parts[3], 1, 12, MONTHS, 1)
            val weekdays = field(parts[4], 0, 7, DAYS, 0).map { if (it == 7) 0 else it }.toSet()
            fun restricted(p: String) = p != "*" && !p.startsWith("*/")
            return Cron(minutes, hours, days, months, weekdays, restricted(parts[2]), restricted(parts[4]))
        }

        fun parseOrNull(expr: String): Cron? = runCatching { parse(expr) }.getOrNull()

        private fun field(text: String, min: Int, max: Int, names: List<String>?, namesFrom: Int): Set<Int> {
            val out = sortedSetOf<Int>()
            for (item in text.split(",")) {
                val bits = item.split("/")
                require(bits.size <= 2 && bits[0].isNotEmpty()) { "geçersiz alan: $text" }
                val step = bits.getOrNull(1)?.toIntOrNull()?.also { require(it > 0) { "geçersiz adım" } } ?: 1
                require(bits.size == 1 || bits[1].toIntOrNull() != null) { "geçersiz adım" }
                fun value(s: String): Int {
                    val n = s.toIntOrNull() ?: names?.indexOf(s)?.takeIf { it >= 0 }?.plus(namesFrom)
                    require(n != null && n in min..max) { "geçersiz değer: $s" }
                    return n
                }
                val range = bits[0]
                val (lo, hi) = when {
                    range == "*" -> min to max
                    "-" in range -> range.split("-").let { (a, b) -> value(a) to value(b) }.also { require(it.first <= it.second) { "ters aralık" } }
                    else -> value(range).let { it to if (bits.size == 2) max else it }
                }
                for (v in lo..hi step step) out += v
            }
            return out
        }

        private val DAY_TR = mapOf("0" to "Paz", "1" to "Pzt", "2" to "Sal", "3" to "Çar", "4" to "Per", "5" to "Cum", "6" to "Cmt", "7" to "Paz",
            "sun" to "Paz", "mon" to "Pzt", "tue" to "Sal", "wed" to "Çar", "thu" to "Per", "fri" to "Cum", "sat" to "Cmt")

        /** Short Turkish summary for common forms; falls back to the expression itself. */
        fun describe(expr: String): String {
            val p = normalize(expr).split(" ")
            if (p.size != 5) return "Cron: $expr"
            val (mi, h, dom, mon, dow) = p
            val simpleTime = mi.toIntOrNull() != null && h.toIntOrNull() != null
            val time = if (simpleTime) "%02d:%02d".format(h.toInt(), mi.toInt()) else null
            if (dom == "*" && mon == "*") {
                if (time != null && dow == "*") return "Her gün $time"
                if (time != null) {
                    val days = dow.split(",").joinToString(", ") { part -> part.split("-").joinToString("–") { DAY_TR[it] ?: it } }
                    return "$days $time"
                }
                if (mi.startsWith("*/") && h == "*" && dow == "*") return "Her ${mi.drop(2)} dakikada"
                if (mi == "0" && h == "*" && dow == "*") return "Her saat başı"
            }
            if (time != null && dom.toIntOrNull() != null && mon == "*" && dow == "*") return "Her ayın $dom. günü $time"
            return "Cron: ${p.joinToString(" ")}"
        }
    }
}
