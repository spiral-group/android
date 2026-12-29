/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.features.spiralcall.impl.language.LanguageOffer
import io.element.android.features.spiralcall.impl.language.NeighbourLanguage
import io.element.android.features.spiralcall.impl.language.NeighbourLanguages
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentArtifact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterCandidate
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentConversation
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentPause
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentSessionTranslation
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.agentcenter.TryAgainFacts
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceTranslationParams
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRoster
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.test.spiral.agentcenter.anAgentCenterSnapshot
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

const val MY_AGENT = "@assistant-me:spiral.test"
const val MY_SECOND_AGENT = "@assistant-me-2:spiral.test"
const val BOHDANS_AGENT = "@assistant-bohdan:spiral.test"

/** An Agent Center that answers as the test says, and keeps what was asked, in order: `name argument…`. */
class FakeAgentCenter(
    initial: AgentCenterSnapshot = anAgentCenterSnapshot(),
    var stage: (ownInRoster: List<String>, pickedAgentId: String?) -> OwnAssistantStage = { own, _ ->
        own.firstOrNull()?.let(OwnAssistantStage::InCall) ?: OwnAssistantStage.NoAssistant
    },
    var block: (AgentShown?) -> AgentTranslationBlock? = { null },
) : AgentCenter {
    override val snapshot = MutableStateFlow(initial)

    val asked = mutableListOf<String>()
    val asks = mutableListOf<Pair<AgentCenterAsk, AgentCenterAction>>()
    var overrides = mapOf<String, AgentOverrides>()
    var tryAgainFacts: TryAgainFacts? = null

    /** What was asked, but the reads. */
    val writes: List<String>
        get() = asked.filterNot {
            it in listOf("reload", "joinChecks", "clearError", "look") || it.startsWith("settle") || it.startsWith("speaks")
        }

    private fun ask(ask: AgentCenterAsk, action: AgentCenterAction, what: String) {
        asks += ask to action
        asked += what
    }

    override fun reload(asked: AgentCenterAsk) = ask(asked, AgentCenterAction.Reload, "reload")
    override fun refreshJoinChecks(asked: AgentCenterAsk) = ask(asked, AgentCenterAction.JoinChecks, "joinChecks")
    override fun attach(agentId: String, params: AgentCenterAttach, job: AssistantJob?, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.Attach(agentId), "attach $agentId $job ${params.translation?.words}")

    override fun remove(sessionId: String, asked: AgentCenterAsk) = ask(asked, AgentCenterAction.Remove(sessionId), "remove $sessionId")
    override fun resume(agentId: String, asked: AgentCenterAsk) = ask(asked, AgentCenterAction.Resume(agentId), "resume $agentId")
    override fun removeFromChat(agentUserId: String, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.RemoveFromChat(agentUserId), "removeFromChat $agentUserId")

    override fun setSwitch(sessionId: String, control: VoiceSwitch, isEnabled: Boolean, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.Switch(sessionId, control), "$control $isEnabled")

    override fun setTranslation(sessionId: String, params: VoiceTranslationParams, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.Translation(sessionId), "translate ${params.words}")

    /** Whose translation was turned off, by its session. */
    val disabled = mutableListOf<String>()

    override fun disableTranslation(sessionId: String, errorRow: AgentCenterRow, asked: AgentCenterAsk) {
        disabled += sessionId
        ask(asked, AgentCenterAction.Translation(sessionId), "translate off")
    }

    override fun undoChatTranslation(agentUserId: String, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.UndoChatTranslation(agentUserId), "undo $agentUserId")

    override fun switchToInterpreter(sessionId: String, pair: List<String>, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.PocketSwitch(sessionId), "to the interpreter $pair")

    override fun switchToTalk(sessionId: String, asked: AgentCenterAsk) = ask(asked, AgentCenterAction.PocketSwitch(sessionId), "to the talk")

    override fun pocketPairChanged(sessionId: String, pair: List<String>?) {
        asked += "pair $sessionId $pair"
    }

    override fun myLanguageChanged(language: String) {
        asked += "speaks $language"
    }

    private val VoiceTranslationParams.words: String
        get() = when (this) {
            is VoiceTranslationParams.ForLanguage -> language
            is VoiceTranslationParams.Pocket -> "$pair"
        }

    override fun tryAgain(job: AssistantJob, facts: TryAgainFacts) {
        tryAgainFacts = facts
        asked += "tryAgain $job"
    }

    override fun settle(roster: SpiralCallRoster) {
        asked += "settle ${roster.agents.joinToString(",")}"
    }

    override fun clearError() {
        asked += "clearError"
    }

    override fun look() {
        asked += "look"
    }

    override suspend fun overrides(agentUserId: String) = overrides[agentUserId] ?: NO_OVERRIDES
    override suspend fun switchWriteOut(sessionId: String, control: VoiceSwitch): Boolean? = null
    override suspend fun stage(roster: SpiralCallRoster, ownAgents: List<String>, pickedAgentId: String?) =
        stage.invoke(roster.agents.filter { it in ownAgents }, pickedAgentId)

    override suspend fun translationBlock(roster: SpiralCallRoster, ownAgents: List<String>, ownShown: AgentShown?, pickedAgentId: String?) =
        block.invoke(ownShown)

    var onStop: () -> Unit = {}

    override fun stop() {
        onStop()
        asked += "stop"
    }

    private companion object {
        val NO_OVERRIDES = AgentOverrides(languages = null, isRecording = null, isSummary = null, isConversation = null, isLeaving = false)
    }
}

