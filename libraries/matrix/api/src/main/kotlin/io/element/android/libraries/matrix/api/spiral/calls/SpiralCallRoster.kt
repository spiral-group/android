/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.calls

/** The call's own link to the media server, as LiveKit has it: not the room's sync, nor the phone's network. */
enum class SpiralCallLink {
    /** Not up: the call is being joined, or joined again after a drop, which Rust tells apart. */
    Connecting,
    Up,

    /** Down after it was up, however full its roster still looks. */
    Reconnecting,
}

/**
 * Who is effectively in the call (`spiral_call_roster`): what everything the call shows is read from. An assistant that only the transport
 * lost, for a moment, is still in it. It is Rust's own answer and is given back to Rust whole, wherever a rule asks for the call's roster;
 * nothing about audio is decided from it.
 */
interface SpiralCallRoster {
    /** The link as the call has it: [SpiralCallLink.Connecting] only before it was first up. */
    val link: SpiralCallLink

    /** The Matrix user IDs of the call's assistants, sorted. */
    val agents: List<String>

    /** The same assistants with the same documents, whatever changed among the people, their languages and the link. */
    fun hasSameAgents(other: SpiralCallRoster): Boolean
}
