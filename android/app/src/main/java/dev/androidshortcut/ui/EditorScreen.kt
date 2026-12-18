package dev.androidshortcut.ui

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.androidshortcut.App
import dev.androidshortcut.compiler.CompileOutcome
import dev.androidshortcut.compiler.CompilerBridge
import dev.androidshortcut.compiler.Diagnostic
import dev.androidshortcut.data.Templates
import dev.androidshortcut.triggers.TriggerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val compiler = CompilerBridge(app)

    var code by mutableStateOf(TextFieldValue(""))
    var loadError by mutableStateOf<String?>(null)
    var compilerReady by mutableStateOf(false)
    var compilerError by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var outcome by mutableStateOf<CompileOutcome?>(null)
    var dirty by mutableStateOf(false)
    private var initialized = false
    var editingId: String? = null
        private set

    fun init(id: String?, templateId: String?) {
        if (initialized) return
        initialized = true
        editingId = id
        viewModelScope.launch {
            try {
                compiler.warmUp()
                compilerReady = true
            } catch (e: Exception) {
                compilerError = "Derleyici yüklenemedi: ${e.message}"
            }
        }
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                if (id != null) {
                    val sc = App.instance.repository.find(id)
                    when {
                        sc == null -> { loadError = "Kısayol bulunamadı (silinmiş olabilir)"; null }
                        sc.ir.source == null -> { loadError = "Bu kısayol kaynak kodu olmadan içe aktarılmış; düzenlenemez."; null }
                        else -> sc.ir.source
                    }
                } else {
                    val templates = Templates.list(getApplication())
                    val t = templates.firstOrNull { it.id == templateId } ?: templates.firstOrNull { it.id == "blank" }
                    t?.let { Templates.instantiate(it, Templates.TITLES[it.id]?.takeIf { _ -> it.id != "blank" } ?: "Yeni kısayol") } ?: ""
                }
            }
            if (text != null) code = TextFieldValue(text)
        }
    }

    fun onCodeChange(new: TextFieldValue) {
        if (new.text != code.text) {
            dirty = true
            outcome = null
        }
        code = autoIndent(code, new)
    }

    fun insert(snippet: String) {
        val sel = code.selection
        val text = code.text.replaceRange(sel.min, sel.max, snippet)
        val cursor = sel.min + snippet.length - (if (snippet.length == 2 && snippet[0] in "([{\"'`") 1 else 0)
        onCodeChange(TextFieldValue(text, TextRange(cursor)))
    }

    fun jumpTo(d: Diagnostic) {
        val lines = code.text.split('\n')
        val offset = lines.take(d.line - 1).sumOf { it.length + 1 } + (d.column - 1).coerceAtLeast(0)
        code = code.copy(selection = TextRange(offset.coerceIn(0, code.text.length)))
    }

    fun check() = viewModelScope.launch {
        busy = true
        outcome = runCatching { compiler.compile(code.text) }.getOrElse { CompileOutcome(null, listOf(Diagnostic("Derleyici hatası: ${it.message}", 1, 1)), emptyList()) }
        busy = false
    }

    fun save(onSaved: (String) -> Unit) = viewModelScope.launch {
        if (code.text.isBlank()) {
            outcome = CompileOutcome(null, listOf(Diagnostic("Kod boş", 1, 1)), emptyList())
            return@launch
        }
        busy = true
        try {
            val result = compiler.compile(code.text)
            outcome = result
            if (result.ok) {
                val saved = App.instance.repository.save(result.irJson!!, editingId)
                editingId = saved.id
                dirty = false
                withContext(Dispatchers.IO) { TriggerManager.sync(getApplication()) }
                onSaved(saved.id)
            }
        } catch (e: Exception) {
            outcome = CompileOutcome(null, listOf(Diagnostic("Kaydedilemedi: ${e.message}", 1, 1)), emptyList())
        } finally {
            busy = false
        }
    }

    override fun onCleared() {
        compiler.destroy()
    }

    companion object {
        /** Keeps the indentation of the previous line on Enter (+2 after `{`, `(` or `[`). */
        fun autoIndent(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
            val inserted = new.text.length - old.text.length
            val cursor = new.selection.start
            if (inserted != 1 || cursor == 0 || new.text[cursor - 1] != '\n' || !new.selection.collapsed) return new
            val lineStart = new.text.lastIndexOf('\n', cursor - 2) + 1
            val prev = new.text.substring(lineStart, cursor - 1)
            var indent = prev.takeWhile { it == ' ' }
            if (prev.trimEnd().lastOrNull() in listOf('{', '(', '[')) indent += "  "
            if (indent.isEmpty()) return new
            val text = new.text.substring(0, cursor) + indent + new.text.substring(cursor)
            return TextFieldValue(text, TextRange(cursor + indent.length))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(id: String?, templateId: String?, onBack: () -> Unit, onSaved: (String) -> Unit) {
    val vm: EditorViewModel = viewModel()
    LaunchedEffect(Unit) { vm.init(id, templateId) }
    var confirmExit by remember { mutableStateOf(false) }
    val exit = { if (vm.dirty) confirmExit = true else onBack() }
    BackHandler(onBack = exit)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (id == null) "Yeni kısayol" else "Düzenle") },
                navigationIcon = { IconButton(onClick = exit) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Geri") } },
                actions = {
                    TextButton(onClick = { vm.check() }, enabled = vm.compilerReady && !vm.busy) { Text("Kontrol et") }
                    Button(
                        onClick = { vm.save(onSaved) },
                        enabled = vm.compilerReady && !vm.busy && vm.loadError == null,
                        modifier = Modifier.padding(end = 8.dp),
                    ) { Text("Kaydet") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            when {
                vm.loadError != null -> CenterMessage("Açılamadı", vm.loadError!!, "Geri dön" to onBack)
                else -> {
                    StatusBar(vm)
                    CodeEditor(vm.code, vm::onCodeChange, vm.outcome?.errors.orEmpty(), Modifier.weight(1f))
                    Diagnostics(vm.outcome, vm::jumpTo)
                    SymbolBar(vm::insert)
                }
            }
        }
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("Değişiklikler kaydedilmedi") },
            text = { Text("Çıkarsan yaptığın değişiklikler kaybolacak.") },
            confirmButton = { TextButton(onClick = { confirmExit = false; onBack() }) { Text("Çık") } },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Vazgeç") } },
        )
    }
}

