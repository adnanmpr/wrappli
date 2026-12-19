package net.wzmn.wrappli.manager

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/**
 * The home screen widget "Wrappli apps": every app Wrappli made that is installed, as its
 * launcher icon and name; a tap opens it. The most used apps come first ([AppUsage]), so a widget
 * too small for all of them shows those; the rest are a scroll away. The list is refreshed
 * whenever Wrappli's own list is, and when an app is opened.
 */
class AppsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, views(context, id))
        manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_grid)
    }

    private fun views(ctx: Context, id: Int) = RemoteViews(ctx.packageName, R.layout.widget_apps).apply {
        val adapter = Intent(ctx, AppsWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        // A different address per widget, or Android hands every widget the same adapter.
        adapter.data = android.net.Uri.parse("wrappli-widget://$id")
        setRemoteAdapter(R.id.widget_grid, adapter)
        setEmptyView(R.id.widget_grid, R.id.widget_empty)
        // Each icon fills in which app to open; a tap goes through [OpenAppActivity].
        val template = Intent(ctx, OpenAppActivity::class.java)
        setPendingIntentTemplate(R.id.widget_grid, PendingIntent.getActivity(ctx, 0, template, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE))
    }

    companion object {
        /** Shows the current list in every "Wrappli apps" widget. */
        fun refresh(ctx: Context) {
            val m = AppWidgetManager.getInstance(ctx) ?: return
            updatePreview(ctx.applicationContext, m)
            val ids = m.getAppWidgetIds(ComponentName(ctx, AppsWidget::class.java))
            if (ids.isNotEmpty()) m.notifyAppWidgetViewDataChanged(ids, R.id.widget_grid)
        }

        private var previewed: List<String>? = null
        /** One at a time, and after a burst of changes ("Update all") only once: each draws every app's icon. */
        private val previews = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "widget-preview").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
        private var next: java.util.concurrent.ScheduledFuture<*>? = null

        /**
         * The widget picker shows the user's own apps (Android 15+; before that, and with no apps,
         * the layout's sample icons). Android takes only a few of these an hour, so only when the
         * shown apps changed.
         */
        private fun updatePreview(ctx: Context, m: AppWidgetManager) {
            if (Build.VERSION.SDK_INT < 35) return
            synchronized(this) {
                next?.cancel(false)
                next = previews.schedule({ drawPreview(ctx, m) }, 5, java.util.concurrent.TimeUnit.SECONDS)
            }
        }

        @androidx.annotation.RequiresApi(35)
        private fun drawPreview(ctx: Context, m: AppWidgetManager) {
            runCatching {
                val me = ComponentName(ctx, AppsWidget::class.java)
                val home = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
                val apps = widgetApps(ctx).take(8)
                val now = apps.map { it.pkg + it.label }
                if (now == previewed) return
                previewed = now
                if (apps.isEmpty()) { m.removeWidgetPreview(me, home); return }
                val v = RemoteViews(ctx.packageName, R.layout.widget_preview)
                listOf(R.id.widget_preview_row1, R.id.widget_preview_row2).forEachIndexed { i, row ->
                    v.removeAllViews(row)
                    val part = apps.drop(i * 4).take(4)
                    // Empty places keep the icons of a short row in their columns.
                    if (part.isNotEmpty()) for (n in 0 until 4) v.addView(row, RemoteViews(ctx.packageName, R.layout.widget_preview_app).apply {
                        part.getOrNull(n)?.let { e ->
                            e.icon?.let { setImageViewBitmap(R.id.widget_app_icon, it) }
                            setTextViewText(R.id.widget_app_label, e.label)
                        }
                    })
                }
                // Refused (too many this hour): the next refresh tries again.
                if (!m.setWidgetPreview(me, home, v)) previewed = null
            }.onFailure { previewed = null; android.util.Log.w("Wrappli", "widget preview", it) }
        }
    }
}

private class Entry(val pkg: String, val label: String, val icon: Bitmap?)

/** Wrappli's installed apps, as the widget shows them. */
private fun widgetApps(ctx: Context): List<Entry> {
    val pm = ctx.packageManager
    val size = (48 * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(48)
    return AppStore.all(ctx).mapNotNull { r ->
        val info = runCatching { pm.getApplicationInfo(r.packageName, 0) }.getOrNull() ?: return@mapNotNull null
        // The launcher icon as the launcher shows it (shape included), not Wrappli's copy.
        val icon = runCatching {
            val d = pm.getApplicationIcon(info)
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b -> d.setBounds(0, 0, size, size); d.draw(Canvas(b)) }
        }.getOrNull()
        Entry(r.packageName, pm.getApplicationLabel(info).toString(), icon)
    }.let { list ->
        // Most used first; apps never counted after them, by name.
        val use = AppUsage.scores(ctx)
        list.sortedWith(compareByDescending<Entry> { use[it.pkg] ?: 0.0 }.thenBy { it.label.lowercase() })
    }
}

/** The widget's icons: Wrappli's apps that are installed, by name. */
class AppsWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(private val ctx: Context) : RemoteViewsFactory {
        private var entries = emptyList<Entry>()

        override fun onDataSetChanged() {
            entries = widgetApps(ctx)
        }

        override fun getViewAt(position: Int): RemoteViews {
            val e = entries.getOrNull(position) ?: return RemoteViews(ctx.packageName, R.layout.widget_app)
            return RemoteViews(ctx.packageName, R.layout.widget_app).apply {
                if (e.icon != null) setImageViewBitmap(R.id.widget_app_icon, e.icon)
                setTextViewText(R.id.widget_app_label, e.label)
                setContentDescription(R.id.widget_app, e.label)
                setOnClickFillInIntent(R.id.widget_app, Intent().putExtra(OpenAppActivity.EXTRA_PACKAGE, e.pkg))
            }
        }

        override fun getCount() = entries.size
        override fun getItemId(position: Int) = entries.getOrNull(position)?.pkg?.hashCode()?.toLong() ?: position.toLong()
        override fun hasStableIds() = true
        override fun getViewTypeCount() = 1
        override fun getLoadingView(): RemoteViews? = null
        override fun onCreate() {}
        override fun onDestroy() {}
    }
}

/**
 * Opens the app tapped in the widget, then closes (nothing shown). Not exported: only the widget's
 * own intent reaches it, and it opens only apps Wrappli made.
 */
class OpenAppActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE)
        if (pkg != null && AppStore.all(this).any { it.packageName == pkg }) {
            packageManager.getLaunchIntentForPackage(pkg)?.let { runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        }
        finish()
    }

    companion object {
        const val EXTRA_PACKAGE = "net.wzmn.wrappli.extra.WIDGET_PACKAGE"
    }
}
