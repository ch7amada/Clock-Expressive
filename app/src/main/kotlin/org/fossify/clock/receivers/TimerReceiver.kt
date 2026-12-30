package org.fossify.clock.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.fossify.clock.extensions.goAsync
import org.fossify.clock.extensions.timerHelper

/** Wakes the app when a running timer ends. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = goAsync {
        context.timerHelper.reconcile()
    }
}
