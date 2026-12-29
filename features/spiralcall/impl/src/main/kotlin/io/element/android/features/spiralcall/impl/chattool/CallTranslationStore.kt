/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.features.roomtools.api.RoomToolsWriter
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.CallTranslationArm
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.agents.api.tools.CallTranslationGesture
import io.element.android.libraries.agents.api.tools.CallTranslationStep
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.api.tools.CallTranslationWrite
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/** What the person changed on the page: of several that one store is for, the first in this order. */
enum class CallTranslationChange {
    /** The call translation itself, on or off. */
    Switch,

    /** «My assistant translates», on or off. */
    AssistantRow,

    /** Another language, and nothing else. */
    Language,
}

/** How a store of a chat's call translation ended. */
sealed interface CallTranslationStored {
    /** The arm needs the person's AI consent: ask, and store again with the answer. Nothing is kept on the phone. */
    data object NeedsAiConsent : CallTranslationStored

    /** As Rust ended it, for this [gesture]: with both it says which reason to show ([RoomToolsRules.callTranslationReason]). */
    data class Ended(val step: CallTranslationStep.End, val gesture: CallTranslationGesture) : CallTranslationStored
}

/**
 * Stores a chat's call translation: the server's `live_translate` tool and the language this phone keeps. The steps are the SDK's
 * ([RoomToolsRules.callTranslationWrite]); they are done here, the arm and the turn-off by [writer], through the gate as any tool's.
 *
 * One at a time in an account, a read among them, so that a page opened over a store that is still out shows what it came to.
 */
@SingleIn(SessionScope::class)
@Inject
class CallTranslationStore(
    private val matrixClient: MatrixClient,
    private val readers: CallTranslationReaders,
    private val languages: ListeningLanguages,
    private val writer: RoomToolsWriter,
    private val rules: RoomToolsRules,
    private val consent: AiConsentService,
    private val notNows: AiNotNows,
) {
    private val turns = Mutex()

    suspend fun read(roomId: RoomId, agentId: AgentId): ChatCallTranslation? = turns.withLock { readers.of(matrixClient, roomId).read(agentId) }

    /**
     * Stores [wanted], for what the person changed.
     *
     * @param roomId the chat.
     * @param wanted the whole of it.
     * @param change what the person did.
     * @param isAiAllowed their answer to the question the same store ended with ([CallTranslationStored.NeedsAiConsent]); null for a new one.
     * @param canAsk whether there is still a page to ask on: it may be gone by the time the server refuses.
     */
    suspend fun store(
        roomId: RoomId,
        wanted: CallTranslationTool,
        change: CallTranslationChange,
        isAiAllowed: Boolean? = null,
        canAsk: () -> Boolean = { true },
    ): CallTranslationStored = turns.withLock {
        val gesture = when {
            isAiAllowed == false -> CallTranslationGesture.AfterNotNow(wasRow = change == CallTranslationChange.AssistantRow)
            change == CallTranslationChange.AssistantRow -> CallTranslationGesture.AssistantRow
            else -> {
                // Whoever was asked had never answered: with the yes it is the same gesture. Turned off, it makes no difference
                val neverAnswered = isAiAllowed == true || wanted.isEnabled && neverAnsweredAboutAi()
                if (change == CallTranslationChange.Switch) CallTranslationGesture.TurnedOn(neverAnswered) else CallTranslationGesture.Language(neverAnswered)
            }
        }
        val end = rules.callTranslationWrite(wanted, gesture).use { write -> perform(write, roomId, wasAsked = isAiAllowed != null, canAsk) }
        if (end == null) CallTranslationStored.NeedsAiConsent else CallTranslationStored.Ended(end, gesture)
    }

    /** The reason to show after a store that [ended], [shown] being the one before it and [chat] what was read since; null when nothing was. */
    fun reason(ended: CallTranslationStored.Ended, shown: CallTranslationBlock?, chat: CallTranslationTool?): CallTranslationBlock? =
        rules.callTranslationReason(ended.step, shown, ended.gesture, chat)

    /**
     * No decision of theirs on the text in force, and no «Not now» to it on this phone; false when that isn't known. «Undecided» is asked of the
     * server again: they may have answered on another device since.
     */
    private suspend fun neverAnsweredAboutAi(): Boolean {
        val held = consent.value.value
        val now = if (held == null || held.needsDecision) (consent.refresh() as? AiConsentRead.Known)?.consent else held
        return now != null && now.needsDecision && notNows.read(matrixClient.sessionId).fold({ it != now.currentVersion }, { false })
    }

    private suspend fun rememberNotNow() {
        val version = (consent.value.value ?: (consent.refresh() as? AiConsentRead.Known)?.consent)?.currentVersion
        if (version != null) notNows.keep(matrixClient.sessionId, version)
    }

    /** Null when the person has to be asked about AI first. */
    private suspend fun perform(write: CallTranslationWrite, roomId: RoomId, wasAsked: Boolean, canAsk: () -> Boolean): CallTranslationStep.End? {
        val reader = readers.of(matrixClient, roomId)
        var step = write.start()
        while (true) {
            step = when (val now = step) {
                CallTranslationStep.ReadRoom -> {
                    val facts = reader.facts()
                    write.roomRead(facts.room, facts.listenLanguage)
                }
                is CallTranslationStep.Arm -> when (val result = arm(roomId, now)) {
                    ToolWriteResult.Done -> write.armed(CallTranslationArm.Armed)
                    is ToolWriteResult.Refused -> when {
                        result.error != ToolWriteError.AiConsentRequired || !now.asksForAi || wasAsked -> write.armed(CallTranslationArm.Failed(result.error))
                        canAsk() -> return null
                        else -> write.armed(CallTranslationArm.NotAsked)
                    }
                }
                is CallTranslationStep.Disable -> {
                    val answer = writer.turnOffAnswer(now.agentId, roomId, now.toolId)
                    Timber.i("Turning the call translation off answered HTTP %d", answer.status)
                    write.disabled(answer.status, answer.body)
                }
                is CallTranslationStep.End -> return end(now, roomId)
            }
        }
    }

    /** A language this phone couldn't keep is a store that failed. */
    private suspend fun end(step: CallTranslationStep.End, roomId: RoomId): CallTranslationStep.End {
        if (step.remembersNotNow) rememberNotNow()
        if (step !is CallTranslationStep.Store) return step
        return languages.keep(matrixClient.sessionId, roomId, step.listenLanguage)
            .fold(onSuccess = { step }, onFailure = { CallTranslationStep.Failed(step.remembersNotNow) })
    }

    private suspend fun arm(roomId: RoomId, step: CallTranslationStep.Arm): ToolWriteResult {
        val form = rules.formNew(RoomToolKind.LiveTranslate).copy(language = step.language)
        return writer.arm(step.agentId, roomId, rules.formParams(form), rules.formTrigger(form), step.replacesToolId)
    }
}
