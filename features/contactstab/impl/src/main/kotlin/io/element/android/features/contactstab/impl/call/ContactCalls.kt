/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.call

import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.features.startchat.api.StartDMAction
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/** A chat that is there is found sooner, and shows no progress. */
private val progressDelay = 300.milliseconds

/** What a button of a row came to, once the direct chat is known. */
sealed interface ContactCallEnd {
    data class Call(val roomId: RoomId, val isAudio: Boolean) : ContactCallEnd

    data class OpenChat(val roomId: RoomId) : ContactCallEnd
}

/**
 * From a person to their direct chat, as «Message» on their profile finds it. With a chat the call starts at once. Without one the person
 * is asked first, with Element's own sheet ([ConfirmingStartDmWithMatrixUser]), and then the new chat opens: somebody who is only invited
 * isn't rung ([endOf], the one place that decides it). An assistant's chat is only the server's to make.
 *
 * A chat is made in the session's scope, so that turning the phone makes no second one. Nothing starts or opens by itself once the person
 * has looked away ([stop]) or gone elsewhere ([leave]).
 */
@SingleIn(SessionScope::class)
@Inject
class ContactCalls(
    private val client: MatrixClient,
    private val startDMAction: StartDMAction,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) {
    /**
     * @property userId whose chat.
     * @property makesChat the person said yes to a new chat.
     * @property isAudio what they tapped last.
     */
    private class Attempt(val userId: UserId, val makesChat: Boolean, var isAudio: Boolean)

    private val lock = Any()

    /** The chats on their way, one at most for a person, also those nobody waits for any more. */
    private val attempts = HashMap<UserId, Attempt>()

    /** The one the person waits for. */
    private var awaited: Attempt? = null
    private val mutableState = MutableStateFlow<AsyncAction<ContactCallEnd>>(AsyncAction.Uninitialized)
    val state: StateFlow<AsyncAction<ContactCallEnd>> = mutableState.asStateFlow()

    /** Nothing while another is on its way. */
    fun start(user: MatrixUser, isAudio: Boolean) = attempt(user, isAudio, makesChat = false)

    /** The person said yes to the sheet: the chat is made, and they are invited. */
    fun makeChat() {
        val asked = mutableState.value as? ConfirmingStartDmWithMatrixUser ?: return
        attempt(asked.matrixUser, isAudio = true, makesChat = true)
    }

    private fun attempt(user: MatrixUser, isAudio: Boolean, makesChat: Boolean) {
        val attempt = synchronized(lock) {
            if (awaited != null) return
            val running = attempts[user.userId]?.also { it.isAudio = isAudio }
            val attempt = running ?: Attempt(user.userId, makesChat, isAudio)
            awaited = attempt
            attempts[user.userId] = attempt
            mutableState.value = if (makesChat) AsyncAction.Loading else AsyncAction.Uninitialized
            attempt.takeIf { running == null }
        }
        sessionCoroutineScope.launch {
            delay(progressDelay)
            synchronized(lock) {
                if (awaited?.userId == user.userId && mutableState.value == AsyncAction.Uninitialized) mutableState.value = AsyncAction.Loading
            }
        }
        if (attempt == null) return
        sessionCoroutineScope.launch {
            val result = chatWith(user, attempt)
            synchronized(lock) {
                attempts -= user.userId
                if (awaited === attempt) {
                    awaited = null
                    mutableState.value = result
                }
            }
        }
    }

    /** What [state] said was taken. */
    fun reset() {
        mutableState.value = AsyncAction.Uninitialized
    }

    /**
     * The person looked away, to another app or a locked phone: what was on its way starts nothing when they come back, an hour later
     * perhaps. A question and an error stay, as they do nothing by themselves.
     */
    fun stop() = synchronized(lock) {
        awaited = null
        when (mutableState.value) {
            is AsyncAction.Loading,
            is AsyncAction.Success -> reset()
            is AsyncAction.Confirming,
            is AsyncAction.Failure,
            AsyncAction.Uninitialized -> Unit
        }
    }

    /** The person went to another side, tab or screen. A chat that is being made is made. */
    fun leave() = synchronized(lock) {
        awaited = null
        reset()
    }

    private suspend fun chatWith(user: MatrixUser, attempt: Attempt): AsyncAction<ContactCallEnd> {
        val action = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        return runCatchingExceptions {
            startDMAction.execute(matrixUser = user, createIfDmDoesNotExist = attempt.makesChat, actionState = action)
            when (val end = action.value) {
                is AsyncAction.Success -> AsyncAction.Success(endOf(end.data, attempt))
                is AsyncAction.Failure -> AsyncAction.Failure(end.error)
                is AsyncAction.Confirming -> end
                AsyncAction.Loading,
                AsyncAction.Uninitialized -> AsyncAction.Failure(IllegalStateException("No chat"))
            }
        }.getOrElse { AsyncAction.Failure(it) }
    }

    /**
     * Whether the chat is called or opened. Called only when both sides are known to have joined it: this very person is asked about, as
     * numbers can't tell who is there (an assistant may have stayed where they left). Anything else would ring nobody: they are still
     * invited, they left, the chat was just made, it is an invite of one's own, or it can't be told. As the history's rule in Rust.
     */
    private suspend fun endOf(roomId: RoomId, attempt: Attempt): ContactCallEnd {
        val areBothIn = !attempt.makesChat && client.getRoom(roomId)?.use { room ->
            room.info().currentUserMembership == CurrentUserMembership.JOINED &&
                room.getUpdatedMember(attempt.userId).getOrNull()?.membership == RoomMembershipState.JOIN
        } == true
        return if (areBothIn) ContactCallEnd.Call(roomId, attempt.isAudio) else ContactCallEnd.OpenChat(roomId)
    }
}
