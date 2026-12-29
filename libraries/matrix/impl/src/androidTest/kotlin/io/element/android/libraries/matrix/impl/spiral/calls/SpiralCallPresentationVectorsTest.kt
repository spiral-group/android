/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.MatrixRtcMembership
import org.matrix.rustcomponents.sdk.SpiralAgentAiring
import org.matrix.rustcomponents.sdk.SpiralAgentCenterStage
import org.matrix.rustcomponents.sdk.SpiralAgentCenterStatusFacts
import org.matrix.rustcomponents.sdk.SpiralAgentCenterStatusLine
import org.matrix.rustcomponents.sdk.SpiralAgentEvent
import org.matrix.rustcomponents.sdk.SpiralAgentLifecycle
import org.matrix.rustcomponents.sdk.SpiralAgentLive
import org.matrix.rustcomponents.sdk.SpiralAgentOverrides
import org.matrix.rustcomponents.sdk.SpiralAgentPillFacts
import org.matrix.rustcomponents.sdk.SpiralAgentPresence
import org.matrix.rustcomponents.sdk.SpiralAgentRole
import org.matrix.rustcomponents.sdk.SpiralAgentShown
import org.matrix.rustcomponents.sdk.SpiralAssistantChat
import org.matrix.rustcomponents.sdk.SpiralAssistantJob
import org.matrix.rustcomponents.sdk.SpiralCallAgentDocument
import org.matrix.rustcomponents.sdk.SpiralCallConnection
import org.matrix.rustcomponents.sdk.SpiralCallLink
import org.matrix.rustcomponents.sdk.SpiralCallParticipant
import org.matrix.rustcomponents.sdk.SpiralCallPartyInputs
import org.matrix.rustcomponents.sdk.SpiralCallPartyMemory
import org.matrix.rustcomponents.sdk.SpiralCallRosterInputs
import org.matrix.rustcomponents.sdk.SpiralCoversMe
import org.matrix.rustcomponents.sdk.SpiralDockFacts
import org.matrix.rustcomponents.sdk.SpiralFailedDelivery
import org.matrix.rustcomponents.sdk.SpiralOwnAgents
import org.matrix.rustcomponents.sdk.SpiralPillChip
import org.matrix.rustcomponents.sdk.SpiralPillSlot
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverInputs
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverMemory
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverPhase
import org.matrix.rustcomponents.sdk.SpiralRecordingRefusal
import org.matrix.rustcomponents.sdk.SpiralTranslationAction
import org.matrix.rustcomponents.sdk.SpiralTranslationActionFacts
import org.matrix.rustcomponents.sdk.SpiralTranslationActionStage
import org.matrix.rustcomponents.sdk.SpiralTranslationBlock
import org.matrix.rustcomponents.sdk.SpiralTranslationStyle
import org.matrix.rustcomponents.sdk.spiralAgentCenterAssistantsRead
import org.matrix.rustcomponents.sdk.spiralAgentCenterStatus
import org.matrix.rustcomponents.sdk.spiralAgentCenterTranslationAction
import org.matrix.rustcomponents.sdk.spiralAgentStateParse
import org.matrix.rustcomponents.sdk.spiralCallAgentHeadStatus
import org.matrix.rustcomponents.sdk.spiralCallAgentLive
import org.matrix.rustcomponents.sdk.spiralCallAgentPill
import org.matrix.rustcomponents.sdk.spiralCallAgentShown
import org.matrix.rustcomponents.sdk.spiralCallAssistantDock
import org.matrix.rustcomponents.sdk.spiralCallAssistantOwner
import org.matrix.rustcomponents.sdk.spiralCallParty
import org.matrix.rustcomponents.sdk.spiralCallPillAgent
import org.matrix.rustcomponents.sdk.spiralCallRecordingCover
import org.matrix.rustcomponents.sdk.spiralCallRoster
import org.matrix.rustcomponents.sdk.spiralLanguageChipCode

/**
 * call-presentation.json (R7): how a call shows its assistants, through the SDK's bindings. Nothing in the app draws them yet (the pill and
 * the Agent Center, A2b and A3): the agreed answers are pinned here before it does.
 */
