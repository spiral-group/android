/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.features.spiralcall.impl.language.NeighbourLanguage
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterCandidate
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinCheck
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.agentcenter.TryAgainFacts
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceTranslationParams
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAssistants
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRoster
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAssistants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** The call the assistants are in, for [CallAssistants]. On the calls' thread. */
interface CallAssistantsHost {
    /** Whom the call is with, by its last look. */
    val party: SpiralCallParty

    val translation: SpiralCallTranslationState?

    /** The person's language as a catalog code; null while they have none. */
    val language: String?

    /** Looks at the call again, with [CallAssistants.own] as it is now, and shows it. */
    fun lookAgain()

    /** What the assistants show changed, and nothing the look reads. */
    fun show()

    /** What the person hears, at once. */
    fun listenTo(language: String?)

    /** Hears [language] as soon as an assistant makes it; null waits for none. */
    fun listenWhenOffered(language: String?)

    /** «Continue» on a [language] that stopped: the menu keeps it no longer. */
    fun dropStopped(language: String)

    /** The person's own language from now on. */
    fun speak(language: String)

    /** The interpreter's start was accepted: the person beside has to hear it. */
    fun interpreterStarts()

    /** «Undo» of the chat's «Call translation» came to nothing: it still runs, on the person's limit, and they hear so where they tapped it. */
    fun undoFailed()
}

/**
 * The assistants of one call: the [AgentCenter] joined to the call's looks. A look says who is in the call and what each does; the Agent
 * Center says where mine stands and what my writes already changed, which the next look reads as [own]. Neither has a rule here: what to
 * ask for on a tap is what the sheet's buttons mean (W8 § 10–11, iOS `NativeCallScreenViewModel`).
 *
 * On the calls' thread, in the session's [scope]; the controls may be called from any.
 */
