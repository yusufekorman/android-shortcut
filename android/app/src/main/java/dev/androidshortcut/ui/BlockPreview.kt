package dev.androidshortcut.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AltRoute
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.androidshortcut.engine.Expr
import dev.androidshortcut.engine.Js
import dev.androidshortcut.engine.LValue
import dev.androidshortcut.engine.ShortcutIr
import dev.androidshortcut.engine.Stmt

/** iOS-Shortcuts-like visualisation of the compiled action tree. */
@Composable
fun BlockPreview(ir: ShortcutIr) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Blocks(ir.actions, depth = 0)
        ir.functions.forEach { (name, fn) ->
            BlockContainer(Icons.Rounded.Functions, Color(0xFF8E8E93), "Fonksiyon $name(${fn.params.joinToString()})") {
                Blocks(fn.body, 1)
            }
        }
    }
}

@Composable
private fun Blocks(stmts: List<Stmt>, depth: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (s in stmts) Block(s, depth)
    }
}

@Composable
private fun Block(s: Stmt, depth: Int) {
    if (depth > 12) return
    when (s) {
        is Stmt.Block -> Blocks(s.body, depth)
        is Stmt.ExprStmt -> {
            val e = s.expr
            if (e is Expr.Call) {
                val (title, color) = ACTIONS[e.fn] ?: (e.fn to Color(0xFF007AFF))
                ActionBlock(Icons.Rounded.Bolt, color, title, e.args.joinToString("  ·  ") { Pretty.expr(it) })
            } else {
                ActionBlock(Icons.Rounded.DataObject, Color(0xFF8E8E93), "Çalıştır", Pretty.expr(e))
            }
        }
        is Stmt.Let -> if (!s.name.startsWith("$")) {
            val v = s.value
            val action = (v as? Expr.Call)?.let { ACTIONS[it.fn] }
            when {
                v is Expr.Fn -> BlockContainer(Icons.Rounded.DataObject, Color(0xFF5856D6), "Fonksiyon: ${s.name}(${v.params.joinToString()})") { Blocks(v.body, depth + 1) }
                v is Expr.Call && action != null ->
                    ActionBlock(Icons.Rounded.Bolt, action.second, "${action.first} → ${s.name}", v.args.joinToString("  ·  ") { Pretty.expr(it) })
                else -> ActionBlock(Icons.Rounded.DataObject, Color(0xFFFF9500), "Değişken: ${s.name}", v?.let { Pretty.expr(it) } ?: "boş")
            }
        }
        is Stmt.Set -> ActionBlock(Icons.Rounded.DataObject, Color(0xFFFF9500), "Değiştir: ${Pretty.lvalue(s.target)}", "${s.op} ${Pretty.expr(s.value)}")
        is Stmt.If -> {
            BlockContainer(Icons.Rounded.AltRoute, Color(0xFF5856D6), "Eğer ${Pretty.expr(s.cond)}") { Blocks(s.then, depth + 1) }
            s.otherwise?.let { BlockContainer(Icons.Rounded.AltRoute, Color(0xFF5856D6), "Değilse") { Blocks(it, depth + 1) } }
        }
        is Stmt.While -> BlockContainer(Icons.Rounded.Repeat, Color(0xFF34C759), "Tekrarla: ${Pretty.expr(s.cond)} olduğu sürece") { Blocks(s.body, depth + 1) }
        is Stmt.For -> BlockContainer(Icons.Rounded.Repeat, Color(0xFF34C759), "Tekrarla" + (s.cond?.let { ": ${Pretty.expr(it)}" } ?: "")) { Blocks(s.body, depth + 1) }
        is Stmt.ForOf -> BlockContainer(Icons.Rounded.Repeat, Color(0xFF34C759), "Her ${s.name.takeUnless { it.startsWith("$") } ?: "öğe"} için: ${Pretty.expr(s.iter)}") { Blocks(s.body, depth + 1) }
        is Stmt.Try -> {
            BlockContainer(Icons.Rounded.Shield, Color(0xFF30B0C7), "Dene") { Blocks(s.body, depth + 1) }
            BlockContainer(Icons.Rounded.ErrorOutline, Color(0xFFFF3B30), "Hata olursa" + (s.catchVar?.let { " ($it)" } ?: "")) { Blocks(s.handler, depth + 1) }
            s.finally?.let { BlockContainer(Icons.Rounded.Shield, Color(0xFF30B0C7), "Her durumda") { Blocks(it, depth + 1) } }
        }
        is Stmt.Return -> ActionBlock(Icons.Rounded.StopCircle, Color(0xFF8E8E93), "Bitir", s.value?.let { Pretty.expr(it) } ?: "")
        is Stmt.Throw -> ActionBlock(Icons.Rounded.ErrorOutline, Color(0xFFFF3B30), "Hata ver", Pretty.expr(s.value))
        is Stmt.Break -> ActionBlock(Icons.Rounded.StopCircle, Color(0xFF34C759), "Döngüden çık", "")
        is Stmt.Continue -> ActionBlock(Icons.Rounded.Repeat, Color(0xFF34C759), "Sonraki tura geç", "")
    }
}