@RunWith(AndroidJUnit4::class)
class SpiralCallPresentationVectorsTest {
    @Test
    fun rustGivesEveryCaseTheAgreedAnswer() = runCallVectors(
        "call-presentation.json",
        "56b1a06a6706a9a49f596392db29079944db11c47cca584dfed067397c5c2f4e",
        CallVectorArea("ladder", 23, ::runLadder),
        CallVectorArea("live", 8, ::runLive),
        CallVectorArea("shown", 15, ::runShown),
        CallVectorArea("pill", 13, ::runPill),
        CallVectorArea("pillAgent", 6) { case ->
            val agents = case.items("agents").map { it.jsonArray }.map { (user, isOwn) -> checkNotNull(user.string()) to (isOwn.string() == "true") }
            val own = agents.filter { (_, isOwn) -> isOwn }.map { (user, _) -> user }
            val state = translationState(case.getValue("inputs").jsonObject)
            differs("agent", spiralCallPillAgent(aRoster(agents = agents.map { (user, _) -> user }), own, state), case["out"])
        },
        CallVectorArea("head", 8) { case ->
            val shown = case["shown"].orNull()?.let { shownFrom(it.jsonObject) }.takeIf { case["document"].orNull() == null }
                ?: spiralCallAgentShown(aRoster(), liveOfDocument(case, null), NO_OVERRIDES, isAnswered = true, isFaltered = false, hasDeliveryFailure = false)
            differs("head", spiralCallAgentHeadStatus(shown).name.lowercase(), case["out"])
        },
        CallVectorArea("center", 24, ::runCenter),
        CallVectorArea("action", 15, ::runAction),
        CallVectorArea("dock", 18, ::runDock),
        CallVectorArea("cover", 13, ::runCover),
        CallVectorArea("ownerOf", 8) { differs("owner", spiralCallAssistantOwner(it.text("agent"), it.strings("people")), it["out"]) },
        CallVectorArea("party", 83, ::runParty),
        CallVectorArea("code", 7) { differs("code", spiralLanguageChipCode(it.text("language")), it["out"]) },
        CallVectorArea("assistantsRead", 4) {
            differs("read", spiralAgentCenterAssistantsRead(it.flag("available"), it.flag("configured"), it.flag("finished")), it["out"])
        },
    )

    private fun runLadder(case: JsonObject): String? {
        val facts = case["facts"].orNull()?.jsonObject ?: JsonObject(emptyMap())
        val shown = spiralCallAgentShown(
            roster = linked(facts),
            live = if (case["document"].orNull() == null) liveFrom(facts) else liveOfDocument(case, null),
            overrides = NO_OVERRIDES,
            isAnswered = facts.flag("answered", default = true),
            isFaltered = facts.flag("faltered"),
            hasDeliveryFailure = facts.flag("deliveryFailed"),
        )
        return differs("event", shown.event.vector(), case["out"])
    }

    private fun runLive(case: JsonObject): String? {
        val live = liveOfDocument(case, case.textOrNull("me"))
        val got = mapOf(
            "speaking" to live.isSpeaking,
            "languages" to live.languages,
            "lanes" to live.lanes.map { listOf(it.speaker, it.language) },
            "standby" to live.isStandby,
            "stopped" to live.stoppedReason?.wire,
            "owner" to live.owner,
            "from_tool" to live.isFromTool,
            "style" to live.style?.wire,
            "covers_me" to when (val covers = live.coversMe) {
                is SpiralCoversMe.Live -> mapOf("live" to covers.languages)
                is SpiralCoversMe.Interpreter -> mapOf("interpreter" to covers.languages)
                null -> null
            },
            "paused" to live.isPaused,
            "recording" to live.isRecording,
            "summary" to live.isSummaryArmed,
            "conversation" to live.isConversationActive,
            "leaving" to live.isLeaving,
            "waiting_for_people" to live.isWaitingForPeople,
        )
        return differs("live", got, case["out"])
    }

