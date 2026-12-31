package org.fossify.clock.ui.dialogs

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.fossify.clock.ui.components.reject
import org.fossify.clock.ui.components.scaleToFit
import org.fossify.clock.ui.components.step
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.clock.ui.theme.tabular
import com.google.android.material.R as MaterialR
import org.fossify.commons.R as CommonsR

private const val DIALOG = "timer_duration"

internal fun showTimerDurationPicker(
    activity: ComponentActivity,
    initialSeconds: Int,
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
                TimerDurationPicker(
                    initialSeconds = initialSeconds,
                    onCancel = dialog::dismiss,
                    onConfirm = { seconds ->
                        if (dialog.isShowing) {
                            dialog.dismiss()
                            onConfirm(seconds)
                        }
                    },
                )
            }
        }
    })
    dialog.showAs(DIALOG)
}

private enum class DurationUnit(val label: Int, val seconds: Int, val maximum: Int) {
    Hours(CommonsR.string.hours_raw, 3600, 99),
    Minutes(CommonsR.string.minutes_raw, 60, 59),
    Seconds(CommonsR.string.seconds_raw, 1, 59);

    fun initialValue(initialSeconds: Int): Int {
        val value = initialSeconds / seconds
        return (if (this == Hours) value else value % 60).coerceIn(0, maximum)
    }
}

@Composable
private fun TimerDurationPicker(initialSeconds: Int, onCancel: () -> Unit, onConfirm: (Int) -> Unit) {
    val title = stringResource(CommonsR.string.duration)
    val configuration = LocalConfiguration.current
    val locale = ConfigurationCompat.getLocales(configuration)[0] ?: Locale.ROOT
    val gutter = if (configuration.screenWidthDp < 360) 8.dp else 0.dp
    val formatter = remember(locale) {
        NumberFormat.getIntegerInstance(locale).apply {
            minimumIntegerDigits = 2
            isGroupingUsed = false
        }
    }
    val focusManager = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current
    val units = DurationUnit.entries
    val wheels = units.map { unit -> rememberPagerState(unit.initialValue(initialSeconds)) { unit.maximum + 1 } }
    val fields = units.map { rememberTextFieldState() }
    val fieldValues = fields.map { it.text.toString().toIntOrNull() }
    val fieldsValid = fieldValues.zip(units).all { (value, unit) -> value != null && value in 0..unit.maximum }
    val wheelsMoved by remember(wheels) { derivedStateOf { wheels.any { it.currentPage > 0 } } }
    var useKeyboard by rememberSaveable { mutableStateOf(false) }

    DialogSurface(
        paneTitleText = title,
        modifier = Modifier.padding(horizontal = gutter),
    ) {
        Column(Modifier.padding(20.dp)) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DialogTitle(title = title)
                if (useKeyboard) {
                    units.forEachIndexed { index, unit ->
                        OutlinedTextField(
                            state = fields[index],
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(unit.label)) },
                            supportingText = { Text("${formatter.format(0)}–${formatter.format(unit.maximum)}") },
                            isError = fieldValues[index]?.let { it !in 0..unit.maximum } == true,
                            shape = MaterialTheme.shapes.medium,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            lineLimits = TextFieldLineLimits.SingleLine,
                            inputTransformation = InputTransformation {
                                if (length > 2 || asCharSequence().any { !it.isDigit() }) {
                                    revertAllChanges()
                                    haptics.reject()
                                } else if ((asCharSequence().toString().toIntOrNull() ?: 0) > unit.maximum) {
                                    haptics.reject()
                                }
                            },
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        units.forEach { unit ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .alignByBaseline()
                                    .clearAndSetSemantics { },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(unit.label),
                                    modifier = Modifier.scaleToFit(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        units.forEachIndexed { index, unit ->
                            DurationWheel(unit, wheels[index], formatter, Modifier.weight(1f))
                        }
                    }
                }
            }
            DialogActionRow(
                confirmLabel = stringResource(CommonsR.string.ok),
                onConfirm = {
                    onConfirm(
                        units.indices.sumOf { index ->
                            val value = if (useKeyboard) checkNotNull(fieldValues[index]) else wheels[index].targetPage
                            value * units[index].seconds
                        },
                    )
                },
                onCancel = onCancel,
                // A timer without a duration would end at once.
                confirmEnabled = if (useKeyboard) fieldsValid && fieldValues.any { it != 0 } else wheelsMoved,
                modifier = Modifier.padding(top = 12.dp),
                leadingContent = {
                    DurationInputModeButton(
                        useKeyboard = useKeyboard,
                        enabled = !useKeyboard || fieldsValid,
                        onToggle = {
                            focusManager.clearFocus()
                            if (useKeyboard) {
                                wheels.forEachIndexed { index, wheel ->
                                    wheel.requestScrollToPage(checkNotNull(fieldValues[index]))
                                }
                            } else {
                                fields.forEachIndexed { index, field ->
                                    val value = formatter.format(wheels[index].targetPage)
                                    field.edit {
                                        replace(0, length, value)
                                        selection = TextRange(0, length)
                                    }
                                }
                            }
                            useKeyboard = !useKeyboard
                        },
                    )
                },
            )
        }
    }
}

