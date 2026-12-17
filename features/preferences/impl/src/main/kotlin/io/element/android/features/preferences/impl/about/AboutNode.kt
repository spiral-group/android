/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.about

import android.app.Activity
import android.content.ActivityNotFoundException // AGENT-PLATFORM
import android.content.Intent // AGENT-PLATFORM
import android.widget.Toast // AGENT-PLATFORM
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.core.net.toUri // AGENT-PLATFORM
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.preferences.impl.spiral.about.LegalTarget // AGENT-PLATFORM
import io.element.android.features.preferences.impl.spiral.about.SpiralAboutView // AGENT-PLATFORM
import io.element.android.libraries.androidutils.browser.openUrlInChromeCustomTab
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.androidutils.R as AndroidUtilsR // AGENT-PLATFORM

@ContributesNode(SessionScope::class)
@AssistedInject
class AboutNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    // AGENT-PLATFORM: no presenter; Spiral's list is fixed (SpiralLegals)
) : Node(buildContext, plugins = plugins) {
    interface Callback : Plugin {
        fun navigateToOssLicenses()
    }

    private val callback: Callback = callback()

    // AGENT-PLATFORM: a page in a Custom Tab, a mail in the person's mail app
    private fun onLegalClick(activity: Activity, darkTheme: Boolean, target: LegalTarget) {
        when (target) {
            is LegalTarget.Page -> activity.openUrlInChromeCustomTab(null, darkTheme, target.url)
            is LegalTarget.Mail -> try {
                activity.startActivity(Intent(Intent.ACTION_SENDTO, "mailto:${target.address}".toUri()))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(activity, AndroidUtilsR.string.error_no_compatible_app_found, Toast.LENGTH_SHORT).show()
            }
        }
    }

    @Composable
    override fun View(modifier: Modifier) {
        val activity = requireNotNull(LocalActivity.current)
        val isDark = ElementTheme.isLightTheme.not()
        // AGENT-PLATFORM: Spiral's legal list and sources (W10 § 8.7), which replace ElementLegal's
        SpiralAboutView(
            onLegalClick = { target -> onLegalClick(activity, isDark, target) },
            onOpenSourceLicensesClick = callback::navigateToOssLicenses,
            onBackClick = ::navigateUp,
            modifier = modifier,
        )
    }
}
