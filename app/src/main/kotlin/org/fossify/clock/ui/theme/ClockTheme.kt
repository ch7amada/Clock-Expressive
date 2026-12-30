package org.fossify.clock.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import org.fossify.clock.extensions.config
import org.fossify.clock.helpers.ClockAppearance
import org.fossify.clock.helpers.ClockThemeMode
import org.fossify.commons.extensions.isCredentialStorageAvailable

internal val LocalClockAppearance = compositionLocalOf { ClockAppearance() }

@Volatile
private var lastSyncedThemeMode: ClockThemeMode? = null

/** Every time in the app uses equal-width digits so ticking or updated values never shift. */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** One row of a connected list: large corners outside the group, small ones where rows meet. */
internal fun connectedRowShape(
    first: Boolean,
    last: Boolean,
    outerCorner: Dp = 20.dp,
    innerCorner: Dp = 4.dp,
): RoundedCornerShape {
    val top = if (first) outerCorner else innerCorner
    val bottom = if (last) outerCorner else innerCorner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/**
 * Persists the in-app theme mode to Android's night-mode manager so cold-start starting windows
 * match the user's light/dark choice as closely as the OS version permits.
 */
internal fun Context.syncApplicationNightMode(mode: ClockThemeMode, force: Boolean = false) {
    if (!force && lastSyncedThemeMode == mode) return
    lastSyncedThemeMode = mode
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val uiModeManager = getSystemService(UiModeManager::class.java) ?: return
        val target = when (mode) {
            ClockThemeMode.System -> UiModeManager.MODE_NIGHT_AUTO
            ClockThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
            ClockThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
        }
        uiModeManager.setApplicationNightMode(target)
    } else {
        val target = when (mode) {
            ClockThemeMode.System -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ClockThemeMode.Dark -> AppCompatDelegate.MODE_NIGHT_YES
            ClockThemeMode.Light -> AppCompatDelegate.MODE_NIGHT_NO
        }
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target)
        }
    }
}

/**
 * Paints the activity window background and system-bar icon appearance to match the resolved
 * Material 3 surface before the first Compose frame and after commons' onResume repaints it.
 */
internal fun ComponentActivity.applyResolvedWindowSurface() {
    val appearance = if (isCredentialStorageAvailable) config.appearance else ClockAppearance()
    val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val darkTheme = appearance.mode.isDark(systemDark)
    val surfaceArgb = clockColorScheme(appearance.palette, darkTheme).surface.toArgb()
    window.setBackgroundDrawable(ColorDrawable(surfaceArgb))
    window.decorView.setBackgroundColor(surfaceArgb)
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = !darkTheme
        isAppearanceLightNavigationBars = !darkTheme
    }
}

@Composable
fun ClockTheme(window: Window? = null, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val preview = LocalInspectionMode.current
    val configuration = LocalConfiguration.current
    val systemDark = isSystemInDarkTheme()
    val config = remember(context, preview) {
        if (!preview && context.isCredentialStorageAvailable) context.config else null
    }
    var appearance by remember(config) { mutableStateOf(config?.appearance ?: ClockAppearance()) }
    var resumeCount by remember { mutableIntStateOf(0) }

    if (config != null) {
        DisposableEffect(config) {
            val stopObserving = config.observeAppearance { appearance = it }
            onDispose(stopObserving)
        }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            appearance = config.appearance
            resumeCount++
        }
    }

    val darkTheme = appearance.mode.isDark(systemDark)
    val scheme = remember(context, configuration, darkTheme, appearance.palette, resumeCount) {
        context.clockColorScheme(appearance.palette, darkTheme)
    }
    if (window != null) {
        SideEffect {
            val surfaceArgb = scheme.surface.toArgb()
            // Shows beside the content where the host is padded for a cutout or a side navigation bar.
            window.setBackgroundDrawable(ColorDrawable(surfaceArgb))
            window.decorView.setBackgroundColor(surfaceArgb)
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = MotionScheme.expressive(),
    ) {
        CompositionLocalProvider(LocalClockAppearance provides appearance, content = content)
    }
}
