package dev.androidshortcut.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Webhook
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Nightlight
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

object Visuals {
    private val icons: Map<String, ImageVector> = mapOf(
        "bolt" to Icons.Rounded.Bolt, "battery" to Icons.Rounded.BatteryAlert, "wifi" to Icons.Rounded.Wifi,
        "bluetooth" to Icons.Rounded.Bluetooth, "headphones" to Icons.Rounded.Headphones, "alarm" to Icons.Rounded.Alarm,
        "sun" to Icons.Rounded.WbSunny, "moon" to Icons.Rounded.Nightlight, "home" to Icons.Rounded.Home,
        "work" to Icons.Rounded.Work, "car" to Icons.Rounded.DirectionsCar, "music" to Icons.Rounded.MusicNote,
        "bell" to Icons.Rounded.Notifications, "message" to Icons.Rounded.ChatBubble, "globe" to Icons.Rounded.Language,
        "star" to Icons.Rounded.Star, "heart" to Icons.Rounded.Favorite, "flash" to Icons.Rounded.FlashlightOn,
        "timer" to Icons.Rounded.Timer, "phone" to Icons.Rounded.PhoneAndroid, "volume" to Icons.Rounded.VolumeUp,
        "code" to Icons.Rounded.Code,
    )

    fun icon(name: String?): ImageVector = icons[name] ?: Icons.Rounded.Bolt

    fun color(hex: String?): Color = try {
        Color(android.graphics.Color.parseColor(hex ?: "#5856D6"))
    } catch (e: IllegalArgumentException) {
        Color(0xFF5856D6)
    }

    /** ARGB int of the shortcut color (for RemoteViews). */
    fun colorArgb(hex: String?): Int = try {
        android.graphics.Color.parseColor(hex ?: "#5856D6")
    } catch (e: IllegalArgumentException) {
        0xFF5856D6.toInt()
    }

    fun triggerIcon(type: String): ImageVector = when (type) {
        "manual" -> Icons.Rounded.TouchApp
        "time" -> Icons.Rounded.Schedule
        "interval" -> Icons.Rounded.Timer
        "cron" -> Icons.Rounded.EventRepeat
        "battery" -> Icons.Rounded.BatteryAlert
        "charging" -> Icons.Rounded.Usb
        "wifi" -> Icons.Rounded.Wifi
        "bluetooth" -> Icons.Rounded.Bluetooth
        "headphones" -> Icons.Rounded.Headphones
        "screen" -> Icons.Rounded.ScreenLockPortrait
        "boot" -> Icons.Rounded.PowerSettingsNew
        "notification" -> Icons.Rounded.Notifications
        "webhook" -> Icons.Rounded.Webhook
        "location" -> Icons.Rounded.LocationOn
        "share" -> Icons.Rounded.IosShare
        else -> Icons.Rounded.Bolt
    }

    fun relativeTime(ms: Long, now: Long = System.currentTimeMillis()): String {
        val s = (now - ms) / 1000
        return when {
            s < 60 -> "az önce"
            s < 3600 -> "${s / 60} dk önce"
            s < 86400 -> "${s / 3600} sa önce"
            else -> "${s / 86400} gün önce"
        }
    }
}
