package dev.androidshortcut.engine

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.abs
import kotlin.math.floor

/**
 * Runtime values follow JavaScript semantics on a small set of Kotlin types:
 *   null · Boolean · Double · String · MutableList<Any?> · MutableMap<String, Any?>
 */
object Js {
    fun truthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Double -> v != 0.0 && !v.isNaN()
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty()
        else -> true
    }

    fun toNumber(v: Any?): Double = when (v) {
        null -> 0.0
        is Boolean -> if (v) 1.0 else 0.0
        is Number -> v.toDouble()
        is String -> parseNumber(v)
        is List<*> -> if (v.isEmpty()) 0.0 else if (v.size == 1) toNumber(v[0]) else Double.NaN
        else -> Double.NaN
    }

    private fun parseNumber(s: String): Double {
        val t = s.trim()
        if (t.isEmpty()) return 0.0
        return when (t) {
            "Infinity", "+Infinity" -> Double.POSITIVE_INFINITY
            "-Infinity" -> Double.NEGATIVE_INFINITY
            else -> when {
                t.startsWith("0x") || t.startsWith("0X") -> t.substring(2).toLongOrNull(16)?.toDouble() ?: Double.NaN
                t.any { it.isLetter() && it != 'e' && it != 'E' } -> Double.NaN
                else -> t.toDoubleOrNull() ?: Double.NaN
            }
        }
    }

    fun numberToString(d: Double): String = when {
        d.isNaN() -> "NaN"
        d == Double.POSITIVE_INFINITY -> "Infinity"
        d == Double.NEGATIVE_INFINITY -> "-Infinity"
        d == floor(d) && abs(d) < 1e15 -> d.toLong().toString()
        else -> {
            val s = d.toString()
            if (s.contains('E')) s.replace("E", "e").let { if (it.contains("e-")) it else it.replace("e", "e+") } else s
        }
    }

    fun toStr(v: Any?): String = when (v) {
        null -> "null"
        is String -> v
        is Boolean -> v.toString()
        is Double -> numberToString(v)
        is Number -> numberToString(v.toDouble())
        is List<*> -> v.joinToString(",") { if (it == null) "" else toStr(it) }
        is Map<*, *> -> "[object Object]"
        is Closure -> "function ${v.name ?: ""}() { [kod] }"
        else -> v.toString()
    }

    /** `===` semantics (numbers by value, objects by reference). */
    fun strictEquals(a: Any?, b: Any?): Boolean = when {
        a == null || b == null -> a == null && b == null
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        a is String && b is String -> a == b
        a is Boolean && b is Boolean -> a == b
        else -> a === b
    }

    fun typeOf(v: Any?): String = when (v) {
        null -> "object"
        is Boolean -> "boolean"
        is Number -> "number"
        is String -> "string"
        is Closure -> "function"
        else -> "object"
    }

    fun add(a: Any?, b: Any?): Any? {
        val pa = primitive(a)
        val pb = primitive(b)
        return if (pa is String || pb is String) toStr(pa) + toStr(pb) else toNumber(pa) + toNumber(pb)
    }

    private fun primitive(v: Any?): Any? = if (v is List<*> || v is Map<*, *>) toStr(v) else v

    fun compare(op: String, a: Any?, b: Any?): Boolean {
        if (a is String && b is String) {
            val c = a.compareTo(b)
            return when (op) { "<" -> c < 0; "<=" -> c <= 0; ">" -> c > 0; else -> c >= 0 }
        }
        val x = toNumber(a)
        val y = toNumber(b)
        if (x.isNaN() || y.isNaN()) return false
        return when (op) { "<" -> x < y; "<=" -> x <= y; ">" -> x > y; else -> x >= y }
    }

    fun binary(op: String, a: Any?, b: Any?): Any? = when (op) {
        "+" -> add(a, b)
        "-" -> toNumber(a) - toNumber(b)
        "*" -> toNumber(a) * toNumber(b)
        "/" -> toNumber(a) / toNumber(b)
        "%" -> toNumber(a).rem(toNumber(b))
        "**" -> Math.pow(toNumber(a), toNumber(b))
        "==" -> strictEquals(a, b)
        "!=" -> !strictEquals(a, b)
        "<", "<=", ">", ">=" -> compare(op, a, b)
        else -> throw ScriptError("Bilinmeyen operatör: $op")
    }

    fun index(v: Any?): Int? {
        val d = (v as? Number)?.toDouble() ?: (v as? String)?.toDoubleOrNull() ?: return null
        return if (d == floor(d) && d >= 0 && d < Int.MAX_VALUE) d.toInt() else null
    }

    fun getProp(obj: Any?, key: Any?, optional: Boolean = false): Any? {
        if (obj == null) {
            if (optional) return null
            throw ScriptError("null değerin '${toStr(key)}' özelliği okunamaz")
        }
        return when (obj) {
            is String -> when {
                key == "length" -> obj.length.toDouble()
                else -> index(key)?.let { i -> if (i < obj.length) obj[i].toString() else null }
            }
            is List<*> -> when {
                key == "length" -> obj.size.toDouble()
                else -> index(key)?.let { i -> obj.getOrNull(i) }
            }
            is Map<*, *> -> obj[toStr(key)]
            else -> null
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun setProp(obj: Any?, key: Any?, value: Any?) {
        when (obj) {
            is MutableList<*> -> {
                val list = obj as MutableList<Any?>
                if (key == "length") {
                    val n = index(value) ?: throw ScriptError("Geçersiz dizi uzunluğu")
                    while (list.size > n) list.removeAt(list.size - 1)
                    while (list.size < n) list.add(null)
                    return
                }
                val i = index(key) ?: throw ScriptError("Geçersiz dizi indeksi: ${toStr(key)}")
                if (i > 100_000) throw ScriptError("Dizi indeksi çok büyük")
                while (list.size <= i) list.add(null)
                list[i] = value
            }
            is MutableMap<*, *> -> (obj as MutableMap<String, Any?>)[toStr(key)] = value
            null -> throw ScriptError("null değere '${toStr(key)}' özelliği yazılamaz")
            else -> throw ScriptError("${typeOf(obj)} değerine özellik yazılamaz")
        }
    }

    /** Normalises values coming from JSON / host code into runtime values. */
    fun normalize(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is Double -> v
        is Number -> v.toDouble()
        is Boolean, is String -> v
        is JSONObject, is JSONArray -> Json.fromJson(v)
        is Map<*, *> -> LinkedHashMap<String, Any?>().also { m -> v.forEach { (k, x) -> m[k.toString()] = normalize(x) } }
        is Iterable<*> -> ArrayList<Any?>().also { l -> v.forEach { l.add(normalize(it)) } }
        is Array<*> -> ArrayList<Any?>().also { l -> v.forEach { l.add(normalize(it)) } }
        is CharSequence -> v.toString()
        is Closure -> v
        else -> v.toString()
    }
}

object Json {
    fun fromJson(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> LinkedHashMap<String, Any?>().also { m -> v.keys().forEach { k -> m[k] = fromJson(v.get(k)) } }
        is JSONArray -> ArrayList<Any?>(v.length()).also { l -> for (i in 0 until v.length()) l.add(fromJson(v.get(i))) }
        is Number -> v.toDouble()
        else -> v
    }

    fun parse(text: String): Any? = try {
        fromJson(JSONTokener(text).nextValue())
    } catch (e: Exception) {
        throw ScriptError("Geçersiz JSON: ${e.message}")
    }

    fun stringify(v: Any?, indent: Int = 0): String = StringBuilder().also { write(it, v, indent, 0) }.toString()

    private fun write(sb: StringBuilder, v: Any?, indent: Int, depth: Int) {
        if (depth > 100) throw ScriptError("JSON çok derin (döngüsel referans?)")
        val nl = if (indent > 0) "\n" else ""
        fun pad(d: Int) = if (indent > 0) " ".repeat(indent * d) else ""
        when (v) {
            null, is Closure -> sb.append("null")
            is String -> sb.append(JSONObject.quote(v))
            is Boolean -> sb.append(v)
            is Number -> v.toDouble().let { if (it.isNaN() || it.isInfinite()) sb.append("null") else sb.append(Js.numberToString(it)) }
            is List<*> -> {
                if (v.isEmpty()) { sb.append("[]"); return }
                sb.append('[').append(nl)
                v.forEachIndexed { i, x ->
                    sb.append(pad(depth + 1)); write(sb, x, indent, depth + 1)
                    if (i < v.size - 1) sb.append(',')
                    sb.append(nl)
                }
                sb.append(pad(depth)).append(']')
            }
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append('{').append(nl)
                val entries = v.entries.filter { it.value !is Closure } // JSON.stringify skips functions
                entries.forEachIndexed { i, (k, x) ->
                    sb.append(pad(depth + 1)).append(JSONObject.quote(k.toString())).append(if (indent > 0) ": " else ":")
                    write(sb, x, indent, depth + 1)
                    if (i < entries.size - 1) sb.append(',')
                    sb.append(nl)
                }
                sb.append(pad(depth)).append('}')
            }
            else -> sb.append(JSONObject.quote(v.toString()))
        }
    }
}

/** An error raised by script code (`throw`) or by a failing action. Catchable with try/catch. */
class ScriptError(val value: Any?, var line: Int = 0) : Exception(Js.toStr(value)) {
    constructor(message: String) : this(message as Any?)
}
