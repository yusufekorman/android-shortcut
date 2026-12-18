package dev.androidshortcut.engine

import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Platform-independent built-ins: JS globals, `date.*`, `storage.*`, `log`, `wait`.
 * Everything here is unit-testable on the JVM.
 */
class CoreFunctions(
    private val store: KeyValueStore,
    private val logger: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val names = setOf(
        "Math.round", "Math.floor", "Math.ceil", "Math.abs", "Math.min", "Math.max", "Math.random", "Math.sqrt", "Math.pow",
        "JSON.stringify", "JSON.parse", "Number", "String", "Boolean", "parseInt", "parseFloat", "isNaN",
        "Object.keys", "Object.values", "Array.isArray", "Date.now",
        "date.now", "date.format", "date.hour", "date.minute", "date.weekday",
        "storage.get", "storage.set", "storage.remove",
        "log", "wait",
    )

    fun supports(fn: String) = fn in names

    suspend fun call(fn: String, a: List<Any?>): Any? {
        fun num(i: Int) = Js.toNumber(a.getOrNull(i))
        fun str(i: Int) = Js.toStr(a.getOrNull(i))
        return when (fn) {
            "Math.round" -> num(0).let { if (it.isNaN() || it.isInfinite()) it else floor(it + 0.5) }
            "Math.floor" -> floor(num(0))
            "Math.ceil" -> ceil(num(0))
            "Math.abs" -> kotlin.math.abs(num(0))
            "Math.min" -> a.map(Js::toNumber).reduce { x, y -> if (x.isNaN() || y.isNaN()) Double.NaN else min(x, y) }
            "Math.max" -> a.map(Js::toNumber).reduce { x, y -> if (x.isNaN() || y.isNaN()) Double.NaN else max(x, y) }
            "Math.random" -> Math.random()
            "Math.sqrt" -> kotlin.math.sqrt(num(0))
            "Math.pow" -> Math.pow(num(0), num(1))
            "JSON.stringify" -> Json.stringify(a.getOrNull(0), indent = a.getOrNull(2)?.let { Js.toNumber(it).toInt().coerceIn(0, 10) } ?: 0)
            "JSON.parse" -> Json.parse(str(0))
            "Number" -> num(0)
            "String" -> str(0)
            "Boolean" -> Js.truthy(a.getOrNull(0))
            "parseInt" -> parseInt(str(0), a.getOrNull(1)?.let { Js.toNumber(it).toInt() } ?: 10)
            "parseFloat" -> Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?").find(str(0).trim())?.value?.toDouble() ?: Double.NaN
            "isNaN" -> num(0).isNaN()
            "Object.keys" -> when (val o = a.getOrNull(0)) {
                is Map<*, *> -> o.keys.mapTo(ArrayList<Any?>()) { it.toString() }
                is List<*> -> o.indices.mapTo(ArrayList<Any?>()) { it.toString() }
                else -> ArrayList<Any?>()
            }
            "Object.values" -> when (val o = a.getOrNull(0)) {
                is Map<*, *> -> ArrayList<Any?>(o.values)
                is List<*> -> ArrayList<Any?>(o)
                else -> ArrayList<Any?>()
            }
            "Array.isArray" -> a.getOrNull(0) is List<*>
            "Date.now", "date.now" -> clock().toDouble()
            "date.format" -> {
                val pattern = str(0)
                val ms = a.getOrNull(1)?.let { Js.toNumber(it).toLong() } ?: clock()
                try {
                    DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(Instant.ofEpochMilli(ms).atZone(zone()))
                } catch (e: IllegalArgumentException) {
                    throw ScriptError("Geçersiz tarih kalıbı '$pattern': ${e.message}")
                }
            }
            "date.hour" -> now().hour.toDouble()
            "date.minute" -> now().minute.toDouble()
            "date.weekday" -> WEEKDAYS[now().dayOfWeek.value - 1]
            "storage.get" -> store.get(str(0))?.let { Json.parse(it) } ?: a.getOrNull(1)
            "storage.set" -> {
                store.set(str(0), Json.stringify(a.getOrNull(1)))
                null
            }
            "storage.remove" -> {
                store.remove(str(0))
                null
            }
            "log" -> {
                logger(a.joinToString(" ") { if (it is String) it else if (it is Map<*, *> || it is List<*>) Json.stringify(it) else Js.toStr(it) })
                null
            }
            "wait" -> {
                val ms = num(0)
                if (ms > 0) delay(ms.roundToLong().coerceAtMost(6 * 60 * 60 * 1000L))
                null
            }
            else -> throw ScriptError("'$fn' desteklenmiyor")
        }
    }

    private fun now() = Instant.ofEpochMilli(clock()).atZone(zone())

    private fun parseInt(s: String, radix: Int): Double {
        val t = s.trim()
        val r = if (radix == 0) 10 else radix
        if (r !in 2..36) return Double.NaN
        val m = Regex("^[+-]?[0-9a-zA-Z]+").find(t)?.value ?: return Double.NaN
        val sign = if (m.startsWith("-")) -1 else 1
        val digits = m.trimStart('+', '-').let { if (r == 16) it.removePrefix("0x").removePrefix("0X") else it }
        var result = 0.0
        var any = false
        for (ch in digits) {
            val d = Character.digit(ch, r)
            if (d < 0) break
            result = result * r + d
            any = true
        }
        return if (any) sign * result else Double.NaN
    }

    companion object {
        val WEEKDAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    }
}

