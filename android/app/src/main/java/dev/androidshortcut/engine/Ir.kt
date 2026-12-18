package dev.androidshortcut.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Kotlin model of the shortcut IR. Mirrors `packages/android-shortcut/src/ir.ts`.
 */
data class ShortcutIr(
    val name: String,
    val description: String?,
    val icon: String?,
    val color: String?,
    val triggers: List<Trigger>,
    val eventVar: String?,
    val actions: List<Stmt>,
    val functions: Map<String, FunctionDef>,
    val permissions: List<String>,
    val source: String?,
    /** Environment variables read with env.get (approved per shortcut). */
    val env: List<String> = emptyList(),
    /** Built-in actions offered to an AI model (approved per shortcut). */
    val aiTools: List<String> = emptyList(),
)

data class FunctionDef(val params: List<String>, val body: List<Stmt>)

data class Trigger(val type: String, val props: Map<String, Any?>) {
    fun str(key: String): String? = props[key] as? String
    fun num(key: String): Double? = (props[key] as? Number)?.toDouble()

    @Suppress("UNCHECKED_CAST")
    fun list(key: String): List<String>? = (props[key] as? List<Any?>)?.mapNotNull { it as? String }

    /** Human readable summary (Turkish UI). */
    fun describe(): String = when (type) {
        "manual" -> "Elle"
        "time" -> "Her gün ${str("at")}" + (list("days")?.let { d -> " (" + d.joinToString(", ") { DAY_NAMES[it] ?: it } + ")" } ?: "")
        "interval" -> "Her ${num("minutes")?.toInt()} dakikada"
        "cron" -> Cron.describe(str("expr") ?: "")
        "battery" -> listOfNotNull(num("below")?.let { "Pil < %${it.toInt()}" }, num("above")?.let { "Pil > %${it.toInt()}" }).joinToString(" / ")
        "charging" -> if (str("event") == "connected") "Şarja takılınca" else "Şarjdan çıkınca"
        "wifi" -> (str("ssid")?.let { "“$it” " } ?: "") + if (str("event") == "connected") "Wi-Fi bağlanınca" else "Wi-Fi kopunca"
        "bluetooth" -> (str("device")?.let { "“$it” " } ?: "") + if (str("event") == "connected") "Bluetooth bağlanınca" else "Bluetooth kopunca"
        "headphones" -> if (str("event") == "plugged") "Kulaklık takılınca" else "Kulaklık çıkınca"
        "screen" -> when (str("event")) { "on" -> "Ekran açılınca"; "off" -> "Ekran kapanınca"; else -> "Kilit açılınca" }
        "boot" -> "Telefon açılınca"
        "webhook" -> "Webhook: ${str("hook")}"
        "location" -> (str("name") ?: "%.4f, %.4f".format(java.util.Locale.ROOT, num("lat") ?: 0.0, num("lng") ?: 0.0)) +
            (if (str("event") == "exit") " bölgesinden çıkınca" else " bölgesine girince") + " (${num("radius")?.toInt() ?: 150} m)"
        "share" -> "Paylaşılınca" + (list("types")?.let { t -> " (" + t.joinToString(", ") { SHARE_NAMES[it] ?: it } + ")" } ?: "")
        "notification" -> "Bildirim gelince" + listOfNotNull(str("app"), str("contains")?.let { "“$it”" }).joinToString(" ", prefix = " ").trimEnd()
        else -> type
    }

    companion object {
        val SHARE_NAMES = mapOf("text" to "metin", "url" to "bağlantı", "image" to "resim", "file" to "dosya")
        val DAY_NAMES = mapOf("mon" to "Pzt", "tue" to "Sal", "wed" to "Çar", "thu" to "Per", "fri" to "Cum", "sat" to "Cmt", "sun" to "Paz")
    }
}

sealed interface Stmt {
    val line: Int

