/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.collections.immutable.ImmutableList

/**
 * Room details as Spiral draws them (A16-2, W10 § 7.2): Element's state with what is ours.
 *
 * `showsBody`: the rows a right decides are known, or long enough was waited (W10 § 1 rule 3): before, the page draws no rows,
 * so that none appears late; after a slow read, the rows still waiting hold their places as placeholders.
 * `isNotificationModeKnown`: the room's notification mode was read; until then Mute and the Notifications row are disabled.
 * `isAgentChat`: a direct chat with an agent, from its first frame: its sound slot may become the agent's Settings, whose room it keeps.
 * `agentsCount`: a group's agents (A20), `null` until read; the Agents row is there from the first frame, its number comes when read.
 * `peopleCount`: a group's joined people, the members its hint names left out ([io.element.android.libraries.spiralrules.people.PeopleCount]);
 * `null` until its members are read and in a direct chat. People's row and the header's line hold their places without it.
 * `presence`: a direct chat's other side's presence, an owner's paused agent marked so (W10 § 7.5); `null` while not known, and in a group.
 * `hasPresenceLine`: a direct chat's other side has a line for their presence: known, and not whom Rust calls a bridge's bot or puppet.
 */
data class SpiralRoomDetailsState(
    val details: RoomDetailsState,
    val showsBody: Boolean,
    val ownAgent: OwnAgentSlot,
    val isAgentChat: Boolean,
    val actions: ImmutableList<RoomAction>,
    val isNotificationModeKnown: Boolean,
    val securityFacts: ImmutableList<SecurityFact>,
    val end: RoomEnd,
    val showsDebugInfo: Boolean,
    val agentsCount: Int?,
    val peopleCount: Long?,
    val presence: Presence?,
    val hasPresenceLine: Boolean,
)