@Composable
private fun ActionBlock(icon: ImageVector, color: Color, title: String, detail: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BlockIcon(icon, color)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun BlockContainer(icon: ImageVector, color: Color, title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .border(1.5.dp, color.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .background(color.copy(alpha = 0.06f))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BlockIcon(icon, color)
            Spacer(Modifier.width(10.dp))
            Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.size(8.dp))
        Column(Modifier.padding(start = 12.dp)) { content() }
    }
}

@Composable
private fun BlockIcon(icon: ImageVector, color: Color) {
    Icon(icon, null, tint = Color.White, modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(color).padding(5.dp))
}

private val ACTIONS: Map<String, Pair<String, Color>> = mapOf(
    "notify" to ("Bildirim göster" to Color(0xFFFF3B30)),
    "toast" to ("Mesaj göster" to Color(0xFFFF9500)),
    "vibrate" to ("Titret" to Color(0xFF8E8E93)),
    "speak" to ("Sesli oku" to Color(0xFFAF52DE)),
    "log" to ("Günlüğe yaz" to Color(0xFF8E8E93)),
    "wait" to ("Bekle (ms)" to Color(0xFF8E8E93)),
    "chooseFromMenu" to ("Menüden seç" to Color(0xFF5AC8FA)),
    "askForInput" to ("Girdi iste" to Color(0xFF5AC8FA)),
    "confirm" to ("Onay iste" to Color(0xFF5AC8FA)),
    "alert" to ("Mesaj kutusu" to Color(0xFF5AC8FA)),
    "runShortcut" to ("Kısayol çalıştır" to Color(0xFF5856D6)),
    "location.current" to ("Konumu al" to Color(0xFF007AFF)),
    "openUrl" to ("Bağlantı aç" to Color(0xFF007AFF)),
    "openApp" to ("Uygulama aç" to Color(0xFF007AFF)),
    "share" to ("Paylaş" to Color(0xFF007AFF)),
    "flashlight" to ("El feneri" to Color(0xFFFFCC00)),
    "intent.start" to ("Intent başlat" to Color(0xFF3A3A3C)),
    "intent.broadcast" to ("Broadcast gönder" to Color(0xFF3A3A3C)),
    "settings.open" to ("Ayarları aç" to Color(0xFF8E8E93)),
    "clipboard.set" to ("Panoya kopyala" to Color(0xFF5AC8FA)),
    "http.get" to ("Web isteği (GET)" to Color(0xFF34C759)),
    "http.post" to ("Web isteği (POST)" to Color(0xFF34C759)),
    "http.request" to ("Web isteği" to Color(0xFF34C759)),
    "volume.set" to ("Ses seviyesi" to Color(0xFFFF2D55)),
    "ringer.set" to ("Zil modu" to Color(0xFFFF2D55)),
    "dnd.set" to ("Rahatsız Etmeyin" to Color(0xFF5856D6)),
    "brightness.set" to ("Parlaklık" to Color(0xFFFFCC00)),
    "storage.set" to ("Kalıcı değer kaydet" to Color(0xFF8E8E93)),
    "storage.remove" to ("Kalıcı değer sil" to Color(0xFF8E8E93)),
    "ai.run" to ("Yapay zekâ görevi" to Color(0xFF8E44AD)),
    "ai.ask" to ("Yapay zekâya sor" to Color(0xFF8E44AD)),
)

