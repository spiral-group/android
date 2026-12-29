/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.calls

/**
 * Whom a call is with, whether they have answered it, and whether it is over (`spiral_call_party`, the same for iOS and Android): one rule for
 * a call with people and for one with assistants alone.
 */
data class SpiralCallParty(
    /**
     * The agents the call is with, for its name and picture; empty in one with people. It may change until the chat's members and my list of
     * agents are read.
     */
    val agents: List<String> = emptyList(),
    /** The call is with my own assistant, and no other agent is in the chat: the interpreter's page is for it alone. */
    val areOwn: Boolean = false,
    /** Somebody it is with is here, or may still be arriving: who joined a call and found nobody doesn't give up on it meanwhile. */
    val mayBeHere: Boolean = false,
    /** Somebody it is with has answered it, once and for good; from the start in a call I joined. */
    val isAnswered: Boolean = false,
    /** It was answered, and nobody it is with is here any more. Never while it rings. */
    val isOver: Boolean = false,
)

/** The chat of a call with nobody but assistants. Whole lists: who of them is an agent, and whose, is Rust's to tell. */
data class SpiralAssistantChat(
    /** The members who joined; null while they aren't loaded, never a part of them. */
    val joined: List<String>?,
    /** Whoever the room names until then: its service members and its heroes. */
    val hinted: List<String>,
)

/** Somebody on the media server but me, also one whose membership ended and whose connection is still there. */
data class SpiralCallConnection(
    val identity: String,
    /** LiveKit says it is an agent. */
    val isAgent: Boolean,
    /** Their microphone or camera is on, or they speak. */
    val hasLiveMedia: Boolean,
    /** Their media is let in: their membership is known, and in an encrypted call their key. */
    val isAuthorized: Boolean,
)
