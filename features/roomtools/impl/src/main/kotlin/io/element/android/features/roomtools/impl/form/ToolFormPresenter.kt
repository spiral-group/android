/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.form

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.features.roomtools.api.RoomToolsWriter
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.features.roomtools.impl.common.RoomPeople
import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.features.roomtools.impl.common.agentName
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolForm
import io.element.android.libraries.agents.api.tools.ToolFormScope
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.room.RoomMembersState
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** Where the form leads. */
interface ToolFormNavigator {
    fun openLanguage(agentId: AgentId, kind: RoomToolKind, selected: String?)
    fun openMembers(agentId: AgentId, selected: List<String>)

    /**
     * The kind needs the person's AI consent, which is off: the AI consent sheet goes over the form, and its answer comes back as
     * [FormEdit.AiConsent] (operator, 2026-12-03: «Питати перед увімкненням»).
     */
    fun askAiConsent(kind: RoomToolKind)

    /** Armed, saved or turned off, or the tool is gone: back to the chat's tools, which read again. */
    fun done()
}

@AssistedInject
class ToolFormPresenter(
    @Assisted private val room: ToolsRoom,
    @Assisted private val agentId: AgentId,
    @Assisted private val kind: RoomToolKind,
    @Assisted private val toolId: String?,
    @Assisted private val navigator: ToolFormNavigator,
    @Assisted private val edits: Flow<FormEdit>,
    private val store: AgentsStore,
    private val writer: RoomToolsWriter,
    private val aiConsent: AiConsentService,
    private val rules: RoomToolsRules,
) : Presenter<ToolFormState> {
    @AssistedFactory
    fun interface Factory {
        fun create(
            room: ToolsRoom,
            agentId: AgentId,
            kind: RoomToolKind,
            toolId: String?,
            navigator: ToolFormNavigator,
            edits: Flow<FormEdit>,
        ): ToolFormPresenter
    }

    @Composable
    override fun present(): ToolFormState {
        val coroutineScope = rememberCoroutineScope()
        val toolsResource = remember { AgentsResource.RoomTools(room.roomId) }
        val catalogResource = remember { AgentsResource.ToolsCatalog(agentId, room.roomId) }
        val tools by store.collectShown(toolsResource)
        // A translation chooses from the catalog; every kind learns from it whether its arm asks for AI consent first
        val catalog by store.collectShown(catalogResource)
        val members by room.knownMembers.collectAsState(room.currentKnownMembers)
        // Kept through a rotation and a process death, as iOS doesn't
        var form by rememberSaveable(stateSaver = ToolFormSaver) { mutableStateOf(if (toolId == null) rules.formNew(kind) else null) }
        var isWriting by remember { mutableStateOf(false) }
        var isAskingTurnOff by remember { mutableStateOf(false) }
        // Once shown, the form stays while the members are read again: its names follow them
        var wasShown by rememberSaveable { mutableStateOf(false) }
        var alert by remember { mutableStateOf<FormAlert?>(null) }

        LaunchedEffect(tools) {
            if (form != null || toolId == null) return@LaunchedEffect
            val read = (tools as? AgentsRead.Loaded)?.value ?: return@LaunchedEffect
            val tool = read.agent(agentId)?.tools?.firstOrNull { it.id == toolId }
            val seeded = tool?.params?.let { params -> tool.trigger?.let { rules.formForEdit(params, it) } }
            // Turned off meanwhile, or one this build can't edit: nothing to show
            if (seeded == null) navigator.done() else form = seeded
        }
        /**
         * Arms [current]: the server is the one judge of the cap and of a duplicate (rule A6: no check of the app's first). A kind that needs
         * AI consent while it is known to be off asks first, and the server's 409 for it asks too, when what the app knew was stale or
         * unknown. Once the person allowed AI ([afterConsent]) it is armed once more and never asks again: a second refusal is shown as it is.
         */
        fun submit(current: ToolForm, afterConsent: Boolean = false) {
            isWriting = true
            coroutineScope.launch {
                val params = rules.formParams(current)
                val trigger = rules.formTrigger(current)
                // Held off for a kind that needs it: read again first, as it may have been allowed on another device. A consent that
                // couldn't be read is not one that is off: the arm goes, and its answer decides
                val asksFirst = !afterConsent &&
                    aiConsent.value.value?.granted == false && catalog.valueOrNull()?.aiConsentKinds?.contains(kind) == true &&
                    (aiConsent.refresh() as? AiConsentRead.Known)?.consent?.granted == false
                val result = if (asksFirst) null else writer.arm(agentId, room.roomId, params, trigger, replacesToolId = toolId)
                if (result == null || !afterConsent && (result as? ToolWriteResult.Refused)?.error == ToolWriteError.AiConsentRequired) {
                    // The form waits under the sheet, still writing, until its answer comes back
                    navigator.askAiConsent(kind)
                    return@launch
                }
                isWriting = false
                when (result) {
                    ToolWriteResult.Done -> navigator.done()
                    is ToolWriteResult.Refused -> alert = FormAlert.Refused(result.error)
                }
            }
        }

        LaunchedEffect(Unit) {
            edits.collect { edit ->
                when (edit) {
                    is FormEdit.Language -> form = form?.copy(language = edit.code)
                    is FormEdit.Members -> form = form?.copy(members = edit.userIds)
                    // Allowed: armed once more, from the form as it is (also after a process death took what waited); «Not now»: nothing
                    // is armed and nothing is said
                    is FormEdit.AiConsent -> when (val current = form?.takeIf { edit.isAllowed && rules.formCanSubmit(it, isSubmitting = false) }) {
                        null -> isWriting = false
                        else -> submit(current, afterConsent = true)
                    }
                }
            }
        }

        fun onEvent(event: ToolFormEvent) {
            when (event) {
                is ToolFormEvent.SetInstruction -> form = form?.copy(instruction = event.text)
                is ToolFormEvent.SetScope -> form = form?.copy(scope = event.scope)
                ToolFormEvent.OpenLanguage -> when (catalog) {
                    AgentsRead.Loading -> Unit
                    is AgentsRead.Failed -> {
                        alert = FormAlert.CatalogFailed
                        coroutineScope.launch { store.reread(catalogResource) }
                    }
                    is AgentsRead.Loaded -> navigator.openLanguage(agentId, kind, form?.language?.takeIf { it.isNotBlank() })
                }
                ToolFormEvent.OpenMembers -> navigator.openMembers(agentId, form?.members.orEmpty())
                ToolFormEvent.Submit -> form?.takeIf { rules.formCanSubmit(it, isWriting) }?.let { submit(it) }
                ToolFormEvent.AskTurnOff -> if (toolId != null && !isWriting) isAskingTurnOff = true
                ToolFormEvent.CancelTurnOff -> isAskingTurnOff = false
                ToolFormEvent.ConfirmTurnOff -> {
                    isAskingTurnOff = false
                    val id = toolId ?: return
                    isWriting = true
                    coroutineScope.launch {
                        val result = writer.turnOff(agentId, room.roomId, id)
                        isWriting = false
                        when (result) {
                            ToolWriteResult.Done -> navigator.done()
                            is ToolWriteResult.Refused -> alert = FormAlert.Refused(result.error)
                        }
                    }
                }
                ToolFormEvent.Retry -> coroutineScope.launch { store.reread(toolsResource) }
                ToolFormEvent.DismissAlert -> {
                    val wasGone = (alert as? FormAlert.Refused)?.error?.closesForm == true
                    alert = null
                    if (wasGone) navigator.done()
                }
            }
        }

        val people = RoomPeople.of(members ?: RoomMembersState.Unknown)
        // A form that names people shows once they can be named (the agent's page looks its room up as the form opens): never an id for
        // a moment before the name. Until then it is the loading form
        val current = form?.takeUnless {
            !wasShown && it.members.isNotEmpty() && rules.formScopeNeedsMembers(it.scope) && !people.namesAll(members, it.members)
        }
        LaunchedEffect(current != null) {
            if (current != null) wasShown = true
        }
        return ToolFormState(
            kind = kind,
            agentName = store.agentName(agentId, tools),
            isEdit = toolId != null,
            form = current,
            needsLanguage = rules.kindNeedsLanguage(kind),
            needsInstruction = rules.kindNeedsInstruction(kind),
            choosesScope = rules.kindMoment(kind) == ToolMoment.Messages,
            offeredScopes = rules.formOfferedScopes(current?.scope ?: ToolFormScope.Anyone).toImmutableList(),
            showsMembers = current?.let { rules.formScopeNeedsMembers(it.scope) } == true,
            languageCatalogName = catalog.valueOrNull()?.languages(kind)?.firstOrNull { it.code == current?.language }?.displayName,
            isLanguageLoading = rules.kindNeedsLanguage(kind) && catalog is AgentsRead.Loading,
            memberNames = current?.members.orEmpty().map { people.name(it) }.toImmutableList(),
            isWriting = isWriting,
            canSubmit = current?.let { rules.formCanSubmit(it, isWriting) } == true,
            isAskingTurnOff = isAskingTurnOff,
            alert = alert,
            hasLoadFailed = form == null && tools is AgentsRead.Failed,
            eventSink = ::onEvent,
        )
    }
}

/** The form as text, for the saved state. */
internal val ToolFormSaver: Saver<ToolForm?, Any> = Saver(
    save = { form -> form?.let { arrayListOf(it.kind.name, it.language, it.instruction, it.scope.name, ArrayList(it.members)) } ?: arrayListOf<Any>() },
    restore = { saved ->
        val values = saved as List<*>
        val kind = (values.getOrNull(0) as? String)?.let { name -> RoomToolKind.entries.firstOrNull { it.name == name } }
        kind?.let {
            ToolForm(
                kind = it,
                language = values[1] as String,
                instruction = values[2] as String,
                scope = ToolFormScope.valueOf(values[3] as String),
                members = (values[4] as List<*>).filterIsInstance<String>(),
            )
        }
    },
)
