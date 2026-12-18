package dev.androidshortcut.tiles

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.androidshortcut.App
import dev.androidshortcut.MainActivity
import dev.androidshortcut.R
import dev.androidshortcut.RunShortcutActivity

/** Three Quick Settings tiles ("Kısayol 1-3"); each runs the shortcut assigned to its slot. */
object QuickTiles {
    const val SLOTS = 3
    private const val PREFS = "tiles"

    fun component(context: Context, slot: Int) = ComponentName(
        context,
        when (slot) { 1 -> Tile1::class.java; 2 -> Tile2::class.java; else -> Tile3::class.java },
    )

    fun shortcutFor(context: Context, slot: Int): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("slot$slot", null)

    /** Slot the shortcut is assigned to, or null. */
    fun slotOf(context: Context, id: String): Int? = (1..SLOTS).firstOrNull { shortcutFor(context, it) == id }

    fun assign(context: Context, slot: Int, id: String?) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        // one slot per shortcut
        if (id != null) (1..SLOTS).filter { shortcutFor(context, it) == id }.forEach { edit.remove("slot$it") }
        if (id == null) edit.remove("slot$slot") else edit.putString("slot$slot", id)
        edit.apply()
        refresh(context)
    }

    /** Asks the system to add the tile to the Quick Settings panel (Android 13+). */
    @SuppressLint("WrongConstant")
    fun requestAdd(context: Context, slot: Int, label: String, onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) return onResult(false)
        val sbm = context.getSystemService(StatusBarManager::class.java)
        sbm.requestAddTileService(
            component(context, slot), label, Icon.createWithResource(context, R.drawable.ic_bolt), context.mainExecutor,
        ) { result -> onResult(result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) }
    }

    fun refresh(context: Context) {
        for (slot in 1..SLOTS) runCatching { TileService.requestListeningState(context, component(context, slot)) }
    }
}

abstract class ShortcutTileService(private val slot: Int) : TileService() {
    private fun shortcut() = QuickTiles.shortcutFor(this, slot)?.let { App.instance.repository.find(it) }

    override fun onStartListening() {
        val tile = qsTile ?: return
        val sc = shortcut()
        tile.label = sc?.ir?.name ?: "Kısayol $slot"
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = if (sc == null) "Atanmadı" else "Kısayollar"
        tile.state = if (sc == null) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_bolt)
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // the Intent overload is the only one before Android 14
    override fun onClick() {
        val sc = shortcut()
        // Run through the (invisible) activity: the app is then in the foreground and may open
        // apps or ask questions.
        val intent = if (sc == null) {
            Intent(this, MainActivity::class.java)
        } else {
            Intent(this, RunShortcutActivity::class.java).setData(Uri.parse("ashortcut://run/${sc.id}?via=tile"))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, slot, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

class Tile1 : ShortcutTileService(1)
class Tile2 : ShortcutTileService(2)
class Tile3 : ShortcutTileService(3)
