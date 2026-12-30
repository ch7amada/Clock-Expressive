package org.fossify.clock.helpers

import android.content.Context
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import org.fossify.clock.R

/**
 * Shows a ticking time above [text]. The system draws the ticks, so the notification does not have to be updated, and
 * [base] is on the clock of SystemClock.elapsedRealtime(), so changes of the wall clock do not matter.
 */
fun NotificationCompat.Builder.setChronometer(
    context: Context,
    base: Long,
    countDown: Boolean,
    text: String,
): NotificationCompat.Builder {
    val views = RemoteViews(context.packageName, R.layout.notification_chronometer).apply {
        setChronometerCountDown(R.id.notification_time, countDown)
        setChronometer(R.id.notification_time, base, null, true)
        setTextViewText(R.id.notification_text, text)
    }
    return setShowWhen(false)
        .setStyle(NotificationCompat.DecoratedCustomViewStyle())
        .setCustomContentView(views)
}