    private fun runShown(case: JsonObject): String? {
        val given = case["overrides"].orNull()?.jsonObject
        val shown = spiralCallAgentShown(
            roster = linked(case),
            live = liveFrom(case.getValue("live").jsonObject),
            overrides = SpiralAgentOverrides(
                languages = given?.get("languages").orNull()?.let { given?.strings("languages") },
                recording = given?.flagOrNull("recording"),
                summary = given?.flagOrNull("summary"),
                conversation = given?.flagOrNull("conversation"),
                isLeaving = given?.flag("leaving") ?: false,
            ),
            isAnswered = case.flag("answered", default = true),
            isFaltered = false,
            hasDeliveryFailure = false,
        )
        // The sheet's line under it, with nothing else to say
        val stage = SpiralAgentCenterStage.InCall(shown, hasLimitPause = false, isSyncing = false, isNothingToTranslate = false, isOwnerLeft = false)
        val status = spiralAgentCenterStatus(SpiralAgentCenterStatusFacts(stage, isRinging = true, isAssistantPage = false, nowMs = 0u))
        val got = mapOf(
            "line" to status.line?.vector(),
            "presence" to shown.presence.name.lowercase(),
            "event" to shown.event.vector(),
            "languages" to shown.languages,
            "standby" to shown.isStandby,
            "airing" to shown.isAiring,
            "translating" to shown.isTranslating,
            "recording" to shown.isRecording,
            "summary" to shown.isSummaryArmed,
            "conversation" to shown.isConversationActive,
        )
        return differs("shown", got, case["out"])
    }

    private fun runPill(case: JsonObject): String? {
        val facts = case.getValue("facts").jsonObject
        val pill = spiralCallAgentPill(
            SpiralAgentPillFacts(
                event = event(facts.text("event")),
                isLeaving = facts.flag("leaving"),
                isTakingNotes = facts.flag("taking_notes"),
                failedDelivery = facts.textOrNull("failed_delivery")?.let { SpiralFailedDelivery.valueOf(it.uppercase()) },
                joinsWhenAnswered = facts.flag("joins_when_answered"),
            )
        )
        val got = mapOf(
            "slot" to when (val slot = pill.slot) {
                is SpiralPillSlot.Avatar -> if (slot.isDimmed) "avatar_dimmed" else "avatar"
                SpiralPillSlot.Failure -> "failure"
                SpiralPillSlot.Paused -> "paused"
            },
            "line" to pill.line.name.lowercase(),
            "critical" to pill.isCritical,
            "chip" to when (val chip = pill.chip) {
                SpiralPillChip.Listening -> "listening"
                SpiralPillChip.OriginalVoice -> "original_voice"
                SpiralPillChip.Notes -> "notes"
                is SpiralPillChip.Translation -> mapOf("codes" to chip.codes, "more" to chip.more)
                null -> null
            },
            "spoken" to pill.spokenLanguages,
        )
        return differs("pill", got, case["out"])
    }

    private fun runCenter(case: JsonObject): String? {
        val facts = case.getValue("facts").jsonObject
        val stage = when (facts.text("stage")) {
            "loading" -> SpiralAgentCenterStage.Loading
            "unavailable" -> SpiralAgentCenterStage.Unavailable
            "none" -> SpiralAgentCenterStage.NoAssistant
            "not_in_call" -> SpiralAgentCenterStage.NotInCall(isPaused = facts.flag("paused"))
            "joining" -> SpiralAgentCenterStage.Joining(isEndRequested = facts.flag("end_requested"), joinStartedAtMs = facts.timeOrNull("started"))
            else -> SpiralAgentCenterStage.InCall(
                shown = shownFrom(facts["shown"].orNull()?.jsonObject ?: JsonObject(emptyMap())),
                hasLimitPause = facts.flag("limit"),
                isSyncing = facts.flag("syncing"),
                isNothingToTranslate = facts.flag("nothing"),
                isOwnerLeft = facts.flag("owner_left"),
            )
        }
        val status = spiralAgentCenterStatus(
            SpiralAgentCenterStatusFacts(stage, isRinging = facts.flag("ringing"), isAssistantPage = facts.flag("page"), nowMs = facts.time("now"))
        )
        return differs("status", mapOf("line" to status.line?.vector(), "critical" to status.isCritical, "next_look_at_ms" to status.nextLookAtMs), case["out"])
    }

    private fun SpiralAgentCenterStatusLine.vector(): String = when (this) {
        is SpiralAgentCenterStatusLine.Translating -> "translating(${languages.joinToString(" ")})"
        // The vectors write a line as its name in snake case
        else -> javaClass.simpleName.replace(Regex("(?<=[a-z])[A-Z]")) { "_${it.value}" }.lowercase()
    }

