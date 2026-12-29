/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.spiralcall.impl.language.CallLanguages
import io.element.android.features.spiralcall.impl.ui.SpokenLanguagePageState
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.plus

/** A chat's «Call translation»: what it shows and saves is [CallTranslationEditor]'s, kept while the page is under another. */
@AssistedInject
class CallTranslationToolPresenter(
    @Assisted private val agentId: AgentId,
    @Assisted private val roomId: RoomId,
    /** Opens the AI consent page; its answer comes back to [aiConsentAnswered]. */
    @Assisted private val askAiConsent: () -> Unit,
    private val callTranslations: CallTranslationStore,
    private val languages: CallLanguages,
    private val agentsStore: AgentsStore,
    private val matrixClient: MatrixClient,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
    dispatchers: CoroutineDispatchers,
) : Presenter<CallTranslationToolState> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId, roomId: RoomId, askAiConsent: () -> Unit): CallTranslationToolPresenter
    }

    private val editor = CallTranslationEditor(
        agentId = agentId,
        read = { callTranslations.read(roomId, agentId) },
        store = { wanted, change, isAiAllowed -> callTranslations.store(roomId, wanted, change, isAiAllowed, canAsk = { !isPageGone }) },
        reason = callTranslations::reason,
        myLanguage = ::myLanguage,
        // The session's: a save goes on when the page is left
        scope = sessionCoroutineScope + dispatchers.main,
    )
    private var isLoadAsked = false
    private var isPageGone = false

    /** Kept until the page shows again: it isn't composed under the consent page. */
    private val answers = Channel<Boolean>(Channel.UNLIMITED)

    fun aiConsentAnswered(isAllowed: Boolean) {
        answers.trySend(isAllowed)
    }

    /** The page is gone for good. A save that is still out goes on, but has nowhere left to ask. */
    fun onPageGone() {
        isPageGone = true
    }

    /** The catalog kept on this phone says it at once, however old; without one it is read. */
    private suspend fun myLanguage(): String? =
        languages.atJoin().code ?: if (languages.load(matrixClient.sessionId)) languages.atJoin().code else null

    @Composable
    override fun present(): CallTranslationToolState {
        val edited by editor.state.collectAsState()
        // The name as the chat's tools held it, until this page read the chat
        val held by remember { agentsStore.read(AgentsResource.RoomTools(roomId)) }.collectAsState()
        var isLanguagePageShown by rememberSaveable { mutableStateOf(false) }
        var languageReads by remember { mutableIntStateOf(0) }
        var isLanguageReadFailed by remember { mutableStateOf(false) }

        // What the consent page was opened for: kept through a process death under it
        var asked by rememberSaveable(stateSaver = CallTranslationAskSaver) { mutableStateOf<CallTranslationAsk?>(null) }

        LaunchedEffect(Unit) {
            if (!isLoadAsked) {
                isLoadAsked = true
                editor.load()
            }
        }
        LaunchedEffect(edited.awaitsAiConsent) {
            val wanted = edited.awaitsAiConsent
            if (wanted != null && asked == null) {
                asked = wanted
                askAiConsent()
            }
        }
        LaunchedEffect(Unit) {
            for (isAllowed in answers) {
                val wanted = asked ?: continue
                asked = null
                editor.aiConsentAnswered(isAllowed, wanted)
            }
        }

        val tool = edited.tool
        val isRead = edited.reading == CallTranslationEditor.Reading.Done
        val offer by remember(isRead, tool.language) { if (isRead) languages.offer(tool.language) else flowOf(null) }.collectAsState(null)
        // The page asks for a read of its own when it opens with nothing to show, and at Retry
        LaunchedEffect(isLanguagePageShown, languageReads) {
            if (!isLanguagePageShown || offer != null) return@LaunchedEffect
            isLanguageReadFailed = false
            isLanguageReadFailed = !languages.load(matrixClient.sessionId)
        }

        fun handleEvent(event: CallTranslationToolEvent) {
            when (event) {
                is CallTranslationToolEvent.SetOn -> editor.setOn(event.isOn)
                is CallTranslationToolEvent.SetFallback -> editor.setFallback(event.isOn)
                CallTranslationToolEvent.OpenLanguages -> isLanguagePageShown = true
                CallTranslationToolEvent.CloseLanguages -> isLanguagePageShown = false
                CallTranslationToolEvent.RetryLanguages -> languageReads++
                is CallTranslationToolEvent.PickLanguage -> {
                    isLanguagePageShown = false
                    editor.setLanguage(event.code)
                }
                CallTranslationToolEvent.Retry -> editor.load()
            }
        }

        return CallTranslationToolState(
            agentName = edited.agentName ?: held.valueOrNull()?.agent(agentId)?.displayName,
            content = when (edited.reading) {
                CallTranslationEditor.Reading.Out -> CallTranslationToolContent.Loading
                CallTranslationEditor.Reading.Failed -> CallTranslationToolContent.Failed(isReadingAgain = edited.isReadingAgain)
                CallTranslationEditor.Reading.Done -> CallTranslationToolContent.Loaded(
                    isOn = tool.isEnabled,
                    language = tool.language,
                    languageCatalogName = offer?.languages?.find { it.code == tool.language }?.displayName,
                    isFallbackOn = tool.isEnabled && tool.translatesIfNobodyDoes,
                    blocked = edited.blocked,
                    canChangeLanguage = tool.isEnabled && tool.isEditable,
                    isSaving = edited.isSaving,
                    isNotSaved = edited.isNotSaved,
                )
            },
            languages = if (isLanguagePageShown && isRead) {
                SpokenLanguagePageState(offer, isFailed = offer == null && isLanguageReadFailed)
            } else {
                null
            },
            eventSink = ::handleEvent,
        )
    }
}

internal val CallTranslationAskSaver: Saver<CallTranslationAsk?, Any> = Saver(
    save = { ask ->
        val tool = ask?.wanted
        if (tool == null) {
            arrayListOf<Any?>()
        } else {
            arrayListOf(ask.change.name, tool.isEnabled, tool.language, tool.translatesIfNobodyDoes, tool.toolId, tool.agentId?.value, tool.isEditable)
        }
    },
    restore = { saved ->
        (saved as List<*>).takeIf { it.isNotEmpty() }?.let {
            CallTranslationAsk(
                change = CallTranslationChange.valueOf(it[0] as String),
                wanted = CallTranslationTool(
                    isEnabled = it[1] as Boolean,
                    language = it[2] as String,
                    translatesIfNobodyDoes = it[3] as Boolean,
                    toolId = it[4] as String?,
                    agentId = (it[5] as String?)?.let(AgentId::of),
                    isEditable = it[6] as Boolean,
                ),
            )
        }
    },
)
