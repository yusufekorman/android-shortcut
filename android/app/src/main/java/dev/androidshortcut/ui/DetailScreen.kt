package dev.androidshortcut.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.androidshortcut.App
import dev.androidshortcut.Capability
import dev.androidshortcut.PinnedShortcuts
import dev.androidshortcut.data.RunRecord
import dev.androidshortcut.data.ShareLinks
import dev.androidshortcut.run.ShortcutRunner
import dev.androidshortcut.triggers.TriggerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(id: String, onBack: () -> Unit, onEdit: (String) -> Unit) {
    val context = LocalContext.current
    val repo = App.instance.repository
    val state by repo.state.collectAsStateWithLifecycle()
    val runs by repo.runs.collectAsStateWithLifecycle()
    val running by ShortcutRunner.running.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var permissionTick by remember { mutableIntStateOf(0) }
    // Location triggers are registered once the permissions are granted (possibly in Settings).
    val resync = {
        if (repo.find(id)?.ir?.triggers?.any { it.type == "location" } == true) {
            scope.launch(Dispatchers.IO) { TriggerManager.sync(context) }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permissionTick++
        resync()
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionTick++
        resync()
    }

    val sc = state.shortcuts.firstOrNull { it.id == id }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Geri") } },
                actions = {
                    if (sc != null) {
                        IconButton(onClick = { onEdit(id) }) { Icon(Icons.Rounded.Edit, "Düzenle") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Diğer") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (PinnedShortcuts.isSupported(context)) {
                                    DropdownMenuItem(
                                        text = { Text("Ana ekrana ekle") },
                                        leadingIcon = { Icon(Icons.Rounded.AddToHomeScreen, null) },
                                        onClick = { menu = false; PinnedShortcuts.pin(context, sc) },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Bağlantı ile paylaş") },
                                    leadingIcon = { Icon(Icons.Rounded.Share, null) },
                                    onClick = {
                                        menu = false
                                        val link = ShareLinks.encode(sc.irJson)
                                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), sc.ir.name))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Sil") },
                                    leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                                    onClick = { menu = false; confirmDelete = true },
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            sc == null -> Box(Modifier.padding(padding)) { CenterMessage("Kısayol bulunamadı", "Silinmiş olabilir.", "Geri dön" to onBack) }
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Visuals.icon(sc.ir.icon), null, tint = Color.White,
                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Visuals.color(sc.ir.color)).padding(12.dp),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(sc.ir.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            sc.ir.description?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                item {
                    val isRunning = sc.id in running
                    Button(
                        onClick = {
                            val job = ShortcutRunner.launch(context, sc.id, mapOf("type" to "manual", "via" to "app"))
                            scope.launch {
                                job.join()
                                val last = repo.runs.value.firstOrNull { it.shortcutId == sc.id }
                                snackbar.showSnackbar(if (last?.ok == true) "Tamamlandı" else "Hata: ${last?.error}")
                            }
                        },
                        enabled = !isRunning,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        if (isRunning) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (isRunning) "Çalışıyor…" else "Şimdi çalıştır")
                    }
                }

                item { SectionHeader("Hızlı erişim") }
                item { QuickAccessCard(sc) }

                item { SectionHeader("Tetikleyiciler") }
                item {
                    Card {
                        if (sc.isAutomation) {
                            ListItem(
                                headlineContent = { Text("Otomasyon etkin") },
                                supportingContent = { Text(if (sc.enabled) "Tetikleyiciler dinleniyor" else "Yalnızca elle çalışır") },
                                trailingContent = {
                                    Switch(checked = sc.enabled, onCheckedChange = { on ->
                                        scope.launch {
                                            repo.setEnabled(sc.id, on)
                                            withContext(Dispatchers.IO) { TriggerManager.sync(context) }
                                        }
                                    })
                                },
                            )
                        }
                        sc.ir.triggers.forEach { t ->
                            ListItem(
                                leadingContent = { Icon(Visuals.triggerIcon(t.type), null) },
                                headlineContent = { Text(t.describe()) },
                            )
                        }
                    }
                }

                val hooks = sc.ir.triggers.filter { it.type == "webhook" }.mapNotNull { it.str("hook") }
                if (hooks.isNotEmpty()) {
                    item { SectionHeader("Webhook adresleri") }
                    item { WebhookAddresses(hooks) }
                }

                val caps = Capability.required(sc)
                if (caps.isNotEmpty()) {
                    item { SectionHeader("İzinler") }
                    item {
                        Card {
                            caps.forEach { cap ->
                                val granted = remember(permissionTick, cap) { cap.isGranted(context) }
                                ListItem(
                                    leadingContent = {
                                        Icon(
                                            if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null,
                                            tint = if (granted) Color(0xFF34C759) else Color(0xFFFF9500),
                                        )
                                    },
                                    headlineContent = { Text(cap.title) },
                                    supportingContent = {
                                        Text(
                                            if (cap.available) cap.reason
                                            else "Bu sürümde yok: bildirim tetikleyicileri yalnızca \"full\" sürümde çalışır (adb ile kurulur).",
                                        )
                                    },
                                    trailingContent = {
                                        if (!granted && cap.available) {
                                            FilledTonalButton(onClick = {
                                                // Background location can only be granted after foreground location.
                                                val runtime = if (cap == Capability.BACKGROUND_LOCATION && !Capability.LOCATION.isGranted(context)) {
                                                    Capability.LOCATION.runtimePermissions
                                                } else {
                                                    cap.runtimePermissions
                                                }
                                                if (runtime.isNotEmpty()) permissionLauncher.launch(runtime)
                                                else runCatching { context.startActivity(cap.settingsIntent(context)) }
                                            }) { Text("İzin ver") }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                if (sc.ir.env.isNotEmpty() || sc.ir.aiTools.isNotEmpty()) {
                    item { SectionHeader("Erişim") }
                    item { AccessCard(sc.id, sc.ir.env, sc.ir.aiTools) }
                }

                item { SectionHeader("Eylemler") }
                item { BlockPreview(sc.ir) }

                val history = runs.filter { it.shortcutId == sc.id }.take(10)
                item { SectionHeader("Son çalışmalar") }
                if (history.isEmpty()) {
                    item { Text("Henüz çalıştırılmadı", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp)) }
                } else {
                    items(history, key = { "${it.at}-${it.trigger}" }) { RunRow(it, showName = false) }
                }
                item {
                    OutlinedButton(onClick = { onEdit(sc.id) }, modifier = Modifier.fillMaxWidth()) { Text("TypeScript kodunu düzenle") }
                }
            }
        }
    }

    if (confirmDelete && sc != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("“${sc.ir.name}” silinsin mi?") },
            text = { Text("Bu işlem geri alınamaz. Ana ekrandaki kısayolu da devre dışı kalır.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        repo.delete(sc.id)
                        withContext(Dispatchers.IO) { TriggerManager.sync(context) }
                        onBack()
                    }
                }) { Text("Sil", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Vazgeç") } },
        )
    }
}

@Composable
fun SectionHeader(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, start = 4.dp))
}

@Composable
fun RunRow(r: RunRecord, showName: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Card(onClick = { expanded = !expanded }) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (r.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null,
                    tint = if (r.ok) Color(0xFF34C759) else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    (if (showName) "${r.name} · " else "") + Visuals.relativeTime(r.at) + " · " + TRIGGER_NAMES.getOrDefault(r.trigger, r.trigger),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Text("${r.durationMs} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!r.ok) {
                Text(
                    (if (r.line > 0) "Satır ${r.line}: " else "") + (r.error ?: ""),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (expanded) {
                Text(
                    DateFormat.getDateTimeInstance().format(Date(r.at)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (r.logs.isEmpty()) {
                    Text("Günlük çıktısı yok", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
                r.logs.forEach { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp)) }
            } else if (r.logs.isNotEmpty()) {
                Text("${r.logs.size} günlük satırı — görmek için dokun", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

private val TRIGGER_NAMES = mapOf(
    "manual" to "elle", "time" to "zamanlı", "interval" to "aralık", "battery" to "pil", "charging" to "şarj",
    "wifi" to "Wi-Fi", "bluetooth" to "Bluetooth", "headphones" to "kulaklık", "screen" to "ekran", "boot" to "açılış",
    "notification" to "bildirim",
)
