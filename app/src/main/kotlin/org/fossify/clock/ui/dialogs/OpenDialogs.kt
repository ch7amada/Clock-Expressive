package org.fossify.clock.ui.dialogs

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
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
