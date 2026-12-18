package dev.androidshortcut.engine

import kotlinx.coroutines.CancellationException

/**
 * What the runtime needs from the platform to talk to a language model through an
 * OpenAI-compatible chat-completions API (OpenRouter, OpenAI, Ollama, LM Studio…).
 */
interface AiBackend {
    /** Model used when the script names none (app setting). */
    val defaultModel: String?

    /** POSTs [body] to `{baseUrl}/chat/completions`; returns the parsed JSON response. */
    suspend fun chat(body: Map<String, Any?>, baseUrl: String?, apiKey: String?): Map<String, Any?>

    /** False when the user switched this built-in tool off for the running shortcut. */
    fun toolAllowed(name: String): Boolean
}

/**
 * Runs `ai.run` / `ai.ask`: sends the conversation, executes the tool calls the
 * model asks for (built-in actions or closures from the script), sends the results
 * back, and repeats until the model answers without calling a tool.
 */
class AiAgent(
    private val backend: AiBackend,
    private val callBuiltin: suspend (name: String, args: List<Any?>) -> Any?,
    private val callClosure: suspend (fn: Closure, arg: Any?) -> Any?,
    private val log: (String) -> Unit = {},
) {
    private class Tool(val apiName: String, val spec: Map<String, Any?>, val builtin: String?, val order: List<String>, val closure: Closure?)

    suspend fun ask(prompt: Any?, options: Map<*, *>?): Any? {
        val opts = LinkedHashMap<String, Any?>()
        options?.forEach { (k, v) -> opts[k.toString()] = v }
        opts.remove("tools")
        opts["prompt"] = Js.toStr(prompt)
        return run(opts)
    }

    suspend fun run(options: Map<*, *>): Any? {
        val model = (options["model"] as? String)?.takeIf { it.isNotBlank() } ?: backend.defaultModel?.takeIf { it.isNotBlank() }
            ?: throw ScriptError("Model seçilmedi: Ayarlar → Yapay zekâ bölümünden varsayılan modeli girin ya da ai.run({ model }) verin")
        val json = Js.truthy(options["json"])
        val maxSteps = ((options["maxSteps"] as? Number)?.toInt() ?: 8).coerceIn(1, 25)
        val messages = initialMessages(options, json)
        val tools = tools(options["tools"])

        val body = LinkedHashMap<String, Any?>()
        body["model"] = model
        body["messages"] = messages
        if (tools.isNotEmpty()) body["tools"] = tools.values.map { it.spec }
        if (json) body["response_format"] = mapOf("type" to "json_object")
        (options["temperature"] as? Number)?.let { body["temperature"] = it.toDouble() }
        (options["maxTokens"] as? Number)?.let { body["max_tokens"] = it.toInt() }
        val baseUrl = (options["baseUrl"] as? String)?.takeIf { it.isNotBlank() }
        val apiKey = options["apiKey"] as? String

        repeat(maxSteps) {
            val response = backend.chat(body, baseUrl, apiKey)
            (response["error"] as? Map<*, *>)?.let { throw ScriptError("Yapay zekâ hatası: ${it["message"] ?: Json.stringify(it)}") }
            val choice = (response["choices"] as? List<*>)?.firstOrNull() as? Map<*, *>
                ?: throw ScriptError("Yapay zekâ beklenmeyen yanıt verdi: ${Json.stringify(response).take(300)}")
            val message = choice["message"] as? Map<*, *> ?: throw ScriptError("Yapay zekâ yanıtında mesaj yok")
            val calls = (message["tool_calls"] as? List<*>)?.filterIsInstance<Map<*, *>>().orEmpty()
            val content = message["content"]?.let { contentText(it) }

            if (calls.isEmpty()) {
                val text = content ?: ""
                return if (json) parseJson(text) else text
            }

            messages += linkedMapOf("role" to "assistant", "content" to content, "tool_calls" to calls)
            for (call in calls) {
                val fn = call["function"] as? Map<*, *>
                val name = fn?.get("name")?.toString() ?: ""
                val result = execute(tools[name], name, fn?.get("arguments"))
                messages += linkedMapOf("role" to "tool", "tool_call_id" to call["id"]?.toString(), "content" to result)
            }
        }
        throw ScriptError("Yapay zekâ $maxSteps adımda bitiremedi (maxSteps'i artırabilirsiniz)")
    }

    private fun initialMessages(options: Map<*, *>, json: Boolean): MutableList<Any?> {
        val messages = mutableListOf<Any?>()
        var system = options["system"]?.let { Js.toStr(it) }
        if (json) system = listOfNotNull(system, "Respond with a single JSON object only.").joinToString("\n\n")
        if (system != null) messages += linkedMapOf("role" to "system", "content" to system)
        (options["messages"] as? List<*>)?.forEach { m ->
            val map = m as? Map<*, *> ?: throw ScriptError("messages öğeleri { role, content } olmalı")
            val role = map["role"]?.toString()
            if (role !in setOf("system", "user", "assistant")) throw ScriptError("messages rolü system, user veya assistant olmalı")
            messages += linkedMapOf("role" to role, "content" to Js.toStr(map["content"]))
        }
        options["prompt"]?.let { messages += linkedMapOf("role" to "user", "content" to Js.toStr(it)) }
        if (messages.none { (it as Map<*, *>)["role"] == "user" }) throw ScriptError("ai.run için prompt veya messages gerekli")
        return messages
    }

    private fun tools(value: Any?): Map<String, Tool> {
        if (value == null) return emptyMap()
        val list = value as? List<*> ?: throw ScriptError("tools bir dizi olmalı")
        val out = LinkedHashMap<String, Tool>()
        for (item in list) {
            val m = item as? Map<*, *>
                ?: throw ScriptError("tools içinde '${Js.toStr(item)}' geçersiz: yerleşik araç adları doğrudan ai.run({ tools: [...] }) içinde yazılmalı")
            val builtin = m["builtin"] as? String
            if (builtin != null) {
                if (!backend.toolAllowed(builtin)) {
                    log("🤖 '$builtin' aracı bu kısayol için kapalı, modele verilmedi")
                    continue
                }
                val apiName = builtin.replace('.', '_')
                val params = Json.parse(m["parameters"]?.toString() ?: "{}") ?: emptyMap<String, Any?>()
                out[apiName] = Tool(apiName, functionSpec(apiName, m["description"], params), builtin,
                    (m["order"] as? List<*>)?.map { it.toString() }.orEmpty(), null)
            } else {
                val name = m["name"]?.toString() ?: throw ScriptError("Özel aracın bir 'name' alanı olmalı")
                if (!Regex("^[A-Za-z0-9_-]{1,64}$").matches(name)) throw ScriptError("Araç adı '$name' geçersiz (harf, rakam, _ ve -)")
                val run = m["run"] as? Closure ?: throw ScriptError("'$name' aracının bir run fonksiyonu olmalı")
                out[name] = Tool(name, functionSpec(name, m["description"], schema(m["parameters"])), null, emptyList(), run)
            }
        }
        return out
    }

    private fun functionSpec(name: String, description: Any?, parameters: Any?): Map<String, Any?> = linkedMapOf(
        "type" to "function",
        "function" to linkedMapOf("name" to name, "description" to (description?.let { Js.toStr(it) } ?: ""), "parameters" to parameters),
    )

    /** `{ city: "string" }` shorthand → JSON Schema; a map with type "object" is used as is. */
    private fun schema(p: Any?): Map<String, Any?> {
        val m = p as? Map<*, *> ?: return linkedMapOf("type" to "object", "properties" to linkedMapOf<String, Any?>())
        @Suppress("UNCHECKED_CAST")
        if (m["type"] == "object") return m as Map<String, Any?>
        val props = LinkedHashMap<String, Any?>()
        m.forEach { (k, v) ->
            val type = v?.toString() ?: "string"
            props[k.toString()] = if (type == "array") linkedMapOf("type" to "array", "items" to mapOf("type" to "string")) else linkedMapOf("type" to type)
        }
        return linkedMapOf("type" to "object", "properties" to props, "required" to props.keys.toList())
    }

    private suspend fun execute(tool: Tool?, name: String, rawArgs: Any?): String {
        if (tool == null) return Json.stringify(mapOf("error" to "Unknown tool '$name'"))
        val args: Map<*, *> = when (rawArgs) {
            null -> emptyMap<String, Any?>()
            is Map<*, *> -> rawArgs
            else -> {
                val text = rawArgs.toString()
                if (text.isBlank()) emptyMap<String, Any?>()
                else runCatching { Json.parse(text) }.getOrNull() as? Map<*, *> ?: return Json.stringify(mapOf("error" to "Arguments must be a JSON object"))
            }
        }
        log("🤖 ${tool.builtin ?: tool.apiName}(${Json.stringify(args).take(200)})")
        return try {
            val result = if (tool.closure != null) callClosure(tool.closure, args)
            else callBuiltin(tool.builtin!!, tool.order.map { args[it] }.dropLastWhile { it == null })
            if (result is String) result else Json.stringify(result ?: mapOf("ok" to true))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ScriptError) {
            Json.stringify(mapOf("error" to (e.message ?: Js.toStr(e.value))))
        } catch (e: Exception) {
            Json.stringify(mapOf("error" to (e.message ?: e.javaClass.simpleName)))
        }
    }

    /** `content` is a string, or a list of parts on some providers. */
    private fun contentText(c: Any): String = when (c) {
        is String -> c
        is List<*> -> c.joinToString("") { part -> ((part as? Map<*, *>)?.get("text") ?: "").toString() }
        else -> Js.toStr(c)
    }

    private fun parseJson(text: String): Any? {
        // Some models wrap JSON in prose or ``` fences: take the outermost object.
        fun tryParse(s: String) = runCatching { Json.parse(s) }.getOrNull()?.takeIf { it is Map<*, *> || it is List<*> }
        tryParse(text.trim())?.let { return it }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start >= 0 && end > start) tryParse(text.substring(start, end + 1))?.let { return it }
        throw ScriptError("Yapay zekâ geçerli JSON döndürmedi: ${text.take(200)}")
    }
}