@Composable
private fun StatusBar(vm: EditorViewModel) {
    val (text, color) = when {
        vm.compilerError != null -> vm.compilerError!! to MaterialTheme.colorScheme.error
        !vm.compilerReady -> "Derleyici yükleniyor…" to MaterialTheme.colorScheme.onSurfaceVariant
        vm.busy -> "Derleniyor…" to MaterialTheme.colorScheme.onSurfaceVariant
        else -> null to Color.Unspecified
    }
    if (text != null) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (vm.compilerError == null) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

@Composable
private fun CodeEditor(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, errors: List<Diagnostic>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val palette = remember(dark) { SyntaxPalette(dark) }
    val vScroll = rememberScrollState()
    val errorLines = errors.map { it.line }.toSet()
    val lineCount = value.text.count { it == '\n' } + 1
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = colors.onSurface)

    Surface(modifier.fillMaxWidth(), color = colors.surfaceContainerLowest) {
        Row(Modifier.verticalScroll(vScroll)) {
            Text(
                buildAnnotatedString {
                    for (i in 1..lineCount) {
                        if (i in errorLines) pushStyle(SpanStyle(color = colors.error, fontWeight = FontWeight.Bold))
                        append(i.toString())
                        if (i in errorLines) pop()
                        if (i < lineCount) append('\n')
                    }
                },
                style = style.copy(color = colors.onSurfaceVariant.copy(alpha = 0.6f), textAlign = TextAlign.End),
                modifier = Modifier.widthIn(min = 36.dp).padding(start = 8.dp, end = 8.dp, top = 8.dp),
            )
            Box(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    textStyle = style,
                    cursorBrush = SolidColor(colors.primary),
                    visualTransformation = remember(palette) { SyntaxHighlighter(palette) },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                    ),
                    modifier = Modifier.padding(top = 8.dp, end = 24.dp, bottom = 80.dp).widthIn(min = 600.dp),
                )
            }
        }
    }
}

