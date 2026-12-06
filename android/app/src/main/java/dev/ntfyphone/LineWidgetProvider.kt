package dev.ntfyphone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * A small home screen widget: it says whether the line is listening and flips it
 * with one tap, so the phone can be muted without opening the app.
 *
 * Everything is drawn with RemoteViews, so the state is set per widget instance
 * and pushed again after every change.
 */
class LineWidgetProvider : AppWidgetProvider() {

    companion object {
        /** Sent by the widget's own button. */
        const val ACTION_TOGGLE = "dev.ntfyphone.action.WIDGET_TOGGLE"

        /** Redraws every widget on the home screen. Safe to call from any thread. */
        fun refresh(c: Context) {
            val manager = AppWidgetManager.getInstance(c) ?: return
            val ids = manager.getAppWidgetIds(
                ComponentName(c, LineWidgetProvider::class.java)
            )
            ids.forEach { id -> update(c, manager, id) }
        }

        private fun update(c: Context, manager: AppWidgetManager, id: Int) {
            val listening = MuteTile.isListening(c)
            val views = RemoteViews(c.packageName, R.layout.widget_line)

            views.setTextViewText(R.id.widgetState, if (listening) "Listening" else "Muted")
            views.setTextViewText(
                R.id.widgetSub,
                if (listening) "Receiving calls" else "Holding calls"
            )
            // The button offers the action, not the current state.
            views.setTextViewText(R.id.widgetToggle, if (listening) "Mute" else "Start")
            views.setInt(
                R.id.widgetToggle,
                "setBackgroundResource",
                if (listening) R.drawable.bg_pill_neutral else R.drawable.bg_pill_green
            )
            views.setInt(
                R.id.widgetToggle,
                "setTextColor",
                c.getColor(if (listening) R.color.text else R.color.on_accent)
            )
            views.setContentDescription(
                R.id.widgetRoot,
                if (listening) {
                    "Ntfy Phone, listening. Tap to open."
                } else {
                    "Ntfy Phone, muted. Tap to open."
                }
            )
            bind(c, views)
            manager.updateAppWidget(id, views)
        }

        /** The two tap targets: the widget opens the app, the pill flips the line. */
        private fun bind(context: Context, views: RemoteViews) {
            val open = PendingIntent.getActivity(
                context, 10,
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val toggle = PendingIntent.getBroadcast(
                context, 11,
                Intent(context, LineWidgetProvider::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            views.setOnClickPendingIntent(R.id.widgetRoot, open)
            views.setOnClickPendingIntent(R.id.widgetToggle, toggle)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id -> update(context, appWidgetManager, id) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            if (MuteTile.isListening(context)) {
                CallService.stop(context)
            } else {
                CallService.start(context)
            }
            refresh(context)
        }
    }
}
