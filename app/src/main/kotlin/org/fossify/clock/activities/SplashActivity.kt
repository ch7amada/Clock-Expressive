package org.fossify.clock.activities

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import org.fossify.clock.helpers.INVALID_TIMER_ID
import org.fossify.clock.helpers.OPEN_TAB
import org.fossify.clock.helpers.STOPWATCH_TOGGLE_ACTION
import org.fossify.clock.helpers.TAB_ALARM
import org.fossify.clock.helpers.TAB_CLOCK
import org.fossify.clock.helpers.TAB_STOPWATCH
import org.fossify.clock.helpers.TAB_TIMER
import org.fossify.clock.helpers.TIMER_ID
import org.fossify.clock.helpers.TOGGLE_STOPWATCH

/** Android reads the extras of [Activity.getIntent] when it finishes, which fails if another app sent unknown ones. */
internal fun Activity.takeIntent(): Intent = intent.also { intent = Intent(it.action) }

/** Whether it was opened from the recent apps, which repeat an intent that was dealt with long ago. */
internal val Intent.isFromHistory get() = flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0

class SplashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val incoming = takeIntent()
        super.onCreate(savedInstanceState)
        initActivity(incoming)
    }

    private fun initActivity(incoming: Intent) {
        val targetIntent = try {
            resolveLaunchIntent(incoming)
        } catch (@Suppress("SwallowedException", "TooGenericExceptionCaught") _: RuntimeException) {
            // Other apps can send extras that cannot be read.
            Intent(this, MainActivity::class.java)
        }
        startActivity(targetIntent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        finish()
    }

    private fun resolveLaunchIntent(incoming: Intent): Intent = when {
        incoming.isFromHistory -> Intent(this, MainActivity::class.java)

        incoming.action == "android.intent.action.SHOW_ALARMS" -> {
            Intent(this, MainActivity::class.java).apply {
                putExtra(OPEN_TAB, TAB_ALARM)
            }
        }

        incoming.action == "android.intent.action.SHOW_TIMERS" -> {
            Intent(this, MainActivity::class.java).apply {
                putExtra(OPEN_TAB, TAB_TIMER)
            }
        }

        incoming.action == STOPWATCH_TOGGLE_ACTION -> {
            Intent(this, MainActivity::class.java).apply {
                putExtra(OPEN_TAB, TAB_STOPWATCH)
                putExtra(TOGGLE_STOPWATCH, incoming.getBooleanExtra(TOGGLE_STOPWATCH, false))
            }
        }

        incoming.extras?.containsKey(OPEN_TAB) == true -> {
            Intent(this, MainActivity::class.java).apply {
                putExtra(OPEN_TAB, incoming.getIntExtra(OPEN_TAB, TAB_CLOCK))
                putExtra(TIMER_ID, incoming.getIntExtra(TIMER_ID, INVALID_TIMER_ID))
            }
        }

        else -> Intent(this, MainActivity::class.java)
    }
}
