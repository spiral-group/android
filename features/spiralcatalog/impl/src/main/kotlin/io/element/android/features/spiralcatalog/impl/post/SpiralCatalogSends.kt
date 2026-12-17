/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * The catalogue's Sends that are running, one per room, kept above the page (`ANDROID-PLAN.md` I7b; RELEASE-1.0.5). A font-size or
 * language change recreates the page while its Send goes on in the room's scope; the new page reads from here that it runs, and whether
 * the room's resolve sheet is asking for it, so Send stays off, and takes over the hand-back, so the catalogue still closes when the post is
 * in. The page that started it keeps the hand-back otherwise, Back to the catalogue included, as before. A process that dies takes its Sends
 * with it: nothing is restored, so Send is never left off with nothing running.
 */
@SingleIn(AppScope::class)
@Inject
class SpiralCatalogSends {
    data class Key(val sessionId: SessionId, val roomId: RoomId)

    /** One Send: what [finish] and [asking] name, so an ended Send never touches one started after it. */
    class Running internal constructor(internal var handBack: (roomName: String, postId: EventId) -> Unit)

    private data class Entry(val send: Running, val isAsking: Boolean = false)

    private val running = MutableStateFlow<Map<Key, Entry>>(emptyMap())

    fun isRunningNow(key: Key): Boolean = key in running.value

    fun isAskingNow(key: Key): Boolean = running.value[key]?.isAsking == true

    fun isRunning(key: Key): Flow<Boolean> = running.map { key in it }.distinctUntilChanged()

    /** The room's resolve sheet is asking for its Send: «Publishing…» gives way to it, on whichever page is in front. */
    fun isAsking(key: Key): Flow<Boolean> = running.map { it[key]?.isAsking == true }.distinctUntilChanged()

    /** Starts the room's Send, handing back to [handBack] unless a page takes it over; null while one already runs there. */
    fun start(key: Key, handBack: (roomName: String, postId: EventId) -> Unit): Running? {
        var started: Running? = null
        running.update { sends ->
            if (key in sends) {
                sends
            } else {
                Running(handBack).let {
                    started = it
                    sends + (key to Entry(it))
                }
            }
        }
        return started
    }

    /** A page of the room composed while its Send runs (a recreated one): the hand-back is now its. */
    fun takeOver(key: Key, handBack: (roomName: String, postId: EventId) -> Unit) {
        running.value[key]?.send?.handBack = handBack
    }

    fun asking(key: Key, send: Running, isAsking: Boolean) {
        running.update { sends ->
            val entry = sends[key]?.takeIf { it.send === send } ?: return@update sends
            sends + (key to entry.copy(isAsking = isAsking))
        }
    }

    /** The room's [send] ended, or never ran; [published] is where the post went, null when it didn't go. Once per Send. */
    fun finish(key: Key, send: Running, published: Pair<String, EventId>?) {
        var ended = false
        running.update { sends ->
            ended = sends[key]?.send === send
            if (ended) sends - key else sends
        }
        if (ended) published?.let { (roomName, postId) -> send.handBack(roomName, postId) }
    }
}