    private fun runAction(case: JsonObject): String? {
        val facts = case.getValue("facts").jsonObject
        val answer = spiralAgentCenterTranslationAction(
            SpiralTranslationActionFacts(
                stage = when (facts.text("stage")) {
                    "in_call" -> SpiralTranslationActionStage.IN_CALL
                    "not_in_call" -> SpiralTranslationActionStage.NOT_IN_CALL
                    else -> SpiralTranslationActionStage.OTHER
                },
                isAssistantPage = facts.flag("page"),
                isTranslationOn = facts.flag("on"),
                hasControl = facts.flag("control"),
                isPresent = facts.flag("present"),
                pickedLanguage = facts.textOrNull("picked"),
                translationLanguage = facts.textOrNull("translation_language"),
                isAlone = facts.flag("alone"),
                isStarting = facts.flag("starting"),
                questionJob = facts.textOrNull("question")?.let(::job),
                isStartOffered = facts.flag("start_offered"),
            )
        )
        val action = when (val action = answer.action) {
            is SpiralTranslationAction.Start -> if (action.disabled == null) "start" else "start(alone)"
            SpiralTranslationAction.Stop -> "stop"
            is SpiralTranslationAction.TranslateInto -> "translate_into(${action.language})"
            null -> null
        }
        return differs("action", mapOf("action" to action, "pending" to answer.pendingJob?.name?.lowercase()), case["out"])
    }

    private fun runDock(case: JsonObject): String? {
        val facts = case.getValue("facts").jsonObject
        val buttons = spiralCallAssistantDock(
            SpiralDockFacts(
                isTranslating = facts.flag("translating"),
                isTakingNotes = facts.flag("summary"),
                isRecording = facts.flag("recording"),
                isTalking = facts.flag("talking"),
                isRecordingStopped = facts.flag("recordingStopped"),
                busy = facts.strings("busy").map(::job),
                busyTakesTaps = facts.flag("busyTakesTaps"),
                refused = facts.textOrNull("refused")?.let(::job),
                pending = facts.textOrNull("pending")?.let(::job),
                block = facts.textOrNull("block")?.let { if (it == "talking") SpiralTranslationBlock.TALKING else SpiralTranslationBlock.PAUSED },
                isTranslationSyncing = facts.flag("syncing"),
                isTalkUnavailable = facts.flag("talkUnavailable"),
                isReadOnly = facts.flag("readOnly"),
                switchesTalkAndTranslation = facts.flag("private"),
                recordingCover = facts.textOrNull("cover")?.let { SpiralRecordingCoverPhase.valueOf(it.uppercase()) },
            )
        )
        val letters = buttons.map { button ->
            listOf(button.isOn to 'o', button.isEnabled to 'e', button.isPending to 'p', button.isRefused to 'r', (button.cover != null) to 'c')
                .filter { (isSo, _) -> isSo }.map { (_, letter) -> letter }.toSet()
        }
        val wanted = case.strings("out").map { it.toSet() }
        if (letters != wanted) return "buttons: got $letters, expected $wanted"
        return case["busy"].orNull()?.let { differs("busy", buttons.map { listOf(it.isBusy, it.takesTapsWhileBusy) }, it) }
    }

    private fun runCover(case: JsonObject): String? {
        var memory = SpiralRecordingCoverMemory(nowMs = 0u, cover = null, isConfirmed = false, settledRefusalAtMs = null, recorders = emptyList())
        for (step in case.items("steps").map { it.jsonObject }) {
            val recorders = step.items("recorders").map { it.jsonArray }.map { recorder ->
                recording(checkNotNull(recorder[0].string()), recorder[1].string(), recorder.getOrNull(2).string())
            }
            // Mine records: true, or that it is leaving
            val own = step["own"].string()?.takeIf { it != "false" }?.let { recording(OWN, owner = null, lifecycle = it) }
            val documents = recorders + listOfNotNull(own)
            val roster = aRoster(agents = documents.map { it.userId } + step.strings("undetermined"), documents = documents)
            val inputs = SpiralRecordingCoverInputs(
                ownAgents = listOf(OWN),
                people = step.strings("people"),
                refusal = step["refusal"].orNull()?.jsonArray?.let { (agent, owner, at) ->
                    SpiralRecordingRefusal(agent.string(), owner.string(), checkNotNull(at.string()).toULong())
                },
            )
            val fold = spiralCallRecordingCover(memory, roster, inputs, step.time("now"))
            differs("cover at ${step["now"]}", fold.cover?.let { listOf(it.agent, it.owner, it.phase.name.lowercase()) }, step["out"])?.let { return it }
            if ("next_look_at_ms" in step) differs("look at ${step["now"]}", fold.nextLookAtMs, step["next_look_at_ms"])?.let { return it }
            memory = fold.memory
        }
        return null
    }

