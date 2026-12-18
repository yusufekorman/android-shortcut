package dev.androidshortcut.host

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.androidshortcut.App
import dev.androidshortcut.R
import dev.androidshortcut.data.AccessStore
import dev.androidshortcut.data.AiSettings
import dev.androidshortcut.engine.AiBackend
import dev.androidshortcut.engine.Host
import dev.androidshortcut.engine.Js
import dev.androidshortcut.engine.Json
import dev.androidshortcut.engine.ScriptError
import dev.androidshortcut.run.PromptRequest
import dev.androidshortcut.run.Prompts
import dev.androidshortcut.run.ShortcutRunner
import dev.androidshortcut.triggers.Geofences.currentLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Implements the device actions of the DSL (see `packages/android-shortcut/src/registry.ts`).
 */
class AndroidHost(
    private val context: Context,
    private val shortcutName: String,
    /** Nesting level of runShortcut() calls, to stop endless recursion. */
    private val depth: Int = 0,
    /** Id of the running shortcut, for its per-shortcut access switches. */
    private val shortcutId: String? = null,
) : Host {

    override fun supports(fn: String): Boolean = fn in FUNCTIONS

    private fun allowed(item: String) = shortcutId == null || App.instance.access.isAllowed(shortcutId, item)

    override val ai: AiBackend = object : AiBackend {
        private val settings by lazy { AiSettings.load(context) }
        override val defaultModel: String? get() = settings.model
        override fun toolAllowed(name: String) = allowed(AccessStore.tool(name))
        override suspend fun chat(body: Map<String, Any?>, baseUrl: String?, apiKey: String?): Map<String, Any?> =
            aiChat(body, baseUrl ?: settings.baseUrl, apiKey ?: settings.apiKey)
    }

    /** POST {base}/chat/completions (OpenAI-compatible: OpenRouter, OpenAI, Ollama, LM Studio…). */
    private suspend fun aiChat(body: Map<String, Any?>, baseUrl: String, apiKey: String): Map<String, Any?> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (!base.startsWith("http://") && !base.startsWith("https://")) throw ScriptError("Yapay zekâ adresi geçersiz: $base")
        val conn = URL("$base/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 180_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            // OpenRouter app attribution (optional, ignored by other providers)
            conn.setRequestProperty("X-Title", "Kisayollar")
            conn.outputStream.use { it.write(Json.stringify(body).toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val text = (if (status >= 400) conn.errorStream else conn.inputStream)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            val parsed = runCatching { Json.parse(text) }.getOrNull() as? Map<*, *>
            if (status >= 400) {
                val msg = (parsed?.get("error") as? Map<*, *>)?.get("message") ?: parsed?.get("error") ?: text.take(300)
                val hint = when (status) {
                    401, 403 -> " (API anahtarını kontrol edin: Ayarlar → Yapay zekâ)"
                    404 -> " (adres veya model adı yanlış olabilir)"
                    429 -> " (istek sınırı aşıldı, biraz sonra deneyin)"
                    else -> ""
                }
                throw ScriptError("Yapay zekâ isteği başarısız ($status): ${Js.toStr(msg)}$hint")
            }
            @Suppress("UNCHECKED_CAST")
            (parsed as? Map<String, Any?>) ?: throw ScriptError("Yapay zekâ yanıtı okunamadı: ${text.take(200)}")
        } catch (e: java.io.IOException) {
            throw ScriptError("Yapay zekâya bağlanılamadı: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun call(fn: String, args: List<Any?>): Any? {
        fun str(i: Int) = Js.toStr(args.getOrNull(i))
        fun num(i: Int) = Js.toNumber(args.getOrNull(i))
        fun opts(i: Int) = args.getOrNull(i) as? Map<*, *> ?: emptyMap<String, Any?>()

        return when (fn) {
            "notify" -> notify(str(0), args.getOrNull(1)?.let { Js.toStr(it) }, opts(2))
            "toast" -> main { Toast.makeText(context, str(0), if (str(1) == "long") Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show() }
            "vibrate" -> vibrate(args.getOrNull(0)?.let { num(0).toLong() } ?: 300L)
            "speak" -> speak(str(0), opts(1))
            "openUrl" -> launch(Intent(Intent.ACTION_VIEW, Uri.parse(str(0))), str(0))
            "openApp" -> {
                val intent = context.packageManager.getLaunchIntentForPackage(str(0))
                    ?: throw ScriptError("Uygulama bulunamadı: ${str(0)}")
                launch(intent, appLabel(str(0)))
            }
            "share" -> launch(
                Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, str(0)), args.getOrNull(1)?.let { Js.toStr(it) }),
                "Paylaş",
            )
            "flashlight" -> flashlight(args.getOrNull(0))
            "intent.start" -> launch(buildIntent(opts(0)), "Intent")
            "intent.broadcast" -> { context.sendBroadcast(buildIntent(opts(0))); null }
            "settings.open" -> launch(Intent(settingsAction(str(0))).apply {
                if (str(0) == "app") data = Uri.parse("package:${context.packageName}")
            }, "Ayarlar")
            "clipboard.get" -> main {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
            }
            "clipboard.set" -> main {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(shortcutName, str(0)))
                null
            }
            "http.get" -> http("GET", str(0), null, opts(1))
            "http.post" -> http("POST", str(0), args.getOrNull(1), opts(2))
            "http.request" -> opts(0).let { o -> http(Js.toStr(o["method"] ?: "GET").uppercase(Locale.ROOT), Js.toStr(o["url"]), o["body"], o) }
            "device.batteryLevel" -> context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).toDouble()
            "device.isCharging" -> context.getSystemService(BatteryManager::class.java).isCharging
            "device.isOnline" -> capabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            "device.isWifiConnected" -> capabilities()?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            "device.wifiSsid" -> wifiSsid(context)
            "device.isScreenOn" -> context.getSystemService(PowerManager::class.java).isInteractive
            "device.isHeadphonesConnected" -> headphonesConnected(context)
            "device.model" -> "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
            "device.androidVersion" -> Build.VERSION.SDK_INT.toDouble()
            "volume.get" -> audio().let { am -> stream(str(0)).let { s -> am.getStreamVolume(s) * 100.0 / am.getStreamMaxVolume(s) }.roundToInt().toDouble() }
            "volume.set" -> setVolume(str(0), num(1))
            "ringer.set" -> setRinger(str(0))
            "dnd.set" -> setDnd(Js.truthy(args.getOrNull(0)))
            "brightness.set" -> setBrightness(num(0))
            "chooseFromMenu" -> {
                val options = (args.getOrNull(1) as? List<*>)?.map { Js.toStr(it) }
                if (options.isNullOrEmpty()) throw ScriptError("chooseFromMenu(başlık, seçenekler) boş olmayan bir dizi bekler")
                Prompts.ask(context, PromptRequest(Prompts.newId(), PromptRequest.Kind.MENU, shortcutName, str(0), options = options))
            }
            "askForInput" -> opts(1).let { o ->
                Prompts.ask(
                    context,
                    PromptRequest(
                        Prompts.newId(), PromptRequest.Kind.INPUT, shortcutName, str(0),
                        default = o["default"]?.let { Js.toStr(it) },
                        inputType = (o["type"] as? String) ?: "text",
                        placeholder = o["placeholder"] as? String,
                    ),
                )
            }
            "confirm" -> Prompts.ask(
                context,
                PromptRequest(Prompts.newId(), PromptRequest.Kind.CONFIRM, shortcutName, args.getOrNull(1)?.let { Js.toStr(it) } ?: str(0), message = if (args.size > 1) str(0) else null),
            )
            "alert" -> Prompts.ask(
                context,
                PromptRequest(Prompts.newId(), PromptRequest.Kind.ALERT, shortcutName, args.getOrNull(1)?.let { Js.toStr(it) } ?: shortcutName, message = str(0)),
            )
            "runShortcut" -> runShortcut(str(0), args.getOrNull(1))
            "env.get" -> if (allowed(AccessStore.env(str(0)))) App.instance.env.get(str(0)) else null
            "location.current" -> currentLocation(context)
            else -> throw ScriptError("'$fn' desteklenmiyor")
        }
    }

    private suspend fun <T> main(block: () -> T): T = withContext(Dispatchers.Main) { block() }

    private suspend fun runShortcut(nameOrId: String, input: Any?): Any? {
        if (depth >= MAX_DEPTH) throw ScriptError("runShortcut en fazla $MAX_DEPTH kez iç içe çağrılabilir")
        val all = App.instance.repository.all()
        val target = all.firstOrNull { it.id == nameOrId }
            ?: all.firstOrNull { it.ir.name == nameOrId }
            ?: all.firstOrNull { it.ir.name.equals(nameOrId, ignoreCase = true) }
            ?: throw ScriptError("Kısayol bulunamadı: $nameOrId")
        val event = mapOf("type" to "manual", "via" to "shortcut", "input" to input, "caller" to shortcutName)
        val result = ShortcutRunner.runNow(context, target.id, event, depth + 1) ?: throw ScriptError("Kısayol bulunamadı: $nameOrId")
        if (!result.ok) throw ScriptError("“${target.ir.name}” başarısız: ${result.error}" + if (result.line > 0) " (satır ${result.line})" else "")
        return result.returnValue
    }

    // ---------------------------------------------------------------------
    // notifications & feedback
    // ---------------------------------------------------------------------

    private fun notify(title: String, text: String?, opts: Map<*, *>): Any? {
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            throw ScriptError("Bildirim izni verilmemiş")
        }
        val id = (opts["id"] as? Number)?.toInt() ?: NEXT_ID.incrementAndGet()
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val notification = NotificationCompat.Builder(context, App.CHANNEL_OUTPUT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(text?.let { NotificationCompat.BigTextStyle().bigText(it) })
            .setSubText(shortcutName)
            .setSilent(Js.truthy(opts["silent"]))
            .setAutoCancel(true)
            .setContentIntent(open?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) })
            .build()
        @SuppressLint("MissingPermission")
        NotificationManagerCompat.from(context).notify(id, notification)
        return id.toDouble()
    }

    private fun vibrate(ms: Long): Any? {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator.vibrate(VibrationEffect.createOneShot(ms.coerceIn(1, 10_000), VibrationEffect.DEFAULT_AMPLITUDE))
        return null
    }

    private suspend fun speak(text: String, opts: Map<*, *>): Any? {
        val tts = withTimeout(10_000) {
            suspendCancellableCoroutine<TextToSpeech> { cont ->
                var engine: TextToSpeech? = null
                engine = TextToSpeech(context.applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) cont.resume(engine!!)
                    else cont.cancel(ScriptError("Metin okuma motoru başlatılamadı"))
                }
                cont.invokeOnCancellation { engine.shutdown() }
            }
        }
        try {
            (opts["lang"] as? String)?.let { tts.language = Locale.forLanguageTag(it) }
            (opts["rate"] as? Number)?.let { tts.setSpeechRate(it.toFloat()) }
            withTimeout(5 * 60_000) {
                suspendCancellableCoroutine { cont ->
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { if (cont.isActive) cont.resume(Unit) }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { if (cont.isActive) cont.resume(Unit) }
                    })
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "shortcut")
                    cont.invokeOnCancellation { tts.stop() }
                }
            }
        } finally {
            tts.shutdown()
        }
        return null
    }

    // ---------------------------------------------------------------------
    // launching activities
    // ---------------------------------------------------------------------

    /**
     * Starts an activity. Android blocks activity starts from the background unless the app is
     * visible or has "display over other apps"; in that case we post a notification to tap instead.
     */
    private suspend fun launch(intent: Intent, label: String): Any? = main {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val canStart = App.instance.isInForeground || Settings.canDrawOverlays(context)
        if (canStart) {
            try {
                context.startActivity(intent)
                return@main null
            } catch (e: android.content.ActivityNotFoundException) {
                throw ScriptError("Bunu açabilecek uygulama yok: $label")
            } catch (e: SecurityException) {
                // fall through to notification
            }
        }
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            throw ScriptError("Arka plandan açılamadı: $label (\"Diğer uygulamaların üzerinde göster\" iznini verin)")
        }
        val pi = PendingIntent.getActivity(context, NEXT_ID.incrementAndGet(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, App.CHANNEL_ACTIONS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(shortcutName)
            .setContentText("Açmak için dokunun: $label")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        @SuppressLint("MissingPermission")
        NotificationManagerCompat.from(context).notify(NEXT_ID.incrementAndGet(), n)
        null
    }

    private fun appLabel(pkg: String): String = try {
        context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun buildIntent(o: Map<*, *>): Intent {
        val action = o["action"] as? String ?: throw ScriptError("intent için 'action' gerekli")
        return Intent(action).apply {
            val data = o["data"] as? String
            val type = o["type"] as? String
            when {
                data != null && type != null -> setDataAndType(Uri.parse(data), type)
                data != null -> setData(Uri.parse(data))
                type != null -> setType(type)
            }
            (o["package"] as? String)?.let { setPackage(it) }
            (o["extras"] as? Map<*, *>)?.forEach { (k, v) ->
                when (v) {
                    is Boolean -> putExtra(k.toString(), v)
                    is Double -> if (v % 1.0 == 0.0 && kotlin.math.abs(v) < Int.MAX_VALUE) putExtra(k.toString(), v.toInt()) else putExtra(k.toString(), v)
                    null -> {}
                    else -> putExtra(k.toString(), Js.toStr(v))
                }
            }
        }
    }

    private fun settingsAction(page: String) = when (page) {
        "wifi" -> Settings.ACTION_WIFI_SETTINGS
        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
        "display" -> Settings.ACTION_DISPLAY_SETTINGS
        "sound" -> Settings.ACTION_SOUND_SETTINGS
        "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
        "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
        "notifications" -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
        "app" -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        else -> Settings.ACTION_SETTINGS
    }

    // ---------------------------------------------------------------------
    // hardware
    // ---------------------------------------------------------------------

    private fun flashlight(state: Any?): Any? {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: throw ScriptError("Bu cihazda el feneri yok")
        val on = if (state == "toggle") !torchOn else Js.truthy(state)
        cm.setTorchMode(id, on)
        torchOn = on
        return on
    }

    private fun audio() = context.getSystemService(AudioManager::class.java)

    private fun stream(name: String) = when (name) {
        "media", "music" -> AudioManager.STREAM_MUSIC
        "ring" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "notification" -> AudioManager.STREAM_NOTIFICATION
        "call" -> AudioManager.STREAM_VOICE_CALL
        else -> throw ScriptError("Bilinmeyen ses akışı: $name (media, ring, alarm, notification)")
    }

    private fun setVolume(name: String, percent: Double): Any? {
        val am = audio()
        val s = stream(name)
        val max = am.getStreamMaxVolume(s)
        try {
            am.setStreamVolume(s, (percent.coerceIn(0.0, 100.0) / 100 * max).roundToInt(), 0)
        } catch (e: SecurityException) {
            throw ScriptError("Rahatsız Etmeyin açıkken ses değiştirilemedi (Rahatsız Etmeyin erişimi gerekli)")
        }
        return null
    }

    private fun requirePolicyAccess() {
        if (!context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted) {
            throw ScriptError("\"Rahatsız Etmeyin\" erişimi verilmemiş")
        }
    }

    private fun setRinger(mode: String): Any? {
        val m = when (mode) {
            "normal" -> AudioManager.RINGER_MODE_NORMAL
            "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
            "silent" -> AudioManager.RINGER_MODE_SILENT
            else -> throw ScriptError("Zil modu normal, vibrate veya silent olmalı")
        }
        try {
            audio().ringerMode = m
        } catch (e: SecurityException) {
            requirePolicyAccess()
            throw e
        }
        return null
    }

    private fun setDnd(enabled: Boolean): Any? {
        requirePolicyAccess()
        context.getSystemService(NotificationManager::class.java).setInterruptionFilter(
            if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL,
        )
        return null
    }

    private fun setBrightness(percent: Double): Any? {
        if (!Settings.System.canWrite(context)) throw ScriptError("\"Sistem ayarlarını değiştirme\" izni verilmemiş")
        val cr = context.contentResolver
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (percent.coerceIn(0.0, 100.0) / 100 * 255).roundToInt().coerceAtLeast(1))
        return null
    }

    private fun capabilities(): NetworkCapabilities? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    // ---------------------------------------------------------------------
    // network
    // ---------------------------------------------------------------------

    private suspend fun http(method: String, url: String, body: Any?, opts: Map<*, *>): Any? = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) throw ScriptError("Geçersiz adres: $url")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            val timeout = (opts["timeout"] as? Number)?.toInt() ?: 15_000
            conn.connectTimeout = timeout
            conn.readTimeout = timeout
            conn.requestMethod = method
            conn.setRequestProperty("User-Agent", "AndroidShortcut/1.0")
            val headers = opts["headers"] as? Map<*, *>
            headers?.forEach { (k, v) -> conn.setRequestProperty(k.toString(), Js.toStr(v)) }
            if (body != null && method != "GET") {
                val (payload, type) = if (body is String) body to "text/plain; charset=utf-8" else Json.stringify(body) to "application/json; charset=utf-8"
                if (headers?.keys?.none { it.toString().equals("content-type", true) } != false) conn.setRequestProperty("Content-Type", type)
                conn.doOutput = true
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status >= 400) conn.errorStream else conn.inputStream
            val text = stream?.use { s -> s.readBytes().let { b -> if (b.size > 5_000_000) throw ScriptError("Yanıt çok büyük") else String(b, Charsets.UTF_8) } } ?: ""
            val json = runCatching { if (text.isBlank()) null else Json.parse(text) }.getOrNull()
            linkedMapOf<String, Any?>(
                "status" to status.toDouble(),
                "ok" to (status in 200..299),
                "body" to text,
                "json" to json,
                "headers" to LinkedHashMap<String, Any?>().also { h ->
                    conn.headerFields.forEach { (k, v) -> if (k != null) h[k.lowercase(Locale.ROOT)] = v.joinToString(", ") }
                },
            )
        } catch (e: java.io.IOException) {
            throw ScriptError("İstek başarısız: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private val NEXT_ID = AtomicInteger(1000)

        @Volatile
        private var torchOn = false

        private const val MAX_DEPTH = 8

        val FUNCTIONS = setOf(
            "chooseFromMenu", "askForInput", "confirm", "alert", "runShortcut", "location.current", "env.get",
            "notify", "toast", "vibrate", "speak", "openUrl", "openApp", "share", "flashlight",
            "intent.start", "intent.broadcast", "settings.open", "clipboard.get", "clipboard.set",
            "http.get", "http.post", "http.request",
            "device.batteryLevel", "device.isCharging", "device.isOnline", "device.isWifiConnected", "device.wifiSsid",
            "device.isScreenOn", "device.isHeadphonesConnected", "device.model", "device.androidVersion",
            "volume.get", "volume.set", "ringer.set", "dnd.set", "brightness.set",
        )

        private val HEADPHONE_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )

        fun isHeadphone(type: Int) = type in HEADPHONE_TYPES

        fun headphonesConnected(context: Context) =
            context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isHeadphone(it.type) }

        /** Current Wi-Fi SSID or null (needs location permission + location enabled). */
        @Suppress("DEPRECATION")
        fun wifiSsid(context: Context): String? {
            val wm = context.applicationContext.getSystemService(WifiManager::class.java)
            val ssid = wm.connectionInfo?.ssid ?: return null
            return cleanSsid(ssid)
        }

        fun cleanSsid(raw: String?): String? =
            raw?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == "<unknown ssid>" }

        @SuppressLint("MissingPermission")
        fun bluetoothName(device: android.bluetooth.BluetoothDevice?): String? = try {
            device?.name
        } catch (e: SecurityException) {
            null
        }
    }
}
