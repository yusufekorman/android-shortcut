package dev.androidshortcut.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** An app-wide environment variable. Secret values are stored encrypted and masked in the UI. */
data class EnvVar(val name: String, val value: String, val secret: Boolean)

/** Encrypts small strings with a key kept in the Android Keystore (never leaves the device). */
object SecretBox {
    private const val ALIAS = "android-shortcut-secrets"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun decrypt(data: String): String? = runCatching {
        val bytes = Base64.decode(data, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
        String(c.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }.getOrNull()
}

/** App-wide environment variables, read by scripts with `env.get("NAME")`. */
class EnvStore(context: Context) {
    private val prefs = context.getSharedPreferences("env", Context.MODE_PRIVATE)
    private val _vars = MutableStateFlow(load())
    val vars: StateFlow<List<EnvVar>> = _vars.asStateFlow()

    fun get(name: String): String? = _vars.value.firstOrNull { it.name == name }?.value

    fun put(v: EnvVar, previousName: String? = null) {
        val list = _vars.value.filter { it.name != v.name && it.name != previousName } + v
        save(list.sortedBy { it.name })
    }

    fun remove(name: String) = save(_vars.value.filter { it.name != name })

    private fun load(): List<EnvVar> {
        val arr = runCatching { JSONArray(prefs.getString("vars", "[]")) }.getOrElse { JSONArray() }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val secret = o.optBoolean("secret")
            val raw = o.optString("value")
            val value = if (secret) SecretBox.decrypt(raw) ?: return@mapNotNull null else raw
            EnvVar(o.getString("name"), value, secret)
        }
    }

    private fun save(list: List<EnvVar>) {
        val arr = JSONArray()
        list.forEach { v ->
            arr.put(JSONObject().put("name", v.name).put("secret", v.secret).put("value", if (v.secret) SecretBox.encrypt(v.value) else v.value))
        }
        prefs.edit().putString("vars", arr.toString()).apply()
        _vars.value = list
    }

    companion object {
        val NAME = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    }
}

/** Connection to an OpenAI-compatible chat API (OpenRouter by default). The key is stored encrypted. */
data class AiSettings(val baseUrl: String, val model: String, val apiKey: String) {
    companion object {
        const val OPENROUTER = "https://openrouter.ai/api/v1"

        fun load(context: Context): AiSettings {
            val p = context.getSharedPreferences("ai", Context.MODE_PRIVATE)
            return AiSettings(
                baseUrl = p.getString("baseUrl", null) ?: OPENROUTER,
                model = p.getString("model", null) ?: "",
                apiKey = p.getString("apiKey", null)?.let { SecretBox.decrypt(it) } ?: "",
            )
        }

        fun save(context: Context, s: AiSettings) {
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit()
                .putString("baseUrl", s.baseUrl.trim().trimEnd('/').ifBlank { OPENROUTER })
                .putString("model", s.model.trim())
                .putString("apiKey", if (s.apiKey.isBlank()) null else SecretBox.encrypt(s.apiKey.trim()))
                .apply()
        }
    }
}

/**
 * Per-shortcut switches for what a shortcut may use. Everything is allowed by default:
 * adding a shortcut is the user's consent. The user can switch single items off.
 */
class AccessStore(context: Context) {
    private val prefs = context.getSharedPreferences("access", Context.MODE_PRIVATE)

    fun blocked(shortcutId: String): Set<String> = prefs.getStringSet(shortcutId, emptySet()).orEmpty()

    fun isAllowed(shortcutId: String, item: String) = item !in blocked(shortcutId)

    fun set(shortcutId: String, item: String, allowed: Boolean) {
        val next = blocked(shortcutId).toMutableSet().apply { if (allowed) remove(item) else add(item) }
        prefs.edit().putStringSet(shortcutId, next).apply()
    }

    companion object {
        fun env(name: String) = "env:$name"
        fun tool(name: String) = "tool:$name"
    }
}
