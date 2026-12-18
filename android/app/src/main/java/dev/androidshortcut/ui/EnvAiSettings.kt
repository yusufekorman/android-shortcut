package dev.androidshortcut.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.androidshortcut.App
import dev.androidshortcut.data.AiSettings
import dev.androidshortcut.data.EnvStore
import dev.androidshortcut.data.EnvVar

/** One-time "display over other apps" grant, so shortcuts open apps and links without asking. */
@Composable
fun BackgroundLaunchCard(granted: Boolean) {
    val context = LocalContext.current
    Card {
        ListItem(
            leadingContent = { Icon(if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.OpenInNew, null) },
            headlineContent = { Text(if (granted) "Arka planda açma: açık" else "Arka planda doğrudan aç") },
            supportingContent = {
                Text(
                    if (granted) "Tetikleyiciyle çalışan kısayollar uygulama, bağlantı ve soru pencerelerini sormadan açar."
                    else "Android, arka plandaki uygulamaların ekran açmasını engeller. Bu izni bir kez verirsen kısayollar " +
                        "uygulama ve bağlantıları bildirime dokunmanı beklemeden doğrudan açar.",
                )
            },
            trailingContent = if (granted) null else {
                {
                    TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    }) { Text("İzin ver") }
                }
            },
        )
    }
}

@Composable
fun AiSettingsCard(value: AiSettings, onChange: (AiSettings) -> Unit) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "ai.run / ai.ask, OpenAI uyumlu her API ile çalışır. OpenRouter'da tek anahtarla yüzlerce model var; " +
                    "OpenAI, Ollama veya LM Studio da olur.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = value.baseUrl, onValueChange = { onChange(value.copy(baseUrl = it.trim())) },
                label = { Text("API adresi") }, singleLine = true,
                isError = !(value.baseUrl.startsWith("http://") || value.baseUrl.startsWith("https://")),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    "OpenRouter" to AiSettings.OPENROUTER,
                    "OpenAI" to "https://api.openai.com/v1",
                    "Ollama" to "http://192.168.1.10:11434/v1",
                ).forEach { (label, url) -> TextButton(onClick = { onChange(value.copy(baseUrl = url)) }) { Text(label) } }
            }
            OutlinedTextField(
                value = value.apiKey, onValueChange = { onChange(value.copy(apiKey = it)) },
                label = { Text("API anahtarı") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = { Text("Cihazda şifreli saklanır. Ollama/LM Studio için boş bırakılabilir.") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = value.model, onValueChange = { onChange(value.copy(model = it.trim())) },
                label = { Text("Varsayılan model") }, singleLine = true,
                supportingText = { Text("Sağlayıcının yazdığı biçimde, ör. OpenRouter'da sağlayıcı/model. Kod içinde model: ile değiştirilebilir.") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun EnvVarsSection() {
    val vars by App.instance.env.vars.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<EnvVar?>(null) }
    var adding by remember { mutableStateOf(false) }
    Card {
        Column {
            if (vars.isEmpty()) {
                Text(
                    "Henüz değişken yok. Kısayollar env.get('AD') ile okur; API adresi, anahtar, ev konumu gibi değerleri bir kez buraya yaz.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            vars.forEach { v ->
                ListItem(
                    modifier = Modifier.padding(0.dp),
                    leadingContent = if (v.secret) { { Icon(Icons.Rounded.Lock, "Gizli") } } else null,
                    headlineContent = { Text(v.name, fontFamily = FontFamily.Monospace) },
                    supportingContent = { Text(if (v.secret) "••••••••" else v.value, maxLines = 1) },
                    trailingContent = { TextButton(onClick = { editing = v }) { Text("Düzenle") } },
                )
            }
            TextButton(onClick = { adding = true }, modifier = Modifier.padding(8.dp)) {
                Icon(Icons.Rounded.Add, null)
                Text("Değişken ekle")
            }
        }
    }
    if (adding || editing != null) {
        EnvVarDialog(
            initial = editing,
            existing = vars.map { it.name }.toSet() - setOfNotNull(editing?.name),
            onDismiss = { adding = false; editing = null },
            onSave = { v -> App.instance.env.put(v, editing?.name); adding = false; editing = null },
            onDelete = editing?.let { e -> { App.instance.env.remove(e.name); editing = null } },
        )
    }
}

@Composable
private fun EnvVarDialog(
    initial: EnvVar?,
    existing: Set<String>,
    onDismiss: () -> Unit,
    onSave: (EnvVar) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var value by remember { mutableStateOf(initial?.value ?: "") }
    var secret by remember { mutableStateOf(initial?.secret ?: false) }
    val nameOk = EnvStore.NAME.matches(name) && name !in existing
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Yeni değişken" else "Değişkeni düzenle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.trim().uppercase() },
                    label = { Text("Ad") }, singleLine = true, isError = name.isNotEmpty() && !nameOk,
                    supportingText = { Text(if (name in existing) "Bu ad zaten var" else "Harf, rakam ve _ ; ör. API_KEY") },
                )
                OutlinedTextField(
                    value = value, onValueChange = { value = it }, label = { Text("Değer") },
                    visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(secret, { secret = it })
                    Text("Gizli (şifreli saklanır, listede görünmez)")
                }
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error)
                        Text("Sil", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = { Button(enabled = nameOk, onClick = { onSave(EnvVar(name, value, secret)) }) { Text("Kaydet") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

/**
 * What the shortcut reads and hands to the AI model. All on by default (adding the
 * shortcut is consent); each item can be switched off.
 */
@Composable
fun AccessCard(shortcutId: String, envNames: List<String>, aiTools: List<String>) {
    val access = App.instance.access
    val vars by App.instance.env.vars.collectAsStateWithLifecycle()
    var blocked by remember(shortcutId) { mutableStateOf(access.blocked(shortcutId)) }
    fun toggle(item: String, allowed: Boolean) {
        access.set(shortcutId, item, allowed)
        blocked = access.blocked(shortcutId)
    }
    Card {
        Column {
            envNames.forEach { name ->
                val item = dev.androidshortcut.data.AccessStore.env(name)
                val defined = vars.firstOrNull { it.name == name }
                ListItem(
                    headlineContent = { Text("env.get(\"$name\")", fontFamily = FontFamily.Monospace) },
                    supportingContent = {
                        Text(
                            when {
                                defined == null -> "Tanımlı değil: Ayarlar → Ortam değişkenleri"
                                defined.secret -> "Gizli değişken"
                                else -> defined.value
                            },
                            maxLines = 1,
                            color = if (defined == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = { androidx.compose.material3.Switch(item !in blocked, { toggle(item, it) }) },
                )
            }
            if (aiTools.isNotEmpty()) {
                Text(
                    "Yapay zekânın kullanabileceği eylemler",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp),
                )
                aiTools.forEach { tool ->
                    val item = dev.androidshortcut.data.AccessStore.tool(tool)
                    ListItem(
                        headlineContent = { Text(ACTION_NAMES[tool] ?: tool) },
                        supportingContent = { Text(tool, fontFamily = FontFamily.Monospace) },
                        trailingContent = { androidx.compose.material3.Switch(item !in blocked, { toggle(item, it) }) },
                    )
                }
            }
        }
    }
}
