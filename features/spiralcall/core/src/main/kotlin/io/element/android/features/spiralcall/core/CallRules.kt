/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import io.element.android.libraries.spiralrules.people.SpiralAgentId

/** Who a call is with (W7 § 1, iOS `NativeCallScope`). */
enum class CallScope { DIRECT, ASSISTANT, GROUP }

/** What a fresh call sends to the room. Joining or answering sends nothing. */
enum class FreshCall { RING, NOTIFICATION }

/** A private room up to this many members (without its service members) rings; a bigger one gets a notification. */
const val RING_MEMBER_LIMIT = 8

/**
 * The user id of an SFU identity, `<mxid>:<device>`: cut at the second colon; with fewer than two, the whole string.
 * A server name with a port breaks it, as on iOS (`NativeCallStateDerivation.userID(fromIdentity:)`); ours have none.
 */
fun userId(identity: String): String {
    val first = identity.indexOf(':')
    if (first < 0) return identity
    val second = identity.indexOf(':', first + 1)
    return if (second < 0) identity else identity.substring(0, second)
}

/** The LiveKit participant attribute an agent publishes its state document in (ADR-0094 A.6): given to Rust as it is, never read here. */
const val AGENT_STATE_ATTRIBUTE = "spiral.agent.state"

/** One of this server's agents: an agent of another server is a person in a call (ADR-0082's exclusive namespaces). */
fun isAgent(userId: String, ownUserId: String): Boolean = SpiralAgentId.isLocalAgent(userId, ownUserId)

/**
 * How many of this server's agents the room's member hint `io.element.functional_members` names that have joined (iOS
 * `NativeCallConfiguration.activeAgentHintsCount`): the call's scope and the ring limit leave them out (docs/DESIGNS/
 * assistants-functional-members.md § 5). Only this server's agents: a person a member wrote into the hint is still a person here, and an
 * agent the hint doesn't name counts as a person, as in the room's name. [joinedMemberIds]: the joined members once the member list is
 * loaded, else null. Without them a room that isn't a DM counts none, so it rings too few, never too many, and a hint naming made-up
 * agents can't widen the ring (the rule iOS and Android share); a DM takes the SDK's [activeServiceMembersCount], hinted members joined,
 * invited or without a member event, held to the hinted agents, for its scope.
 */
fun activeAgentHints(
    isDm: Boolean,
    serviceMembers: List<String>,
    activeServiceMembersCount: Int,
    joinedMemberIds: List<String>?,
    ownUserId: String,
): Int {
    val hintedAgents = serviceMembers.filter { isAgent(it, ownUserId) }.toSet()
    return when {
        joinedMemberIds != null -> joinedMemberIds.count { it in hintedAgents }
        isDm -> minOf(activeServiceMembersCount, hintedAgents.size)
        else -> 0
    }
}

/**
 * The call's scope (iOS `NativeCallConfiguration.scope`). [otherMemberIds]: the joined members other than me once the
 * member list is loaded, else the room's heroes. When every other member who joined is an agent, the call is with the
 * assistant; a DM with a person whose agent sits in the room stays [CallScope.DIRECT].
 */
fun callScope(
    isDm: Boolean,
    joinedMembers: Int,
    activeServiceMembers: Int,
    otherMemberIds: List<String>,
    ownUserId: String,
): CallScope {
    if (!isDm) return CallScope.GROUP
    val humansBesidesMe = joinedMembers - activeServiceMembers - 1
    if (activeServiceMembers > 0 && humansBesidesMe <= 0) return CallScope.ASSISTANT
    val othersJoined = joinedMembers - 1
    val otherAgents = otherMemberIds.count { isAgent(it, ownUserId) }
    val othersAreAgents = otherAgents == otherMemberIds.size
    return if (othersJoined > 0 && othersAreAgents && othersJoined <= otherAgents) CallScope.ASSISTANT else CallScope.DIRECT
}

/**
 * What a fresh call sends (ADR-0079 D3): a DM and a small private room ring; a public room, a space or a big group get
 * a notification. [members]: joined members minus the active service members. An unknown privacy is not private.
 */
fun freshCall(isDm: Boolean, isSpace: Boolean, isPrivate: Boolean?, members: Int): FreshCall = when {
    isDm -> FreshCall.RING
    !isSpace && isPrivate == true && members <= RING_MEMBER_LIMIT -> FreshCall.RING
    else -> FreshCall.NOTIFICATION
}

/** The longest an incoming ring may last. The core's own ring is about 30 s; this is only the cap (W7 § 0.1). */
const val MAX_RING_MS = 90_000L

/**
 * How long an incoming ring still rings, from two server timestamps of the ring event: the device's clock stays out,
 * and transit time is not subtracted (W7 § 8.2.1, iOS `NotificationHandler`). Zero or less is a missed call.
 */
fun ringRemainingMs(eventTs: Long, expirationTs: Long): Long = minOf(expirationTs - eventTs, MAX_RING_MS)

/**
 * What a ring is called everywhere the person sees it (iOS `ringDisplayName`): the person for a DM, «Room — Person» for
 * a group, the plain name when the two are equal or the room has none.
 */
fun ringTitle(isDm: Boolean, roomName: String?, callerName: String): String =
    if (isDm || roomName == null || roomName == callerName) callerName else "$roomName — $callerName"