    /** A call from look to look: a look has what changed since the last. The roster is the roster's own, so what a lost link keeps is what it keeps. */
    private fun runParty(case: JsonObject): String? {
        val me = case.text("me")
        var now = JsonObject(emptyMap())
        var memory = SpiralCallPartyMemory(
            agents = emptyList(),
            areOwn = false,
            isSettled = false,
            seenAgents = emptyList(),
            hasSeenAPerson = false,
            people = emptyList(),
            isAnswered = false,
        )
        var rosterMemory = freshRosterMemory()
        case.items("looks").map { it.jsonObject }.forEachIndexed { at, look ->
            now = JsonObject(now + look)
            val onTheSfu = now.strings("sfu")
            val looked = spiralCallRoster(
                rosterMemory,
                SpiralCallRosterInputs(
                    ownUserId = me,
                    link = SpiralCallLink.valueOf((now.textOrNull("link") ?: "up").uppercase()),
                    memberships = now.strings("members").map { MatrixRtcMembership(it, "D", "$it:D", null) },
                    participants = onTheSfu.filter { it !in now.strings("departed") }.map {
                        SpiralCallParticipant(
                            identity = "$it:D",
                            isLivekitAgent = it in now.strings("bots"),
                            agentState = now["documents"].orNull()?.jsonObject?.textOrNull(it),
                            isSpeaking = false,
                        )
                    },
                ),
                now.time("at"),
            )
            rosterMemory = looked.memory
            val inputs = SpiralCallPartyInputs(
                ownUserId = me,
                isJoined = now.flag("joined"),
                chat = now["chat"].orNull()?.jsonObject?.let { SpiralAssistantChat(joined = it.stringsOrNull("joined"), hinted = it.strings("hinted")) },
                // The list read, or the one kept from another run
                ownAgents = now.stringsOrNull("own")?.let { SpiralOwnAgents.Read(it) }
                    ?: now.stringsOrNull("kept")?.let { SpiralOwnAgents.Kept(it) }
                    ?: SpiralOwnAgents.NotRead,
                connections = onTheSfu.map {
                    SpiralCallConnection(
                        userId = it,
                        isLivekitAgent = it in now.strings("bots"),
                        hasLiveMedia = it !in now.strings("silent"),
                        isAuthorized = it !in now.strings("unknown"),
                    )
                },
                isKeepingTheMissing = looked.isKeepingTheMissing,
            )
            val fold = spiralCallParty(memory, inputs, looked.roster, now.time("at"))
            memory = fold.memory
            val got = mapOf(
                "agents" to fold.agents,
                "own" to fold.areOwn,
                "here" to fold.isHere,
                "maybe" to fold.mayBeHere,
                "answered" to fold.isAnswered,
                "over" to fold.isOver,
                "over_at" to fold.overAtMs?.toLong(),
            )
            differs("look $at", got, look["out"])?.let { return it }
        }
        return null
    }

    /** Null when the vectors have none, which isn't an empty list. */
    private fun JsonObject.stringsOrNull(field: String): List<String>? = this[field].orNull()?.let { strings(field) }

    private fun recording(agent: String, owner: String?, lifecycle: String?) = SpiralCallAgentDocument(
        agent,
        anAgentState(
            aTranslation(isActive = false, lanes = emptyList(), SpiralTranslationStyle.SIMULTANEOUS, owner),
            lifecycle = if (lifecycle == "leaving") SpiralAgentLifecycle.LEAVING else SpiralAgentLifecycle.LIVE,
        ).copy(holdsRecording = true),
    )

    /** A roster whose link was up, unless the call is still being placed. */
    private fun linked(facts: JsonObject) = aRoster(link = if (facts.flag("connected", default = true)) SpiralCallLink.UP else SpiralCallLink.CONNECTING)

