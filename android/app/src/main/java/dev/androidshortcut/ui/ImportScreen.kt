package dev.androidshortcut.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.androidshortcut.App
import dev.androidshortcut.engine.IrParser
import dev.androidshortcut.engine.ShortcutIr
import dev.androidshortcut.triggers.TriggerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface ImportState {
    data object Loading : ImportState
    data object Empty : ImportState
    data class Error(val message: String) : ImportState
    data class Ready(val json: String, val ir: ShortcutIr) : ImportState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(payload: String?, onDone: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ImportState>(ImportState.Loading) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(payload) {
        state = when {
            payload.isNullOrBlank() -> ImportState.Empty
            else -> withContext(Dispatchers.Default) {
                try {
                    ImportState.Ready(payload, IrParser.parse(payload))
                } catch (e: Exception) {
                    ImportState.Error(e.message ?: "Dosya okunamadı")
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Kısayol içe aktar") },
                navigationIcon = { IconButton(onClick = { onDone(null) }) { Icon(Icons.Rounded.Close, "Kapat") } },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (val s = state) {
                ImportState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                ImportState.Empty -> CenterMessage("Geçersiz bağlantı", "Bağlantıda kısayol verisi yok.", "Kapat" to { onDone(null) })
                is ImportState.Error -> CenterMessage("İçe aktarılamadı", s.message, "Kapat" to { onDone(null) })
                is ImportState.Ready -> LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Visuals.icon(s.ir.icon), null, tint = Color.White,
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Visuals.color(s.ir.color)).padding(12.dp),
                            )
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(s.ir.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    if (s.ir.source != null) "TypeScript kaynağıyla birlikte" else "Kaynak kod içermiyor (düzenlenemez)",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            "Yalnızca güvendiğin kişilerden gelen kısayolları içe aktar. Kısayollar bildirim gönderebilir, web istekleri yapabilir ve ayarları değiştirebilir.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item { SectionHeader("Tetikleyiciler") }
                    item {
                        Card { s.ir.triggers.forEach { t -> ListItem(leadingContent = { Icon(Visuals.triggerIcon(t.type), null) }, headlineContent = { Text(t.describe()) }) } }
                    }
                    if (s.ir.permissions.isNotEmpty()) {
                        item { SectionHeader("İstenen yetenekler") }
                        item { Text(s.ir.permissions.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    item { SectionHeader("Eylemler") }
                    item { BlockPreview(s.ir) }
                    item {
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                saving = true
                                scope.launch {
                                    try {
                                        val saved = App.instance.repository.save(s.json)
                                        withContext(Dispatchers.IO) { TriggerManager.sync(context) }
                                        onDone(saved.id)
                                    } catch (e: Exception) {
                                        state = ImportState.Error(e.message ?: "Kaydedilemedi")
                                    } finally {
                                        saving = false
                                    }
                                }
                            },
                            enabled = !saving,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text(if (saving) "Ekleniyor…" else "Kısayollarıma ekle") }
                    }
                }
            }
        }
    }
}
