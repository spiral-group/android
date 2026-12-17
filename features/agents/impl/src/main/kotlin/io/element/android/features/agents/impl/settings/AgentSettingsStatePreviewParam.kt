/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.settings

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.libraries.agents.api.model.VisitorPolicy
import io.element.android.libraries.agents.api.model.VoiceLanguage
import io.element.android.libraries.architecture.AsyncAction
import kotlinx.collections.immutable.toImmutableMap

internal class AgentSettingsStatePreviewParam : PreviewParameterProvider<AgentSettingsState> {
    override val values = sequenceOf(
        anAgentSettingsState(AgentSettingsSection.People),
        anAgentSettingsState(AgentSettingsSection.Character),
        anAgentSettingsState(AgentSettingsSection.Calls),
        // Loading: the form's shape, its values not read
        anAgentSettingsState(AgentSettingsSection.People, isRead = false),
        anAgentSettingsState(AgentSettingsSection.Character, isRead = false),
        anAgentSettingsState(AgentSettingsSection.Calls, isRead = false),
        // The limits on their way, then failed: the values stay, the texts closed
        anAgentSettingsState(AgentSettingsSection.Character, max = null),
        anAgentSettingsState(AgentSettingsSection.Character, max = null, areBoundsFailed = true),
        anAgentSettingsState(AgentSettingsSection.Character, isUnavailable = true),
        // Your own tone, too long; an emptied greeting
        anAgentSettingsState(
            AgentSettingsSection.Character,
            tone = "Warm, a little playful, never sarcastic, and always kind to the people who write to me while I am away",
            isToneCustom = true,
            toneIssue = PersonaIssue.TooLong,
            greeting = "",
            greetingIssue = PersonaIssue.Empty,
            canSave = false,
        ),
        anAgentSettingsState(AgentSettingsSection.Character, greeting = "Hi Olena! What can I do for you today?", canSave = true),
        anAgentSettingsState(AgentSettingsSection.Character, canSave = true, save = AsyncAction.ConfirmingCancellation),
        anAgentSettingsState(AgentSettingsSection.Character, save = AsyncAction.Loading),
        anAgentSettingsState(AgentSettingsSection.Character, save = AsyncAction.Failure(IllegalStateException("The agent's texts weren't saved"))),
        // A choice on its way
        anAgentSettingsState(AgentSettingsSection.People, isWriting = true),
    )
}

internal fun anAgentSettingsState(
    section: AgentSettingsSection,
    isRead: Boolean = true,
    max: Int? = 500,
    isUnavailable: Boolean = false,
    areBoundsFailed: Boolean = false,
    tone: String = "Calm",
    savedTone: String = tone,
    isToneCustom: Boolean = false,
    toneIssue: PersonaIssue? = null,
    greeting: String = "Hi Olena! What can I do for you?",
    greetingIssue: PersonaIssue? = null,
    isWriting: Boolean = false,
    canSave: Boolean = false,
    save: AsyncAction<Unit> = AsyncAction.Uninitialized,
    eventSink: (AgentSettingsEvent) -> Unit = {},
): AgentSettingsState {
    fun text(value: String, issue: PersonaIssue? = null, limit: Int? = max) = PersonaText(
        value = value.takeIf { isRead },
        count = value.trim().codePointCount(0, value.trim().length),
        max = limit,
        issue = issue,
        isEditable = isRead && limit != null,
    )
    val texts = when (section) {
        AgentSettingsSection.People -> mapOf(PersonaField.VisitorGreeting to text("Hello! I'm Olena's assistant. She isn't here right now."))
        AgentSettingsSection.Character -> mapOf(
            PersonaField.OwnerDisplayName to text("Olena", limit = max?.let { 64 }),
            PersonaField.Tone to text(tone, toneIssue, limit = max?.let { 120 }),
            PersonaField.Greeting to text(greeting, greetingIssue),
        )
        AgentSettingsSection.Calls -> emptyMap()
    }
    fun <T> slot(isOnPage: Boolean, value: T): SettingSlot<T> = when {
        !isOnPage -> SettingSlot.Hidden
        !isRead -> SettingSlot.Unread
        else -> SettingSlot.Shown(value, isEnabled = !isWriting)
    }
    return AgentSettingsState(
        section = section,
        isUnavailable = isUnavailable,
        policy = slot(section == AgentSettingsSection.People, VisitorPolicy.AskFirst),
        search = slot(section == AgentSettingsSection.People, true),
        language = slot(section == AgentSettingsSection.Calls, VoiceLanguage.Ukrainian),
        texts = texts.toImmutableMap(),
        isToneCustom = isToneCustom,
        savedTone = savedTone,
        isWriting = isWriting,
        areBoundsFailed = areBoundsFailed,
        canSave = canSave,
        save = save,
        snackbarMessage = null,
        eventSink = eventSink,
    )
}