    data class Let(val name: String, val value: Expr?, override val line: Int) : Stmt
    data class Set(val target: LValue, val op: String, val value: Expr, override val line: Int) : Stmt
    data class ExprStmt(val expr: Expr, override val line: Int) : Stmt
    data class If(val cond: Expr, val then: List<Stmt>, val otherwise: List<Stmt>?, override val line: Int) : Stmt
    data class While(val cond: Expr, val body: List<Stmt>, val doWhile: Boolean, override val line: Int) : Stmt
    data class For(val init: List<Stmt>, val cond: Expr?, val update: List<Stmt>, val body: List<Stmt>, override val line: Int) : Stmt
    data class ForOf(val name: String, val iter: Expr, val body: List<Stmt>, override val line: Int) : Stmt
    data class Break(override val line: Int) : Stmt
    data class Continue(override val line: Int) : Stmt
    data class Return(val value: Expr?, override val line: Int) : Stmt
    data class Throw(val value: Expr, override val line: Int) : Stmt
    data class Try(val body: List<Stmt>, val catchVar: String?, val handler: List<Stmt>, val finally: List<Stmt>?, override val line: Int) : Stmt
    data class Block(val body: List<Stmt>, override val line: Int) : Stmt
}

sealed interface LValue {
    data class Var(val name: String) : LValue
    data class Get(val obj: Expr, val prop: Expr) : LValue
}

sealed interface Expr {
    data class Lit(val v: Any?) : Expr
    data class Var(val name: String) : Expr
    data class Arr(val items: List<Expr>) : Expr
    data class Obj(val props: List<Pair<String, Expr>>) : Expr
    data class Fn(val params: List<String>, val body: List<Stmt>, val name: String?) : Expr
    data class Apply(val fn: Expr, val args: List<Expr>) : Expr
    data class Tpl(val parts: List<Any>) : Expr // String | Expr
    data class Bin(val op: String, val l: Expr, val r: Expr) : Expr
    data class Logic(val op: String, val l: Expr, val r: Expr) : Expr
    data class Unary(val op: String, val e: Expr) : Expr
    data class Cond(val c: Expr, val t: Expr, val f: Expr) : Expr
    data class Get(val obj: Expr, val prop: Expr, val optional: Boolean) : Expr
    data class Call(val fn: String, val args: List<Expr>) : Expr
    data class Method(val obj: Expr, val name: String, val args: List<Expr>, val optional: Boolean) : Expr
    data class Invoke(val name: String, val args: List<Expr>) : Expr
}

class IrFormatException(message: String) : Exception(message)

object IrParser {
    const val FORMAT = "android-shortcut"
    const val VERSION = 1

    fun parse(json: String): ShortcutIr = parse(JSONObject(json))

