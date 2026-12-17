/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.form

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolForm
import io.element.android.libraries.agents.api.tools.ToolFormScope
import io.element.android.libraries.agents.api.tools.ToolWriteError
import kotlinx.collections.immutable.ImmutableList

/** A tool's form (W6 § 4.4). Never for call translation. */
@Immutable
data class ToolFormState(
    val kind: RoomToolKind,
    val agentName: String?,
    val isEdit: Boolean,
    /** Null while the edited tool isn't read yet. */
    val form: ToolForm?,
    /** What the kind's form asks for, by the SDK's kinds' table. */
    val needsLanguage: Boolean,
    val needsInstruction: Boolean,
    /** A message tool chooses whom it takes; a call tool takes every call. */
    val choosesScope: Boolean,
    /** The choices of «Who» while the form's scope is chosen. */
    val offeredScopes: ImmutableList<ToolFormScope>,
    /** The chosen «Who» takes people: the people row shows. */
    val showsMembers: Boolean,
    /** The catalog's name of the chosen language, for a code the phone has no name for. */
    val languageCatalogName: String?,
    /** The catalog is being read: a tap on the language waits. */
    val isLanguageLoading: Boolean,
    val memberNames: ImmutableList<String>,
    val isWriting: Boolean,
    val canSubmit: Boolean,
    val isAskingTurnOff: Boolean,
    val alert: FormAlert?,
    /** The edited tool couldn't be read and nothing is held: Retry. */
    val hasLoadFailed: Boolean,
    val eventSink: (ToolFormEvent) -> Unit,
)

@Immutable
sealed interface FormAlert {
    /** The server's refusal, or what it would refuse by a fresh read; the input stays. */
    data class Refused(val error: ToolWriteError) : FormAlert

    /** The languages couldn't be read; they are read again. */
    data object CatalogFailed : FormAlert
}

sealed interface ToolFormEvent {
    data class SetInstruction(val text: String) : ToolFormEvent
    data class SetScope(val scope: ToolFormScope) : ToolFormEvent
    data object OpenLanguage : ToolFormEvent
    data object OpenMembers : ToolFormEvent
    data object Submit : ToolFormEvent
    data object AskTurnOff : ToolFormEvent
    data object ConfirmTurnOff : ToolFormEvent
    data object CancelTurnOff : ToolFormEvent
    data object DismissAlert : ToolFormEvent
    data object Retry : ToolFormEvent
}

/** What a picker, or the AI consent sheet, brings back to the form. */
sealed interface FormEdit {
    data class Language(val code: String) : FormEdit
    data class Members(val userIds: List<String>) : FormEdit

    /** The AI consent sheet over the arm was answered: [isAllowed] once the grant is recorded (operator, 2026-12-03). */
    data class AiConsent(val isAllowed: Boolean) : FormEdit
}