    private fun job(name: String) = SpiralAssistantJob.valueOf(name.uppercase())

    /** An agent's document facts as the ladder and shown vectors write them. */
    private fun liveFrom(facts: JsonObject) = SpiralAgentLive(
        isSpeaking = facts.flag("speaking"),
        languages = facts.strings("languages"),
        lanes = emptyList(),
        isStandby = facts.flag("standby"),
        stoppedReason = null,
        owner = null,
        isFromTool = false,
        style = null,
        coversMe = null,
        isPaused = facts.flag("paused"),
        isRecording = facts.flag("recording"),
        isSummaryArmed = facts.flag("summary"),
        isConversationActive = facts.flag("conversation"),
        isLeaving = facts.flag("leaving"),
        isWaitingForPeople = facts.flag("waitingForPeople"),
    )

    private fun liveOfDocument(case: JsonObject, me: String?): SpiralAgentLive {
        val state = documentText(case["document"])?.let(::spiralAgentStateParse)
        return spiralCallAgentLive(aRoster(documents = listOfNotNull(state?.let { SpiralCallAgentDocument("@a:h", it) })), "@a:h", case.flag("speaking"), me)
    }

    /** What is shown of an agent, as the head and center vectors write it. */
    private fun shownFrom(facts: JsonObject): SpiralAgentShown = facts.strings("languages").let { languages ->
        SpiralAgentShown(
            presence = when (facts.textOrNull("presence")) {
                "leaving" -> SpiralAgentPresence.LEAVING
                "waiting" -> SpiralAgentPresence.WAITING
                else -> SpiralAgentPresence.PRESENT
            },
            event = SpiralAgentEvent.Idle(role = null, languages = emptyList()),
            languages = languages,
            style = null,
            isRecording = facts.flag("recording"),
            isSummaryArmed = facts.flag("summary"),
            isConversationActive = facts.flag("conversation"),
            isPaused = false,
            isStandby = facts.flag("standby"),
            isAiring = false,
            isTranslating = languages.isNotEmpty(),
        )
    }

    private fun event(vector: String): SpiralAgentEvent {
        val words = vector.substringAfter('(', "").removeSuffix(")")
        return when (vector.substringBefore('(')) {
            "failure" -> SpiralAgentEvent.Failure
            "paused" -> SpiralAgentEvent.Paused
            "original" -> SpiralAgentEvent.Original
            "airing" -> SpiralAgentEvent.Airing(
                if (words == "conversation") {
                    SpiralAgentAiring.Conversation
                } else {
                    SpiralAgentAiring.Translation(words.removePrefix("translation ").split(" "))
                }
            )
            "idle" -> {
                val role = SpiralAgentRole.entries.firstOrNull { it.vector == words }
                SpiralAgentEvent.Idle(role, if (role != null || words.isEmpty()) emptyList() else words.split(" "))
            }
            else -> error("no event $vector")
        }
    }

    private companion object {
        const val OWN = "@assistant-me:h"
        val NO_OVERRIDES = SpiralAgentOverrides(languages = null, recording = null, summary = null, conversation = null, isLeaving = false)
    }
}

private val SpiralAgentRole.vector: String
    get() = when (this) {
        SpiralAgentRole.CONVERSATION -> "conversation"
        SpiralAgentRole.RECORDING -> "recording"
        SpiralAgentRole.SUMMARY -> "summary"
        SpiralAgentRole.WAITING -> "waiting"
        SpiralAgentRole.WAITING_FOR_PEOPLE -> "waitingForPeople"
    }

/** An event as the vectors write it. */
internal fun SpiralAgentEvent.vector(): String = when (this) {
    SpiralAgentEvent.Failure -> "failure"
    SpiralAgentEvent.Paused -> "paused"
    SpiralAgentEvent.Original -> "original"
    is SpiralAgentEvent.Airing -> when (val airing = airing) {
        SpiralAgentAiring.Conversation -> "airing(conversation)"
        is SpiralAgentAiring.Translation -> "airing(translation ${airing.languages.joinToString(" ")})"
    }
    is SpiralAgentEvent.Idle -> "idle(${role?.vector ?: languages.joinToString(" ")})"
}
