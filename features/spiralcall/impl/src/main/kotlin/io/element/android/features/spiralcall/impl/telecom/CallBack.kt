/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.telecom.TelecomManager
import androidx.annotation.StringRes
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.sessionstorage.api.SessionStore
import timber.log.Timber
import java.util.UUID
import io.element.android.libraries.spiral.strings.R as SpiralR

/** What a redial from the system's call log comes to (T3, § 3; operator Q4 (a): it starts the call at once). */
sealed interface CallBack {
    /** The call is started again, as Call in the room starts it. */
    data class Start(val target: CallBackTarget) : CallBack

    /** No call: the app opens with [message]. */
    data class Explain(val message: CallBackMessage) : CallBack

    /** Not a redial (any other action): nothing opens. */
    data object Refused : CallBack
}

/** Why a redial started nothing, as the person reads it. */
enum class CallBackMessage(@StringRes val text: Int) {
    /** The row isn't one we kept (older than the last 500, from before the integration was turned off), or our table can't be read. */
    UNKNOWN_CALL(SpiralR.string.screen_call_back_open_chat),

    /** The call's account isn't signed in on this phone any more. */
    SIGNED_OUT(SpiralR.string.screen_call_back_sign_in_to_account),

    /** The person left the call's room. */
    CHAT_LEFT(SpiralR.string.screen_call_back_chat_left),
}

/** The call's room, for a redial. */
interface CallBackRooms {
    suspend fun isSignedIn(sessionId: SessionId): Boolean

    /** Whether the account is in the room now; null when that can't be said (the account doesn't open). */
    suspend fun isJoined(sessionId: SessionId, roomId: RoomId): Boolean?
}

/**
 * The redial [action] with [uuid] asks for: only `ACTION_CALL_BACK` is one (`android-intent-security`), and it names nothing but a
 * UUID Telecom gave one of our calls. Whatever the dialer sends, the call it starts is the one we kept under that UUID: its account and
 * room, whatever the book says now. An account signed out meanwhile loses its kept calls here too.
 */
suspend fun callBackOf(action: String?, uuid: String?, table: CallBackTable, rooms: CallBackRooms): CallBack {
    if (action != TelecomManager.ACTION_CALL_BACK) return CallBack.Refused
    val callId = uuid?.takeIf(::isUuid) ?: return CallBack.Explain(CallBackMessage.UNKNOWN_CALL)
    val target = table.find(callId).getOrElse {
        Timber.w("The calls' redials couldn't be read: %s", it.javaClass.simpleName)
        null
    } ?: return CallBack.Explain(CallBackMessage.UNKNOWN_CALL)
    if (!rooms.isSignedIn(target.sessionId)) {
        table.clearSession(target.sessionId)
        return CallBack.Explain(CallBackMessage.SIGNED_OUT)
    }
    return when (rooms.isJoined(target.sessionId, target.roomId)) {
        true -> CallBack.Start(target)
        false -> CallBack.Explain(CallBackMessage.CHAT_LEFT)
        null -> CallBack.Explain(CallBackMessage.UNKNOWN_CALL)
    }
}

private fun isUuid(value: String): Boolean = runCatchingExceptions { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)

@ContributesBinding(AppScope::class)
class MatrixCallBackRooms(
    private val matrixClientProvider: MatrixClientProvider,
    private val sessionStore: SessionStore,
) : CallBackRooms {
    override suspend fun isSignedIn(sessionId: SessionId): Boolean = sessionStore.getSession(sessionId.value) != null

    override suspend fun isJoined(sessionId: SessionId, roomId: RoomId): Boolean? {
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return null
        // A room the account never had, or forgot, is one it left
        val room = client.getRoom(roomId) ?: return false
        return room.use { it.roomInfoFlow.value.currentUserMembership == CurrentUserMembership.JOINED }
    }
}
