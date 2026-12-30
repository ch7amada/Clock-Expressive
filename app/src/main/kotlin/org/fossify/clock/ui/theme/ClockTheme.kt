package org.fossify.clock.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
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
import androidx.compose.ui.graphics.Color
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
 * The starting window is drawn before the app runs and follows Android's night mode, so the in-app choice is
 * handed over to it. Android remembers that from version 12 on; before, it only lasts as long as the process.
 */
internal fun Context.syncApplicationNightMode(mode: ClockThemeMode) {
    if (lastSyncedThemeMode == mode) return
    lastSyncedThemeMode = mode
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (mode) {
                ClockThemeMode.System -> UiModeManager.MODE_NIGHT_AUTO
                ClockThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
                ClockThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
            },
        )
    } else {
        AppCompatDelegate.setDefaultNightMode(
            when (mode) {
                ClockThemeMode.System -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                ClockThemeMode.Dark -> AppCompatDelegate.MODE_NIGHT_YES
                ClockThemeMode.Light -> AppCompatDelegate.MODE_NIGHT_NO
            },
        )
    }
}

/** Covers the time before the first Compose frame, and commons repainting the window in onResume. */
internal fun ComponentActivity.applyResolvedWindowSurface() {
    val appearance = if (isCredentialStorageAvailable) config.appearance else ClockAppearance()
    val nightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
    val darkTheme = appearance.mode.isDark(systemDark = nightMode == Configuration.UI_MODE_NIGHT_YES)
    window.applySurface(clockColorScheme(appearance.palette, darkTheme).surface, darkTheme)
}

private fun Window.applySurface(surface: Color, darkTheme: Boolean) {
    // Shows beside the content where the host is padded for a cutout or a side navigation bar.
    decorView.setBackgroundColor(surface.toArgb())
    WindowCompat.getInsetsController(this, decorView).apply {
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
        SideEffect { window.applySurface(scheme.surface, darkTheme) }
    }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = MotionScheme.expressive(),
    ) {
        CompositionLocalProvider(LocalClockAppearance provides appearance, content = content)
    }
}
