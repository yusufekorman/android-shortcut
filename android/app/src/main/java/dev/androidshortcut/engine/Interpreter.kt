package dev.androidshortcut.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Device-specific actions (notifications, flashlight, HTTP...). Implemented by `AndroidHost`. */
interface Host {
    /** Returns true if [fn] is handled by this host. */
    fun supports(fn: String): Boolean

    suspend fun call(fn: String, args: List<Any?>): Any?
}

/** Persistent key-value storage for `storage.*`. */
interface KeyValueStore {
    fun get(key: String): String?
    fun set(key: String, json: String)
    fun remove(key: String)
}

class Limits(
    val maxSteps: Long = 2_000_000,
    val maxCallDepth: Int = 200,
)

/**
 * Tree-walking interpreter for the shortcut IR.
 */
class Interpreter(
    private val ir: ShortcutIr,
    private val host: Host,
    private val core: CoreFunctions,
    private val limits: Limits = Limits(),
) {
    private class Scope(val parent: Scope?) {
        val vars = HashMap<String, Any?>()

        fun find(name: String): Scope? {
            var s: Scope? = this
            while (s != null) {
                if (s.vars.containsKey(name)) return s
                s = s.parent
            }
            return null
        }
    }

    private enum class Flow { NORMAL, BREAK, CONTINUE, RETURN }

    private val global = Scope(null)
    private var returnValue: Any? = null
    private var steps = 0L
    private var depth = 0
    private var currentLine = 0

    /** Runs the shortcut. [event] is bound to the `run(event)` parameter. Returns the `return` value. */
    suspend fun run(event: Map<String, Any?>): Any? {
        ir.eventVar?.let { global.vars[it] = Js.normalize(event) }
        try {
            execBlock(ir.actions, global)
        } catch (e: ScriptError) {
            if (e.line == 0) e.line = currentLine
            throw e
        }
        return returnValue
    }

    // ---------------------------------------------------------------------
    // statements
    // ---------------------------------------------------------------------

    private suspend fun execBlock(stmts: List<Stmt>, scope: Scope): Flow {
        for (s in stmts) {
            val flow = exec(s, scope)
            if (flow != Flow.NORMAL) return flow
        }
        return Flow.NORMAL
    }

    private suspend fun tick() {
        if (++steps > limits.maxSteps) throw ScriptError("Adım sınırı aşıldı (sonsuz döngü?)")
        if (steps and 0x3FF == 0L) currentCoroutineContext().ensureActive()
    }

    private suspend fun exec(s: Stmt, scope: Scope): Flow {
        tick()
        if (s.line > 0) currentLine = s.line
        when (s) {
            is Stmt.Let -> scope.vars[s.name] = s.value?.let { eval(it, scope) }
            is Stmt.Set -> assign(s, scope)
            is Stmt.ExprStmt -> eval(s.expr, scope)
            is Stmt.Block -> return execBlock(s.body, Scope(scope))
            is Stmt.If -> {
                return if (Js.truthy(eval(s.cond, scope))) execBlock(s.then, Scope(scope))
                else s.otherwise?.let { execBlock(it, Scope(scope)) } ?: Flow.NORMAL
            }
            is Stmt.While -> {
                var first = s.doWhile
                while (first || Js.truthy(eval(s.cond, scope))) {
                    first = false
                    tick()
                    when (execBlock(s.body, Scope(scope))) {
                        Flow.BREAK -> break
                        Flow.RETURN -> return Flow.RETURN
                        else -> {}
                    }
                }
            }
            is Stmt.For -> {
                val loopScope = Scope(scope)
                execBlock(s.init, loopScope)
                while (s.cond == null || Js.truthy(eval(s.cond, loopScope))) {
                    tick()
                    when (execBlock(s.body, Scope(loopScope))) {
                        Flow.BREAK -> break
                        Flow.RETURN -> return Flow.RETURN
                        else -> {}
                    }
                    execBlock(s.update, loopScope)
                }
            }
            is Stmt.ForOf -> {
                val iterable = eval(s.iter, scope)
                val items: List<Any?> = when (iterable) {
                    is List<*> -> ArrayList(iterable)
                    is String -> iterable.map { it.toString() }
                    is Map<*, *> -> throw ScriptError("Nesneler doğrudan dolaşılamaz; Object.keys(nesne) kullanın")
                    else -> throw ScriptError("${Js.typeOf(iterable)} dolaşılabilir değil")
                }
                for (item in items) {
                    tick()
                    val iterScope = Scope(scope)
                    iterScope.vars[s.name] = item
                    when (execBlock(s.body, iterScope)) {
                        Flow.BREAK -> break
                        Flow.RETURN -> return Flow.RETURN
                        else -> {}
                    }
                }
            }
            is Stmt.Break -> return Flow.BREAK
            is Stmt.Continue -> return Flow.CONTINUE
            is Stmt.Return -> {
                returnValue = s.value?.let { eval(it, scope) }
                return Flow.RETURN
            }
            is Stmt.Throw -> throw ScriptError(eval(s.value, scope), s.line)
            is Stmt.Try -> return execTry(s, scope)
        }
        return Flow.NORMAL
    }

    private suspend fun execTry(s: Stmt.Try, scope: Scope): Flow {
        var flow: Flow
        try {
            flow = execBlock(s.body, Scope(scope))
        } catch (e: ScriptError) {
            if (e.line == 0) e.line = currentLine
            val handlerScope = Scope(scope)
            s.catchVar?.let { handlerScope.vars[it] = errorValue(e) }
            flow = if (s.finally != null) {
                try {
                    execBlock(s.handler, handlerScope)
                } finally {
                    val f = execBlock(s.finally, Scope(scope))
                    if (f != Flow.NORMAL) return f
                }
            } else execBlock(s.handler, handlerScope)
            return flow
        }
        if (s.finally != null) {
            val saved = returnValue
            val f = execBlock(s.finally, Scope(scope))
            if (f != Flow.NORMAL) return f
            returnValue = saved
        }
        return flow
    }

    /** Value bound to `catch (e)`: thrown value, or `{ message }` for runtime errors. */
    private fun errorValue(e: ScriptError): Any? = when (val v = e.value) {
        is String -> linkedMapOf<String, Any?>("message" to v, "line" to e.line.toDouble())
        else -> v
    }

    private suspend fun assign(s: Stmt.Set, scope: Scope) {
        when (val target = s.target) {
            is LValue.Var -> {
                val owner = scope.find(target.name) ?: throw ScriptError("'${target.name}' tanımlı değil")
                val current = owner.vars[target.name]
                if (s.op == "??=" && current != null) return
                owner.vars[target.name] = combine(s.op, current, s.value, scope)
            }
            is LValue.Get -> {
                val obj = eval(target.obj, scope)
                val key = eval(target.prop, scope)
                val current = if (s.op == "=") null else Js.getProp(obj, key)
                if (s.op == "??=" && current != null) return
                Js.setProp(obj, key, combine(s.op, current, s.value, scope))
            }
        }
    }

    private suspend fun combine(op: String, current: Any?, valueExpr: Expr, scope: Scope): Any? = when (op) {
        "=", "??=" -> eval(valueExpr, scope)
        else -> Js.binary(op.dropLast(1), current, eval(valueExpr, scope))
    }

    // ---------------------------------------------------------------------
    // expressions
    // ---------------------------------------------------------------------

    private suspend fun eval(e: Expr, scope: Scope): Any? = when (e) {
        is Expr.Lit -> e.v
        is Expr.Var -> {
            val owner = scope.find(e.name) ?: throw ScriptError("'${e.name}' tanımlı değil")
            owner.vars[e.name]
        }
        is Expr.Arr -> ArrayList<Any?>(e.items.size).also { l -> e.items.forEach { l.add(eval(it, scope)) } }
        is Expr.Obj -> LinkedHashMap<String, Any?>().also { m -> e.props.forEach { (k, v) -> m[k] = eval(v, scope) } }
        is Expr.Tpl -> buildString { e.parts.forEach { p -> append(if (p is String) p else Js.toStr(eval(p as Expr, scope))) } }
        is Expr.Bin -> Js.binary(e.op, eval(e.l, scope), eval(e.r, scope))
        is Expr.Logic -> {
            val l = eval(e.l, scope)
            when (e.op) {
                "&&" -> if (Js.truthy(l)) eval(e.r, scope) else l
                "||" -> if (Js.truthy(l)) l else eval(e.r, scope)
                else -> l ?: eval(e.r, scope)
            }
        }
        is Expr.Unary -> {
            val v = eval(e.e, scope)
            when (e.op) {
                "!" -> !Js.truthy(v)
                "-" -> -Js.toNumber(v)
                "+" -> Js.toNumber(v)
                "typeof" -> Js.typeOf(v)
                else -> throw ScriptError("Bilinmeyen operatör: ${e.op}")
            }
        }
        is Expr.Cond -> if (Js.truthy(eval(e.c, scope))) eval(e.t, scope) else eval(e.f, scope)
        is Expr.Get -> {
            val obj = eval(e.obj, scope)
            Js.getProp(obj, eval(e.prop, scope), e.optional)
        }
        is Expr.Call -> callFunction(e.fn, e.args.map { eval(it, scope) })
        is Expr.Method -> {
            val obj = eval(e.obj, scope)
            if (obj == null && e.optional) null
            else Methods.call(obj, e.name, e.args.map { eval(it, scope) })
        }
        is Expr.Invoke -> invoke(e.name, e.args.map { eval(it, scope) })
    }

    private suspend fun callFunction(fn: String, args: List<Any?>): Any? {
        tick()
        val line = currentLine
        try {
            if (core.supports(fn)) return core.call(fn, args)
            if (host.supports(fn)) return Js.normalize(host.call(fn, args))
        } catch (e: ScriptError) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ScriptError("$fn başarısız: ${e.message ?: e.javaClass.simpleName}", line)
        }
        throw ScriptError("'$fn' bu cihazda desteklenmiyor")
    }

    private suspend fun invoke(name: String, args: List<Any?>): Any? {
        val fn = ir.functions[name] ?: throw ScriptError("'$name' fonksiyonu bulunamadı")
        if (++depth > limits.maxCallDepth) throw ScriptError("Çok derin fonksiyon çağrısı (sonsuz özyineleme?)")
        val savedLine = currentLine
        try {
            val scope = Scope(global)
            fn.params.forEachIndexed { i, p -> scope.vars[p] = args.getOrNull(i) }
            val saved = returnValue
            returnValue = null
            val flow = execBlock(fn.body, scope)
            val result = if (flow == Flow.RETURN) returnValue else null
            returnValue = saved
            return result
        } finally {
            depth--
            currentLine = savedLine
        }
    }
}
