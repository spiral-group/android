/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

/**
 * «People» counts people (operator, 2026-12-04, iOS the same): this server's agents are in the Agents row, so a room's member count
 * and member list leave out the members the room's member hint `io.element.functional_members` names (MSC4171), the rule that leaves
 * them out of the room's name (docs/DESIGNS/assistants-functional-members.md). An agent the hint doesn't name, as in an owner's chat
 * with their agent or an old room whose hint it couldn't write, is counted, as the room's name counts it.
 */
object PeopleCount {
    /**
     * How many of a room's [joined] members are people, [isServiceMember] being the hint's answer for one. Null while the members aren't
     * read ([joined] null), and while the list holds less than half of the server's [joinedMembersCount]: such a list comes from the
     * timeline's membership events and is wrong (Element's member list waits for the same). The server's count includes agents, so it is
     * never shown in the list's place.
     */
    fun <T> of(joined: List<T>?, joinedMembersCount: Long, isServiceMember: (T) -> Boolean): Long? {
        if (joined == null || joined.size < joinedMembersCount / 2) return null
        return joined.count { !isServiceMember(it) }.toLong()
    }
}