@Composable
private fun DurationInputModeButton(
    useKeyboard: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    IconButton(enabled = enabled, onClick = onToggle, shapes = IconButtonDefaults.shapes()) {
        val icon = if (useKeyboard) {
            MaterialR.drawable.ic_clock_black_24dp
        } else {
            MaterialR.drawable.ic_keyboard_black_24dp
        }
        val desc = if (useKeyboard) {
            MaterialR.string.material_timepicker_clock_mode_description
        } else {
            MaterialR.string.material_timepicker_text_input_mode_description
        }
        Icon(painterResource(icon), contentDescription = stringResource(desc))
    }
}

@Composable
private fun DurationWheel(
    unit: DurationUnit,
    state: PagerState,
    formatter: NumberFormat,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(unit.label)
    val value = formatter.format(state.currentPage)
    val rowHeight = with(LocalDensity.current) { maxOf(48.dp, 40.sp.toDp()) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(state) {
        // Jumping to a typed value does not count as scrolling and stays silent.
        snapshotFlow { state.currentPage }.drop(1).collect { if (state.isScrollInProgress) haptics.step() }
    }
    val interactionSource = remember { MutableInteractionSource() }
    fun scrollTo(page: Int) = scope.launch {
        state.animateScrollToPage(page, animationSpec = motion.defaultSpatialSpec())
    }
    Surface(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = label
            stateDescription = value
            progressBarRangeInfo = ProgressBarRangeInfo(
                state.currentPage.toFloat(),
                0f..unit.maximum.toFloat(),
                unit.maximum - 1,
            )
            setProgress { target ->
                val page = target.roundToInt().coerceIn(0, unit.maximum)
                if (page == state.targetPage) {
                    false
                } else {
                    scrollTo(page)
                    true
                }
            }
        },
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLow,
    ) {
        Box(
            modifier = Modifier
                .onKeyEvent {
                    val step = when (it.key) {
                        Key.DirectionUp -> -1
                        Key.DirectionDown -> 1
                        else -> return@onKeyEvent false
                    }
                    if (it.type == KeyEventType.KeyDown) scrollTo(state.targetPage + step)
                    true
                }
                .focusable(interactionSource = interactionSource)
                .indication(interactionSource, LocalIndication.current),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .fillMaxWidth()
                    .height(rowHeight - 4.dp)
                    .background(colors.primaryContainer, MaterialTheme.shapes.medium),
            )
            VerticalPager(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight * 3),
                pageSize = PageSize.Fixed(rowHeight),
                contentPadding = PaddingValues(vertical = rowHeight),
                flingBehavior = wheelFling(state),
            ) { page ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        // With a keyboard the wheel is one control, not one for each number.
                        .focusProperties { canFocus = false }
                        .clickable(interactionSource = null, indication = null) { scrollTo(page) }
                        .graphicsLayer {
                            // Numbers shrink as they leave the middle.
                            val distance = abs(state.getOffsetDistanceInPages(page)).coerceAtMost(1f)
                            scaleX = lerp(1f, 0.75f, distance)
                            scaleY = scaleX
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = formatter.format(page),
                        color = if (page == state.currentPage) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.headlineMedium.tabular(),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** The number nearest to where a wheel at [position] comes to rest when it still has to move by [distance] pixels. */
internal fun wheelTarget(position: Float, distance: Float, rowHeight: Int, maximum: Int): Int {
    val rest = if (rowHeight > 0) position + distance / rowHeight else position
    return rest.roundToInt().coerceIn(0, maximum)
}

/**
 * Springs to the [wheelTarget]. The pager's own fling behavior turns back after a slow drag to the next number: it
 * counts the way of the finger, which is longer than that of the wheel by the touch slop.
 */
@Composable
private fun wheelFling(state: PagerState): TargetedFlingBehavior {
    // Without a bounce, which after a long way would pass the next number and tick for it.
    val spring = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    val decay = rememberSplineBasedDecay<Float>()
    return remember(state, spring, decay) {
        object : TargetedFlingBehavior {
            override suspend fun ScrollScope.performFling(
                initialVelocity: Float,
                onRemainingDistanceUpdated: (Float) -> Unit,
            ): Float {
                val rowHeight = state.layoutInfo.pageSize
                val position = state.currentPage + state.currentPageOffsetFraction
                val fling = decay.calculateTargetValue(0f, initialVelocity)
                val distance = (wheelTarget(position, fling, rowHeight, state.pageCount - 1) - position) * rowHeight
                var travelled = 0f
                // Also tells the pager its target page, which is what gets saved while the wheel still moves.
                onRemainingDistanceUpdated(distance)
                animate(0f, distance, initialVelocity, spring) { value, _ ->
                    travelled += scrollBy(value - travelled)
                    onRemainingDistanceUpdated(distance - travelled)
                }
                return 0f
            }
        }
    }
}
