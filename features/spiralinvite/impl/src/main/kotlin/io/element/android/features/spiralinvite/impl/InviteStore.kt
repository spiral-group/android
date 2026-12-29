/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import timber.log.Timber

/**
 * What Invite to Spiral and Everyone you invited have read of an unlimited link, for the session: a page opened again, or come back to from a
 * profile, shows it at once at its final size while it is read anew. Nothing of a link with seats is here: its page is read from nothing each
 * time. The reads are the pages' own and end with them; all of it is on the main thread.
 */
@SingleIn(SessionScope::class)
@Inject
class InviteStore(
    private val platform: AgentPlatformClient,
    private val matrixClient: MatrixClient,
) {
    /** The person's unlimited link, read and checked. */
    var link: InviteLink? = null
        private set

    /** Whose link the person came by. */
    var invitedBy: MatrixUser? = null
        private set

    /** `null` until a first page was read. */
    var joined: JoinedPeople? by mutableStateOf(null)
        private set

    /** The next read is of the first page: the list was opened again, or the server refused [JoinedPeople.nextCursor] as malformed. */
    private var startsAnew = false

    private val profiles = mutableStateMapOf<UserId, MatrixUser>()
    private val reading = mutableSetOf<UserId>()
    private val unread = mutableSetOf<UserId>()
    private val profileReads = Semaphore(MAX_PROFILE_READS)

    /** `null` until it was read; whose read failed is there by their id alone. */
    fun userOf(userId: UserId): MatrixUser? = profiles[userId]

    fun keep(link: InviteLink, invitedBy: MatrixUser?) {
        this.link = link
        this.invitedBy = invitedBy
    }

    /** The link has seats, whatever it was before. */
    fun clear() {
        link = null
        invitedBy = null
        joined = null
    }

    /**
     * The newest people, and the profiles of the first [faces]. A list already shown is replaced once those are read, so that no face on
     * screen blinks. `false` when the list couldn't be read: what was shown stays.
     */
    suspend fun readNewest(faces: Int): Boolean {
        val page = readPage(cursor = null) ?: return false
        val isFirst = joined == null
        if (isFirst) joined = page
        coroutineScope {
            page.people.take(faces).forEach { launch { readProfile(it.userId, isAgain = true) } }
        }
        if (!isFirst) joined = page
        startsAnew = false
        return true
    }

    /** What is shown was read before: [readNext] asks for the first page. */
    fun startAnew() {
        startsAnew = true
    }

    /**
     * The page after what is shown, or the first one. `false` when it couldn't be read. The first page read over a list ([startsAnew]):
     * whoever is new goes on top of the people shown, and the pages go on from there.
     */
    suspend fun readNext(): Boolean {
        val shown = joined
        val isFirst = startsAnew || shown == null
        if (!isFirst && shown?.nextCursor == null) return true
        val page = readPage(cursor = shown?.nextCursor.takeUnless { isFirst }) ?: return false
        val now = joined
        when {
            now == null -> joined = page
            isFirst -> joined = page.above(now)
            // Else the list was read anew from the top meanwhile: this page belongs under the one that is gone
            now == shown -> joined = now.followedBy(page)
        }
        if (isFirst) startsAnew = false
        return true
    }

    /** A person in sight. Read once for the session, and again after a failure or when [isAgain]. */
    suspend fun readProfile(userId: UserId, isAgain: Boolean = false) {
        val isRead = userId in profiles && userId !in unread
        if (isRead && !isAgain) return
        if (!reading.add(userId)) return
        try {
            val profile = profileReads.withPermit { matrixClient.getProfile(userId) }.getOrNull()
            if (profile != null) {
                profiles[userId] = profile
                unread -= userId
            } else if (userId !in profiles) {
                profiles[userId] = MatrixUser(userId)
                unread += userId
            }
        } finally {
            reading -= userId
        }
    }

    /** Who is there by their id alone, as their profile's read failed: again, all of them. */
    suspend fun readFailedProfiles() = coroutineScope {
        unread.toList().forEach { launch { readProfile(it) } }
    }

    private suspend fun readPage(cursor: String?): JoinedPeople? {
        val answer = runCatchingExceptions { platform.me.listJoined(cursor = cursor) }.getOrNull()
        if (answer !is AgentPlatformResult.Success) {
            val error = (answer as? AgentPlatformResult.Failure)?.error
            Timber.tag(TAG).w("Could not read who joined: ${error?.message}")
            if (cursor != null && cursor == joined?.nextCursor && (error as? AgentPlatformError.Http)?.status == HTTP_BAD_REQUEST) startsAnew = true
            return null
        }
        return answer.value.toJoinedPeople()
    }

    private companion object {
        const val TAG = "SpiralInvite"
        const val HTTP_BAD_REQUEST = 400

        /** At once. */
        const val MAX_PROFILE_READS = 4
    }
}