/** A call as its assistants see it, and what they asked of it. */
class FakeCallAssistantsHost : CallAssistantsHost {
    override var party = SpiralCallParty()
    override var translation: SpiralCallTranslationState? = aCallTranslationState()
    override var language: String? = "uk"
    var looks = 0
    val listened = mutableListOf<String?>()
    val waitedFor = mutableListOf<String?>()
    val spoken = mutableListOf<String>()
    val dropped = mutableListOf<String>()
    var interpreterStarts = 0

    override fun lookAgain() {
        looks++
    }

    override fun show() = Unit

    override fun listenTo(language: String?) {
        listened += language
    }

    override fun listenWhenOffered(language: String?) {
        waitedFor += language
    }

    override fun dropStopped(language: String) {
        dropped += language
    }

    override fun speak(language: String) {
        spoken += language
    }

    override fun interpreterStarts() {
        interpreterStarts++
    }

    /** How many of the «Undo» the person heard came to nothing. */
    var failedUndos = 0

    override fun undoFailed() {
        failedUndos++
    }
}

class FakeNeighbourLanguages(var kept: String? = null) : NeighbourLanguages, NeighbourLanguage {
    override fun of(sessionId: SessionId): NeighbourLanguage = this

    override suspend fun read(): String? = kept

    override suspend fun keep(language: String) {
        kept = language
    }

    /** What each page offered, by the language ticked on it. */
    val offers = mutableListOf<String?>()
    val offer = MutableStateFlow<LanguageOffer?>(null)

    override fun offer(selected: String?): Flow<LanguageOffer?> = offer.also { offers += selected }
}

class FakePickedAssistant(var agentId: String? = null) : PickedAssistant {
    override suspend fun read(): String? = agentId

    override suspend fun keep(agentId: String) {
        this.agentId = agentId
    }
}

/** The Agent Center once it read everything: my one assistant, not in the call. */
fun aReadSnapshot(
    sessions: List<AgentCenterSession> = emptyList(),
    candidates: List<AgentCenterCandidate> = listOf(aCandidate()),
    actionsInFlight: List<AgentCenterAction> = emptyList(),
) = anAgentCenterSnapshot().copy(
    isAvailable = true,
    hasFinishedRead = true,
    sessions = sessions,
    candidates = candidates,
    ownAgentUserIds = (candidates.map { it.userId } + sessions.map { it.agentUserId }).distinct().sorted(),
    isOwnAgentsRead = true,
    actionsInFlight = actionsInFlight,
)

fun aCandidate(id: String = "mine", userId: String = MY_AGENT, displayName: String = "Me · assistant", isPaused: Boolean = false) =
    AgentCenterCandidate(id, userId, displayName, avatarUrl = null, isRoomMember = true, isPaused = isPaused)

fun anAgentSession(
    id: String = "session",
    agentUserId: String = MY_AGENT,
    isEnding: Boolean = false,
    recording: AgentArtifact = anArtifact(),
    summary: AgentArtifact = anArtifact(),
    translationLanguage: String? = null,
    isTranslationSyncing: Boolean = false,
    pocket: List<String>? = null,
    pause: AgentPause? = null,
    isTalkAvailable: Boolean = true,
) = AgentCenterSession(
    sessionId = id,
    agentUserId = agentUserId,
    isEnding = isEnding,
    isControlsRead = true,
    recording = recording,
    summary = summary,
    translation = AgentSessionTranslation(
        revision = 0,
        source = null,
        style = null,
        forLanguage = translationLanguage,
        pocket = pocket,
        lanes = emptyList(),
        isOn = translationLanguage != null || pocket != null,
        isStandby = false,
        isSyncing = isTranslationSyncing,
        stoppedReason = null,
        pause = pause,
        languages = pocket ?: listOfNotNull(translationLanguage),
    ),
    conversation = AgentConversation(isTalkAvailable, revision = 0),
)

fun anArtifact(isEnabled: Boolean = false, isStopped: Boolean = false, delivery: AgentDelivery = AgentDelivery.NotArmed) =
    AgentArtifact(isEnabled, isStopped, revision = 0, delivery)

fun aCallAssistantsState(
    center: AgentCenterSnapshot = aReadSnapshot(),
    stage: OwnAssistantStage = OwnAssistantStage.NotInCall("mine"),
    agents: List<SpiralCallAgent> = emptyList(),
    pillAgent: String? = agents.firstOrNull()?.userId,
    block: AgentTranslationBlock? = null,
    startFailures: Map<String, AgentJoinFailure> = emptyMap(),
    cover: RecordingCover? = null,
    pickedAgentId: String? = null,
    sent: Map<String, AgentCenterAttach> = emptyMap(),
    request: AssistantsRequest? = null,
    pocket: PocketPair? = null,
) = CallAssistantsState(
    center = center,
    stage = stage,
    block = block,
    startFailures = startFailures,
    agents = agents,
    pillAgent = pillAgent,
    hasNothingToTranslate = false,
    cover = cover,
    pickedAgentId = pickedAgentId,
    sent = sent,
    request = request,
    pocket = pocket,
)
