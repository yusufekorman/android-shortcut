package dev.androidshortcut

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.androidshortcut.data.StoredShortcut

/** Home-screen (pinned) and launcher long-press (dynamic) shortcuts. */
object PinnedShortcuts {
    fun runIntent(context: Context, id: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("ashortcut://run/$id"), context, RunShortcutActivity::class.java)

    private fun info(context: Context, sc: StoredShortcut): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(context, sc.id)
            .setShortLabel(sc.ir.name.take(24))
            .setLongLabel(sc.ir.name)
            .setIcon(IconCompat.createWithAdaptiveBitmap(iconBitmap(sc.ir.name, sc.ir.color)))
            .setIntent(runIntent(context, sc.id))
            .build()

    fun isSupported(context: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    fun pin(context: Context, sc: StoredShortcut): Boolean =
        ShortcutManagerCompat.requestPinShortcut(context, info(context, sc), null)

    /** Keeps launcher long-press shortcuts and already pinned shortcuts up to date. */
    fun updateDynamic(context: Context, all: List<StoredShortcut>) {
        runCatching {
            val manual = all.filter { it.isManual }.sortedByDescending { it.updatedAt }
            val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtMost(4)
            ShortcutManagerCompat.setDynamicShortcuts(context, manual.take(max).map { info(context, it) })
            val pinnedIds = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).map { it.id }.toSet()
            val existing = all.filter { it.id in pinnedIds }
            if (existing.isNotEmpty()) ShortcutManagerCompat.updateShortcuts(context, existing.map { info(context, it) })
            val removed = pinnedIds - all.map { it.id }.toSet()
            if (removed.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, removed.toList(), "Kısayol silindi")
        }
    }

    /** Adaptive icon: colored background + first letter (108dp canvas, 72dp safe zone). */
    private fun iconBitmap(name: String, color: String?): Bitmap {
        val size = 216
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(runCatching { Color.parseColor(color ?: "#5856D6") }.getOrDefault(Color.parseColor("#5856D6")))
        val letter = name.trim().firstOrNull()?.uppercase() ?: "⚡"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.WHITE
            textSize = size * 0.36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2
        canvas.drawText(letter, size / 2f, y, paint)
        return bmp
    }
}