/** Turkish names of actions and queries (used for the AI tool switches). */
val ACTION_NAMES: Map<String, String> = ACTIONS.mapValues { it.value.first } + mapOf(
    "clipboard.get" to "Panoyu oku",
    "device.batteryLevel" to "Pil seviyesi",
    "device.isCharging" to "Şarj durumu",
    "device.isOnline" to "İnternet durumu",
    "device.wifiSsid" to "Wi-Fi adı",
    "device.model" to "Cihaz modeli",
    "volume.get" to "Ses seviyesini oku",
    "storage.get" to "Kalıcı değer oku",
    "date.format" to "Tarih/saat",
)

/** Prints IR expressions back as (approximate) TypeScript. */
object Pretty {
    fun lvalue(l: LValue): String = when (l) {
        is LValue.Var -> l.name
        is LValue.Get -> member(l.obj, l.prop, false)
    }

    fun expr(e: Expr, depth: Int = 0): String {
        if (depth > 8) return "…"
        val d = depth + 1
        return when (e) {
            is Expr.Lit -> when (val v = e.v) {
                is String -> "\"" + v.replace("\n", "\\n") + "\""
                null -> "null"
                else -> Js.toStr(v)
            }
            is Expr.Var -> e.name
            is Expr.Arr -> e.items.joinToString(", ", "[", "]") { expr(it, d) }
            is Expr.Obj -> e.props.joinToString(", ", "{ ", " }") { (k, v) -> "$k: ${expr(v, d)}" }
            is Expr.Tpl -> e.parts.joinToString("", "`", "`") { if (it is String) it else "\${${expr(it as Expr, d)}}" }
            is Expr.Bin -> "${expr(e.l, d)} ${if (e.op == "==") "===" else if (e.op == "!=") "!==" else e.op} ${expr(e.r, d)}"
            is Expr.Logic -> "${expr(e.l, d)} ${e.op} ${expr(e.r, d)}"
            is Expr.Unary -> if (e.op == "typeof") "typeof ${expr(e.e, d)}" else "${e.op}${expr(e.e, d)}"
            is Expr.Cond -> "${expr(e.c, d)} ? ${expr(e.t, d)} : ${expr(e.f, d)}"
            is Expr.Get -> member(e.obj, e.prop, e.optional, d)
            is Expr.Call -> "${e.fn}(${e.args.joinToString { expr(it, d) }})"
            is Expr.Method -> "${expr(e.obj, d)}${if (e.optional) "?." else "."}${e.name}(${e.args.joinToString { expr(it, d) }})"
            is Expr.Invoke -> "${e.name}(${e.args.joinToString { expr(it, d) }})"
            is Expr.Fn -> "(${e.params.joinToString()}) => " + (
                (e.body.singleOrNull() as? Stmt.Return)?.value?.let { expr(it, d) } ?: "{ … }"
                )
            is Expr.Apply -> "${expr(e.fn, d)}(${e.args.joinToString { expr(it, d) }})"
        }
    }

    private fun member(obj: Expr, prop: Expr, optional: Boolean, depth: Int = 0): String {
        val o = expr(obj, depth)
        val p = (prop as? Expr.Lit)?.v
        return if (p is String && Regex("^[A-Za-z_$][\\w$]*$").matches(p)) "$o${if (optional) "?." else "."}$p" else "$o[${expr(prop, depth)}]"
    }
}
