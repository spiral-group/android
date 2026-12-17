/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.welcome

import androidx.annotation.StringRes
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The starters the welcome offers (iOS `SpiralWelcomeStarter`), each one of the assistant's tools in its chat with the person: a chat to
 * sum up, a contact to remember and a reminder need nothing someone who has just signed up doesn't have. The message is an open request
 * the assistant follows up on with a question.
 */
enum class SpiralWelcomeStarter(@StringRes val title: Int, @StringRes val message: Int) {
    Summary(SpiralStrings.notice_welcome_starter_summary, SpiralStrings.notice_welcome_starter_summary_message),
    Contact(SpiralStrings.notice_welcome_starter_contact, SpiralStrings.notice_welcome_starter_contact_message),
    Reminder(SpiralStrings.notice_welcome_starter_reminder, SpiralStrings.notice_welcome_starter_reminder_message),
}

/**
 * A starter sent in this room, kept for the room rather than by its row: a row scrolled out and back before the message's echo arrives
 * must not offer a second one.
 */
@SingleIn(RoomScope::class)
@Inject
class SpiralWelcomeStarts(private val room: JoinedRoom) {
    private val sent = MutableStateFlow(false)

    /** A starter was sent: the starters stay hidden while the timeline catches up with the message. */
    val hasSent: StateFlow<Boolean> = sent.asStateFlow()

    /**
     * Sends [message] as the person's own plain text in the room's live timeline, once for the room; false when one was sent already. The
     * send belongs to the room, not to the row that asked for it. One that fails lets the starters show again.
     */
    fun send(message: String): Boolean {
        if (!sent.compareAndSet(expect = false, update = true)) return false
        room.roomCoroutineScope.launch {
            room.liveTimeline.sendMessage(body = message, htmlBody = null, intentionalMentions = emptyList()).onFailure {
                Timber.w(it, "A welcome starter wasn't sent")
                sent.value = false
            }
        }
        return true
    }
}
