package org.fossify.clock.helpers

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import org.fossify.clock.R
import org.fossify.clock.activities.SplashActivity
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.getClosestEnabledAlarmStringSync
import org.fossify.clock.extensions.goAsync
import org.fossify.commons.extensions.setText
import org.fossify.commons.extensions.setVisibleIf

class MyDigitalTimeWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_LOCALE_CHANGED) {
            onUpdate(context, AppWidgetManager.getInstance(context), IntArray(0))
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        goAsync {
            performUpdate(context, appWidgetManager, appWidgetIds)
        }
    }

    private fun performUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val ids = if (appWidgetIds.isNotEmpty()) {
            appWidgetIds
        } else {
            appWidgetManager.getAppWidgetIds(getComponentName(context))
        }
        if (ids.isEmpty()) return

        val nextAlarm = context.getClosestEnabledAlarmStringSync()
        val use24HourFormat = context.config.use24HourFormat
        val openAppIntent = createAppOpenIntent(context)
        ids.forEach { widgetId ->
            RemoteViews(context.packageName, R.layout.widget_digital).apply {
                updateTexts(this, nextAlarm, use24HourFormat)
                setOnClickPendingIntent(R.id.widget_date_time_holder, openAppIntent)
                appWidgetManager.updateAppWidget(widgetId, this)
            }
        }
    }

    private fun updateTexts(views: RemoteViews, nextAlarm: String, use24HourFormat: Boolean) {
        views.apply {
            setText(R.id.widget_next_alarm, nextAlarm)
            setVisibleIf(R.id.widget_alarm_holder, nextAlarm.isNotEmpty())
            val clockToHide = if (use24HourFormat) {
                R.id.widget_text_clock_12
            } else {
                R.id.widget_text_clock_24
            }

            val clockToShow = if (use24HourFormat) {
                R.id.widget_text_clock_24
            } else {
                R.id.widget_text_clock_12
            }

            setViewVisibility(clockToHide, View.GONE)
            setViewVisibility(clockToShow, View.VISIBLE)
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
        goAsync {
            performUpdate(context, appWidgetManager, intArrayOf(appWidgetId))
        }
    }
}
