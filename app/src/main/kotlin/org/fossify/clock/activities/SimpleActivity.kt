package org.fossify.clock.activities

import android.content.Context
import android.os.Bundle
import org.fossify.clock.R
import org.fossify.clock.extensions.config
import org.fossify.clock.helpers.REPOSITORY_NAME
import org.fossify.clock.helpers.ReadableSettings
import org.fossify.clock.ui.theme.applyResolvedWindowSurface
import org.fossify.clock.ui.theme.ensureApplicationNightMode
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.isCredentialStorageAvailable

open class SimpleActivity : BaseSimpleActivity() {
    init {
        useDynamicTheme = false
    }

    /** The ringing screen may be shown before the phone is unlocked for the first time after a restart. */
    override fun attachBaseContext(newBase: Context) =
        super.attachBaseContext(if (newBase.isCredentialStorageAvailable) newBase else ReadableSettings(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        ensureApplicationNightMode(config.themeMode)
        super.onCreate(savedInstanceState)
        applyResolvedWindowSurface()
    }

    override fun onResume() {
        super.onResume()
        applyResolvedWindowSurface()
    }

    override fun getAppIconIDs() = arrayListOf(
        R.mipmap.ic_launcher_red,
        R.mipmap.ic_launcher_pink,
        R.mipmap.ic_launcher_purple,
        R.mipmap.ic_launcher_deep_purple,
        R.mipmap.ic_launcher_indigo,
        R.mipmap.ic_launcher_blue,
        R.mipmap.ic_launcher_light_blue,
        R.mipmap.ic_launcher_cyan,
        R.mipmap.ic_launcher_teal,
        R.mipmap.ic_launcher,
        R.mipmap.ic_launcher_light_green,
        R.mipmap.ic_launcher_lime,
        R.mipmap.ic_launcher_yellow,
        R.mipmap.ic_launcher_amber,
        R.mipmap.ic_launcher_orange,
        R.mipmap.ic_launcher_deep_orange,
        R.mipmap.ic_launcher_brown,
        R.mipmap.ic_launcher_blue_grey,
        R.mipmap.ic_launcher_grey_black
    )

    override fun getAppLauncherName() = getString(R.string.app_name)

    override fun getRepositoryName() = REPOSITORY_NAME
}
