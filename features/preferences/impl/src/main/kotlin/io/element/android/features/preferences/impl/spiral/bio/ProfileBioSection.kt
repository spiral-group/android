/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileState
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileView
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TextFieldValidity
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.profile.FeedBio
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/**
 * One's own bio under the name in the profile editor: one plain line, counted as the backend counts it (iOS's `bioSection`). Its place is
 * there from the first frame, as large as the loaded field; only a server that doesn't allow the field takes it away.
 */
@Composable
internal fun ProfileBioSection(state: ProfileBioState, modifier: Modifier = Modifier) {
    if (state.field == ProfileBioField.Unavailable) return
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 24.dp)) {
        when (state.field) {
            ProfileBioField.Unavailable -> Unit
            ProfileBioField.Loading -> {
                BioLabel()
                BioFieldPlaceholder()
            }
            ProfileBioField.LoadFailed -> {
                BioLabel()
                BioLoadFailed(onRetry = { state.eventSink(ProfileBioEvent.Retry) })
            }
            is ProfileBioField.Loaded -> TextField(
                state = state.text,
                label = stringResource(SpiralStrings.screen_edit_profile_bio),
                placeholder = stringResource(SpiralStrings.screen_edit_profile_bio_placeholder),
                validity = if (state.isTooLongToSave) TextFieldValidity.Invalid else TextFieldValidity.None,
                inputTransformation = ProfileBioInputTransformation,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                lineLimits = TextFieldLineLimits.SingleLine,
            )
        }
        if (state.field != ProfileBioField.LoadFailed) BioFooter(state)
    }
}

/** As the field's own label, for what stands in the field's place. */
@Composable
private fun BioLabel() {
    Text(
        modifier = Modifier.padding(bottom = 8.dp),
        text = stringResource(SpiralStrings.screen_edit_profile_bio),
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textPrimary,
    )
}

/** The field's empty frame, seen after a short wait, so that a quick answer doesn't flash it. */
@Composable
private fun BioFieldPlaceholder() {
    val isPreview = LocalInspectionMode.current
    var isShown by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(250.milliseconds)
        isShown = true
    }
    val loading = stringResource(CommonStrings.common_loading)
    Box(
        modifier = Modifier
            .alpha(if (isShown) 1f else 0f)
            .clearAndSetSemantics { contentDescription = loading },
    ) {
        TextField(state = rememberTextFieldState(), enabled = false, lineLimits = TextFieldLineLimits.SingleLine)
    }
}

@Composable
private fun BioLoadFailed(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onRetry),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = CompoundIcons.ErrorSolid(), contentDescription = null, tint = ElementTheme.colors.iconCriticalPrimary)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(CommonStrings.action_try_again),
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textCriticalPrimary,
            )
            Text(
                text = stringResource(SpiralStrings.screen_edit_profile_bio_load_failed),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun BioFooter(state: ProfileBioState) {
    val color = if (state.isTooLongToSave) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary
    val style = ElementTheme.typography.fontBodySmRegular
    val count = stringResource(SpiralStrings.a11y_edit_profile_bio_count, state.length, FeedBio.MAX_LENGTH)
    Row(modifier = Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            modifier = Modifier.weight(1f),
            text = if (state.isTooLongToSave) {
                stringResource(SpiralStrings.screen_edit_profile_bio_too_long, FeedBio.MAX_LENGTH)
            } else {
                stringResource(SpiralStrings.screen_edit_profile_bio_footer)
            },
            style = style,
            color = color,
        )
        Box(contentAlignment = Alignment.TopEnd) {
            val countStyle = style.copy(fontFeatureSettings = "tnum")
            // The place of the longest count, so that the words beside it never wrap anew
            Text(
                modifier = Modifier.alpha(0f).clearAndSetSemantics {},
                text = stringResource(SpiralStrings.screen_edit_profile_bio_count, FeedBio.MAX_LENGTH, FeedBio.MAX_LENGTH),
                style = countStyle,
            )
            // What isn't read yet has no count
            if (state.field != ProfileBioField.Loading) {
                Text(
                    modifier = Modifier.clearAndSetSemantics { contentDescription = count },
                    text = stringResource(SpiralStrings.screen_edit_profile_bio_count, state.length, FeedBio.MAX_LENGTH),
                    style = countStyle,
                    color = color,
                )
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralEditProfileBioPreview(@PreviewParameter(SpiralEditUserProfileStatePreviewParam::class) state: EditUserProfileState) = ElementPreview {
    EditUserProfileView(state = state, onEditProfileSuccess = {})
}
