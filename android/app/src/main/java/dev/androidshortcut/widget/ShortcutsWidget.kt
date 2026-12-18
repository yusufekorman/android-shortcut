package dev.androidshortcut.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import dev.androidshortcut.App
import dev.androidshortcut.MainActivity
import dev.androidshortcut.R
import dev.androidshortcut.RunShortcutActivity
import dev.androidshortcut.data.StoredShortcut
import dev.androidshortcut.ui.Visuals

/** Home-screen widget: a grid of shortcut buttons (those marked "Widget'ta göster", else all). */
class ShortcutsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, views(context, id))
        manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_grid)
    }

    companion object {
        private const val PREFS = "widget"

        fun isPinned(context: Context, id: String) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("ids", emptySet())!!.contains(id)

        fun setPinned(context: Context, id: String, pinned: Boolean) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ids = prefs.getStringSet("ids", emptySet())!!.toMutableSet()
            if (pinned) ids += id else ids -= id
            prefs.edit().putStringSet("ids", ids).apply()
            refresh(context)
        }

        /** Shortcuts shown in the widget. */
        fun items(context: Context): List<StoredShortcut> {
            val all = App.instance.repository.all()
            val pinned = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("ids", emptySet())!!
            val chosen = if (pinned.isEmpty()) all else all.filter { it.id in pinned }
            return chosen.sortedBy { it.ir.name.lowercase() }.take(24)
        }

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ShortcutsWidget::class.java))
            if (ids.isEmpty()) return
            for (id in ids) manager.updateAppWidget(id, views(context, id))
            manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_grid)
        }

        private fun views(context: Context, widgetId: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_shortcuts)
            val service = Intent(context, ShortcutsWidgetService::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            service.data = Uri.parse(service.toUri(Intent.URI_INTENT_SCHEME))
            views.setRemoteAdapter(R.id.widget_grid, service)
            views.setEmptyView(R.id.widget_grid, R.id.widget_empty)
            // Items fill in the data URI (ashortcut://run/<id>?via=widget): the template must be mutable.
            val template = PendingIntent.getActivity(
                context, 0,
                Intent(context, RunShortcutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setPendingIntentTemplate(R.id.widget_grid, template)
            val open = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_title, open)
            views.setOnClickPendingIntent(R.id.widget_empty, open)
            return views
        }
    }
}

class ShortcutsWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(private val context: Context) : RemoteViewsFactory {
        private var items = emptyList<StoredShortcut>()

        override fun onCreate() {}
        override fun onDataSetChanged() { items = ShortcutsWidget.items(context) }
        override fun onDestroy() {}
        override fun getCount() = items.size
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = items.getOrNull(position)?.id?.hashCode()?.toLong() ?: position.toLong()
        override fun hasStableIds() = true
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews {
            val sc = items.getOrNull(position) ?: return RemoteViews(context.packageName, R.layout.widget_item)
            return RemoteViews(context.packageName, R.layout.widget_item).apply {
                setTextViewText(R.id.widget_item_name, sc.ir.name)
                setInt(R.id.widget_item_bg, "setColorFilter", Visuals.colorArgb(sc.ir.color))
                setOnClickFillInIntent(R.id.widget_item, Intent().setData(Uri.parse("ashortcut://run/${sc.id}?via=widget")))
            }
        }
    }
}
