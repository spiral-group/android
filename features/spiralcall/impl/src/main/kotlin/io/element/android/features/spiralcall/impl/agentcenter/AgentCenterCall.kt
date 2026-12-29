/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob

/**
 * What the Agent Center needs of its call. Called on the Agent Center's own thread, one call after another: hand it over to the call's
 * and return. What it asks of the [AgentCenter] in turn is queued, so it may be asked from in here.
 */
interface AgentCenterCall {
    /**
     * Reads the members' languages and the chat's translation tool again, keeping what was known of one that can't be read. Whether both
     * were read. Cancelled when the call ends.
     */
    suspend fun refreshTranslationFacts(): Boolean

    /** «Try again» on a failed move into my [language]: [AgentCenter.setTranslation] of [sessionId] for it, with what else the call does then. */
    fun moveTranslationToMyLanguage(sessionId: String, language: String)

    /** «Try again»: toggles the job as a tap on its button does. */
    fun toggleJob(job: AssistantJob)

    /**
     * What was [asked] of the [AgentCenter] ended: once for each [AgentCenterAsk], those still running at [AgentCenter.stop] included; one
     * asked after it never ends. Not [isDone] means only that nothing follows it, not that it failed: what failed, and what still runs, is in
     * the snapshot.
     */
    fun onEnded(asked: AgentCenterAsk, action: AgentCenterAction, isDone: Boolean)

    /** An «Undo» of the chat's «Call translation» came to nothing: the translation may go on, on the person's limit. */
    fun onUndoFailed()
}

/**
 * One thing asked of an [AgentCenter], to know its end by: the same action can be asked for twice before either ends. Whoever asks makes it,
 * and so knows it before it can end.
 */
class AgentCenterAsk
