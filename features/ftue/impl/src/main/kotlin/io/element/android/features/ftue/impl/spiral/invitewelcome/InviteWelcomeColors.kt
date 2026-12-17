/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.element.android.compound.theme.ElementTheme

/**
 * The welcome's pearl (iOS `SpiralOnboardingStyle.onboardingPearl`, `Assets.xcassets/colors/onboarding-pearl-{top,bottom,card,ring}`):
 * `#F4F8FE → #DCE8FB` with white cards, a night blue in dark. iOS has no high-contrast variant of it.
 */
@Immutable
internal data class InviteWelcomeColors(
    private val top: Color,
    private val bottom: Color,
    val card: Color,
    val ring: Color,
) {
    val background: Brush = Brush.verticalGradient(listOf(top, bottom))

    companion object {
        val light = InviteWelcomeColors(
            top = Color(0xFFF4F8FE), // raw: iOS's onboarding-pearl-top
            bottom = Color(0xFFDCE8FB), // raw: iOS's onboarding-pearl-bottom
            card = Color(0xFFFFFFFF), // raw: iOS's onboarding-pearl-card
            ring = Color(0xFFF1F6FE), // raw: iOS's onboarding-pearl-ring
        )
        val dark = InviteWelcomeColors(
            top = Color(0xFF0E131C), // raw: iOS's onboarding-pearl-top, dark
            bottom = Color(0xFF16233B), // raw: iOS's onboarding-pearl-bottom, dark
            card = Color(0xFF1D2A42), // raw: iOS's onboarding-pearl-card, dark
            ring = Color(0xFF111725), // raw: iOS's onboarding-pearl-ring, dark
        )
    }
}

@Composable
internal fun inviteWelcomeColors(): InviteWelcomeColors = if (ElementTheme.isLightTheme) InviteWelcomeColors.light else InviteWelcomeColors.dark
