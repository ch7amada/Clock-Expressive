package org.fossify.clock.ui.dialogs

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.fossify.clock.R
import org.fossify.clock.activities.SimpleActivity
import org.fossify.clock.models.MyTimeZone
import org.fossify.clock.ui.components.ConnectedCheckboxRow
import org.fossify.clock.ui.components.ConnectedRowGap
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.R as CommonsR

private const val DIALOG = "time_zones"

internal fun showTimeZonePicker(
    activity: SimpleActivity,
    timeZones: List<MyTimeZone>,
    selectedIds: Set<String>,
    onConfirm: (Set<String>) -> Unit,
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
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        @Suppress("DEPRECATION")
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    dialog.setCanceledOnTouchOutside(true)
    dialog.setContentView(ComposeView(dialog.context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ClockTheme {
                TimeZonePicker(
                    timeZones = timeZones,
                    initialSelection = selectedIds,
                    onCancel = dialog::dismiss,
                    onConfirm = { selection ->
                        if (dialog.isShowing) {
                            dialog.dismiss()
                            onConfirm(selection)
                        }
                    },
                )
            }
        }
    })
    dialog.keepOldKeyboardClosed()
    dialog.showAs(DIALOG)
}

@Composable
private fun TimeZonePicker(
    timeZones: List<MyTimeZone>,
    initialSelection: Set<String>,
    onCancel: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var selectedIds by remember { mutableStateOf(initialSelection) }
    val search = rememberTextFieldState()
    val query = search.text.toString().trim()
    val results = remember(timeZones, query) {
        timeZones.filter { it.title.contains(query, ignoreCase = true) }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(query) { listState.scrollToItem(0) }
    val title = stringResource(R.string.add_world_clock)

    DialogSurface(paneTitleText = title) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DialogTitle(title = title)
            OutlinedTextField(
                state = search,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.search_city)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                shape = MaterialTheme.shapes.medium,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(ConnectedRowGap),
            ) {
                if (results.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(CommonsR.string.no_items_found),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                        )
                    }
                }
                itemsIndexed(results, key = { _, zone -> zone.id }) { index, timeZone ->
                    val id = timeZone.id.toString()
                    val selected = id in selectedIds
                    ConnectedCheckboxRow(
                        label = timeZone.title,
                        checked = selected,
                        first = index == 0,
                        last = index == results.lastIndex,
                        tabularLabel = true,
                        onCheckedChange = { checked ->
                            selectedIds = if (checked) selectedIds + id else selectedIds - id
                        },
                    )
                }
            }
            DialogActionRow(
                confirmLabel = stringResource(CommonsR.string.save),
                onConfirm = { onConfirm(selectedIds) },
                onCancel = onCancel,
            )
        }
    }
}
