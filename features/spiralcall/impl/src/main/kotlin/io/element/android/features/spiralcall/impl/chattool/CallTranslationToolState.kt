/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import androidx.compose.runtime.Immutable
import io.element.android.features.spiralcall.impl.ui.SpokenLanguagePageState
import io.element.android.libraries.agents.api.tools.CallTranslationBlock

/** A chat's «Call translation» (W8 § 11.5, iOS `CallTranslationToolScreen`): every change is stored at once. */
@Immutable
data class CallTranslationToolState(
    /** Whose tool it is, under the title; null until known. */
    val agentName: String?,
    val content: CallTranslationToolContent,
    /** The language page of the calls, while it is open. */
    val languages: SpokenLanguagePageState?,
    val eventSink: (CallTranslationToolEvent) -> Unit,
)

@Immutable
sealed interface CallTranslationToolContent {
    /** The rows hold their place, and nothing can be changed yet. */
    data object Loading : CallTranslationToolContent

    /**
     * The chat, or this phone's language, couldn't be read: not «off», and nothing can be changed. Read again, the message stays, so that
     * without a network it doesn't come and go.
     */
    data class Failed(val isReadingAgain: Boolean) : CallTranslationToolContent

    data class Loaded(
        val isOn: Boolean,
        /** A voice catalog code: always one, never «as on the phone». */
        val language: String,
        /** The catalog's name of it, for a phone that has none. */
        val languageCatalogName: String?,
        /** My assistant translates when nobody does. */
        val isFallbackOn: Boolean,
        /** Why it doesn't, though it was asked to, or its tool didn't take the last change; it can be tapped again. */
        val blocked: CallTranslationBlock?,
        /** Not one set for some speakers only: that is only turned off here. */
        val canChangeLanguage: Boolean,
        val isSaving: Boolean,
        /** The last change failed, and was put back. */
        val isNotSaved: Boolean,
    ) : CallTranslationToolContent
}

sealed interface CallTranslationToolEvent {
    data class SetOn(val isOn: Boolean) : CallTranslationToolEvent
    data class SetFallback(val isOn: Boolean) : CallTranslationToolEvent
    data object OpenLanguages : CallTranslationToolEvent
    data object CloseLanguages : CallTranslationToolEvent
    data object RetryLanguages : CallTranslationToolEvent
    data class PickLanguage(val code: String) : CallTranslationToolEvent
    data object Retry : CallTranslationToolEvent
}
