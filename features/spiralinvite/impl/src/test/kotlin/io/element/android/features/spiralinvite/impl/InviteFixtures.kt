/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.InviteResponse
import io.element.android.libraries.agentplatform.api.model.InvitedByResponse
import io.element.android.libraries.agentplatform.api.model.JoinedEntry
import io.element.android.libraries.agentplatform.api.model.JoinedResponse
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.awaitCancellation
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal val FIRST_JOINED = Instant.parse("2026-12-26T10:00:00Z")

/** Person [index] of those who came, the newest is 0; each an hour before the last. */
internal fun personId(index: Int) = UserId("@person$index:spiral.md")

internal fun offline() = AgentPlatformResult.Failure(AgentPlatformError.Network("offline", mayHaveBeenSent = false))

/** The platform's side of the invite: how many came, by a link with a limit or without, and what fails. */
internal class InvitePlatform(
    var came: Int,
    var isUnlimited: Boolean = true,
    /** The link's seats: also those of people whose account is gone. */
    var used: Int = came,
    // As the server has it: an unlimited link says ten seats more than are taken; one put back to ten never fewer than are taken
    private val maxUses: Int? = null,
    private val pageSize: Int = 50,
) {
    /** Whose link the person came by. */
    var inviter: UserId? = null

    /** A server that says nothing of `unlimited` and `total`: both are optional. */
    var isWithoutNewFields = false

    var isLinkFailing = false
    var isJoinedFailing = false

    /** Cursors are malformed to the server: `400`, whose advice is to start from the first page. */
    var isRefusingCursors = false

    /** The cursors asked for, `null` for the first page. */
    val pagesAsked = mutableListOf<String?>()

    /** Set to answer a page of its own. */
    var page: ((cursor: String?) -> JoinedResponse)? = null

    val client = FakeAgentPlatformClient(
        me = FakeMeApi(
            getMyInviteResult = { if (isLinkFailing) offline() else AgentPlatformResult.Success(invite()) },
            getInvitedByResult = { AgentPlatformResult.Success(InvitedByResponse(welcomeOwed = false, inviterUserId = inviter?.value)) },
            listJoinedResult = { cursor, _ ->
                pagesAsked += cursor
                when {
                    isJoinedFailing -> offline()
                    isRefusingCursors && cursor != null -> AgentPlatformResult.Failure(AgentPlatformError.Http(status = 400))
                    else -> AgentPlatformResult.Success(page?.invoke(cursor) ?: joined(from = cursor?.toInt() ?: 0))
                }
            },
        )
    )

    private fun invite() = InviteResponse(
        maxUses = maxUses ?: if (isUnlimited) used + 10 else maxOf(10, used),
        token = "Qz8Hf72Kd91",
        url = "https://spiral.md/join/Qz8Hf72Kd91",
        used = used,
        unlimited = isUnlimited.takeUnless { isWithoutNewFields },
    )

    private fun joined(from: Int): JoinedResponse {
        val end = (from + pageSize).coerceAtMost(came)
        return JoinedResponse(
            joined = (from until end).map { joinedEntry(it) },
            nextCursor = end.takeIf { it < came }?.toString(),
            total = came.toLong().takeUnless { isWithoutNewFields },
        )
    }
}

internal fun joinedEntry(index: Int) = JoinedEntry(joinedAt = FIRST_JOINED - index.hours, userId = personId(index).value)

/** Everybody's profile but those of [withoutProfile] can be read; [profilesRead] has who was asked for. */
internal class ProfilesClient(
    private val withoutProfile: MutableSet<UserId> = mutableSetOf(),
    private val delegate: FakeMatrixClient = FakeMatrixClient(),
) : MatrixClient by delegate {
    val profilesRead = mutableListOf<UserId>()

    /** Reads that ended with whoever asked, without an answer. */
    val profilesGivenUp = mutableListOf<UserId>()

    /** No answer while it is set. */
    var isSilent = false

    fun allowAll() = withoutProfile.clear()

    override suspend fun getProfile(userId: UserId): Result<MatrixUser> {
        profilesRead += userId
        if (isSilent) {
            try {
                awaitCancellation()
            } finally {
                profilesGivenUp += userId
            }
        }
        return if (userId in withoutProfile) Result.failure(IllegalStateException("no profile")) else Result.success(personOf(userId))
    }
}

internal fun personOf(userId: UserId) = MatrixUser(userId, "Name of ${userId.value}")
