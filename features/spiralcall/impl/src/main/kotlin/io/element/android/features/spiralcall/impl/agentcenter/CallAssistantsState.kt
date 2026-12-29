/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterCandidate
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent

/** The assistants of a call, as its screen reads them. */
data class CallAssistantsState(
    /** My own assistants' sessions, and what can be asked of them. */
    val center: AgentCenterSnapshot,
    val stage: OwnAssistantStage,
    val block: AgentTranslationBlock?,
    /** Why each of mine that isn't in the call can't come, by its id; the others can. */
    val startFailures: Map<String, AgentJoinFailure>,
    /** Every agent in the call, in the roster's order. */
    val agents: List<SpiralCallAgent>,
    val pillAgent: String?,
    /** Everybody else already speaks the language my assistant's translation is on in. */
    val hasNothingToTranslate: Boolean,
    /** Whose recording covers the call, when it isn't mine. */
    val cover: RecordingCover?,
    /** The assistant picked for this chat, by its id. */
    val pickedAgentId: String?,
    /** What each add of mine asked for, by the agent's Matrix user ID. */
    val sent: Map<String, AgentCenterAttach>,
    /** What the screen should open, until it says it did. */
    val request: AssistantsRequest?,
    /** The interpreter's languages, in the call with my assistant alone; null in any other. */
    val pocket: PocketPair?,
) {
    /** Mine in the call. */
    val ownAgent: SpiralCallAgent? = agents.firstOrNull { it.isOwn }

    /** The session of mine in the call, else of the one on its way: the one the buttons act on. */
    val ownSession: AgentCenterSession? = if (ownAgent != null) sessionOf(ownAgent.userId) else joiningSession

    private val joiningSession: AgentCenterSession?
        get() = center.sessions.firstOrNull { session ->
            !session.isEnding && session.agentUserId in center.ownAgentUserIds && agents.none { it.userId == session.agentUserId }
        }

    /** The one that would come for a job: the one picked for this chat, else my only one; null when I would be asked which. */
    val candidate: AgentCenterCandidate? = center.candidates.firstOrNull { it.id == pickedAgentId } ?: center.candidates.singleOrNull()

    /** Mine the buttons act on, by its user ID: in the call, on its way, else [candidate]. */
    val ownUserId: String? = ownAgent?.userId ?: joiningSession?.agentUserId ?: candidate?.userId

    /** Its translation is on: shown, or on at the platform while its document lags. */
    val isOwnTranslationOn: Boolean get() = ownAgent?.shown?.isTranslating == true || ownSession?.translation?.isOn == true

    fun sessionOf(agentUserId: String): AgentCenterSession? = center.sessions.firstOrNull { it.agentUserId == agentUserId }

    /** Mine does [job] already, so a tap on its button turns it off. */
    fun isOn(job: AssistantJob): Boolean {
        val shown = ownAgent?.shown
        return when (job) {
            AssistantJob.Translation -> isOwnTranslationOn
            AssistantJob.Summary -> shown?.isSummaryArmed == true
            AssistantJob.Recording -> shown?.isRecording == true
            AssistantJob.Conversation -> shown?.isConversationActive == true
        }
    }
}

/** «I speak» and «Person next to you» (W8 § 11.4), as catalog codes. */
data class PocketPair(
    /** Null while the person has no catalog code. */
    val mine: String?,
    private val picked: String?,
) {
    /** The other's; null when none was picked. One's own isn't one: nobody has theirs translated for them. */
    val neighbour: String? = picked.takeIf { it != mine }

    /** Mine first, as Rust takes them; null until there are two. */
    val languages: List<String>? = if (mine != null && neighbour != null) listOf(mine, neighbour) else null
}

/** What an action needs the sheet for. [id] is its own, so the same twice is two. */
data class AssistantsRequest(val id: Long, val kind: Kind) {
    sealed interface Kind {
        /** The sheet at its start: it says why nothing began. */
        data object Open : Kind

        /** Which of my assistants comes, for [job]. */
        data class Choose(val job: AssistantJob) : Kind

        /** Everybody already speaks the language. */
        data object NothingToTranslate : Kind

        /** The other language of the interpreter, which then starts. */
        data object PickNeighbour : Kind
    }
}

internal val AgentCenterSession.hasFailedDelivery: Boolean get() = summary.delivery == AgentDelivery.Failed || recording.delivery == AgentDelivery.Failed
