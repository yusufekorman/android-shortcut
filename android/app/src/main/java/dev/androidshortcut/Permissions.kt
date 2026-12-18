package dev.androidshortcut

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.androidshortcut.data.StoredShortcut
import dev.androidshortcut.triggers.NotificationTriggerService

/** Capabilities a shortcut can need (names match the compiler's `permissions` list). */
enum class Capability(val key: String, val title: String, val reason: String) {
    NOTIFICATIONS("notifications", "Bildirimler", "Bildirim göstermek ve arka planda çalışmak için"),
    BLUETOOTH("bluetooth", "Yakındaki cihazlar", "Bluetooth cihaz adlarını okumak için"),
    LOCATION("location", "Konum", "Konumu ve bağlı Wi-Fi ağının adını okumak için"),
    BACKGROUND_LOCATION("backgroundLocation", "Konuma her zaman erişim", "Uygulama kapalıyken bölgeye girip çıkmayı algılamak için (\"Her zaman izin ver\" seçin)"),
    NOTIFICATION_LISTENER("notificationListener", "Bildirim erişimi", "Gelen bildirimlere tepki vermek için"),
    DND("dndAccess", "Rahatsız Etmeyin erişimi", "Zil modu ve Rahatsız Etmeyin'i değiştirmek için"),
    WRITE_SETTINGS("writeSettings", "Sistem ayarlarını değiştirme", "Ekran parlaklığını ayarlamak için"),
    EXACT_ALARM("exactAlarm", "Alarm ve hatırlatıcılar", "Belirli saatte tam zamanında çalışmak için"),
    OVERLAY("overlay", "Diğer uygulamaların üzerinde göster", "Arka plandan uygulama ve bağlantı açmak için"),
    BATTERY_OPTIMIZATION("batteryOptimization", "Pil optimizasyonundan muaf", "Webhook dinleyicisinin arka planda kapanmaması için (Ayarlar'da \"Kısayollar\" → Kısıtlanmamış)"),
    ;

    /** Runtime permissions requested with the system dialog; empty = opened in Settings. */
    val runtimePermissions: Array<String>
        get() = when (this) {
            NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
            BLUETOOTH -> if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()
            LOCATION -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            // Must be requested after (and separately from) the foreground location permission.
            BACKGROUND_LOCATION -> if (Build.VERSION.SDK_INT >= 29) arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else LOCATION.runtimePermissions
            else -> emptyArray()
        }

    /** False if this build cannot provide the capability at all. */
    val available: Boolean
        get() = this != NOTIFICATION_LISTENER || BuildConfig.NOTIFICATION_TRIGGERS

    fun isGranted(context: Context): Boolean = available && when (this) {
        NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled()
        BLUETOOTH, LOCATION, BACKGROUND_LOCATION -> runtimePermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        NOTIFICATION_LISTENER -> NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        DND -> context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        WRITE_SETTINGS -> Settings.System.canWrite(context)
        EXACT_ALARM -> Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        OVERLAY -> Settings.canDrawOverlays(context)
        BATTERY_OPTIMIZATION -> context.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }

    /** Settings screen for capabilities that are not runtime permissions (or were denied permanently). */
    fun settingsIntent(context: Context): Intent {
        val pkg = Uri.parse("package:${context.packageName}")
        return when (this) {
            NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            NOTIFICATION_LISTENER -> if (Build.VERSION.SDK_INT >= 30) {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(context, NotificationTriggerService::class.java).flattenToString())
            } else {
                Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
            }
            DND -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            WRITE_SETTINGS -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg)
            EXACT_ALARM -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg) else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
            // The list screen needs no special permission (ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS would).
            BATTERY_OPTIMIZATION -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        }
    }

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }

        /**
         * Capabilities relevant for [sc]. "overlay" is only needed when the shortcut runs from the
         * background (it has a non-manual trigger).
         */
        fun required(sc: StoredShortcut): List<Capability> = sc.ir.permissions.mapNotNull(::of)
            .filter { it != OVERLAY || sc.isAutomation }
            .let { if (sc.isAutomation && NOTIFICATIONS !in it) it + NOTIFICATIONS else it }
            .distinct()
            .sortedBy { it.ordinal }
    }
}
