/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.spiralcall.impl.chattool.ChatWords
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup

/** Which of my assistants comes to the calls of one chat, when I have several; the device keeps it. */
interface PickedAssistant {
    /** Its id; null when none was picked. */
    suspend fun read(): String?

    suspend fun keep(agentId: String)
}

/** The picks of every chat, gone with their account. */
fun interface PickedAssistants {
    fun of(sessionId: SessionId, roomId: RoomId): PickedAssistant
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<PickedAssistants>())
@ContributesIntoSet(AppScope::class, binding = binding<SessionRemovalCleanup>())
class DataStorePickedAssistants(
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
) : PickedAssistants, SessionRemovalCleanup {
    private val words = ChatWords(preferenceDataStoreFactory, name = "spiral_picked_assistants", what = "picked assistant")

    override suspend fun onSessionRemoved(userId: String) = words.onSessionRemoved(userId)

    override fun of(sessionId: SessionId, roomId: RoomId): PickedAssistant = object : PickedAssistant {
        override suspend fun read(): String? = words.read(sessionId, roomId).getOrNull()

        override suspend fun keep(agentId: String) {
            words.keep(sessionId, roomId, agentId)
        }
    }
}
