/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.element.android.features.spiralcall.impl.agentcenter.AssistantsRequest
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantControls
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.features.spiralcall.impl.ui.CallNames
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.spiralpush.api.SpiralTarget
import kotlinx.coroutines.delay
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Instant

/** What the call is, for its assistants. */
internal class AssistantsCall(
    /** Null before the Agent Center is asked, once the call is over, and in a call that shows no assistants. */
    val assistants: CallAssistantsState?,
    val translation: SpiralCallTranslationState?,
    /** [assistants] are still to come. */
    val isAwaited: Boolean,
    /** It ended with an assistant in it. */
    val keepsPillPlace: Boolean,
    /** Nobody answered yet. */
    val isRinging: Boolean,
    val controls: CallAssistantControls?,
    /** Hears the call in a language, at once. */
    val listenTo: (String) -> Unit,
    /** Opens the language page over the sheet. */
    val showLanguages: () -> Unit,
    /** It is with my assistant alone: its page. */
    val isAssistantPage: Boolean = false,
    /** Opens the page of the other's languages over the sheet. */
    val showNeighbourLanguages: () -> Unit = {},
)

/** The assistants' part of the screen, and its events. */
internal class AssistantsUi(
    val state: AssistantsUiState,
    /** Takes a language of the language page when it was opened to move a translation of mine that runs: the sheet applies it, not the pick. */
    val takeLanguage: (String) -> Boolean,
    val eventSink: (AssistantsEvent) -> Unit,
)

/** The assistants' part of the call's screen, as the call's presenter knows it. */
abstract class AssistantsSection {
    @Composable
    internal abstract fun present(callId: String?, call: AssistantsCall, names: CallNames): AssistantsUi
}

/**
 * The pill and the sheet of a call's assistants (W8 § 8 and 10). It keeps what belongs to the sheet alone: which page it is on, what it
 * asks, the language picked while a translation runs. Everything else is the call's, and stays when the screen goes.
 */
