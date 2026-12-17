/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.features.agents.impl.edit.AgentTextLength
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentPersona
import io.element.android.libraries.agents.api.model.EditSchema
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * An agent's settings page (W5 § 4.3). What the person typed keeps their text whatever the server says meanwhile, and only what still
 * differs from the server is sent; what they didn't touch follows the server, also after a failed write.
 */
@AssistedInject
class AgentSettingsPresenter(
    @Assisted private val agentId: AgentId,
    @Assisted private val section: AgentSettingsSection,
    private val store: AgentsStore,
    private val repository: AgentsRepository,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<AgentSettingsState> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId, section: AgentSettingsSection): AgentSettingsPresenter
    }

    @Composable
    override fun present(): AgentSettingsState {
        val coroutineScope = rememberCoroutineScope()
        val agentResource = remember { AgentsResource.Agent(agentId) }
        val schemaResource = remember { AgentsResource.EditSchema(agentId) }
        val agent by store.collectShown(agentResource)
        // The calls page has no text, so no limits to read
        val schema: AgentsRead<EditSchema>? = if (section == AgentSettingsSection.Calls) null else store.collectShown(schemaResource).value
        val spaces by remember { store.read(AgentsResource.Spaces) }.collectAsState()
        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()

        val detail = agent.valueOrNull()?.detail
        val kind = detail?.kind ?: spaces.valueOrNull()?.card(agentId)?.kind ?: AgentKind.PersonalAssistant
        val isAssistant = kind == AgentKind.PersonalAssistant
        val fields = if (isAssistant) section.personaFields() else emptyList()
        val persona = detail?.persona
        val bounds = schema?.valueOrNull()

        // `null`: untouched, so it follows the server
        val edited: Map<PersonaField, MutableState<String?>> = PersonaField.entries.associateWith {
            rememberSaveable(it.name) { mutableStateOf<String?>(null) }
        }
        var isToneCustom by rememberSaveable { mutableStateOf(false) }
        // The choice shown while its write is out; then the server's value, which the store holds from the write's answer
        var pendingChoice by remember { mutableStateOf<AgentEdit?>(null) }
        var isApplyingChoice by remember { mutableStateOf(false) }
        val save: MutableState<AsyncAction<Unit>> = remember { mutableStateOf(AsyncAction.Uninitialized) }
        var isLeaving by remember { mutableStateOf(false) }

        val isTextEditable = persona != null && bounds != null
        fun isChanged(field: PersonaField): Boolean {
            val text = edited.getValue(field).value ?: return false
            val server = persona?.let { field.valueIn(it) } ?: return false
            return text.trim() != server.trim()
        }
        val texts = fields.associateWith { field ->
            val server = persona?.let { field.valueIn(it) } ?: ""
            val value = when {
                field == PersonaField.Tone && pendingChoice?.tone != null -> pendingChoice?.tone
                detail == null -> null
                else -> edited.getValue(field).value ?: server
            }
            val count = AgentTextLength.count(value.orEmpty())
            val fieldBounds = bounds?.let { field.boundsIn(it) }
            PersonaText(
                value = value,
                count = count,
                max = fieldBounds?.max,
                issue = fieldBounds?.takeIf { isChanged(field) }?.let { issueOf(count, it) },
                isEditable = isTextEditable,
            )
        }
        val textEdit = AgentEdit(
            ownerDisplayName = changedText(PersonaField.OwnerDisplayName, fields, edited, ::isChanged),
            tone = changedText(PersonaField.Tone, fields, edited, ::isChanged),
            greeting = changedText(PersonaField.Greeting, fields, edited, ::isChanged),
            visitorGreeting = changedText(PersonaField.VisitorGreeting, fields, edited, ::isChanged),
        )
        val isWriting = save.value.isLoading() || isApplyingChoice
        val canSave = fields.isNotEmpty() &&
            !isWriting &&
            isTextEditable &&
            textEdit != AgentEdit() &&
            texts.values.all { it.issue == null }

        // A choice is written at once, one at a time. It ends even when the page is left meanwhile, so that what is held is what
        // the server answered; a failure says so wherever the person is.
        fun applyChoice(edit: AgentEdit) = coroutineScope.launch {
            pendingChoice = edit
            isApplyingChoice = true
            withContext(NonCancellable) {
                val result = repository.editAgent(agentId, edit)
                pendingChoice = null
                if (result is AgentsResult.Failure) {
                    Timber.w("Couldn't apply an agent's setting: %s", result.error::class.simpleName)
                    snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_agent_edit_failure))
                    // Back to what the server holds
                    store.reread(agentResource)
                }
            }
            isApplyingChoice = false
        }

        fun saveTexts() = coroutineScope.launch {
            if (!canSave) return@launch
            val sent = fields.filter(::isChanged)
            save.value = AsyncAction.Loading
            when (val result = repository.editAgent(agentId, textEdit)) {
                is AgentsResult.Success -> {
                    // The store holds the answer: the saved texts follow the server again
                    sent.forEach { edited.getValue(it).value = null }
                    snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_agent_settings_saved))
                    save.value = if (isLeaving) AsyncAction.Success(Unit) else AsyncAction.Uninitialized
                }
                is AgentsResult.Failure -> {
                    Timber.w("Couldn't save an agent's texts: %s", result.error::class.simpleName)
                    isLeaving = false
                    save.value = AsyncAction.Failure(IllegalStateException("The agent's texts weren't saved"))
                    // Part of it may have landed: what the person typed stays, the rest follows the server
                    store.reread(agentResource)
                }
            }
        }

        fun handleEvent(event: AgentSettingsEvent) {
            when (event) {
                is AgentSettingsEvent.SetPolicy -> {
                    val current = detail?.visitorPolicy
                    if (!isWriting && current != null && current != event.policy) applyChoice(AgentEdit(visitorPolicy = event.policy))
                }
                is AgentSettingsEvent.SetSearch -> {
                    val current = detail?.isShownInSearch
                    if (!isWriting && current != null && current != event.isOn) applyChoice(AgentEdit(isShownInSearch = event.isOn))
                }
                is AgentSettingsEvent.SetLanguage -> {
                    val current = detail?.voiceLanguage
                    if (!isWriting && current != null && current != event.language) applyChoice(AgentEdit(voiceLanguage = event.language))
                }
                is AgentSettingsEvent.SelectTone -> when {
                    !isTextEditable -> Unit
                    event.words == null -> isToneCustom = true
                    isWriting -> Unit
                    else -> {
                        // A preset is a choice: it applies at once, with only the tone
                        isToneCustom = false
                        edited.getValue(PersonaField.Tone).value = null
                        if (!event.words.trim().equals(persona?.tone?.trim(), ignoreCase = true)) applyChoice(AgentEdit(tone = event.words))
                    }
                }
                is AgentSettingsEvent.TextChanged -> if (isTextEditable && event.field in fields) edited.getValue(event.field).value = event.text
                AgentSettingsEvent.Save -> {
                    if (save.value is AsyncAction.Confirming) isLeaving = true
                    saveTexts()
                }
                AgentSettingsEvent.Back -> save.value = when {
                    save.value.isLoading() -> save.value
                    save.value is AsyncAction.Confirming || !canSave -> AsyncAction.Success(Unit)
                    else -> AsyncAction.ConfirmingCancellation
                }
                AgentSettingsEvent.Retry -> coroutineScope.launch {
                    if (agent is AgentsRead.Failed) launch { store.reread(agentResource) }
                    if (schema is AgentsRead.Failed) launch { store.reread(schemaResource) }
                }
                AgentSettingsEvent.ClearError -> save.value = AsyncAction.Uninitialized
            }
        }

        val isRead = detail != null
        val isPeople = section == AgentSettingsSection.People
        val isCalls = section == AgentSettingsSection.Calls
        return AgentSettingsState(
            section = section,
            isUnavailable = agent is AgentsRead.Failed,
            policy = slot(isPeople && isAssistant, isRead, pendingChoice?.visitorPolicy ?: detail?.visitorPolicy, isEnabled = !isWriting),
            search = slot(isPeople, isRead, pendingChoice?.isShownInSearch ?: detail?.isShownInSearch, isEnabled = !isWriting),
            language = slot(isCalls && isAssistant, isRead, pendingChoice?.voiceLanguage ?: detail?.voiceLanguage, isEnabled = !isWriting),
            texts = texts.toImmutableMap(),
            isToneCustom = isToneCustom,
            savedTone = pendingChoice?.tone ?: persona?.tone,
            isWriting = isWriting,
            areBoundsFailed = schema is AgentsRead.Failed,
            canSave = canSave,
            save = save.value,
            snackbarMessage = snackbarMessage,
            eventSink = ::handleEvent,
        )
    }
}

