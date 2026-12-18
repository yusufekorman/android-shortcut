package dev.androidshortcut.ui

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.ToggleOn
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.androidshortcut.data.StoredShortcut
import dev.androidshortcut.tiles.QuickTiles
import dev.androidshortcut.widget.ShortcutsWidget

/** Widget and Quick Settings tile options on the detail screen. */
@Composable
fun QuickAccessCard(sc: StoredShortcut) {
    val context = LocalContext.current
    var pinned by remember(sc.id) { mutableStateOf(ShortcutsWidget.isPinned(context, sc.id)) }
    var slot by remember(sc.id) { mutableStateOf(QuickTiles.slotOf(context, sc.id)) }
    var menu by remember { mutableStateOf(false) }

    Card {
        ListItem(
            leadingContent = { Icon(Icons.Rounded.GridView, null) },
            headlineContent = { Text("Widget'ta göster") },
            supportingContent = { Text("Hiçbiri seçili değilse widget tüm kısayolları gösterir") },
            trailingContent = {
                Switch(pinned, { on ->
                    pinned = on
                    ShortcutsWidget.setPinned(context, sc.id, on)
                })
            },
        )
        ListItem(
            leadingContent = { Icon(Icons.Rounded.ToggleOn, null) },
            headlineContent = { Text("Hızlı Ayarlar kutucuğu") },
            supportingContent = { Text(slot?.let { "“Kısayol $it” kutucuğu bunu çalıştırır" } ?: "Bildirim panelinden tek dokunuşla çalıştır") },
            trailingContent = {
                Box {
                    TextButton(onClick = { menu = true }) { Text(if (slot == null) "Ata" else "Değiştir") }
                    DropdownMenu(menu, { menu = false }) {
                        (1..QuickTiles.SLOTS).forEach { s ->
                            val owner = QuickTiles.shortcutFor(context, s)?.takeIf { it != sc.id }
                            DropdownMenuItem(
                                text = { Text("Kutucuk $s" + if (owner != null) " (dolu)" else "") },
                                onClick = {
                                    menu = false
                                    QuickTiles.assign(context, s, sc.id)
                                    slot = s
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        QuickTiles.requestAdd(context, s, sc.ir.name) { added ->
                                            if (!added) Toast.makeText(context, "Bildirim panelini düzenleyip “Kısayol $s” kutucuğunu ekleyin", Toast.LENGTH_LONG).show()
                                        }
                                    } else {
                                        Toast.makeText(context, "Bildirim panelini düzenleyip “Kısayol $s” kutucuğunu ekleyin", Toast.LENGTH_LONG).show()
                                    }
                                },
                            )
                        }
                        if (slot != null) {
                            DropdownMenuItem(text = { Text("Kaldır") }, onClick = {
                                menu = false
                                QuickTiles.assign(context, slot!!, null)
                                slot = null
                            })
                        }
                    }
                }
            },
        )
    }
}