class AssistantsPresenter(
    private val rules: SpiralCallAgents,
    private val clock: CallClock,
    /** Puts an assistant's id on the clipboard. */
    private val copy: (String) -> Unit,
    /** Leaves the call's screen, the call minimised, for a page of the app; tells when it does: a locked phone may not let it. */
    private val openInApp: (SpiralTarget, onLeaving: () -> Unit) -> Unit,
    private val now: () -> Instant = Clock.System::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : AssistantsSection() {
    @Composable
    override fun present(callId: String?, call: AssistantsCall, names: CallNames): AssistantsUi {
        var pages by rememberSaveable(callId, stateSaver = PAGES) { mutableStateOf(emptyList<AssistantsPage>()) }
        var question by remember(callId) { mutableStateOf<AssistantsQuestion?>(null) }
        var isRemovalAsked by remember(callId) { mutableStateOf(false) }
        var picked by rememberSaveable(callId) { mutableStateOf<String?>(null) }
        var looks by remember(callId) { mutableLongStateOf(0L) }

        val state = call.assistants
        val currentCall by rememberUpdatedState(call)
        val isOpen = pages.isNotEmpty() && state != null
        val hasControls = call.controls != null

        fun open(vararg page: AssistantsPage, asked: AssistantsQuestion? = null) {
            question = asked
            pages = listOf(AssistantsPage.Own, *page).distinct()
        }

        fun close() {
            pages = emptyList()
            question = null
            isRemovalAsked = false
            // Never applied: my translation stays where it was
            picked = null
            currentCall.controls?.sheetClosed()
        }

        // Read again each time it opens, its pages back after a rotation too
        LaunchedEffect(isOpen, hasControls) { if (isOpen) currentCall.controls?.sheetOpened() }

        val request = state?.request
        LaunchedEffect(request?.id) {
            when (val kind = request?.kind) {
                AssistantsRequest.Kind.Open -> open()
                is AssistantsRequest.Kind.Choose -> open(AssistantsPage.Choose(kind.job))
                AssistantsRequest.Kind.NothingToTranslate -> open(asked = AssistantsQuestion.NothingToTranslate)
                AssistantsRequest.Kind.PickNeighbour -> {
                    if (pages.isEmpty()) open()
                    currentCall.showNeighbourLanguages()
                }
                null -> return@LaunchedEffect
            }
            currentCall.controls?.requestTaken(request.id)
        }

        // Read where it is used, of the call as it is then: a tap can come from a picture that is gone already
        fun asked(): AssistantsQuestion? = question?.takeIf { it.stands(currentCall.assistants, pages.lastOrNull()) }

        val standing = question?.takeIf { it.stands(state, pages.lastOrNull()) }
        LaunchedEffect(question, standing) { if (standing == null) question = null }
        val stageKind = state?.stage?.let { it::class }
        // A question asked while mine wasn't in the call doesn't wait through its join and come up once it is
        LaunchedEffect(stageKind) { if (question is AssistantsQuestion.Start) question = null }
        val isCovered = state?.cover?.phase == RecordingCover.Phase.Recording
        LaunchedEffect(isCovered) { if (!isCovered && question == AssistantsQuestion.RecordingCovered) question = null }
        val hasNothing = call.translation?.isNothingToTranslate == true
        LaunchedEffect(hasNothing) { if (!hasNothing && question == AssistantsQuestion.NothingToTranslate) question = null }
        val isOwnTranslationOn = state?.isOwnTranslationOn == true
        LaunchedEffect(isOwnTranslationOn) { if (!isOwnTranslationOn) picked = null }
        // A start refused since somebody else's began first says whose at once, in the sheet that asked
        val refusalAtMs = state?.center?.recordingRefusal?.atMs
        var saidRefusalAtMs by rememberSaveable(callId) { mutableStateOf<Long?>(null) }
        LaunchedEffect(refusalAtMs, isCovered) {
            if (refusalAtMs == null || refusalAtMs == saidRefusalAtMs || !isCovered) return@LaunchedEffect
            saidRefusalAtMs = refusalAtMs
            if (isOpen) question = AssistantsQuestion.RecordingCovered
        }
        val hasForeign = state?.agents.orEmpty().any { !it.isOwn }
        val top = pages.lastOrNull()
        // The page of an agent that left, or of a list nobody is in any more, goes back
        val isTopGone = top is AssistantsPage.Foreign && state?.agents.orEmpty().none { it.userId == top.userId } ||
            top == AssistantsPage.InTheCall && !hasForeign
        LaunchedEffect(isTopGone, top, state != null) { if (isTopGone && state != null) pages = pages.dropLast(1) }

        val words = remember(names) { AssistantsWords(now, zone, names::label) }
        val news = news(callId, state, words)
        if (state == null) {
            val none = if (call.isAssistantPage) {
                AssistantsUiState.NONE.copy(stage = AssistantStageState.unknown(hasButton = call.isAwaited))
            } else {
                AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN.takeIf { call.isAwaited }, isPillPlaceKept = call.keepsPillPlace)
            }
            return AssistantsUi(none, takeLanguage = { false }, eventSink = {})
        }

        val shown = remember(state, call.translation, standing, picked, isRemovalAsked, call.isRinging, call.isAssistantPage, names, top, looks) {
            val built = AssistantsPages(
                state = state,
                translation = call.translation,
                question = standing,
                pickedLanguage = picked,
                isRemovalAsked = isRemovalAsked,
                isRinging = call.isRinging,
                nowMs = clock.now(),
                rules = rules,
                names = names,
                words = words,
                isAssistantPage = call.isAssistantPage,
            )
            val sheet = top?.let(built::page)
            val hasButton = state.center.isConfigured && !call.isAssistantPage
            val state = AssistantsUiState(
                button = if (hasButton) built.button() else null,
                pill = if (hasButton) built.pill() else null,
                sheet = sheet,
                news = null,
                isPillPlaceKept = false,
                stage = if (call.isAssistantPage) built.stage() else null,
            )
            state to built.nextLookAtMs
        }
        // «Still joining…» comes on its own
        LaunchedEffect(shown.second) {
            val at = shown.second ?: return@LaunchedEffect
            delay(at - clock.now())
            looks++
        }

        fun tap(job: AssistantJob) {
            val isOn = state.isOn(job)
            question = when {
                // The interpreter asks for the other's language instead
                job == AssistantJob.Translation && !isOn && state.block == null && !call.isAssistantPage -> AssistantsQuestion.Start(job, state.ownUserId)
                job == AssistantJob.Translation || isOn -> {
                    currentCall.controls?.set(job, !isOn, state.ownUserId)
                    null
                }
                asked() == AssistantsQuestion.Start(job, state.ownUserId) -> null
                job == AssistantJob.Recording && isCovered -> AssistantsQuestion.RecordingCovered
                else -> AssistantsQuestion.Start(job, state.ownUserId)
            }
        }

        fun act(action: AssistantsAction) {
            val controls = currentCall.controls ?: return
            when (action) {
                AssistantsAction.StartTranslation -> {
                    // Answered: a refusal that follows shows, not the question again
                    question = null
                    picked = null
                    controls.startTranslation()
                }
                is AssistantsAction.ListenFree -> {
                    currentCall.listenTo(action.language)
                    close()
                }
                AssistantsAction.StopTranslation -> {
                    picked = null
                    controls.stopTranslation()
                }
                is AssistantsAction.TranslateInto -> {
                    picked = null
                    controls.translateInto(action.language)
                }
                is AssistantsAction.Confirm -> {
                    val answered = (asked() as? AssistantsQuestion.Start)?.takeIf { it.job == action.job } ?: return
                    // Once, whatever a second tap finds, and of the one it was asked about
                    question = null
                    controls.set(action.job, isOn = true, answered.agentUserId)
                }
                AssistantsAction.Back -> question = null
                is AssistantsAction.TryAgain -> {
                    question = null
                    controls.tryAgain(action.job)
                }
                AssistantsAction.ReadAgain -> controls.readAgain()
                is AssistantsAction.CancelJoin -> controls.remove(action.sessionId)
                is AssistantsAction.Resume -> controls.resume(action.agentId)
                is AssistantsAction.LearnMore -> question = AssistantsQuestion.ConsentExplained(action.isOwn)
                is AssistantsAction.CopyId -> copy(action.userId)
                is AssistantsAction.OpenProfile -> openInApp(SpiralTarget.Agent(action.agentId), ::close)
                is AssistantsAction.OpenLimit -> openInApp(SpiralTarget.AgentLimit(action.agentId), ::close)
                is AssistantsAction.AskRemoveFromChat -> question = AssistantsQuestion.RemoveFromChat(action.userId)
                is AssistantsAction.RemoveFromChat -> if (asked() == AssistantsQuestion.RemoveFromChat(action.userId)) {
                    question = null
                    controls.removeFromChat(action.userId)
                }
            }
        }

        fun handle(event: AssistantsEvent) {
            when (event) {
                AssistantsEvent.Open -> open()
                AssistantsEvent.OpenFromPill -> {
                    val isForeign = !call.isAssistantPage && state.agents.any { it.userId == state.pillAgent && !it.isOwn }
                    if (isForeign) open(AssistantsPage.InTheCall) else open()
                }
                AssistantsEvent.Close -> close()
                AssistantsEvent.Back -> when {
                    asked()?.isForBack == true -> question = null
                    pages.size > 1 -> pages = pages.dropLast(1)
                    else -> close()
                }
                is AssistantsEvent.TapJob -> tap(event.job)
                is AssistantsEvent.Do -> act(event.action)
                AssistantsEvent.PickLanguage -> currentCall.showLanguages()
                AssistantsEvent.PickNeighbour -> currentCall.showNeighbourLanguages()
                AssistantsEvent.OpenOthers -> {
                    question = null
                    pages = (pages + AssistantsPage.InTheCall).distinct()
                }
                is AssistantsEvent.OpenForeign -> pages = (pages + AssistantsPage.Foreign(event.userId)).distinct()
                is AssistantsEvent.PickAgent -> {
                    pages = listOf(AssistantsPage.Own)
                    currentCall.controls?.pick(event.agentId, event.job)
                }
                AssistantsEvent.AskRemove -> {
                    val removal = shown.first.sheet?.removal ?: return
                    if (removal.question != null) isRemovalAsked = true else currentCall.controls?.remove(removal.sessionId)
                }
                AssistantsEvent.Remove -> {
                    if (isRemovalAsked) shown.first.sheet?.removal?.let { currentCall.controls?.remove(it.sessionId) }
                    isRemovalAsked = false
                }
                AssistantsEvent.DismissRemove -> isRemovalAsked = false
            }
        }

        return AssistantsUi(
            state = shown.first.copy(news = news),
            takeLanguage = { language ->
                // «I speak» of the interpreter moves it at once
                val isHeld = pages.isNotEmpty() && isOwnTranslationOn && !call.isAssistantPage
                if (isHeld) picked = language.takeIf { it != ownTranslationLanguage(state) }
                isHeld
            },
            eventSink = ::handle,
        )
    }

    /** Mine came, left, or failed, once each, for a screen reader; nothing of how it was when the screen opened. */
    @Composable
    private fun news(callId: String?, state: CallAssistantsState?, words: AssistantsWords): AssistantsNews? {
        var news by remember(callId) { mutableStateOf<AssistantsNews?>(null) }
        var last by remember(callId) { mutableStateOf<Heard?>(null) }
        val center = state?.center
        val stage = state?.stage
        val heard = state?.let {
            Heard(
                isInCall = stage is OwnAssistantStage.InCall,
                isKnown = stage != OwnAssistantStage.Loading && stage != OwnAssistantStage.Unavailable,
                // Only what my own ask came to: not a check that says it couldn't come
                failure = center?.joinFailures?.values?.firstOrNull()?.let { failure -> words.joinFailure(failure).title },
                error = center?.lastError?.takeIf { center.lastErrorScope != AgentCenterErrorScope.Global }?.let(words::error),
            )
        }
        LaunchedEffect(heard) {
            val before = last
            if (heard == null) return@LaunchedEffect
            last = heard
            if (before == null || !before.isKnown || !heard.isKnown) return@LaunchedEffect
            val text = when {
                heard.failure != null && heard.failure != before.failure -> heard.failure
                heard.error != null && heard.error != before.error -> heard.error
                heard.isInCall && !before.isInCall -> SheetText.yourAssistantIsIn
                !heard.isInCall && before.isInCall -> SheetText.yourAssistantLeft
                else -> return@LaunchedEffect
            }
            // By the clock, so that another call's first news isn't taken for this one's, told already
            news = AssistantsNews(id = maxOf(clock.now(), (news?.id ?: 0) + 1), text = text)
        }
        return news
    }

    private data class Heard(val isInCall: Boolean, val isKnown: Boolean, val failure: SheetText?, val error: SheetText?)

    private companion object {
        /** The pages are kept through a rotation as words: the kind, then what it is of. */
        val PAGES = listSaver<List<AssistantsPage>, String>(
            save = { pages ->
                pages.map { page ->
                    when (page) {
                        AssistantsPage.Own -> "own"
                        is AssistantsPage.Choose -> "choose ${page.job.name}"
                        AssistantsPage.InTheCall -> "others"
                        is AssistantsPage.Foreign -> "foreign ${page.userId}"
                    }
                }
            },
            restore = { saved ->
                saved.mapNotNull { page ->
                    val of = page.substringAfter(' ', missingDelimiterValue = "")
                    when (page.substringBefore(' ')) {
                        "own" -> AssistantsPage.Own
                        "choose" -> AssistantJob.entries.firstOrNull { it.name == of }?.let(AssistantsPage::Choose)
                        "others" -> AssistantsPage.InTheCall
                        "foreign" -> AssistantsPage.Foreign(of)
                        else -> null
                    }
                }
            },
        )
    }
}
