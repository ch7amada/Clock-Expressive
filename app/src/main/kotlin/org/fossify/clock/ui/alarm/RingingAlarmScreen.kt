package org.fossify.clock.ui.alarm

import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.fossify.clock.R
import org.fossify.clock.ui.dialogs.formatHeroTime
import org.fossify.commons.R as CommonsR

private const val ALERT_PULSE_DURATION_MILLIS = 1_100

@Composable
fun RingingAlarmScreen(
    label: String,
    time: String,
    actionsEnabled: Boolean,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.TopCenter,
        ) {
            val sideBySide = maxWidth >= 600.dp && maxWidth > maxHeight
            val gutter = if (maxWidth >= 600.dp) 24.dp else 16.dp
            val viewportHeight = maxHeight

            if (sideBySide) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = viewportHeight)
                        .padding(horizontal = gutter, vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RingingAlarmHero(
                        time = time,
                        label = label,
                        modifier = Modifier.weight(1.1f),
                    )
                    RingingAlarmActions(
                        enabled = actionsEnabled,
                        onSnooze = onSnooze,
                        onDismiss = onDismiss,
                        compact = true,
                        modifier = Modifier.weight(0.9f),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = viewportHeight)
                        .padding(horizontal = gutter, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Spacer(Modifier.height(16.dp))
                    RingingAlarmHero(
                        time = time,
                        label = label,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                    )
                    RingingAlarmActions(
                        enabled = actionsEnabled,
                        onSnooze = onSnooze,
                        onDismiss = onDismiss,
                        compact = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RingingAlarmHero(
    time: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
    val pulseScale = if (animatorsEnabled) {
        val transition = rememberInfiniteTransition(label = "Ringing alarm pulse")
        val animated by transition.animateFloat(
            initialValue = 1f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = ALERT_PULSE_DURATION_MILLIS),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "Alert badge scale",
        )
        animated
    } else {
        1f
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.graphicsLayer {
                scaleX = pulseScale
                scaleY = pulseScale
            },
            shape = CircleShape,
            color = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
        ) {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_alarm_filled_vector),
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        val locale = LocalLocale.current.platformLocale
        val timeStyle = MaterialTheme.typography.displayLarge.copy(
            fontSize = 104.sp,
            lineHeight = 1.12.em,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.03).em,
            fontFeatureSettings = "tnum",
        )
        Text(
            text = formatHeroTime(time, locale),
            style = timeStyle,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 32.sp, maxFontSize = timeStyle.fontSize),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() },
        )

        if (label.isNotBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.headlineSmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun RingingAlarmActions(
    enabled: Boolean,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RingingActionButton(
            text = stringResource(CommonsR.string.snooze),
            icon = CommonsR.drawable.ic_snooze_vector,
            onClick = onSnooze,
            enabled = enabled,
            minHeight = if (compact) 64.dp else 72.dp,
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.secondaryContainer,
                contentColor = colors.onSecondaryContainer,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        RingingActionButton(
            text = stringResource(CommonsR.string.dismiss),
            icon = R.drawable.ic_alarm_off_vector,
            onClick = onDismiss,
            enabled = enabled,
            minHeight = if (compact) 68.dp else 76.dp,
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.tertiary,
                contentColor = colors.onTertiary,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RingingActionButton(
    text: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    enabled: Boolean,
    minHeight: Dp,
    colors: ButtonColors,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(
            shape = CircleShape,
            pressedShape = MaterialTheme.shapes.large,
        ),
        colors = colors,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        modifier = modifier.defaultMinSize(minHeight = minHeight),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier
                .padding(end = 12.dp)
                .size(24.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
