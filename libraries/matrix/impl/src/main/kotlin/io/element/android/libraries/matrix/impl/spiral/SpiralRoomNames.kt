/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.impl.room.RoomInfoMapper
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.NotificationRoomInfo
import org.matrix.rustcomponents.sdk.SpiralEmptyChat
import org.matrix.rustcomponents.sdk.spiralEmptyChat
import org.matrix.rustcomponents.sdk.use
import org.matrix.rustcomponents.sdk.RoomInfo as RustRoomInfo

/** What a chat nobody else is in is called. The SDK's own name for one is English in every language. */
fun interface SpiralRoomNames {
    /**
     * The chat's name in the reader's language when [displayName], the SDK's, says that nobody else is in it; null when it is to be shown as
     * it is. [rawName] and [canonicalAlias] are the same chat's: a raw name that couldn't be read is never asked about as null, as a group
     * somebody called «Empty Room» would be told as empty.
     */
    fun emptyChat(displayName: String, rawName: String?, canonicalAlias: String?): String?

    /** The reader switched language: names are worded again. */
    val changes: Flow<Unit> get() = emptyFlow()
}

/** Which chat is empty is Rust's to tell (`spiral_empty_chat`), the words are Spiral's strings. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class RustSpiralRoomNames(
    @ApplicationContext private val context: Context,
    language: SpiralStringsLanguage,
) : SpiralRoomNames {
    override fun emptyChat(displayName: String, rawName: String?, canonicalAlias: String?): String? =
        when (val chat = spiralEmptyChat(displayName, rawName, canonicalAlias)) {
            null -> null
            SpiralEmptyChat.NobodyKnown -> context.getString(SpiralStrings.common_empty_chat)
            is SpiralEmptyChat.Was -> context.getString(SpiralStrings.common_empty_chat_was, chat.names)
        }

    override val changes: Flow<Unit> = language.changes.map { }
}

/** The room's info at each change, and the last one again in the language the reader switched to. */
internal fun Flow<RustRoomInfo>.mapped(mapper: RoomInfoMapper): Flow<RoomInfo> =
    combine(this, mapper.roomNames.changes.onStart { emit(Unit) }) { info, _ -> mapper.map(info) }

/** The name of a notification's chat. Its own record has no raw name, so the chat is asked; without an answer the name stays as it is. */
internal fun SpiralRoomNames.ofNotification(client: Client, roomId: RoomId, info: NotificationRoomInfo): String {
    if (info.isSpace) return info.displayName
    return runCatchingExceptions {
        client.getRoom(roomId.value)?.use { room -> emptyChat(info.displayName, room.rawName(), info.canonicalAlias) }
    }.getOrNull() ?: info.displayName
}
