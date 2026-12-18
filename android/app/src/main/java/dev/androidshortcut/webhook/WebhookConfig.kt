package dev.androidshortcut.webhook

import android.content.Context
import android.net.ConnectivityManager
import java.net.Inet4Address
import java.security.SecureRandom

/**
 * User-editable webhook settings (Ayarlar → Webhook).
 *  - Local server: `http://<phone-ip>:<port>/hook/<name>?token=<token>` (same network only).
 *  - Relay: the phone subscribes to `<server>/<secret>-<name>` (ntfy protocol: ntfy.sh,
 *    self-hosted ntfy or `npx android-shortcut relay`).
 */
data class WebhookConfig(
    val localEnabled: Boolean = true,
    val port: Int = DEFAULT_PORT,
    val token: String = "",
    val relayEnabled: Boolean = false,
    val relayServer: String = DEFAULT_RELAY,
    val relaySecret: String = "",
    val relayToken: String = "",
) {
    val relayBase: String get() = relayServer.trim().trimEnd('/')

    fun localUrl(ip: String?, hook: String) = "http://${ip ?: "<telefon-ip>"}:$port/hook/$hook?token=$token"
    fun relayTopic(hook: String) = "$relaySecret-$hook"
    fun relayUrl(hook: String) = "$relayBase/${relayTopic(hook)}"

    companion object {
        const val DEFAULT_PORT = 8787
        const val DEFAULT_RELAY = "https://ntfy.sh"
        private const val PREFS = "webhook"
        private val random = SecureRandom()
        private const val ALPHABET = "abcdefghijkmnopqrstuvwxyz23456789"

        fun randomId(length: Int) = String(CharArray(length) { ALPHABET[random.nextInt(ALPHABET.length)] })

        fun load(context: Context): WebhookConfig {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            var token = p.getString("token", null)
            var secret = p.getString("relaySecret", null)
            if (token == null || secret == null) {
                token = token ?: randomId(24)
                secret = secret ?: randomId(20)
                p.edit().putString("token", token).putString("relaySecret", secret).apply()
            }
            return WebhookConfig(
                localEnabled = p.getBoolean("localEnabled", true),
                port = p.getInt("port", DEFAULT_PORT),
                token = token,
                relayEnabled = p.getBoolean("relayEnabled", false),
                relayServer = p.getString("relayServer", DEFAULT_RELAY)!!,
                relaySecret = secret,
                relayToken = p.getString("relayToken", "")!!,
            )
        }

        fun save(context: Context, c: WebhookConfig) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("localEnabled", c.localEnabled)
                .putInt("port", c.port)
                .putString("token", c.token)
                .putBoolean("relayEnabled", c.relayEnabled)
                .putString("relayServer", c.relayServer.trim())
                .putString("relaySecret", c.relaySecret)
                .putString("relayToken", c.relayToken.trim())
                .remove("relayLastId")
                .apply()
        }

        /** Id of the last relay message handled, so missed messages are replayed after a reconnect. */
        fun lastRelayId(context: Context): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("relayLastId", null)

        fun setLastRelayId(context: Context, id: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("relayLastId", id).apply()
        }

        /** IPv4 address of the active network (Wi-Fi / hotspot), shown in the local URL. */
        fun localIp(context: Context): String? {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
            return lp.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        }
    }
}