private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

@Composable
private fun Diagnostics(outcome: CompileOutcome?, onJump: (Diagnostic) -> Unit) {
    if (outcome == null) return
    HorizontalDivider()
    val items = outcome.errors.map { it to true } + outcome.warnings.map { it to false }
    if (items.isEmpty()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF34C759), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Kod geçerli — kaydedilebilir", style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 160.dp)) {
        items(items) { (d, isError) ->
            Row(
                Modifier.fillMaxWidth().clickable { onJump(d) }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    if (isError) Icons.Rounded.Error else Icons.Rounded.Warning, null,
                    tint = if (isError) MaterialTheme.colorScheme.error else Color(0xFFFF9500),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("${d.line}:${d.column}", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, modifier = Modifier.width(52.dp))
                Text(d.message, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SymbolBar(onInsert: (String) -> Unit) {
    val symbols = listOf("  ", "{}", "()", "[]", "\"\"", "``", ";", ".", "=", "=>", "<", ">", "!", "&&", "||", "?", ":", "\${}", "//")
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        LazyRow(contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
            items(symbols) { s ->
                Box(
                    Modifier.padding(horizontal = 3.dp).clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable { onInsert(s) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(if (s == "  ") "⇥" else s, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                }
            }
        }
    }
}

// -------------------------------------------------------------------------
// syntax highlighting
// -------------------------------------------------------------------------

class SyntaxPalette(dark: Boolean) {
    val keyword = Color(if (dark) 0xFFFF7AB2 else 0xFFAD3DA4)
    val string = Color(if (dark) 0xFFFF8170 else 0xFFC41A16)
    val number = Color(if (dark) 0xFFD9C97C else 0xFF1C00CF)
    val comment = Color(if (dark) 0xFF7F8C98 else 0xFF707F8C)
    val api = Color(if (dark) 0xFF6BDFFF else 0xFF0B4F79)
    val type = Color(if (dark) 0xFFACF2E4 else 0xFF3F6E74)
}

class SyntaxHighlighter(private val p: SyntaxPalette) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText =
        TransformedText(highlight(text.text), OffsetMapping.Identity)

    private fun highlight(src: String): AnnotatedString = buildAnnotatedString {
        append(src)
        if (src.length > 50_000) return@buildAnnotatedString
        TOKEN.findAll(src).forEach { m ->
            val style = when {
                m.groups[1] != null -> SpanStyle(color = p.comment, fontStyle = FontStyle.Italic)
                m.groups[2] != null -> SpanStyle(color = p.string)
                m.groups[3] != null -> SpanStyle(color = p.number)
                m.groups[4] != null -> SpanStyle(color = p.keyword, fontWeight = FontWeight.SemiBold)
                m.groups[5] != null -> SpanStyle(color = p.api)
                m.groups[6] != null -> SpanStyle(color = p.type)
                else -> null
            }
            if (style != null) addStyle(style, m.range.first, m.range.last + 1)
        }
    }

    companion object {
        private val KEYWORDS = listOf(
            "import", "from", "export", "default", "const", "let", "var", "function", "return", "if", "else", "for", "of", "while",
            "do", "break", "continue", "switch", "case", "try", "catch", "finally", "throw", "async", "await", "true", "false",
            "null", "undefined", "typeof", "as", "new", "in",
        ).joinToString("|")
        private const val APIS = "shortcut|on|notify|toast|vibrate|speak|log|wait|openUrl|openApp|share|flashlight|intent|settings|clipboard|http|device|volume|ringer|dnd|brightness|storage|date|Math|JSON|console"
        private val TOKEN = Regex(
            "(//[^\\n]*|/\\*[\\s\\S]*?\\*/)" +
                "|(\"(?:[^\"\\\\\\n]|\\\\.)*\"?|'(?:[^'\\\\\\n]|\\\\.)*'?|`(?:[^`\\\\]|\\\\.)*`?)" +
                "|\\b(\\d+(?:\\.\\d+)?)\\b" +
                "|\\b($KEYWORDS)\\b" +
                "|\\b($APIS)\\b" +
                "|\\b(string|number|boolean|any|unknown|void)\\b",
        )
    }
}
