/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.settings

import androidx.compose.runtime.Immutable
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.libraries.agents.api.model.VisitorPolicy
import io.element.android.libraries.agents.api.model.VoiceLanguage
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import kotlinx.collections.immutable.ImmutableMap

/**
 * One of an agent's three settings pages (W5 § 4.3). Choices write at once; texts save together with Save. The form has its shape
 * before any read, from the section and what is known of the agent: a value not read yet only fills its slot.
 */
@Immutable
data class AgentSettingsState(
    val section: AgentSettingsSection,
    /** The agent was never read and its read failed: the form is replaced by the failure and Retry. */
    val isUnavailable: Boolean,
    val policy: SettingSlot<VisitorPolicy>,
    val search: SettingSlot<Boolean>,
    val language: SettingSlot<VoiceLanguage>,
    /** The section's texts; the tone is among them, shown as a field only while [isToneCustom] or not a preset. */
    val texts: ImmutableMap<PersonaField, PersonaText>,
    /** «Your own» was picked: the tone is typed, even when it reads as a preset. */
    val isToneCustom: Boolean,
    /**
     * The tone as the server holds it, or the preset on its way: what is matched against the presets. Never the text being typed,
     * which would turn into a preset, and close its own field, the moment it reads as one.
     */
    val savedTone: String?,
    /** A choice or the texts are on their way: one write at a time. */
    val isWriting: Boolean,
    /** Only the texts' limits failed: the values stay, the texts stay closed, Retry under the form. */
    val areBoundsFailed: Boolean,
    val canSave: Boolean,
    /** Success: the page closes. */
    val save: AsyncAction<Unit>,
    val snackbarMessage: SnackbarMessage?,
    val eventSink: (AgentSettingsEvent) -> Unit,
) {
    /** Only a page with texts has Save, and Cancel in Back's place while there is something to save. */
    val hasText: Boolean get() = texts.isNotEmpty()
}

/** A value of the agent as a row shows it. */
@Immutable
sealed interface SettingSlot<out T> {
    /** Not on this page, or a value this build doesn't know. */
    data object Hidden : SettingSlot<Nothing>

    /** Not read yet: a placeholder in its place, and no tap. */
    data object Unread : SettingSlot<Nothing>

    data class Shown<T>(val value: T, val isEnabled: Boolean) : SettingSlot<T>
}

/** The persona's texts, in the order the pages show them. */
enum class PersonaField {
    OwnerDisplayName,
    Tone,
    Greeting,
    VisitorGreeting,
}

/** One text of the persona as its field and its footer show it. */
@Immutable
data class PersonaText(
    /** `null` until the agent is read: a placeholder of the field's size. */
    val value: String?,
    /** Code points after trimming. */
    val count: Int,
    /** `null` until the limits are read: the counter is a placeholder, never a made-up number. */
    val max: Int?,
    /** Why a changed text can't be saved; an unchanged one never has one. */
    val issue: PersonaIssue?,
    /** Closed until both the agent and the limits are known, so the persona is never saved from blanks. */
    val isEditable: Boolean,
)

enum class PersonaIssue {
    Empty,
    TooLong,
}

sealed interface AgentSettingsEvent {
    data class SetPolicy(val policy: VisitorPolicy) : AgentSettingsEvent

    data class SetSearch(val isOn: Boolean) : AgentSettingsEvent

    data class SetLanguage(val language: VoiceLanguage) : AgentSettingsEvent

    /** A preset's words in the app's language, which are what is sent; `null` for «Your own», which only opens the field. */
    data class SelectTone(val words: String?) : AgentSettingsEvent

    data class TextChanged(val field: PersonaField, val text: String) : AgentSettingsEvent

    data object Save : AgentSettingsEvent

    /** Back, or Cancel while there is something to save. */
    data object Back : AgentSettingsEvent

    data object Retry : AgentSettingsEvent

    data object ClearError : AgentSettingsEvent
}
