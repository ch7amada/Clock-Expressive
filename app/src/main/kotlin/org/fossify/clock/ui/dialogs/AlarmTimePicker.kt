package org.fossify.clock.ui.dialogs

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.isInputValid
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop
import org.fossify.clock.ui.components.step
import org.fossify.clock.ui.theme.ClockTheme
import com.google.android.material.R as MaterialR
import org.fossify.commons.R as CommonsR

private val MIN_DIAL_HEIGHT = 180.dp
private val MATERIAL_DIAL_HEIGHT = 264.dp

@OptIn(ExperimentalMaterial3Api::class)
internal fun showAlarmTimePicker(
    activity: ComponentActivity,
    initialHour: Int,
    initialMinute: Int,
    is24Hour: Boolean,
    onTimePicked: (Int, Int) -> Unit,
) {
    val dialog = ComponentDialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar)
    val dismissOnDestroy = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            dialog.dismiss()
        }
    }
    activity.lifecycle.addObserver(dismissOnDestroy)
    dialog.setOnDismissListener { activity.lifecycle.removeObserver(dismissOnDestroy) }
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        WindowCompat.setDecorFitsSystemWindows(this, false)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(0.32f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            attributes = attributes.apply { setFitInsetsTypes(0) }
        }
        @Suppress("DEPRECATION")
        setSoftInputMode(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            },
        )
    }
    dialog.setContentView(ComposeView(dialog.context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ClockTheme {
                val state = rememberTimePickerState(initialHour, initialMinute, is24Hour)
                AlarmTimePicker(
                    state = state,
                    onCancel = dialog::dismiss,
                    onConfirm = {
                        if (dialog.isShowing && state.isInputValid) {
                            dialog.dismiss()
                            onTimePicked(state.hour, state.minute)
                        }
                    },
                )
            }
        }
    })

    dialog.show()
    dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AlarmTimePicker(
    state: TimePickerState,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val configuration = LocalConfiguration.current
    val fontScale = LocalDensity.current.fontScale
    val compactHeight = configuration.screenHeightDp < 480
    val margin = when {
        compactHeight -> 6.dp
        configuration.screenWidthDp < 360 -> 8.dp
        else -> 16.dp
    }
    val dialogMaxWidth = if (configuration.screenWidthDp > configuration.screenHeightDp) 648.dp else 400.dp
    val title = stringResource(MaterialR.string.material_timepicker_select_time)

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .matchParentSize()
                .clickable(interactionSource = null, indication = null, onClick = onCancel)
                .clearAndSetSemantics { },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(margin),
            contentAlignment = Alignment.Center,
        ) {
            DialogSurface(paneTitleText = title, maxWidth = dialogMaxWidth) {
                BoxWithConstraints {
                    val availableWidth = this.maxWidth
                    val availableHeight = this.maxHeight
                    val horizontalPadding = if (availableWidth < 336.dp) 12.dp else 20.dp
                    val verticalPadding = if (compactHeight) 8.dp else 16.dp
                    val layout = if (availableWidth >= 628.dp) {
                        TimePickerLayoutType.Horizontal
                    } else {
                        TimePickerLayoutType.Vertical
                    }
                    val chromeHeight = (verticalPadding * 2) + (if (compactHeight) 92.dp else 112.dp) * fontScale.coerceAtLeast(1f)
                    val dialBudgetHeight = (availableHeight - chromeHeight).coerceAtLeast(0.dp)
                    val preferKeyboard = compactHeight && dialBudgetHeight < MIN_DIAL_HEIGHT
                    var useKeyboard by rememberSaveable(preferKeyboard) { mutableStateOf(preferKeyboard) }

                    val haptics = LocalHapticFeedback.current
                    LaunchedEffect(state, useKeyboard) {
                        if (!useKeyboard) {
                            snapshotFlow { state.hour to state.minute }.drop(1).collect { haptics.step() }
                        }
                    }

                    Column(Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding)) {
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            DialogTitle(
                                title = title,
                                modifier = Modifier
                                    .align(Alignment.Start)
                                    .padding(bottom = if (compactHeight) 4.dp else 12.dp),
                            )
                            if (useKeyboard) {
                                TimeInput(state = state)
                            } else {
                                val pickerModifier = if (
                                    layout == TimePickerLayoutType.Horizontal &&
                                    dialBudgetHeight in MIN_DIAL_HEIGHT..MATERIAL_DIAL_HEIGHT
                                ) {
                                    Modifier.fitWithinHeight(dialBudgetHeight)
                                } else {
                                    Modifier
                                }
                                TimePicker(
                                    state = state,
                                    modifier = pickerModifier,
                                    shapes = TimePickerDefaults.shapes(timeFieldShape = MaterialTheme.shapes.large),
                                    colors = TimePickerDefaults.colors(
                                        clockDialColor = colors.surfaceContainerLow,
                                        timeSelectorSelectedContainerColor = colors.primaryContainer,
                                        timeSelectorSelectedContentColor = colors.onPrimaryContainer,
                                        timeSelectorContainerColor = colors.surfaceContainerLow,
                                        timeSelectorContentColor = colors.onSurface,
                                    ),
                                    layoutType = layout,
                                )
                            }
                        }
                        DialogActionRow(
                            confirmLabel = stringResource(CommonsR.string.ok),
                            onConfirm = onConfirm,
                            onCancel = onCancel,
                            confirmEnabled = state.isInputValid,
                            modifier = Modifier.padding(top = if (compactHeight) 2.dp else 8.dp),
                            leadingContent = {
                                IconButton(shapes = IconButtonDefaults.shapes(), onClick = {
                                    focusManager.clearFocus()
                                    if (useKeyboard) {
                                        // Discard incomplete keypad entries when returning to the dial.
                                        state.hourInput = state.hour
                                        state.minuteInput = state.minute
                                    }
                                    useKeyboard = !useKeyboard
                                }) {
                                    val icon = if (useKeyboard) {
                                        MaterialR.drawable.ic_clock_black_24dp
                                    } else {
                                        MaterialR.drawable.ic_keyboard_black_24dp
                                    }
                                    val description = if (useKeyboard) {
                                        MaterialR.string.material_timepicker_clock_mode_description
                                    } else {
                                        MaterialR.string.material_timepicker_text_input_mode_description
                                    }
                                    Icon(painterResource(icon), contentDescription = stringResource(description))
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun Modifier.fitWithinHeight(maxHeight: Dp): Modifier = layout { measurable, constraints ->
    val maxHeightPx = maxHeight.roundToPx().coerceAtLeast(1)
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    if (placeable.height <= maxHeightPx) {
        layout(placeable.width, placeable.height) {
            placeable.place(0, 0)
        }
    } else {
        val scale = maxHeightPx.toFloat() / placeable.height.toFloat()
        val scaledWidth = (placeable.width * scale).roundToInt()
        val scaledHeight = (placeable.height * scale).roundToInt()
        layout(scaledWidth, scaledHeight) {
            placeable.placeWithLayer(0, 0) {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
            }
        }
    }
}
