/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob

/** What a call's screen asks of the assistants in it. From any thread; what came of it is in [CallAssistantsState]. */
interface CallAssistantControls {
    /** The sheet opened: everything is read again. */
    fun sheetOpened()

    /** It closed: what failed was seen. */
    fun sheetClosed()

    /** «Try again» on assistants that couldn't be read. */
    fun readAgain()

    /** The screen is seen again: what came due meanwhile runs. */
    fun cameBack()

    /**
     * Turns [job] of [agentUserId] on or off, once: nothing when it is so already, or when the buttons are another assistant's of mine by
     * then ([CallAssistantsState.ownUserId]). With none of mine in the call, one comes for it; turning off never brings one.
     */
    fun set(job: AssistantJob, isOn: Boolean, agentUserId: String?)

    /** Starts my assistant's translation into my language, or says in the sheet why it can't. */
    fun startTranslation()

    fun stopTranslation()

    /** «Undo» on the chat's «Call translation»: the translation of mine it turned on goes off for this call, and the original is heard. */
    fun undoChatTool()

    /** «Translate into …»: [language] becomes mine, and my translation moves to it. */
    fun translateInto(language: String)

    /** «Continue» on a translation that stopped: mine makes [language], which becomes mine. */
    fun continueTranslation(language: String)

    /** «Try again» on a refused write of [job]. */
    fun tryAgain(job: AssistantJob)

    /** [agentId] is the assistant for this chat from now on, and comes for [job]. */
    fun pick(agentId: String, job: AssistantJob)

    /**
     * [language] is the other's of the interpreter from now on, in the call with my assistant alone: the interpreter starts with it, or
     * moves to it. One that talks stops talking first.
     */
    fun pickNeighbour(language: String)

    /** Removes an assistant of mine from the call, or cancels its join. */
    fun remove(sessionId: String)

    fun resume(agentId: String)

    /** Somebody else's assistant leaves the chat, by my own client. */
    fun removeFromChat(agentUserId: String)

    /** The screen opened what [AssistantsRequest] [id] asked. */
    fun requestTaken(id: Long)
}
