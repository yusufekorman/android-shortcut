package dev.androidshortcut

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.androidshortcut.run.PromptRequest
import dev.androidshortcut.run.PromptRequest.Kind
import dev.androidshortcut.run.Prompts
import dev.androidshortcut.ui.AppTheme

/** Dialog for chooseFromMenu / askForInput / confirm / alert. Closes when answered or timed out. */
class PromptActivity : ComponentActivity() {
    private var id = -1
    private var answered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getIntExtra(EXTRA_ID, -1)
        val request = Prompts.get(id)
        if (request == null) {
            finish()
            return
        }
        setContent {
            AppTheme {
                val open by Prompts.open.collectAsStateWithLifecycle()
                LaunchedEffect(open) { if (id !in open) finish() }
                PromptDialog(request) { value ->
                    answered = true
                    Prompts.answer(id, value)
                    finish()
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing && !answered) Prompts.get(id)?.let { Prompts.answer(id, it.cancelValue) }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ID = "prompt_id"
    }
}

@Composable
private fun PromptDialog(r: PromptRequest, onResult: (Any?) -> Unit) {
    val subtitle: @Composable () -> Unit = {
        Text(r.shortcutName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
    when (r.kind) {
        Kind.MENU -> AlertDialog(
            onDismissRequest = { onResult(null) },
            title = { Column { subtitle(); Text(r.title) } },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    itemsIndexed(r.options) { i, option ->
                        if (i > 0) HorizontalDivider()
                        ListItem(
                            headlineContent = { Text(option) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { onResult(option) },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { onResult(null) }) { Text("Vazgeç") } },
        )
        Kind.INPUT -> {
            var text by remember { mutableStateOf(r.default ?: "") }
            val number = r.inputType == "number"
            val parsed = if (number) text.replace(',', '.').trim().toDoubleOrNull() else null
            val valid = !number || parsed != null
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            AlertDialog(
                onDismissRequest = { onResult(null) },
                title = { Column { subtitle(); Text(r.title) } },
                text = {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = r.placeholder?.let { p -> { Text(p) } },
                        singleLine = r.inputType != "multiline",
                        minLines = if (r.inputType == "multiline") 4 else 1,
                        isError = text.isNotEmpty() && !valid,
                        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                },
                confirmButton = { TextButton(enabled = valid, onClick = { onResult(if (number) parsed else text) }) { Text("Tamam") } },
                dismissButton = { TextButton(onClick = { onResult(null) }) { Text("Vazgeç") } },
            )
        }
        Kind.CONFIRM -> AlertDialog(
            onDismissRequest = { onResult(false) },
            title = { Column { subtitle(); Text(r.title) } },
            text = r.message?.let { m -> { Text(m) } },
            confirmButton = { TextButton(onClick = { onResult(true) }) { Text("Evet") } },
            dismissButton = { TextButton(onClick = { onResult(false) }) { Text("Hayır") } },
        )
        Kind.ALERT -> AlertDialog(
            onDismissRequest = { onResult(null) },
            title = { Column { subtitle(); Text(r.title) } },
            text = r.message?.let { m -> { Text(m) } },
            confirmButton = { TextButton(onClick = { onResult(null) }) { Text("Tamam") } },
        )
    }
}
