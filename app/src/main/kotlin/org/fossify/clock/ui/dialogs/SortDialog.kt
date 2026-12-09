package org.fossify.clock.ui.dialogs

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.R as CommonsR

internal data class SortOption(val value: Int, @StringRes val label: Int)

internal fun showSortDialog(
    activity: BaseSimpleActivity,
    options: List<SortOption>,
    currentSort: Int,
    onConfirm: (Int) -> Unit,
) {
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
    dialog.show()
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
    Surface(
        modifier = Modifier
            .widthIn(max = 440.dp)
            .fillMaxWidth()
            .semantics { paneTitle = title },
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMediumEmphasized,
                modifier = Modifier.semantics { heading() },
            )
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val colors = MaterialTheme.colorScheme
                val motion = MaterialTheme.motionScheme
                options.forEachIndexed { index, option ->
                    val selected = option.value == selectedSort
                    val first = index == 0
                    val last = index == options.lastIndex
                    val topCorner by animateDpAsState(
                        targetValue = if (selected) 16.dp else if (first) 20.dp else 6.dp,
                        animationSpec = motion.fastSpatialSpec(),
                        label = "Sort top corner",
                    )
                    val bottomCorner by animateDpAsState(
                        targetValue = if (selected) 16.dp else if (last) 20.dp else 6.dp,
                        animationSpec = motion.fastSpatialSpec(),
                        label = "Sort bottom corner",
                    )
                    val containerColor by animateColorAsState(
                        targetValue = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
                        animationSpec = motion.fastEffectsSpec(),
                        label = "Sort row color",
                    )
                    val rowShape = RoundedCornerShape(
                        topStart = topCorner.coerceAtLeast(0.dp),
                        topEnd = topCorner.coerceAtLeast(0.dp),
                        bottomStart = bottomCorner.coerceAtLeast(0.dp),
                        bottomEnd = bottomCorner.coerceAtLeast(0.dp),
                    )
                    Surface(
                        shape = rowShape,
                        color = containerColor,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clip(rowShape)
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { selectedSort = option.value },
                                )
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(
                                text = stringResource(option.label),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onCancel) { Text(stringResource(CommonsR.string.cancel)) }
                Button(onClick = { onConfirm(selectedSort) }) { Text(stringResource(CommonsR.string.ok)) }
            }
        }
    }
}
