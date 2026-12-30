package org.fossify.clock.activities

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.fossify.clock.BuildConfig
import org.fossify.clock.R
import org.fossify.clock.ui.components.ClockTopBar
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.clock.ui.theme.connectedRowShape
import org.fossify.commons.activities.FAQActivity
import org.fossify.commons.activities.LicenseActivity
import org.fossify.commons.extensions.launchViewIntent
import org.fossify.commons.helpers.APP_FAQ
import org.fossify.commons.helpers.APP_ICON_IDS
import org.fossify.commons.helpers.APP_LAUNCHER_NAME
import org.fossify.commons.helpers.APP_LICENSES
import org.fossify.commons.helpers.LICENSE_AUTOFITTEXTVIEW
import org.fossify.commons.helpers.LICENSE_NUMBER_PICKER
import org.fossify.commons.helpers.LICENSE_RTL
import org.fossify.commons.models.FAQItem
import org.fossify.commons.R as CommonsR

class AboutActivity : SimpleActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val links = listOf(
            AboutLink(CommonsR.drawable.ic_code_vector, R.string.about_source) { launchViewIntent(FORK_URL) },
            AboutLink(CommonsR.drawable.ic_link_vector, R.string.about_releases) {
                launchViewIntent("$FORK_URL/releases")
            },
            AboutLink(R.drawable.ic_clock_vector, R.string.about_upstream) {
                launchViewIntent("https://github.com/FossifyOrg/Clock")
            },
            AboutLink(
                CommonsR.drawable.ic_question_mark_vector,
                CommonsR.string.frequently_asked_questions,
                ::openFaq,
            ),
            AboutLink(CommonsR.drawable.ic_article_outline_vector, R.string.about_license) {
                launchViewIntent("$FORK_URL/blob/HEAD/LICENSE")
            },
            AboutLink(
                CommonsR.drawable.ic_info_outline_vector,
                CommonsR.string.third_party_licences,
                ::openThirdPartyLicenses,
            ),
        )
        setContent {
            ClockTheme(window = window) {
                AboutScreen(
                    versionName = BuildConfig.VERSION_NAME,
                    packageName = packageName,
                    links = links,
                    onBack = ::finish,
                )
            }
        }
        setupEdgeToEdge()
    }

    private fun openFaq() {
        val faqItems = arrayListOf(
            FAQItem(
                title = R.string.faq_1_title,
                text = R.string.faq_1_text,
            ),
            FAQItem(
                title = org.fossify.commons.R.string.faq_1_title_commons,
                text = org.fossify.commons.R.string.faq_1_text_commons,
            ),
            FAQItem(
                title = org.fossify.commons.R.string.faq_4_title_commons,
                text = org.fossify.commons.R.string.faq_4_text_commons,
            ),
            FAQItem(
                title = org.fossify.commons.R.string.faq_9_title_commons,
                text = org.fossify.commons.R.string.faq_9_text_commons,
            ),
        )

        if (resources.getBoolean(org.fossify.commons.R.bool.is_google_play_build)) {
            faqItems.add(
                FAQItem(
                    title = org.fossify.commons.R.string.faq_2_title_commons,
                    text = org.fossify.commons.R.string.faq_2_text_commons,
                ),
            )
            faqItems.add(
                FAQItem(
                    title = org.fossify.commons.R.string.faq_6_title_commons,
                    text = org.fossify.commons.R.string.faq_6_text_commons,
                ),
            )
        }

        startActivity(Intent(this, FAQActivity::class.java).apply {
            putExtra(APP_ICON_IDS, getAppIconIDs())
            putExtra(APP_LAUNCHER_NAME, getAppLauncherName())
            putExtra(APP_FAQ, faqItems)
        })
    }

    private fun openThirdPartyLicenses() {
        startActivity(Intent(this, LicenseActivity::class.java).apply {
            putExtra(APP_ICON_IDS, getAppIconIDs())
            putExtra(APP_LAUNCHER_NAME, getAppLauncherName())
            putExtra(APP_LICENSES, LICENSE_NUMBER_PICKER or LICENSE_RTL or LICENSE_AUTOFITTEXTVIEW)
        })
    }

    private companion object {
        const val FORK_URL = "https://github.com/ch7amada/Clock-Expressive"
    }
}

private data class AboutLink(
    @DrawableRes val icon: Int,
    @StringRes val label: Int,
    val onClick: () -> Unit,
)

@Composable
private fun AboutScreen(
    versionName: String,
    packageName: String,
    links: List<AboutLink>,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Scaffold(
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
        topBar = { ClockTopBar(CommonsR.string.about, onBack) },
    ) { contentPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .consumeWindowInsets(contentPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val gutter = if (maxWidth >= 600.dp) 24.dp else 16.dp
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = gutter, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer,
                    ) {
                        Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_launcher_monochrome),
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                    )
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceContainerHigh,
                        contentColor = colors.onSurfaceVariant,
                    ) {
                        Text(
                            text = stringResource(CommonsR.string.version_placeholder, versionName),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    Text(
                        text = stringResource(R.string.about_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        text = packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    links.forEachIndexed { index, link ->
                        AboutLinkRow(
                            link = link,
                            first = index == 0,
                            last = index == links.lastIndex,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutLinkRow(link: AboutLink, first: Boolean, last: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = connectedRowShape(first = first, last = last, outerCorner = 20.dp, innerCorner = 4.dp),
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = link.onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(link.icon),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = colors.primary,
            )
            Text(
                text = stringResource(link.label),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            Icon(
                painter = painterResource(CommonsR.drawable.ic_chevron_right_vector),
                contentDescription = null,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { if (isRtl) scaleX = -1f },
                tint = colors.onSurfaceVariant,
            )
        }
    }
}
