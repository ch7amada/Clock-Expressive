package org.fossify.clock.ui.dialogs

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.fossify.clock.helpers.MAX_REMINDER_SECS
import org.fossify.clock.ui.components.ConnectedRadioRow
import org.fossify.clock.ui.components.ConnectedRowGap
import org.fossify.clock.ui.components.reject
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.extensions.getFormattedSeconds
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.helpers.HOUR_SECONDS
import org.fossify.commons.helpers.MINUTE_SECONDS
import org.fossify.commons.R as CommonsR

private const val DIALOG = "reminder_duration"
/** Taps this soon after the screen changed were meant for what was there before. */
internal const val REPEATED_TAP_MILLIS = 500L

internal fun ComponentActivity.showReminderDurationDialog(
    curSeconds: Int,
    maxSeconds: Int = MAX_REMINDER_SECS,
    showSecondsForCustom: Boolean = false,
    cancelCallback: (() -> Unit)? = null,
    callback: (Int) -> Unit,
): ComponentDialog {
    openDialog(DIALOG)?.let { return it }
    hideKeyboard()
    val presets = sortedSetOf(
        MINUTE_SECONDS,
        5 * MINUTE_SECONDS,
        10 * MINUTE_SECONDS,
        30 * MINUTE_SECONDS,
        HOUR_SECONDS,
        curSeconds,
    )
    var showCustom by mutableStateOf(false)
    val dialog = object : ComponentDialog(this, android.R.style.Theme_DeviceDefault_Dialog) {
        private var visibleSince = Long.MAX_VALUE

        override fun onStart() {
            super.onStart()
            window?.decorView?.doOnPreDraw { visibleSince = SystemClock.uptimeMillis() }
        }

        // The second tap of a double tap on the button that opened this is neither a choice nor a cancellation.
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
            ev.downTime - visibleSince < REPEATED_TAP_MILLIS || super.dispatchTouchEvent(ev)

        override fun cancel() {
            if (showCustom) {
                window?.let { WindowCompat.getInsetsController(it, it.decorView).hide(WindowInsetsCompat.Type.ime()) }
                showCustom = false
            } else {
                super.cancel()
            }
        }
    }
    val dismissOnDestroy = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            dialog.dismiss()
        }
    }
    lifecycle.addObserver(dismissOnDestroy)
    dialog.setOnDismissListener { lifecycle.removeObserver(dismissOnDestroy) }
    dialog.setOnCancelListener { cancelCallback?.invoke() }
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        @Suppress("DEPRECATION")
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    dialog.setCanceledOnTouchOutside(true)

    fun confirm(seconds: Int) {
        if (dialog.isShowing) {
            dialog.dismiss()
            callback(seconds)
        }
    }

    dialog.setContentView(ComposeView(dialog.context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ClockTheme {
                if (showCustom) {
                    CustomDurationPicker(maxSeconds, showSecondsForCustom, dialog::cancel, ::confirm)
                } else {
                    DurationPopup(
                        title = stringResource(CommonsR.string.duration),
                        onCancel = dialog::cancel,
                        onConfirm = { confirm(curSeconds) },
                    ) {
                        Column(
                            modifier = Modifier.selectableGroup(),
                            verticalArrangement = Arrangement.spacedBy(ConnectedRowGap),
                        ) {
                            val presetList = presets.toList()
                            presetList.forEachIndexed { index, seconds ->
                                ConnectedRadioRow(
                                    label = getFormattedSeconds(seconds, false),
                                    selected = seconds == curSeconds,
                                    first = index == 0,
                                    last = false,
                                    onClick = { confirm(seconds) },
                                )
                            }
                            ConnectedRadioRow(
                                label = stringResource(CommonsR.string.custom),
                                selected = false,
                                first = presetList.isEmpty(),
                                last = true,
                                onClick = { showCustom = true },
                            )
                        }
                    }
                }
            }
        }
    })
    dialog.showAs(DIALOG)
    return dialog
}

private enum class ReminderUnit(val label: Int, val seconds: Int) {
    Seconds(CommonsR.string.seconds_raw, 1),
    Minutes(CommonsR.string.minutes_raw, MINUTE_SECONDS),
    Hours(CommonsR.string.hours_raw, HOUR_SECONDS),
}

/** The entered duration in seconds, null if it is none, too short or too long. */
internal fun parseDuration(input: String, unitSeconds: Int, maxSeconds: Int): Int? =
    input.toIntOrNull()?.takeIf { it in 1..maxSeconds / unitSeconds }?.times(unitSeconds)

@Composable
private fun CustomDurationPicker(
    maxSeconds: Int,
    showSeconds: Boolean,
    onCancel: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var unit by remember { mutableStateOf(ReminderUnit.Minutes) }
    val value = rememberTextFieldState()
    val input = value.text.toString()
    val seconds = parseDuration(input, unit.seconds, maxSeconds)
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val confirm = { seconds?.let(onConfirm) }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }

    DurationPopup(
        title = stringResource(CommonsR.string.custom),
        onCancel = onCancel,
        onConfirm = { confirm() },
        confirmEnabled = seconds != null,
    ) {
        OutlinedTextField(
            state = value,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            label = { Text(stringResource(CommonsR.string.value)) },
            isError = input.isNotEmpty() && seconds == null,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            lineLimits = TextFieldLineLimits.SingleLine,
            inputTransformation = InputTransformation {
                if (asCharSequence().any { !it.isDigit() }) {
                    revertAllChanges()
                    haptics.reject()
                }
            },
            onKeyboardAction = { confirm() },
        )
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(ConnectedRowGap),
        ) {
            val units = ReminderUnit.entries.drop(if (showSeconds) 0 else 1)
            units.forEachIndexed { index, option ->
                ConnectedRadioRow(
                    label = stringResource(option.label),
                    selected = unit == option,
                    first = index == 0,
                    last = index == units.lastIndex,
                    onClick = { unit = option },
                )
            }
        }
    }
}

@Composable
private fun DurationPopup(
    title: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    DialogSurface(paneTitleText = title) {
        Column(Modifier.padding(20.dp)) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                DialogTitle(title = title)
                content()
            }
            DialogActionRow(
                confirmLabel = stringResource(CommonsR.string.ok),
                onConfirm = onConfirm,
                onCancel = onCancel,
                confirmEnabled = confirmEnabled,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}
