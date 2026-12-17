/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.form

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolForm
import io.element.android.libraries.agents.api.tools.ToolFormScope
import io.element.android.libraries.agents.api.tools.ToolWriteError
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

class ToolFormStatePreviewParam : PreviewParameterProvider<ToolFormState> {
    override val values = RoomToolKind.entries.filter { it != RoomToolKind.LiveTranslate }.asSequence()
        .map { aToolFormState(aToolForm(it), canSubmit = it !in setOf(RoomToolKind.Translate, RoomToolKind.Rephrase, RoomToolKind.Custom)) } +
        sequenceOf(
            aToolFormState(aToolForm(RoomToolKind.Translate, language = "uk"), isEdit = true, canSubmit = true),
            aToolFormState(
                aToolForm(RoomToolKind.Rephrase, instruction = "Make it polite", scope = ToolFormScope.SpecificSenders, members = listOf("@a:s")),
                isEdit = true,
                canSubmit = true,
            ),
            aToolFormState(
                aToolForm(RoomToolKind.Simplify, scope = ToolFormScope.EveryoneExcept),
                isEdit = true,
                alert = FormAlert.Refused(ToolWriteError.CapReached)
            ),
            aToolFormState(aToolForm(RoomToolKind.Simplify), isEdit = true, isAskingTurnOff = true, canSubmit = true),
            aToolFormState(null, isEdit = true),
        )
}

internal fun aToolForm(
    kind: RoomToolKind,
    language: String = "",
    instruction: String = "",
    scope: ToolFormScope = ToolFormScope.Anyone,
    members: List<String> = emptyList(),
) = ToolForm(kind, language, instruction, scope, members)

/** A preview's state; what the SDK's rules say of a form is given, as previews can't load the SDK. */
internal fun aToolFormState(
    form: ToolForm?,
    isEdit: Boolean = false,
    alert: FormAlert? = null,
    isAskingTurnOff: Boolean = false,
    canSubmit: Boolean = false,
) = ToolFormState(
    kind = form?.kind ?: RoomToolKind.Simplify,
    agentName = "Nova",
    isEdit = isEdit,
    form = form,
    needsLanguage = form?.kind == RoomToolKind.Translate || form?.kind == RoomToolKind.LiveTranslate,
    needsInstruction = form?.kind == RoomToolKind.Rephrase || form?.kind == RoomToolKind.Custom,
    choosesScope = form?.kind !in setOf(RoomToolKind.LiveTranslate, RoomToolKind.CallSummary, RoomToolKind.CallRecording),
    offeredScopes = ToolFormScope.entries.filter { it != ToolFormScope.EveryoneExcept || form?.scope == ToolFormScope.EveryoneExcept }.toImmutableList(),
    showsMembers = form?.scope == ToolFormScope.SpecificSenders || form?.scope == ToolFormScope.EveryoneExcept,
    languageCatalogName = null,
    isLanguageLoading = false,
    memberNames = if (form?.members.isNullOrEmpty()) persistentListOf() else persistentListOf("Alice"),
    isWriting = false,
    canSubmit = canSubmit,
    isAskingTurnOff = isAskingTurnOff,
    alert = alert,
    hasLoadFailed = false,
    eventSink = {},
)
