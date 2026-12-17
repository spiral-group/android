/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.share

import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.designsystem.utils.snackbar.toSnackbarMessage
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One share page's sends (W12 § 6.10): started once, whatever the picker confirms again; each chat in turn, in the session's scope so
 * that no send is cut in half; [stop] (the page went) means no further chat. Then why any chat was refused, and how it ended.
 */
class FeedShares(
    private val postId: String,
    private val sharer: FeedPostSharer,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val sessionScope: CoroutineScope,
    private val onDone: () -> Unit,
) {
    private val started = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)

    private val _isSharing = MutableStateFlow(false)
    val isSharing: StateFlow<Boolean> = _isSharing

    fun start(roomIds: List<RoomId>) {
        // Sent once: a second confirm, or one after the end, sends nothing
        if (roomIds.isEmpty() || !started.compareAndSet(false, true)) return
        _isSharing.value = true
        sessionScope.launch {
            val result = sharer.share(postId, roomIds) { !stopped.get() }
            result.reasons.forEach { snackbarDispatcher.post(SnackbarMessage(it)) }
            // Left before the first chat: nothing was shared, and nothing to say
            if (result.sent > 0 || result.failed > 0) snackbarDispatcher.post(summary(result))
            _isSharing.value = false
            if (!stopped.get()) onDone()
        }
    }

    fun stop() = stopped.set(true)

    /** "Shared to 2 chats", or both counts when some chats couldn't be shared to. */
    private fun summary(result: FeedShareResult): SnackbarMessage = if (result.failed > 0) {
        SpiralSnackbarText.Formatted(
            SpiralStrings.screen_feed_shared_partly,
            listOf(
                SpiralSnackbarText.Plural(SpiralPlurals.screen_feed_shared_partly_sent, result.sent),
                SpiralSnackbarText.Plural(SpiralPlurals.screen_feed_shared_partly_failed, result.failed),
            ),
        )
    } else {
        SpiralSnackbarText.Plural(SpiralPlurals.screen_feed_shared, result.sent)
    }.toSnackbarMessage()
}
