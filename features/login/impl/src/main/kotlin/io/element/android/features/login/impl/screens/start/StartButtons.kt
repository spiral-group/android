/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.login.impl.R
import io.element.android.libraries.designsystem.spiral.SpiralStartColors
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTag
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** Always in this order, with and without an invitation (AD32). */
@Composable
internal fun StartButtons(
    canStart: Boolean,
    startingFlow: StartFlow?,
    onCreateAccountClick: () -> Unit,
    onSignInClick: () -> Unit,
    colors: SpiralStartColors,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StartButton(
            text = stringResource(R.string.screen_create_account_title),
            testTag = TestTags.spiralStartCreateAccount,
            enabled = canStart,
            showProgress = startingFlow == StartFlow.Register,
            background = colors.whiteButton,
            foreground = colors.ink,
            onClick = onCreateAccountClick,
        )
        StartButton(
            text = stringResource(SpiralStrings.screen_start_sign_in),
            testTag = TestTags.spiralStartSignIn,
            enabled = canStart,
            showProgress = startingFlow == StartFlow.SignIn,
            background = colors.frostedButton,
            foreground = colors.text,
            onClick = onSignInClick,
        )
    }
}

@Composable
private fun StartButton(
    text: String,
    testTag: TestTag,
    enabled: Boolean,
    showProgress: Boolean,
    background: Color,
    foreground: Color,
    onClick: () -> Unit,
) {
    val loading = stringResource(CommonStrings.common_loading)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (enabled || showProgress) 1f else 0.6f)
            .clip(CircleShape)
            .background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(testTag)
            .semantics { if (showProgress) stateDescription = loading }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 28.dp),
            text = text,
            style = ElementTheme.typography.fontBodyLgMedium,
            color = foreground,
            textAlign = TextAlign.Center,
        )
        if (showProgress) {
            // In a place of its own: the text doesn't move
            CircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(20.dp)
                    .clearAndSetSemantics {},
                color = foreground,
                strokeWidth = 2.dp,
            )
        }
    }
}
