package dev.androidshortcut.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.androidshortcut.App
import dev.androidshortcut.data.StoredShortcut
import dev.androidshortcut.data.Template
import dev.androidshortcut.data.Templates
import dev.androidshortcut.run.ShortcutRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListScreen(
    onOpen: (String) -> Unit,
    onEdit: (String) -> Unit,
    onNew: (templateId: String) -> Unit,
    onRuns: () -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val repo = App.instance.repository
    val state by repo.state.collectAsStateWithLifecycle()
    val running by ShortcutRunner.running.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showTemplates by remember { mutableStateOf(false) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    fun run(sc: StoredShortcut) {
        val job = ShortcutRunner.launch(context, sc.id, mapOf("type" to "manual", "via" to "app"))
        scope.launch {
            job.join()
            val last = repo.runs.value.firstOrNull { it.shortcutId == sc.id }
            if (last != null && !last.ok) {
                snackbar.showSnackbar("${sc.ir.name}: ${if (last.line > 0) "satır ${last.line}: " else ""}${last.error}")
            }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Kısayollar") },
                actions = {
                    IconButton(onClick = onRuns) { Icon(Icons.Rounded.History, contentDescription = "Çalışma günlüğü") }
                    IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, contentDescription = "Ayarlar") }
                },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showTemplates = true },
                icon = { Icon(Icons.Rounded.Add, null) },
                text = { Text("Yeni") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        var overlayGranted by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
        androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
            val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) overlayGranted = android.provider.Settings.canDrawOverlays(context)
            }
            lifecycleOwner.lifecycle.addObserver(obs)
            onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
        }
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null -> CenterMessage(
                    title = "Bir sorun oluştu",
                    body = state.error!!,
                    action = "Tekrar dene" to { scope.launch(Dispatchers.IO) { repo.load(force = true) } },
                )
                state.shortcuts.isEmpty() -> CenterMessage(
                    title = "Henüz kısayol yok",
                    body = "TypeScript ile ilk otomasyonunu yaz ya da hazır bir şablondan başla.",
                    action = "Şablondan oluştur" to { showTemplates = true },
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(160.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val automations = state.shortcuts.filter { it.isAutomation }
                    val manual = state.shortcuts.filterNot { it.isAutomation }
                    // Triggered shortcuts can open apps/links/dialogs only with this one-time grant;
                    // without it Android forces a "tap to open" notification.
                    if (!overlayGranted && automations.any { "overlay" in it.ir.permissions }) {
                        item(span = { GridItemSpan(maxLineSpan) }) { BackgroundLaunchCard(granted = false) }
                    }
                    if (manual.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Kısayollar") }
                        items(manual, key = { it.id }) { sc ->
                            ShortcutTile(sc, sc.id in running, onClick = { run(sc) }, onDetails = { onOpen(sc.id) }, onEdit = { onEdit(sc.id) })
                        }
                    }
                    if (automations.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Otomasyonlar") }
                        items(automations, key = { it.id }) { sc ->
                            ShortcutTile(sc, sc.id in running, onClick = { onOpen(sc.id) }, onDetails = { onOpen(sc.id) }, onEdit = { onEdit(sc.id) })
                        }
                    }
                }
            }
        }
    }

    if (showTemplates) {
        TemplateSheet(
            onDismiss = { showTemplates = false },
            onPick = {
                showTemplates = false
                onNew(it.id)
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShortcutTile(sc: StoredShortcut, running: Boolean, onClick: () -> Unit, onDetails: () -> Unit, onEdit: () -> Unit) {
    val base = Visuals.color(sc.ir.color)
    var menu by remember { mutableStateOf(false) }
    Box(
        Modifier
            .aspectRatio(1.6f)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(base, base.copy(alpha = 0.78f))))
            .alpha(if (sc.enabled || !sc.isAutomation) 1f else 0.5f)
            .combinedClickable(onClick = onClick, onLongClick = onDetails),
    ) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 2.5.dp)
                } else {
                    Icon(Visuals.icon(sc.ir.icon), null, tint = Color.White, modifier = Modifier.size(26.dp))
                }
                if (sc.isAutomation) {
                    Spacer(Modifier.size(6.dp))
                    Icon(Icons.Rounded.AutoMode, "Otomasyon", tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.weight(1f))
                Box {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)).clickable { menu = true },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.MoreHoriz, "Menü", tint = Color.White, modifier = Modifier.size(18.dp)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Ayrıntılar") }, onClick = { menu = false; onDetails() })
                        DropdownMenuItem(text = { Text("Düzenle") }, onClick = { menu = false; onEdit() })
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text(sc.ir.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sc.isAutomation) {
                Text(
                    if (sc.enabled) sc.ir.triggers.filter { it.type != "manual" }.joinToString(" · ") { it.describe() } else "Kapalı",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplateSheet(onDismiss: () -> Unit, onPick: (Template) -> Unit) {
    val context = LocalContext.current
    val templates = remember { runCatching { Templates.list(context) }.getOrDefault(emptyList()) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Şablon seç", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (templates.isEmpty()) {
            Text("Şablonlar yüklenemedi", modifier = Modifier.padding(24.dp))
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            items(templates, key = { it.id }) { t ->
                ListItem(
                    headlineContent = { Text(Templates.TITLES[t.id] ?: t.id) },
                    supportingContent = { Text(t.description) },
                    modifier = Modifier.clickable { onPick(t) },
                )
            }
        }
    }
}

@Composable
fun CenterMessage(title: String, body: String, action: Pair<String, () -> Unit>? = null) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            Button(onClick = action.second) { Text(action.first) }
        }
    }
}
