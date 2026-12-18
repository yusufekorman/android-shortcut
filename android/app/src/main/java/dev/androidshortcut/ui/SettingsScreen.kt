package dev.androidshortcut.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.androidshortcut.data.AiSettings
import dev.androidshortcut.triggers.TriggerManager
import dev.androidshortcut.webhook.WebhookConfig
import dev.androidshortcut.webhook.WebhookHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = remember { WebhookConfig.load(context) }
    var config by remember { mutableStateOf(saved) }
    var portText by remember { mutableStateOf(saved.port.toString()) }
    val status by WebhookHub.STATUS.collectAsStateWithLifecycle()
    val ip = remember { WebhookConfig.localIp(context) }
    val port = portText.toIntOrNull()
    val portValid = port != null && port in 1024..65535
    val relayValid = !config.relayEnabled || config.relayBase.startsWith("http://") || config.relayBase.startsWith("https://")
    val savedAi = remember { AiSettings.load(context) }
    var ai by remember { mutableStateOf(savedAi) }
    val aiValid = ai.baseUrl.startsWith("http://") || ai.baseUrl.startsWith("https://")
    var overlayGranted by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) overlayGranted = android.provider.Settings.canDrawOverlays(context)
        }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }
    val dirty = config != saved || port != saved.port || ai != savedAi
    val canSave = dirty && portValid && relayValid && aiValid
    val save: () -> Unit = {
        val next = config.copy(port = port!!)
        scope.launch {
            withContext(Dispatchers.IO) {
                WebhookConfig.save(context, next)
                if (ai != savedAi) AiSettings.save(context, ai)
                TriggerManager.sync(context)
            }
            Toast.makeText(context, "Kaydedildi", Toast.LENGTH_SHORT).show()
            onBack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ayarlar") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Geri") } },
                actions = {
                    TextButton(enabled = canSave, onClick = save) { Text("Kaydet") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader("Arka planda açma")
            BackgroundLaunchCard(overlayGranted)

            SectionHeader("Yapay zekâ")
            AiSettingsCard(ai) { ai = it }

            SectionHeader("Ortam değişkenleri")
            EnvVarsSection()

            SectionHeader("Webhook · Yerel sunucu")
            Card {
                ListItem(
                    headlineContent = { Text("Aynı ağdan gelen istekleri dinle") },
                    supportingContent = { Text("Telefon bir port açar. Yalnızca aynı Wi-Fi'deki cihazlar (bilgisayar, Home Assistant…) ulaşabilir.") },
                    trailingContent = { Switch(config.localEnabled, { config = config.copy(localEnabled = it) }) },
                )
                if (config.localEnabled) {
                    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = portText, onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                            label = { Text("Port") }, singleLine = true, isError = !portValid,
                            supportingText = { if (!portValid) Text("1024–65535 arası olmalı") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        SecretRow("Anahtar (token)", config.token) { config = config.copy(token = WebhookConfig.randomId(24)) }
                        Text(
                            "Adres: " + config.copy(port = port ?: config.port).localUrl(ip, "<isim>"),
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                        )
                        if (ip == null) Text("Telefon şu an bir ağa bağlı görünmüyor.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        status.serverError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }

            SectionHeader("Webhook · Aktarıcı (internet)")
            Card {
                ListItem(
                    headlineContent = { Text("Aktarıcıya bağlan") },
                    supportingContent = { Text("Telefon aktarıcıyı dinler; webhook'u aktarıcıya gönderirsin. İnternetin her yerinden çalışır.") },
                    trailingContent = { Switch(config.relayEnabled, { config = config.copy(relayEnabled = it) }) },
                )
                if (config.relayEnabled) {
                    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = config.relayServer, onValueChange = { config = config.copy(relayServer = it.trim()) },
                            label = { Text("Sunucu") }, singleLine = true, isError = !relayValid,
                            supportingText = { Text("ntfy.sh, kendi ntfy sunucun veya `npx android-shortcut relay`") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("https://ntfy.sh").forEach { preset ->
                                TextButton(onClick = { config = config.copy(relayServer = preset) }) { Text(preset.removePrefix("https://")) }
                            }
                        }
                        SecretRow("Gizli önek", config.relaySecret) { config = config.copy(relaySecret = WebhookConfig.randomId(20)) }
                        OutlinedTextField(
                            value = config.relayToken, onValueChange = { config = config.copy(relayToken = it) },
                            label = { Text("Erişim anahtarı (isteğe bağlı)") }, singleLine = true,
                            supportingText = { Text("Sunucu kimlik istiyorsa (ntfy access token, relay --token)") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("Adres: " + config.relayUrl("<isim>"), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        Text(
                            "ntfy.sh herkese açıktır: konuyu bilen herkes mesaj gönderebilir. Gizli öneki kimseyle paylaşma; " +
                                "sızarsa yenile. Gövde 4 KB'ı aşarsa ntfy onu ek dosyaya çevirir.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!dirty) status.relay?.let { Text("Durum: $it", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }

            Text(
                "Webhook dinleyicisi yalnızca on.webhook() tetikleyicili etkin bir kısayol varken çalışır. " +
                    "Arka planda kapanmaması için kısayolun ayrıntılarındaki pil optimizasyonu iznini ver.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(enabled = canSave, onClick = save, modifier = Modifier.fillMaxWidth()) { Text("Kaydet") }
        }
    }
}

@Composable
private fun SecretRow(label: String, value: String, onRegenerate: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontFamily = FontFamily.Monospace)
        }
        IconButton(onClick = { clipboard.setText(AnnotatedString(value)) }) { Icon(Icons.Rounded.ContentCopy, "Kopyala") }
        IconButton(onClick = onRegenerate) { Icon(Icons.Rounded.Refresh, "Yenile") }
    }
}

/** Webhook addresses for the shortcut's hooks, shown on the detail screen. */
@Composable
fun WebhookAddresses(hooks: List<String>) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val config = remember { WebhookConfig.load(context) }
    val ip = remember { WebhookConfig.localIp(context) }
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!config.localEnabled && !config.relayEnabled) {
                Text("Yerel sunucu ve aktarıcı kapalı. Ayarlar'dan birini aç.", color = MaterialTheme.colorScheme.error)
            }
            hooks.forEach { hook ->
                val urls = buildList {
                    if (config.localEnabled) add("Aynı Wi-Fi" to config.localUrl(ip, hook))
                    if (config.relayEnabled) add("İnternet" to config.relayUrl(hook))
                }
                urls.forEach { (label, url) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("$label · $hook", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString("curl -d '{\"mesaj\":\"merhaba\"}' '$url'"))
                            Toast.makeText(context, "curl komutu kopyalandı", Toast.LENGTH_SHORT).show()
                        }) { Icon(Icons.Rounded.ContentCopy, "curl komutunu kopyala") }
                    }
                }
            }
        }
    }
}