    fun parse(o: JSONObject): ShortcutIr {
        if (o.optString("format") != FORMAT) throw IrFormatException("Bu bir Android Shortcut dosyası değil")
        val version = o.optInt("version", -1)
        if (version > VERSION) throw IrFormatException("Kısayol daha yeni bir sürümle derlenmiş (v$version). Uygulamayı güncelleyin.")
        if (version < 1) throw IrFormatException("Geçersiz sürüm")
        val functions = mutableMapOf<String, FunctionDef>()
        o.optJSONObject("functions")?.let { fns ->
            for (key in fns.keys()) {
                val f = fns.getJSONObject(key)
                functions[key] = FunctionDef(f.getJSONArray("params").strings(), stmts(f.getJSONArray("body")))
            }
        }
        return ShortcutIr(
            name = o.getString("name"),
            description = o.optStringOrNull("description"),
            icon = o.optStringOrNull("icon"),
            color = o.optStringOrNull("color"),
            triggers = o.optJSONArray("triggers")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val t = arr.getJSONObject(i)
                    @Suppress("UNCHECKED_CAST")
                    Trigger(t.getString("type"), (Json.fromJson(t) as Map<String, Any?>) - "type")
                }
            } ?: listOf(Trigger("manual", emptyMap())),
            eventVar = o.optStringOrNull("eventVar"),
            actions = stmts(o.getJSONArray("actions")),
            functions = functions,
            permissions = o.optJSONArray("permissions")?.strings() ?: emptyList(),
            source = o.optStringOrNull("source"),
            env = o.optJSONArray("env")?.strings() ?: emptyList(),
            aiTools = o.optJSONArray("aiTools")?.strings() ?: emptyList(),
        )
    }

    private fun JSONObject.optStringOrNull(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null
    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    fun stmts(arr: JSONArray): List<Stmt> = (0 until arr.length()).map { stmt(arr.getJSONObject(it)) }

    private fun stmt(o: JSONObject): Stmt {
        val line = o.optInt("line", 0)
        return when (val k = o.getString("k")) {
            "let" -> Stmt.Let(o.getString("name"), if (o.isNull("value")) null else expr(o.getJSONObject("value")), line)
            "set" -> Stmt.Set(lvalue(o.getJSONObject("target")), o.getString("op"), expr(o.getJSONObject("value")), line)
            "expr" -> Stmt.ExprStmt(expr(o.getJSONObject("expr")), line)
            "if" -> Stmt.If(expr(o.getJSONObject("cond")), stmts(o.getJSONArray("then")), o.optJSONArray("else")?.let(::stmts), line)
            "while" -> Stmt.While(expr(o.getJSONObject("cond")), stmts(o.getJSONArray("body")), o.optBoolean("doWhile"), line)
            "for" -> Stmt.For(
                stmts(o.getJSONArray("init")),
                if (o.isNull("cond")) null else expr(o.getJSONObject("cond")),
                stmts(o.getJSONArray("update")),
                stmts(o.getJSONArray("body")),
                line,
            )
            "forOf" -> Stmt.ForOf(o.getString("name"), expr(o.getJSONObject("iter")), stmts(o.getJSONArray("body")), line)
            "break" -> Stmt.Break(line)
            "continue" -> Stmt.Continue(line)
            "return" -> Stmt.Return(o.optJSONObject("value")?.let(::expr), line)
            "throw" -> Stmt.Throw(expr(o.getJSONObject("value")), line)
            "try" -> Stmt.Try(
                stmts(o.getJSONArray("body")),
                if (o.has("catchVar")) o.getString("catchVar") else null,
                stmts(o.getJSONArray("handler")),
                o.optJSONArray("finally")?.let(::stmts),
                line,
            )
            "block" -> Stmt.Block(stmts(o.getJSONArray("body")), line)
            else -> throw IrFormatException("Bilinmeyen adım türü: $k")
        }
    }

    private fun lvalue(o: JSONObject): LValue = when (o.getString("k")) {
        "var" -> LValue.Var(o.getString("name"))
        "get" -> LValue.Get(expr(o.getJSONObject("obj")), expr(o.getJSONObject("prop")))
        else -> throw IrFormatException("Geçersiz atama hedefi")
    }

    private fun exprs(arr: JSONArray): List<Expr> = (0 until arr.length()).map { expr(arr.getJSONObject(it)) }

    fun expr(o: JSONObject): Expr = when (val k = o.getString("k")) {
        "lit" -> Expr.Lit(if (o.isNull("v")) null else Json.fromJson(o.get("v")))
        "var" -> Expr.Var(o.getString("name"))
        "arr" -> Expr.Arr(exprs(o.getJSONArray("items")))
        "obj" -> o.getJSONArray("props").let { arr ->
            Expr.Obj((0 until arr.length()).map { i -> arr.getJSONArray(i).let { p -> p.getString(0) to expr(p.getJSONObject(1)) } })
        }
        "tpl" -> o.getJSONArray("parts").let { arr ->
            Expr.Tpl((0 until arr.length()).map { i -> arr.get(i).let { if (it is String) it else expr(it as JSONObject) } })
        }
        "bin" -> Expr.Bin(o.getString("op"), expr(o.getJSONObject("l")), expr(o.getJSONObject("r")))
        "logic" -> Expr.Logic(o.getString("op"), expr(o.getJSONObject("l")), expr(o.getJSONObject("r")))
        "un" -> Expr.Unary(o.getString("op"), expr(o.getJSONObject("e")))
        "cond" -> Expr.Cond(expr(o.getJSONObject("c")), expr(o.getJSONObject("t")), expr(o.getJSONObject("f")))
        "get" -> Expr.Get(expr(o.getJSONObject("obj")), expr(o.getJSONObject("prop")), o.optBoolean("optional"))
        "call" -> Expr.Call(o.getString("fn"), exprs(o.getJSONArray("args")))
        "method" -> Expr.Method(expr(o.getJSONObject("obj")), o.getString("name"), exprs(o.getJSONArray("args")), o.optBoolean("optional"))
        "invoke" -> Expr.Invoke(o.getString("name"), exprs(o.getJSONArray("args")))
        "fn" -> Expr.Fn(o.getJSONArray("params").strings(), stmts(o.getJSONArray("body")), o.optStringOrNull("name"))
        "apply" -> Expr.Apply(expr(o.getJSONObject("fn")), exprs(o.getJSONArray("args")))
        else -> throw IrFormatException("Bilinmeyen ifade türü: $k")
    }
}
