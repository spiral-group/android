/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.Spark
import io.element.android.libraries.designsystem.spiral.SpiralFirstRunPage
import io.element.android.libraries.designsystem.spiral.SpiralFirstRunRow
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.utils.HideOverlays
import io.element.android.libraries.designsystem.utils.ObscuredTouchMessage
import io.element.android.libraries.designsystem.utils.ObscuredTouchNotice
import io.element.android.libraries.designsystem.utils.dropObscuredTouches
import io.element.android.libraries.designsystem.utils.rememberObscuredTouchNotice
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The question about third-party AI (iOS `AIConsentPromptScreen`): Spark with the shield, the disclosure with the privacy policy, who
 * receives what, and Allow as an explicit tap after it. Back does nothing: the person answers. Over a room tool's arm, a line on top names the
 * tool and Back is «Not now», except while Allow is saving: then Back is held, as on iOS (a sheet that can't be swiped away, its
 * buttons off while saving), and the save's outcome is the answer, so nobody cancels a grant that is recorded anyway.
 */
@Composable
fun AiConsentView(
    state: AiConsentState,
    modifier: Modifier = Modifier,
    obscuredTouches: ObscuredTouchNotice = rememberObscuredTouchNotice(),
) {
    // One tap decides here, in the first run and over a tool's arm: no other app draws over it (security baseline F13)
    HideOverlays()
    // In the first run the person answers; over a tool's arm Back is «Not now» while the buttons are, and held while Allow saves
    BackHandler { if (state.toolName != null && state.areButtonsEnabled) state.eventSink(AiConsentEvent.NotNow) }
    SpiralFirstRunPage(
        modifier = modifier,
        spark = Spark.Shield,
        sparkScale = 0.55f,
        overTitle = state.toolName?.let { toolName ->
            {
                // Which tool asks, above the question (iOS `AIConsentPromptScreen`)
                Text(
                    text = stringResource(SpiralStrings.screen_ai_consent_prompt_tool_context, stringResource(toolName)),
                    style = ElementTheme.typography.fontBodyMdMedium,
                    color = ElementTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag(TestTags.spiralAiConsentToolContext),
                )
            }
        },
        title = stringResource(SpiralStrings.screen_ai_consent_prompt_title),
        content = {
            Text(
                text = disclosure(),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
            // Every line is part of the consent
            Column(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SpiralFirstRunRow(icon = CompoundIcons.Chat(), title = stringResource(SpiralStrings.screen_ai_consent_prompt_openai))
                SpiralFirstRunRow(icon = CompoundIcons.Translate(), title = stringResource(SpiralStrings.screen_ai_consent_prompt_google))
                SpiralFirstRunRow(icon = CompoundIcons.Lock(), title = stringResource(SpiralStrings.screen_ai_consent_prompt_decline))
            }
        },
        buttons = {
            // Below Android 12, why Allow did nothing, right above it: its place is held, so Allow never moves under the finger as it comes,
            // whether the page fits or scrolls
            Column(modifier = Modifier.fillMaxWidth()) {
                ObscuredTouchMessage(notice = obscuredTouches)
                Button(
                    text = stringResource(SpiralStrings.screen_ai_consent_prompt_allow),
                    onClick = { state.eventSink(AiConsentEvent.Allow) },
                    enabled = state.areButtonsEnabled,
                    showProgress = state.submit.isLoading(),
                    size = ButtonSize.Large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .dropObscuredTouches(obscuredTouches)
                        .testTag(TestTags.spiralAiConsentAllow),
                )
            }
            TextButton(
                text = stringResource(CommonStrings.action_not_now),
                onClick = { state.eventSink(AiConsentEvent.NotNow) },
                enabled = state.areButtonsEnabled,
                size = ButtonSize.Large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.spiralAiConsentNotNow),
            )
        },
    )
    if (state.submit.isFailure()) {
        ErrorDialog(
            content = stringResource(SpiralStrings.screen_ai_consent_prompt_failed),
            onSubmit = { state.eventSink(AiConsentEvent.DismissError) },
        )
    }
}

@Composable
private fun disclosure() = buildAnnotatedString {
    append(stringResource(SpiralStrings.screen_ai_consent_prompt_content))
    append("\n\n")
    val link = LinkAnnotation.Url(
        url = SpiralEnvironment.PRIVACY_URL,
        styles = TextLinkStyles(style = SpanStyle(color = ElementTheme.colors.textActionAccent, fontWeight = FontWeight.Bold)),
    )
    withLink(link) {
        append(stringResource(SpiralStrings.screen_ai_consent_prompt_privacy_policy))
    }
}

@PreviewsDayNight
@Composable
internal fun AiConsentViewPreview(@PreviewParameter(AiConsentStatePreviewParam::class) state: AiConsentState) = ElementPreview {
    AiConsentView(state = state)
}

/** Below Android 12, after a touch through another app's window was dropped. */
@PreviewsDayNight
@Composable
internal fun AiConsentViewObscuredTouchPreview() = ElementPreview {
    AiConsentView(state = anAiConsentState(), obscuredTouches = rememberObscuredTouchNotice(isShown = true))
}

/** Below Android 12 before anything is dropped: the reason's place is held over Allow. */
@Preview(heightDp = 1000)
@Composable
internal fun AiConsentViewObscuredTouchHiddenPreview() = ElementPreview {
    AiConsentView(state = anAiConsentState(), obscuredTouches = rememberObscuredTouchNotice(previewBelowAndroid12 = true))
}

/** The same, tall enough to show Allow under the reason. */
@Preview(heightDp = 1000)
@Composable
internal fun AiConsentViewObscuredTouchTallPreview() = ElementPreview {
    AiConsentView(state = anAiConsentState(), obscuredTouches = rememberObscuredTouchNotice(isShown = true))
}
