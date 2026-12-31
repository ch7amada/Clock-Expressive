package org.fossify.clock.extensions

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.net.toUri
import org.fossify.clock.BuildConfig
import org.fossify.clock.ui.dialogs.showPermissionExplanation
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.canUseFullScreenIntent
import org.fossify.commons.extensions.launchActivityIntent
import org.fossify.commons.extensions.openFullScreenIntentSettings
import org.fossify.commons.extensions.openNotificationSettings
import org.fossify.commons.R as CommonsR

/**
 * Explains the most important permission that is missing for alarms, if any. They ring as well as possible without it,
 * so this must never keep the user from setting one.
 */
fun BaseSimpleActivity.explainAlarmPermissions(onDone: () -> Unit = {}) {
    fun explain(@StringRes textId: Int, openSettings: () -> Unit) = showPermissionExplanation(
        activity = this,
        textId = textId,
        positiveActionCallback = {
            openSettings()
            onDone()
        },
        negativeActionCallback = onDone,
    )

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
        explain(CommonsR.string.alarm_warning) {
            launchActivityIntent(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri()),
            )
        }
        return
    }
    handleNotificationPermission { granted ->
        when {
            !granted -> explain(CommonsR.string.allow_notifications_reminders) { openNotificationSettings() }
            !canUseFullScreenIntent() -> explain(CommonsR.string.allow_full_screen_notifications_reminders) {
                openFullScreenIntentSettings(BuildConfig.APPLICATION_ID)
            }

            else -> onDone()
        }
    }
}
