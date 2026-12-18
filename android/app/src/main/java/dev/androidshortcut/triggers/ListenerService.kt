package dev.androidshortcut.triggers

import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.androidshortcut.App
import dev.androidshortcut.MainActivity
import dev.androidshortcut.R
import dev.androidshortcut.host.AndroidHost
import dev.androidshortcut.webhook.WebhookHub

/**
 * Foreground service that listens for device events while at least one enabled shortcut has a
 * battery / charging / wifi / bluetooth / headphones / screen trigger. Android does not deliver
 * these broadcasts to manifest receivers anymore, so a running process is required.
 */
class ListenerService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var registeredTypes = emptySet<String>()
    private var receiver: BroadcastReceiver? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var audioCallback: AudioDeviceCallback? = null
    private var lastBattery = -1
    private var startedAt = 0L
    private val wifiNetworks = mutableMapOf<Network, String?>()
    private val webhooks by lazy { WebhookHub(applicationContext) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        refresh()
        return START_STICKY
    }

    private fun startInForeground() {
        val count = TriggerManager.LISTENER_TYPES.sumOf { TriggerManager.matching(it).size }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, App.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Otomasyonlar etkin")
            .setContentText("$count tetikleyici dinleniyor")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
    }

    /** Re-registers listeners for the trigger types currently in use. */
    private fun refresh() {
        val types = TriggerManager.LISTENER_TYPES.filter { TriggerManager.matching(it).isNotEmpty() }.toSet()
        if (types.isEmpty()) {
            webhooks.stop()
            stopSelf()
            return
        }
        // Restarts the server / relay when hooks or webhook settings changed.
        webhooks.update(
            TriggerManager.matching("webhook").flatMap { sc -> sc.ir.triggers.filter { it.type == "webhook" }.mapNotNull { it.str("hook") } }.toSet(),
        )
        if (types == registeredTypes) return
        unregisterAll()
        registeredTypes = types
        startedAt = SystemClock.elapsedRealtime()

        val filter = IntentFilter()
        if ("battery" in types) filter.addAction(Intent.ACTION_BATTERY_CHANGED)
        if ("charging" in types) {
            filter.addAction(Intent.ACTION_POWER_CONNECTED)
            filter.addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if ("screen" in types) {
            filter.addAction(Intent.ACTION_SCREEN_ON)
            filter.addAction(Intent.ACTION_SCREEN_OFF)
            filter.addAction(Intent.ACTION_USER_PRESENT)
        }
        if ("bluetooth" in types) {
            filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        if (filter.countActions() > 0) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = onBroadcast(intent)
            }
            ContextCompat.registerReceiver(this, r, filter, ContextCompat.RECEIVER_EXPORTED)
            receiver = r
        }
        if ("wifi" in types) registerWifi()
        if ("headphones" in types) registerHeadphones()
    }

    private fun onBroadcast(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BATTERY_CHANGED -> {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (level < 0) return
                val pct = level * 100 / scale
                val previous = lastBattery
                lastBattery = pct
                if (previous < 0 || previous == pct) return
                TriggerManager.fire(this, "battery", mapOf("level" to pct.toDouble())) { t ->
                    val below = t.num("below")
                    val above = t.num("above")
                    (below != null && previous >= below && pct < below) || (above != null && previous <= above && pct > above)
                }
            }
            Intent.ACTION_POWER_CONNECTED -> fire("charging", "connected")
            Intent.ACTION_POWER_DISCONNECTED -> fire("charging", "disconnected")
            Intent.ACTION_SCREEN_ON -> fire("screen", "on")
            Intent.ACTION_SCREEN_OFF -> fire("screen", "off")
            Intent.ACTION_USER_PRESENT -> fire("screen", "unlocked")
            BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val name = AndroidHost.bluetoothName(device)
                val event = if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) "connected" else "disconnected"
                TriggerManager.fire(this, "bluetooth", mapOf("event" to event, "device" to name)) { t ->
                    t.str("event") == event && (t.str("device") == null || t.str("device").equals(name, ignoreCase = true))
                }
            }
        }
    }

    private fun fire(type: String, event: String) {
        TriggerManager.fire(this, type, mapOf("event" to event)) { it.str("event") == event }
    }

    /** Ignore the callbacks Android sends for the state that already exists at registration. */
    private fun warmingUp() = SystemClock.elapsedRealtime() - startedAt < 3_000

    private fun registerWifi() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val onCapabilities: (Network, NetworkCapabilities) -> Unit = { network, caps ->
            if (!wifiNetworks.containsKey(network)) {
                val ssid = if (Build.VERSION.SDK_INT >= 31) {
                    AndroidHost.cleanSsid((caps.transportInfo as? WifiInfo)?.ssid)
                } else {
                    AndroidHost.wifiSsid(this@ListenerService)
                }
                wifiNetworks[network] = ssid
                if (!warmingUp()) handler.post { fireWifi("connected", ssid) }
            }
        }
        val onLost: (Network) -> Unit = { network ->
            val ssid = wifiNetworks.remove(network)
            handler.post { fireWifi("disconnected", ssid) }
        }
        // FLAG_INCLUDE_LOCATION_INFO (API 31+) is needed to read the SSID from the callback.
        val cb = if (Build.VERSION.SDK_INT >= 31) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onCapabilities(network, caps)
                override fun onLost(network: Network) = onLost(network)
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onCapabilities(network, caps)
                override fun onLost(network: Network) = onLost(network)
            }
        }
        cm.registerNetworkCallback(request, cb)
        networkCallback = cb
    }

    private fun fireWifi(event: String, ssid: String?) {
        TriggerManager.fire(this, "wifi", mapOf("event" to event, "ssid" to ssid)) { t ->
            t.str("event") == event && (t.str("ssid") == null || t.str("ssid") == ssid)
        }
    }

    private fun registerHeadphones() {
        val am = getSystemService(AudioManager::class.java)
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                if (warmingUp() || added.none { AndroidHost.isHeadphone(it.type) }) return
                fire("headphones", "plugged")
            }

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (removed.none { AndroidHost.isHeadphone(it.type) }) return
                fire("headphones", "unplugged")
            }
        }
        am.registerAudioDeviceCallback(cb, handler)
        audioCallback = cb
    }

    private fun unregisterAll() {
        receiver?.let { runCatching { unregisterReceiver(it) } }
        receiver = null
        networkCallback?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        networkCallback = null
        audioCallback?.let { getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(it) }
        audioCallback = null
        wifiNetworks.clear()
        lastBattery = -1
        registeredTypes = emptySet()
    }

    override fun onDestroy() {
        unregisterAll()
        webhooks.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_REFRESH = "dev.androidshortcut.REFRESH"
        private const val NOTIFICATION_ID = 1
    }
}
