package com.penguin.ptt

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * 2x1 home screen widget: current channel and a tap to talk, tap to stop button.
 * Also receives the same toggle from the lock screen notification action.
 */
class PttWidget : AppWidgetProvider() {

    companion object {
        const val TOGGLE = "com.penguin.ptt.TOGGLE_TALK"

        /** Redraws every placed widget from the service state. */
        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PttWidget::class.java))
            if (ids.isNotEmpty()) {
                manager.updateAppWidget(ids, views(context))
            }
        }

        /** Pending intent that toggles talking, for the widget and the notification. */
        fun toggleIntent(context: Context): PendingIntent {
            val intent = Intent(context, PttWidget::class.java).setAction(TOGGLE)
            return PendingIntent.getBroadcast(context, 1, intent, PendingIntent.FLAG_IMMUTABLE)
        }

        private fun views(context: Context): RemoteViews {
            val service = PttService.instance
            val views = RemoteViews(context.packageName, R.layout.widget_ptt)
            val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            views.setTextViewText(R.id.widget_channel, service?.channelLabel() ?: "PTT off")
            views.setTextViewText(R.id.widget_talk, if (service?.talking == true) "STOP" else "TALK")
            views.setInt(R.id.widget_talk, "setBackgroundResource", if (service?.talking == true) R.drawable.talk_live else R.drawable.talk_idle)
            views.setOnClickPendingIntent(R.id.widget_channel, open)
            views.setOnClickPendingIntent(R.id.widget_talk, if (service == null) open else toggleIntent(context))
            return views
        }
    }

    // region callbacks
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == TOGGLE) {
            PttService.instance?.toggleTalk()
        }
    }
    // endregion callbacks
}
