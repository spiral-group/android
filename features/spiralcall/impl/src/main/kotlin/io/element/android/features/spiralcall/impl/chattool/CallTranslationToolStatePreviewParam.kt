/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight

class CallTranslationToolStatePreviewParam : PreviewParameterProvider<CallTranslationToolState> {
    override val values = sequenceOf(
        aCallTranslationToolState(OFF),
        aCallTranslationToolState(ON),
        // Listening only: nobody is asked to translate
        aCallTranslationToolState(ON.copy(language = "pt-BR", isFallbackOn = false)),
        aCallTranslationToolState(CallTranslationToolContent.Loading, agentName = null),
        aCallTranslationToolState(CallTranslationToolContent.Failed(isReadingAgain = false)),
        // Saving, then what a save comes back with
        aCallTranslationToolState(ON.copy(isSaving = true)),
        aCallTranslationToolState(OFF.copy(isNotSaved = true)),
        aCallTranslationToolState(ON.copy(isFallbackOn = false, blocked = CallTranslationBlock.CapReached)),
        aCallTranslationToolState(ON.copy(isFallbackOn = false, blocked = CallTranslationBlock.AiNotAllowed)),
        // For some speakers only: turned off here, not changed
        aCallTranslationToolState(ON.copy(canChangeLanguage = false)),
        // No assistant of mine in the chat, and names that don't fit
        aCallTranslationToolState(
            ON.copy(language = "qqx", languageCatalogName = LONG_LANGUAGE, isFallbackOn = false, blocked = CallTranslationBlock.NoAssistant),
            LONG_NAME,
        ),
        // Retry was tapped
        aCallTranslationToolState(CallTranslationToolContent.Failed(isReadingAgain = true)),
        aCallTranslationToolState(ON.copy(isFallbackOn = false, blocked = CallTranslationBlock.NotHere)),
        // The tool runs as it did, and didn't take the language
        aCallTranslationToolState(ON.copy(blocked = CallTranslationBlock.AiNotAllowed)),
    )
}

internal fun aCallTranslationToolState(content: CallTranslationToolContent, agentName: String? = "Nova") = CallTranslationToolState(
    agentName = agentName,
    content = content,
    languages = null,
    eventSink = {},
)

@PreviewsDayNight
@Composable
internal fun CallTranslationToolViewPreview(
    @PreviewParameter(CallTranslationToolStatePreviewParam::class) state: CallTranslationToolState,
) = ElementPreview {
    CallTranslationToolView(state = state, onBackClick = {})
}

private val OFF = CallTranslationToolContent.Loaded(
    isOn = false,
    language = "uk",
    languageCatalogName = "Ukrainian",
    isFallbackOn = false,
    blocked = null,
    canChangeLanguage = false,
    isSaving = false,
    isNotSaved = false,
)

private val ON = OFF.copy(isOn = true, isFallbackOn = true, canChangeLanguage = true)

private const val LONG_LANGUAGE = "A language with a very long name that needs two lines"
private const val LONG_NAME = "Oleksandra Konstantinopolska-Vereshchaka · assistant for the whole family"
