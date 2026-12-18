package dev.androidshortcut.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

data class RunResult(
    val ok: Boolean,
    val error: String? = null,
    val line: Int = 0,
    val logs: List<String> = emptyList(),
    val returnValue: Any? = null,
    val durationMs: Long = 0,
)

object Execution {
    const val DEFAULT_TIMEOUT_MS = 10 * 60 * 1000L

    /** Runs a shortcut to completion and captures its outcome. Never throws (except cancellation). */
    suspend fun run(
        ir: ShortcutIr,
        host: Host,
        store: KeyValueStore,
        event: Map<String, Any?>,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        limits: Limits = Limits(),
    ): RunResult {
        val logs = mutableListOf<String>()
        val core = CoreFunctions(store, { line -> if (logs.size < 500) logs += line })
        val started = System.currentTimeMillis()
        return try {
            val value = withTimeout(timeoutMs) { Interpreter(ir, host, core, limits).run(event) }
            RunResult(ok = true, logs = logs, returnValue = value, durationMs = System.currentTimeMillis() - started)
        } catch (e: TimeoutCancellationException) {
            RunResult(false, "Zaman aşımı (${timeoutMs / 1000} sn)", 0, logs, null, System.currentTimeMillis() - started)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ScriptError) {
            val message = when (val v = e.value) {
                is Map<*, *> -> v["message"]?.let { Js.toStr(it) } ?: Json.stringify(v)
                else -> Js.toStr(v)
            }
            RunResult(false, message, e.line, logs, null, System.currentTimeMillis() - started)
        } catch (e: Exception) {
            RunResult(false, "Beklenmeyen hata: ${e.message ?: e.javaClass.simpleName}", 0, logs, null, System.currentTimeMillis() - started)
        }
    }
}
