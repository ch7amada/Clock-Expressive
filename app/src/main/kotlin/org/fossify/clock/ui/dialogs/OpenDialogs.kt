package org.fossify.clock.ui.dialogs

import android.content.ContextWrapper
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.core.view.WindowCompat
import java.util.WeakHashMap

private val openDialogs = WeakHashMap<ComponentDialog, String>()

/**
 * The dialog of this [kind] that this activity already shows. The second tap of a double tap can still reach the
 * button below it, which should not open another one.
 */
internal fun ComponentActivity.openDialog(kind: String): ComponentDialog? = openDialogs.entries.firstOrNull {
    it.value == kind && it.key.isShowing && (it.key.context as? ContextWrapper)?.baseContext === this
}?.key

internal fun ComponentDialog.showAs(kind: String) {
    show()
    openDialogs[this] = kind
}

/** Android 8 draws a black status bar in full screen dialogs, with the dark icons of the light theme on it. */
@Suppress("DEPRECATION")
internal fun Window.clearOldStatusBar() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return
    statusBarColor = Color.TRANSPARENT
    WindowCompat.getInsetsController(this, decorView).isAppearanceLightStatusBars = false
}

/** Android 8 focuses the first text field of a new window by itself, which opens the keyboard. */
internal fun ComponentDialog.keepOldKeyboardClosed() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return
    findViewById<View>(android.R.id.content).apply {
        isFocusableInTouchMode = true
        requestFocus()
    }
}
