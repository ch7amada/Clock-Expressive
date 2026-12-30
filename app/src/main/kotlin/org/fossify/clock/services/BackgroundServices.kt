package org.fossify.clock.services

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import org.fossify.commons.extensions.showErrorToast

/** The timer and stopwatch services only replace the app while it is not visible. Read it on the main thread. */
internal val isAppVisible get() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

/** Starts [service] unless the user has returned to the app in the meantime. */
internal fun startBackgroundService(context: Context, service: Class<out Service>) {
    Handler(Looper.getMainLooper()).post {
        if (isAppVisible) return@post
        try {
            ContextCompat.startForegroundService(context, Intent(context, service))
        } catch (e: Exception) {
            context.showErrorToast(e)
        }
    }
}
