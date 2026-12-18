package dev.androidshortcut.data

import android.content.Context
import dev.androidshortcut.engine.IrParser
import dev.androidshortcut.engine.ShortcutIr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class StoredShortcut(
    val id: String,
    val enabled: Boolean,
    /** The compiled IR exactly as produced by the compiler. */
    val irJson: String,
    val ir: ShortcutIr,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val isAutomation get() = ir.triggers.any { it.type != "manual" }
    val isManual get() = ir.triggers.any { it.type == "manual" }
}

data class RunRecord(
    val shortcutId: String,
    val name: String,
    val at: Long,
    val trigger: String,
    val ok: Boolean,
    val error: String?,
    val line: Int,
    val logs: List<String>,
    val durationMs: Long,
)

data class RepoState(
    val loading: Boolean = true,
    val shortcuts: List<StoredShortcut> = emptyList(),
    val error: String? = null,
)

/**
 * Shortcuts are stored as one JSON file each in `files/shortcuts/`, run history in `files/runs.json`.
 * All methods are safe to call from any thread; file IO runs on [Dispatchers.IO].
 */
class ShortcutRepository(context: Context) {
    private val dir = File(context.filesDir, "shortcuts").apply { mkdirs() }
    private val runsFile = File(context.filesDir, "runs.json")
    private val lock = Any()
    private var loaded = false

    private val _state = MutableStateFlow(RepoState())
    val state: StateFlow<RepoState> = _state.asStateFlow()

    private val _runs = MutableStateFlow<List<RunRecord>>(emptyList())
    val runs: StateFlow<List<RunRecord>> = _runs.asStateFlow()

    /** Loads from disk once (blocking). Call from a background thread. */
    fun load(force: Boolean = false) {
        synchronized(lock) {
            if (loaded && !force) return
            try {
                val items = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { file ->
                    runCatching { decode(JSONObject(file.readText())) }.getOrNull()
                }.sortedBy { it.createdAt }
                _state.value = RepoState(loading = false, shortcuts = items)
                _runs.value = runCatching { decodeRuns(JSONArray(runsFile.readText())) }.getOrDefault(emptyList())
                loaded = true
            } catch (e: Exception) {
                _state.value = RepoState(loading = false, error = "Kısayollar okunamadı: ${e.message}")
            }
        }
    }

    fun all(): List<StoredShortcut> {
        load()
        return _state.value.shortcuts
    }

    fun find(id: String): StoredShortcut? = all().firstOrNull { it.id == id }

    /** Saves compiled IR (validated) as a new shortcut or replaces [id]. */
    suspend fun save(irJson: String, id: String? = null): StoredShortcut = withContext(Dispatchers.IO) {
        val ir = IrParser.parse(irJson)
        synchronized(lock) {
            load()
            val existing = id?.let { find(it) }
            val now = System.currentTimeMillis()
            val item = StoredShortcut(
                id = existing?.id ?: UUID.randomUUID().toString(),
                enabled = existing?.enabled ?: true,
                irJson = irJson,
                ir = ir,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
            write(item)
            item
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) { find(id)?.let { write(it.copy(enabled = enabled, updatedAt = System.currentTimeMillis())) } }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            File(dir, "$id.json").delete()
            _state.value = _state.value.copy(shortcuts = _state.value.shortcuts.filterNot { it.id == id })
        }
    }

    suspend fun addRun(record: RunRecord) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val list = (listOf(record) + _runs.value).take(MAX_RUNS)
            _runs.value = list
            runsFile.writeText(encodeRuns(list).toString())
        }
    }

    suspend fun clearRuns() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            _runs.value = emptyList()
            runsFile.delete()
        }
    }

    private fun write(item: StoredShortcut) {
        val tmp = File(dir, "${item.id}.json.tmp")
        tmp.writeText(encode(item).toString())
        tmp.renameTo(File(dir, "${item.id}.json"))
        val list = _state.value.shortcuts.filterNot { it.id == item.id } + item
        _state.value = _state.value.copy(loading = false, shortcuts = list.sortedBy { it.createdAt })
    }

    private fun encode(s: StoredShortcut) = JSONObject()
        .put("id", s.id)
        .put("enabled", s.enabled)
        .put("createdAt", s.createdAt)
        .put("updatedAt", s.updatedAt)
        .put("shortcut", JSONObject(s.irJson))

    private fun decode(o: JSONObject): StoredShortcut {
        val irJson = o.getJSONObject("shortcut").toString()
        return StoredShortcut(
            id = o.getString("id"),
            enabled = o.optBoolean("enabled", true),
            irJson = irJson,
            ir = IrParser.parse(irJson),
            createdAt = o.optLong("createdAt"),
            updatedAt = o.optLong("updatedAt"),
        )
    }

    private fun encodeRuns(list: List<RunRecord>) = JSONArray().also { arr ->
        list.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.shortcutId).put("name", r.name).put("at", r.at).put("trigger", r.trigger)
                    .put("ok", r.ok).put("error", r.error ?: JSONObject.NULL).put("line", r.line)
                    .put("logs", JSONArray(r.logs)).put("ms", r.durationMs),
            )
        }
    }

    private fun decodeRuns(arr: JSONArray) = (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        RunRecord(
            shortcutId = o.getString("id"),
            name = o.optString("name"),
            at = o.getLong("at"),
            trigger = o.optString("trigger"),
            ok = o.getBoolean("ok"),
            error = if (o.isNull("error")) null else o.getString("error"),
            line = o.optInt("line"),
            logs = o.optJSONArray("logs")?.let { l -> (0 until l.length()).map { l.getString(it) } } ?: emptyList(),
            durationMs = o.optLong("ms"),
        )
    }

    companion object {
        const val MAX_RUNS = 100
    }
}
