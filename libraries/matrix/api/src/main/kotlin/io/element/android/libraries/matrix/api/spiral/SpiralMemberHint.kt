/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

/**
 * A room's member hint `io.element.functional_members` (MSC4171) as the SDK reads it: the members that aren't people, which room names,
 * heroes and counts leave out (docs/DESIGNS/assistants-functional-members.md).
 *
 * [serviceMembers]: the user ids the hint names, as written; anyone at the room's moderators' level may write any of them.
 * [activeServiceMembersCount]: how many of them are joined or invited, or have no member event stored at all (so a made-up id counts), counted
 * again by the SDK after every sync. Not to be trusted alone for who is in the room.
 */
data class SpiralMemberHint(
    val serviceMembers: List<String> = emptyList(),
    val activeServiceMembersCount: Long = 0,
)
