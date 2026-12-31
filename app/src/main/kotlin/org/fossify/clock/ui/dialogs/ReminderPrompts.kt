package org.fossify.clock.ui.dialogs

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.R as CommonsR

internal fun showFirstAlarmWarning(activity: BaseSimpleActivity, onConfirm: () -> Unit) {
    showReminderPrompt(
        activity = activity,
        body = CommonsR.string.alarm_warning,
        confirmLabel = CommonsR.string.ok,
        onConfirm = { dialog ->
            dialog.dismiss()
            onConfirm()
        },
    )
}

internal fun showPermissionExplanation(
    activity: BaseSimpleActivity,
    @StringRes textId: Int,
    positiveActionCallback: () -> Unit,
    negativeActionCallback: (() -> Unit)? = null,
) {
    showReminderPrompt(
        activity = activity,
        title = CommonsR.string.permission_required,
        body = textId,
        confirmLabel = CommonsR.string.grant_permission,
        onCancel = { negativeActionCallback?.invoke() },
        onConfirm = { positiveActionCallback() },
    )
}

private fun showReminderPrompt(
    activity: BaseSimpleActivity,
    @StringRes body: Int,
    @StringRes confirmLabel: Int,
    @StringRes title: Int? = null,
    onCancel: (() -> Unit)? = null,
    onConfirm: (ComponentDialog) -> Unit,
) {
    val kind = "prompt_$body"
    if (activity.isFinishing || activity.isDestroyed || activity.openDialog(kind) != null) return

    val dialog = ComponentDialog(activity, android.R.style.Theme_DeviceDefault_Dialog)
    val dismissOnDestroy = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            dialog.dismiss()
        }
    }
    activity.lifecycle.addObserver(dismissOnDestroy)
    dialog.setOnDismissListener { activity.lifecycle.removeObserver(dismissOnDestroy) }
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    dialog.setCanceledOnTouchOutside(true)
    dialog.setOnCancelListener { onCancel?.invoke() }

    var actionTaken = false
    fun runAction(action: () -> Unit) {
        if (actionTaken || !dialog.isShowing) return
        actionTaken = true
        try {
            action()
        } finally {
            if (dialog.isShowing) dialog.dismiss()
        }
    }

    dialog.setContentView(ComposeView(dialog.context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ClockTheme {
                val titleText = title?.let { stringResource(it) }
                DialogSurface(paneTitleText = titleText) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (titleText != null) {
                                DialogTitle(title = titleText)
                            }
                            Text(
                                text = stringResource(body),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DialogActionRow(
                            confirmLabel = stringResource(confirmLabel),
                            onConfirm = { runAction { onConfirm(dialog) } },
                            onCancel = onCancel?.let { cancel -> { runAction(cancel) } },
                        )
                    }
                }
            }
        }
    })
    dialog.showAs(kind)
}
