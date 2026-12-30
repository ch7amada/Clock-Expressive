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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.fossify.clock.ui.components.ConnectedRadioRow
import org.fossify.clock.ui.components.ConnectedRowGap
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.R as CommonsR

private const val DIALOG = "sort"

internal data class SortOption(val value: Int, @StringRes val label: Int)

internal fun showSortDialog(
    activity: BaseSimpleActivity,
    options: List<SortOption>,
    currentSort: Int,
    onConfirm: (Int) -> Unit,
) {
    if (activity.openDialog(DIALOG) != null) return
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
    dialog.setContentView(ComposeView(dialog.context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ClockTheme {
                SortDialog(
                    options = options,
                    initialSort = options.firstOrNull { it.value == currentSort }?.value ?: options.first().value,
                    onCancel = dialog::dismiss,
                    onConfirm = { sort ->
                        if (dialog.isShowing) {
                            dialog.dismiss()
                            onConfirm(sort)
                        }
                    },
                )
            }
        }
    })
    dialog.showAs(DIALOG)
}

@Composable
private fun SortDialog(
    options: List<SortOption>,
    initialSort: Int,
    onCancel: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var selectedSort by remember { mutableIntStateOf(initialSort) }
    val title = stringResource(CommonsR.string.sort_by)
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
                options.forEachIndexed { index, option ->
                    ConnectedRadioRow(
                        label = stringResource(option.label),
                        selected = option.value == selectedSort,
                        first = index == 0,
                        last = index == options.lastIndex,
                        onClick = { selectedSort = option.value },
                    )
                }
            }
            DialogActionRow(
                confirmLabel = stringResource(CommonsR.string.ok),
                onConfirm = { onConfirm(selectedSort) },
                onCancel = onCancel,
            )
        }
    }
}