class CallAssistants(
    private val createCenter: (AgentCenterCall) -> AgentCenter,
    private val rules: SpiralCallAgents,
    private val startFailure: (AgentCenterCandidate, AgentJoinFailure?, AgentJoinCheck?) -> AgentJoinFailure?,
    private val picks: PickedAssistant,
    /**
     * The language the chat's «Call translation» keeps for the person, given their assistant picked for the chat: null when it is off, and
     * a failure when it couldn't be read.
     */
    private val listeningLanguage: suspend (pickedAgentId: String?) -> Result<String?>,
    private val host: CallAssistantsHost,
    private val scope: CoroutineScope,
    /** The other language of the interpreter, in a call with nobody but assistants; null in one with people. */
    private val neighbour: NeighbourLanguage? = null,
) : AgentCenterCall, CallAssistantControls {
    /** What the Agent Center said last, all of one moment. */
    private data class Said(
        val snapshot: AgentCenterSnapshot,
        val overrides: Map<String, AgentOverrides>,
        val stage: OwnAssistantStage,
        val block: AgentTranslationBlock?,
        val startFailures: Map<String, AgentJoinFailure>,
    )

    private var center: AgentCenter? = null
    private var said: Said? = null

    private var look: SpiralCallAssistants? = null

    /** Who is in the call, of the last look; what is asked of Rust about the call is asked of it. */
    private var roster: SpiralCallRoster? = null
    private val jobs = mutableListOf<Job>()
    private val questions = Channel<Unit>(Channel.CONFLATED)

    /** The reads after which my assistants are asked whether they could come. */
    private val readsBeforeChecks = mutableSetOf<AgentCenterAsk>()
    private var pickedAgentId: String? = null
    private var sent = emptyMap<String, AgentCenterAttach>()
    private var request: AssistantsRequest? = null
    private var lastRequestId = 0L

    /** My translation starts once this language is mine: a pick reaches the call after it was made. */
    private var startsWhenMine: String? = null

    /**
     * The chat's «Call translation» has had its say in this call: it was read, or the person said first what they hear or asked for a
     * translation, the original voices and an «Undo» among it. It never speaks after that.
     */
    private var isChatToolHeard = false

    /** The chat's language, handed to the call to wait for. */
    private var chatLanguage: String? = null

    /** The other language of the interpreter, the last one picked. */
    private var neighbourLanguage: String? = null

    /** The interpreter's starts that Rust hasn't ended yet. */
    private val interpreterStarts = mutableSetOf<AgentCenterAsk>()

    /** The session Rust has a pair for, and that pair. */
    private var toldPair: Pair<String, List<String>>? = null

    /** The interpreter's two languages; null where there is none: only the call with my own assistant alone has it, until a person joins it. */
    private val pocket: PocketPair?
        get() = if (neighbour != null && host.party.areOwn && host.translation?.isAlone != false) PocketPair(host.language, neighbourLanguage) else null

    /** Null until the Agent Center answered once. */
    val state: CallAssistantsState?
        get() {
            val said = said ?: return null
            return CallAssistantsState(
                center = said.snapshot,
                stage = said.stage,
                block = said.block,
                startFailures = said.startFailures,
                agents = look?.agents.orEmpty(),
                pillAgent = look?.pillAgent,
                hasNothingToTranslate = look?.hasNothingToTranslate == true,
                cover = look?.recordingCover,
                pickedAgentId = pickedAgentId,
                sent = sent,
                request = request,
                pocket = pocket,
            )
        }

    /** My own agents, for the next look; null until my list was read, which isn't an empty one. */
    val ownAgents: List<String>? get() = said?.snapshot?.takeIf { it.isOwnAgentsRead }?.ownAgentUserIds

    /** What the next look reads of them. */
    val own: SpiralOwnAssistants
        get() {
            val said = said ?: return SpiralOwnAssistants()
            val session = state?.ownSession
            return SpiralOwnAssistants(
                overrides = said.overrides,
                failedDeliveries = said.snapshot.sessions.filter { it.hasFailedDelivery }.map { it.agentUserId }.toSet(),
                isTranslationOn = session?.translation?.isOn == true,
                translationLanguage = session?.translation?.forLanguage,
                block = said.block,
                isListRead = rules.isListRead(said.snapshot.isAvailable, said.snapshot.isConfigured, said.snapshot.hasFinishedRead),
                recordingRefusal = said.snapshot.recordingRefusal,
            )
        }

    fun start() {
        val center = createCenter(this)
        this.center = center
        jobs += scope.launch {
            pickedAgentId = picks.read()
            neighbourLanguage = neighbour?.read()
            questions.trySend(Unit)
        }
        jobs += scope.launch { center.snapshot.collect { questions.trySend(Unit) } }
        jobs += scope.launch { for (question in questions) ask(center) }
        readWithChecks()
    }

    /** The call ends: what was asked for a removal or an add still goes on. */
    fun stop() {
        jobs.forEach { it.cancel() }
        // Nothing the person ended is written after it
        tell(null)
        center?.stop()
        center = null
    }

    /** What a look found, and the call's [roster] it found it in. */
    fun follow(found: SpiralCallAssistants, roster: SpiralCallRoster) {
        val before = look
        look = found
        val known = this.roster
        if (roster != known) {
            this.roster = roster
            center?.settle(roster)
            // The start's own read is out already at the first look
            if (known != null && asksForRead(known, roster)) center?.reload()
            questions.trySend(Unit)
        }
        if (found.agents != before?.agents.orEmpty()) questions.trySend(Unit)
        tellPair()
        startsWhenMine?.takeIf { it == host.translation?.myLanguage }?.let {
            startsWhenMine = null
            startOwnTranslation()
        }
    }

    /** A read is for what the assistants do. People who come and go change nothing of it, and while the link is down it would only fail. */
    private fun asksForRead(known: SpiralCallRoster, now: SpiralCallRoster) =
        !now.hasSameAgents(known) || known.link == SpiralCallLink.Reconnecting && now.link == SpiralCallLink.Up

    /**
     * My language is [language] now, [previous] being the code before. Rust is told of each, for an assistant still being added. One the
     * person picked moves my running translation too (ADR-0094 D3). The interpreter has two languages always: the other's picked as mine
     * changes places with mine.
     */
    fun myLanguageChanged(language: String, previous: String?, isPicked: Boolean) {
        center?.myLanguageChanged(language)
        if (!isPicked) return
        isChatToolHeard = true
        if (pocket != null) {
            if (language == neighbourLanguage && previous != null && previous != language) keepNeighbour(previous)
            tellPair()
            if (state?.isOwnTranslationOn == true) state?.ownSession?.let { translatePair(it.sessionId) }
            host.show()
            return
        }
        val state = state ?: return
        val session = state.ownSession
        if (session != null && state.isOwnTranslationOn) translate(session.sessionId, language)
    }

    /** The person picked what they hear themselves: a language, or the original voices when null. */
    fun listeningPicked(language: String?) {
        isChatToolHeard = true
        // The original was meant for good: the chat's language, which only waits for somebody to make it, isn't heard later after all. A
        // language that a start of the person's own waits for is theirs
        val waiting = host.translation?.pendingLanguage
        if (language == null && waiting != null && waiting == chatLanguage) host.listenWhenOffered(null)
        chatLanguage = null
    }

    /** Asks the Agent Center what the look can't say, one moment after another; the look reads it, and may find something new to ask. */
    private suspend fun ask(center: AgentCenter) {
        // Nothing is known of the call before its first look
        val roster = roster ?: return
        val snapshot = center.snapshot.value
        val ownAgents = snapshot.ownAgentUserIds
        val overrides = snapshot.ownerWrites.map { it.agentUserId }.distinct().associateWith { center.overrides(it) ?: return }
        val stage = center.stage(roster, ownAgents, pickedAgentId) ?: return
        val block = center.translationBlock(roster, ownAgents, look?.agents?.firstOrNull { it.isOwn }?.shown, pickedAgentId)
        val failures = snapshot.candidates.mapNotNull { candidate ->
            startFailure(candidate, snapshot.joinFailures[candidate.id], snapshot.joinChecks[candidate.id])?.let { candidate.id to it }
        }
        val next = Said(snapshot, overrides, stage, block, failures.toMap())
        if (next == said) return
        said = next
        tellPair()
        host.lookAgain()
    }

    // region What the person asks for

    override fun sheetOpened() = act { readWithChecks() }

    override fun sheetClosed() = act { it.clearError() }

    override fun readAgain() = act {
        it.clearError()
        it.reload()
    }

    override fun cameBack() = act { it.look() }

    override fun set(job: AssistantJob, isOn: Boolean, agentUserId: String?) = act {
        asked(job)
        val state = state ?: return@act
        if (state.ownUserId == agentUserId && state.isOn(job) != isOn) turn(job, isOn)
    }

    override fun startTranslation() = act {
        asked(AssistantJob.Translation)
        val session = state?.ownSession
        // A write that is out is waited for: the sheet's button shows it
        if (session == null || AgentCenterAction.Translation(session.sessionId) !in it.snapshot.value.actionsInFlight) startOwnTranslation()
    }

    override fun stopTranslation() = act { center ->
        asked(AssistantJob.Translation)
        state?.ownSession?.let { center.disableTranslation(it.sessionId) }
    }

    override fun undoChatTool() = act { center ->
        asked(AssistantJob.Translation)
        // iOS `cancelTool`: the original, and nothing waited for
        host.listenTo(null)
        host.listenWhenOffered(null)
        // The one the tool turned on, by its own document: with several of mine the buttons may be another's
        look?.agents?.firstOrNull { it.isTranslatingByChatTool }?.let { center.undoChatTranslation(it.userId) }
    }

    /** The person asked for [job]: a translation is what they hear, by their own word from then on. */
    private fun asked(job: AssistantJob) {
        if (job == AssistantJob.Translation) isChatToolHeard = true
    }

    override fun translateInto(language: String) = act {
        asked(AssistantJob.Translation)
        val session = state?.ownSession ?: return@act
        // A write that is out is waited for: the sheet's button shows it
        if (AgentCenterAction.Translation(session.sessionId) in it.snapshot.value.actionsInFlight) return@act
        // A move that failed left my language where it was to go: only the translation is left to move
        if (host.translation?.myLanguage == language) translate(session.sessionId, language) else host.speak(language)
    }

    override fun continueTranslation(language: String) = act {
        asked(AssistantJob.Translation)
        val translation = host.translation ?: return@act
        when {
            translation.options.any { it.language == language } -> {
                host.listenTo(language)
                host.dropStopped(language)
            }
            translation.myLanguage == language -> startOwnTranslation()
            else -> {
                // A translation of mine that runs moves with my language, and is heard once it is there
                if (state?.isOwnTranslationOn == true) host.listenWhenOffered(language) else startsWhenMine = language
                host.speak(language)
            }
        }
    }

    override fun tryAgain(job: AssistantJob) = act { center ->
        asked(job)
        val state = state ?: return@act
        val translation = host.translation ?: return@act
        center.tryAgain(
            job,
            TryAgainFacts(
                isTranslationOn = state.isOn(AssistantJob.Translation),
                isSummaryOn = state.isOn(AssistantJob.Summary),
                isRecordingOn = state.isOn(AssistantJob.Recording),
                isTalking = state.isOn(AssistantJob.Conversation),
                // The interpreter has two, and Rust its pair
                ownLanguage = translation.ownLanguage.takeIf { pocket == null },
                myLanguage = translation.myLanguage,
            ),
        )
    }

    override fun pick(agentId: String, job: AssistantJob) = act {
        asked(job)
        pickedAgentId = agentId
        questions.trySend(Unit)
        scope.launch { picks.keep(agentId) }
        if (job == AssistantJob.Translation) startOwnTranslation() else bring(job, translation = null)
    }

    override fun pickNeighbour(language: String) = act {
        if (pocket == null) return@act
        asked(AssistantJob.Translation)
        keepNeighbour(language)
        tellPair()
        startInterpreter(isNeighbourPicked = true)
        host.show()
    }

    override fun remove(sessionId: String) = act { it.remove(sessionId) }

    override fun resume(agentId: String) = act { it.resume(agentId) }

    override fun removeFromChat(agentUserId: String) = act { it.removeFromChat(agentUserId) }

    override fun requestTaken(id: Long) = act {
        if (request?.id == id) request = null
        host.show()
    }

    /** Nothing once the call is over. */
    private fun act(block: (AgentCenter) -> Unit) {
        scope.launch { center?.let(block) }
    }

    private fun turn(job: AssistantJob, isOn: Boolean) {
        val center = center ?: return
        val state = state ?: return
        // The interpreter and the talk change places by themselves
        if (state.center.switchingJob != null && (job == AssistantJob.Translation || job == AssistantJob.Conversation)) return
        val session = state.ownSession
        when {
            // Off, and its session isn't known: nothing to write to, and never one to bring. What is on is read again
            session == null && !isOn -> center.reload()
            job == AssistantJob.Translation -> if (isOn) startOwnTranslation() else session?.let { center.disableTranslation(it.sessionId) }
            session == null -> bring(job, translation = null)
            // The talk and the interpreter take each other's place in one tap, both held meanwhile: the steps are Rust's
            job == AssistantJob.Conversation && isOn && pocket != null && state.isOwnTranslationOn -> center.switchToTalk(session.sessionId)
            else -> job.switch?.let { center.setSwitch(session.sessionId, it, isOn) }
        }
    }

    /**
     * My language, made by my assistant for whoever needs it, and heard once it runs; asked again when it is on already (iOS
     * `produceTranslation`). «Continue»'s row goes once something was asked, not when the sheet only says why nothing can be.
     */
    private fun startOwnTranslation() {
        if (pocket != null) return startInterpreter(isNeighbourPicked = false)
        val state = state ?: return
        val translation = host.translation ?: return
        val mine = translation.myLanguage
        val production = translation.production
        val session = state.ownSession
        val isAsked = when {
            // The sheet says why: a reason to be put right, or nobody to translate yet
            state.block != null || translation.isAlone -> {
                request(AssistantsRequest.Kind.Open)
                false
            }
            production == null -> when {
                // Somebody's assistant already makes it, free
                translation.options.any { it.language == mine } -> {
                    host.listenTo(mine)
                    true
                }
                translation.isNothingToTranslate -> {
                    request(AssistantsRequest.Kind.NothingToTranslate)
                    false
                }
                else -> false
            }
            session != null -> {
                host.listenWhenOffered(mine)
                center?.setTranslation(session.sessionId, VoiceTranslationParams.ForLanguage(production.language))
                true
            }
            else -> {
                host.listenWhenOffered(mine)
                bring(AssistantJob.Translation, VoiceTranslationParams.ForLanguage(production.language))
            }
        }
        if (isAsked) host.dropStopped(mine)
    }

    /**
     * The interpreter (W8 § 11.4; iOS `producePocketTranslation`): my language is one side always, so the other's is the one pick. While my
     * assistant talks that pick is asked for first, the last one ticked, and it ends the talk and starts the interpreter as one.
     */
    private fun startInterpreter(isNeighbourPicked: Boolean) {
        val state = state ?: return
        val pocket = pocket ?: return
        val pair = pocket.languages
        val isTalking = state.isOn(AssistantJob.Conversation)
        val session = state.ownSession
        when {
            // Nothing is asked for in a language I haven't
            pocket.mine == null -> request(AssistantsRequest.Kind.Open)
            pair == null || isTalking && !isNeighbourPicked -> request(AssistantsRequest.Kind.PickNeighbour)
            else -> {
                val asked = AgentCenterAsk()
                // Once a start, and only once it is accepted: a talk at the ear that couldn't be ended doesn't go on aloud. Another language
                // while it runs leaves the sound where the person has it
                if (!state.isOwnTranslationOn) interpreterStarts += asked
                when {
                    session == null -> bring(AssistantJob.Translation, VoiceTranslationParams.Pocket(pair), asked)
                    isTalking -> center?.switchToInterpreter(session.sessionId, pair, asked)
                    else -> translatePair(session.sessionId, asked)
                }
            }
        }
    }

    private fun translatePair(sessionId: String, asked: AgentCenterAsk = AgentCenterAsk()) {
        pocket?.languages?.let { center?.setTranslation(sessionId, VoiceTranslationParams.Pocket(it), asked) }
    }

    private fun keepNeighbour(language: String) {
        neighbourLanguage = language
        scope.launch { neighbour?.keep(language) }
    }

    /**
     * Rust knows the pair the sheet shows before anything is written: one picked while another is on its way, or while the assistant is still
     * being added, is sent after it, by Rust (PK3, PK6). None once a person joined the call or it ended.
     *
     * Rust keeps a pair it still owes through a «none» only if it knows of the person by then: whoever is in the call goes to [follow]'s
     * `settle` first, in the look that changes [CallAssistantsHost.translation], and nothing runs in between.
     */
    private fun tellPair() {
        val session = state?.ownSession ?: return tell(null)
        tell(pocket?.languages?.let { session.sessionId to it })
    }

    private fun tell(pair: Pair<String, List<String>>?) {
        val told = toldPair
        if (pair == told) return
        toldPair = pair
        (pair ?: told)?.let { (sessionId, _) -> center?.pocketPairChanged(sessionId, pair?.second) }
    }

    /** Brings the assistant picked for this chat, or the only one; the sheet asks which of several. True when one was asked to come. */
    private fun bring(job: AssistantJob, translation: VoiceTranslationParams?, asked: AgentCenterAsk = AgentCenterAsk()): Boolean {
        val state = state ?: return false
        val candidate = state.candidate
        when {
            candidate != null -> {
                val params = AgentCenterAttach(
                    translation = translation,
                    isRecording = job == AssistantJob.Recording,
                    isSummary = job == AssistantJob.Summary,
                    isConversation = job == AssistantJob.Conversation,
                )
                sent = sent + (candidate.userId to params)
                center?.attach(candidate.id, params, job, asked)
                host.show()
            }
            state.center.candidates.isNotEmpty() -> request(AssistantsRequest.Kind.Choose(job))
            // They couldn't be read: the sheet says so, and reads again
            !state.center.isAvailable -> request(AssistantsRequest.Kind.Open)
        }
        return candidate != null
    }

    /** Moves my translation into [language], and what I hear with it when I listen to a translation. */
    private fun translate(sessionId: String, language: String) {
        val translation = host.translation
        if (translation?.choice != null) {
            // First, as a language to hear at once takes its place
            host.listenWhenOffered(language)
            host.listenTo(language.takeIf { translation.options.any { option -> option.language == it } })
        }
        center?.setTranslation(sessionId, VoiceTranslationParams.ForLanguage(language))
        host.dropStopped(language)
    }

    private fun request(kind: AssistantsRequest.Kind) {
        request = AssistantsRequest(++lastRequestId, kind)
        host.show()
    }

    private fun readWithChecks() {
        val read = AgentCenterAsk()
        readsBeforeChecks += read
        center?.reload(read)
    }

    // endregion

    // region What the Agent Center asks of the call

    /**
     * The members' languages come with the memberships, on their own. The chat's «Call translation» is read until it was once: the call is
     * heard in its language from the start, as soon as an assistant makes it (W8 § 11.5; iOS `applyTranslationToolIfNeeded`). A read that
     * failed says nothing, and the next one is asked again, until the person has said themselves what they hear ([isChatToolHeard]).
     */
    override suspend fun refreshTranslationFacts(): Boolean {
        // A call with an assistant alone has the interpreter instead, and nobody to hear in the chat's language. By the call, not by [pocket]:
        // that goes when a person joins, and the chat's language would come on in the middle of the call
        if (isChatToolHeard || neighbour != null) return true
        val language = listeningLanguage(picks.read()).getOrElse { return false }
        act {
            // The person may have been quicker than the read
            if (isChatToolHeard) return@act
            isChatToolHeard = true
            chatLanguage = language
            language?.let(host::listenWhenOffered)
        }
        return true
    }

    override fun moveTranslationToMyLanguage(sessionId: String, language: String) = act { translate(sessionId, language) }

    override fun toggleJob(job: AssistantJob) = act { state?.let { turn(job, isOn = !it.isOn(job)) } }

    override fun onEnded(asked: AgentCenterAsk, action: AgentCenterAction, isDone: Boolean) = act {
        if (readsBeforeChecks.remove(asked)) it.refreshJoinChecks()
        if (interpreterStarts.remove(asked) && isDone) host.interpreterStarts()
    }

    override fun onUndoFailed() = act { host.undoFailed() }

    // endregion
}

/** It is mine, and translates now because the chat's «Call translation» turned it on. */
internal val SpiralCallAgent.isTranslatingByChatTool: Boolean get() = isOwn && isTranslationFromTool && shown.isTranslating

/** Null for the translation, which has a control of its own. */
private val AssistantJob.switch: VoiceSwitch?
    get() = when (this) {
        AssistantJob.Translation -> null
        AssistantJob.Summary -> VoiceSwitch.Summary
        AssistantJob.Recording -> VoiceSwitch.Recording
        AssistantJob.Conversation -> VoiceSwitch.Conversation
    }
