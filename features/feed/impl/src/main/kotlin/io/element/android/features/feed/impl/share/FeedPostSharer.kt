/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.share

import androidx.annotation.StringRes
import dev.zacsweers.metro.Inject
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.appnavstate.api.ActiveRoomsHolder
import timber.log.Timber
import java.util.Locale

/**
 * Shares a post into chats (W12 § 6.10), one chat after the other: the server builds the message for each (`post_share`: the post's
 * text and its link, in the app's language), and the app sends it **as plain text**, no formatted body and no Markdown read into it, so
 * a post with `*stars*` arrives with its stars. A chat is sent to once; there is no key on the wire, so nothing here retries.
 */
@Inject
class FeedPostSharer(
    private val service: FeedService,
    private val matrixClient: MatrixClient,
    private val activeRoomsHolder: ActiveRoomsHolder,
) {
    /** [isWanted] is asked before each chat: the page was left, so no further chat is shared to. */
    suspend fun share(postId: String, roomIds: List<RoomId>, isWanted: () -> Boolean): FeedShareResult {
        var sent = 0
        var failed = 0
        val reasons = LinkedHashSet<Int>()
        for (roomId in roomIds) {
            if (!isWanted()) break
            when (val result = service.share(postId, roomId.value, Locale.getDefault().language.ifEmpty { null })) {
                is FeedResult.Success -> if (send(roomId, result.value.body)) {
                    sent++
                } else {
                    failed++
                    reasons += SpiralStrings.screen_feed_share_failed
                }
                is FeedResult.Failure -> {
                    Timber.w("Failed to share a feed post: ${result.error}")
                    failed++
                    reasons += result.error.shareWords
                }
            }
        }
        return FeedShareResult(sent = sent, failed = failed, reasons = reasons.toList())
    }

    private suspend fun send(roomId: RoomId, body: String): Boolean {
        val active = activeRoomsHolder.getActiveRoomMatching(matrixClient.sessionId, roomId)
        val room = active ?: matrixClient.getJoinedRoom(roomId) ?: return false
        return try {
            // Plain text as the server built it (W12 § 10.5): upstream's share leaves asPlainText false, which reads Markdown
            room.liveTimeline.sendMessage(body = body, htmlBody = null, intentionalMentions = emptyList(), asPlainText = true)
                .onFailure { Timber.w(it, "Failed to send a shared feed post") }
                .isSuccess
        } finally {
            if (active == null) room.destroy()
        }
    }
}

/** How a share ended: chats reached, chats refused, and why, each reason once. */
data class FeedShareResult(val sent: Int, val failed: Int, @StringRes val reasons: List<Int>)

/** Why one chat was refused. */
internal val FeedError.shareWords: Int
    get() = when (this) {
        FeedError.ShareBridgedRoom -> SpiralStrings.screen_feed_share_bridged_room
        FeedError.NotFound -> SpiralStrings.screen_feed_post_not_available_title
        else -> SpiralStrings.screen_feed_share_failed
    }