/** Methods on runtime values (`"x".toUpperCase()`, `list.push(1)`...). */
object Methods {
    @Suppress("UNCHECKED_CAST")
    fun call(obj: Any?, name: String, a: List<Any?>): Any? {
        fun str(i: Int) = Js.toStr(a.getOrNull(i))
        fun int(i: Int, def: Int): Int = a.getOrNull(i)?.let { Js.toNumber(it).let { d -> if (d.isNaN()) 0 else d.toInt() } } ?: def
        fun rel(i: Int, len: Int): Int = if (i < 0) max(len + i, 0) else min(i, len)

        if (obj == null) throw ScriptError("null değerin .$name() metodu çağrılamaz")
        if (name == "toString") return if (obj is Double && a.isNotEmpty()) java.lang.Long.toString(obj.toLong(), int(0, 10)) else Js.toStr(obj)

        when (obj) {
            is String -> return when (name) {
                "toUpperCase" -> obj.uppercase(Locale.ROOT)
                "toLowerCase" -> obj.lowercase(Locale.ROOT)
                "trim" -> obj.trim()
                "includes" -> obj.contains(str(0))
                "startsWith" -> obj.startsWith(str(0))
                "endsWith" -> obj.endsWith(str(0))
                "split" -> (if (a.isEmpty() || a[0] == null) listOf(obj) else if (str(0).isEmpty()) obj.map { it.toString() } else obj.split(str(0))).toMutableList<Any?>()
                "replace" -> obj.replaceFirst(str(0), str(1))
                "replaceAll" -> obj.replace(str(0), str(1))
                "slice" -> { val s = rel(int(0, 0), obj.length); val e = rel(int(1, obj.length), obj.length); if (s < e) obj.substring(s, e) else "" }
                "substring" -> { val s = int(0, 0).coerceIn(0, obj.length); val e = int(1, obj.length).coerceIn(0, obj.length); obj.substring(min(s, e), max(s, e)) }
                "indexOf" -> obj.indexOf(str(0)).toDouble()
                "padStart" -> obj.padStart(int(0, 0), (a.getOrNull(1)?.let { Js.toStr(it) } ?: " ").ifEmpty { " " }.first())
                "padEnd" -> obj.padEnd(int(0, 0), (a.getOrNull(1)?.let { Js.toStr(it) } ?: " ").ifEmpty { " " }.first())
                "repeat" -> int(0, 0).let { n -> if (n < 0 || n > 100_000) throw ScriptError("Geçersiz tekrar sayısı") else obj.repeat(n) }
                "charAt" -> obj.getOrNull(int(0, 0))?.toString() ?: ""
                "at" -> obj.getOrNull(int(0, 0).let { if (it < 0) obj.length + it else it })?.toString()
                "concat" -> obj + a.joinToString("") { Js.toStr(it) }
                else -> throw ScriptError("Metinlerde .$name() desteklenmiyor")
            }
            is MutableList<*> -> {
                val list = obj as MutableList<Any?>
                return when (name) {
                    "push" -> { list.addAll(a); list.size.toDouble() }
                    "pop" -> if (list.isEmpty()) null else list.removeAt(list.size - 1)
                    "shift" -> if (list.isEmpty()) null else list.removeAt(0)
                    "unshift" -> { list.addAll(0, a); list.size.toDouble() }
                    "join" -> list.joinToString(a.getOrNull(0)?.let { Js.toStr(it) } ?: ",") { if (it == null) "" else Js.toStr(it) }
                    "reverse" -> { list.reverse(); list }
                    "sort" -> { list.sortWith(compareBy<Any?> { it == null }.thenBy { if (it == null) "" else Js.toStr(it) }); list }
                    "includes" -> list.any { Js.strictEquals(it, a.getOrNull(0)) }
                    "indexOf" -> list.indexOfFirst { Js.strictEquals(it, a.getOrNull(0)) }.toDouble()
                    "slice" -> { val s = rel(int(0, 0), list.size); val e = rel(int(1, list.size), list.size); if (s < e) ArrayList(list.subList(s, e)) else ArrayList() }
                    "concat" -> ArrayList(list).also { r -> a.forEach { if (it is List<*>) r.addAll(it) else r.add(it) } }
                    "at" -> list.getOrNull(int(0, 0).let { if (it < 0) list.size + it else it })
                    else -> throw ScriptError("Dizilerde .$name() desteklenmiyor")
                }
            }
            is Double -> return when (name) {
                "toFixed" -> String.format(Locale.US, "%.${int(0, 0).coerceIn(0, 20)}f", obj)
                else -> throw ScriptError("Sayılarda .$name() desteklenmiyor")
            }
        }
        throw ScriptError("${Js.typeOf(obj)} değerinde .$name() desteklenmiyor")
    }
}
