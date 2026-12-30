package org.fossify.clock.dialogs

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.fossify.clock.extensions.getFormattedTime
import org.fossify.clock.models.Alarm
import org.fossify.clock.ui.components.ConnectedRadioRow
import org.fossify.clock.ui.components.ConnectedRowGap
import org.fossify.clock.ui.dialogs.DialogActionRow
import org.fossify.clock.ui.dialogs.DialogSurface
import org.fossify.clock.ui.dialogs.DialogTitle
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.R as CommonsR

class SelectAlarmDialog(
    val activity: BaseSimpleActivity,
    val alarms: List<Alarm>,
    val titleResId: Int,
    val onAlarmPicked: (alarm: Alarm?) -> Unit,
) {
    init {
        val dialog = ComponentDialog(activity, android.R.style.Theme_DeviceDefault_Dialog)
        var pickedAlarm: Alarm? = null
        val dismissOnDestroy = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                dialog.dismiss()
            }
        }
        activity.lifecycle.addObserver(dismissOnDestroy)
        dialog.setOnDismissListener {
            activity.lifecycle.removeObserver(dismissOnDestroy)
            onAlarmPicked(pickedAlarm)
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(true)
        dialog.setContentView(ComposeView(dialog.context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                ClockTheme {
                    AlarmSelector(
                        alarms = alarms,
                        title = stringResource(titleResId),
                        onCancel = dialog::dismiss,
                        onConfirm = { alarm ->
                            if (dialog.isShowing) {
                                pickedAlarm = alarm
                                dialog.dismiss()
                            }
                        },
                    )
                }
            }
        })
        dialog.show()
    }
}

@Composable
private fun AlarmSelector(
    alarms: List<Alarm>,
    title: String,
    onCancel: () -> Unit,
    onConfirm: (Alarm?) -> Unit,
) {
    var selectedId by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    DialogSurface(paneTitleText = title) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DialogTitle(title = title)
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(ConnectedRowGap),
            ) {
                alarms.forEachIndexed { index, alarm ->
                    key(alarm.id) {
                        ConnectedRadioRow(
                            label = context.getFormattedTime(alarm.timeInMinutes * 60, false, false).toString(),
                            supportingText = alarm.label.ifBlank { null },
                            tabularLabel = true,
                            selected = alarm.id == selectedId,
                            first = index == 0,
                            last = index == alarms.lastIndex,
                            onClick = { selectedId = alarm.id },
                        )
                    }
                }
            }
            DialogActionRow(
                confirmLabel = stringResource(CommonsR.string.ok),
                onConfirm = { onConfirm(alarms.firstOrNull { it.id == selectedId }) },
                onCancel = onCancel,
            )
        }
    }
}