/** The person's own texts on a page, in screen order; only the personal assistant has them. */
internal fun AgentSettingsSection.personaFields(): List<PersonaField> = when (this) {
    AgentSettingsSection.People -> listOf(PersonaField.VisitorGreeting)
    AgentSettingsSection.Character -> listOf(PersonaField.OwnerDisplayName, PersonaField.Tone, PersonaField.Greeting)
    AgentSettingsSection.Calls -> emptyList()
}

private fun PersonaField.valueIn(persona: AgentPersona): String = when (this) {
    PersonaField.OwnerDisplayName -> persona.ownerDisplayName
    PersonaField.Tone -> persona.tone
    PersonaField.Greeting -> persona.greeting
    PersonaField.VisitorGreeting -> persona.visitorGreeting
}

private fun PersonaField.boundsIn(schema: EditSchema): TextBounds = when (this) {
    PersonaField.OwnerDisplayName -> schema.ownerDisplayName
    PersonaField.Tone -> schema.tone
    PersonaField.Greeting -> schema.greeting
    PersonaField.VisitorGreeting -> schema.visitorGreeting
}

/** As the server's check: not empty after trimming, at most the limit. */
private fun issueOf(count: Int, bounds: TextBounds): PersonaIssue? = when {
    count < maxOf(bounds.min, 1) -> PersonaIssue.Empty
    count > bounds.max -> PersonaIssue.TooLong
    else -> null
}

/** A changed text of this page, trimmed as the server stores it; `null` leaves it as it is. */
private fun changedText(
    field: PersonaField,
    fields: List<PersonaField>,
    edited: Map<PersonaField, MutableState<String?>>,
    isChanged: (PersonaField) -> Boolean,
): String? = edited.getValue(field).value?.trim()?.takeIf { field in fields && isChanged(field) }

private fun <T> slot(isOnPage: Boolean, isRead: Boolean, value: T?, isEnabled: Boolean): SettingSlot<T> = when {
    !isOnPage -> SettingSlot.Hidden
    !isRead -> SettingSlot.Unread
    // A value this build doesn't know: its row isn't shown
    value == null -> SettingSlot.Hidden
    else -> SettingSlot.Shown(value, isEnabled)
}
