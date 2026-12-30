package org.fossify.clock.helpers

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import org.fossify.clock.R
import org.fossify.clock.activities.SplashActivity

class MyAnalogueTimeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        performUpdate(context, appWidgetManager, appWidgetIds)
    }

    private fun performUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val ids = if (appWidgetIds.isNotEmpty()) {
            appWidgetIds
        } else {
            appWidgetManager.getAppWidgetIds(getComponentName(context))
        }
        if (ids.isEmpty()) return

        val openAppIntent = createAppOpenIntent(context)
        ids.forEach { widgetId ->
            RemoteViews(context.packageName, R.layout.widget_analogue).apply {
                setOnClickPendingIntent(R.id.widget_date_time_holder, openAppIntent)
                appWidgetManager.updateAppWidget(widgetId, this)
            }
        }
    }

    private fun getComponentName(context: Context) = ComponentName(context, this::class.java)

    private fun createAppOpenIntent(context: Context): PendingIntent {
        val intent = Intent(context, SplashActivity::class.java)
        return PendingIntent.getActivity(
            context,
            OPEN_APP_INTENT_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        performUpdate(context, appWidgetManager, intArrayOf(appWidgetId))
    }
}
