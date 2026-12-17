/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * One interactive post, live (W9 § 4.1, iOS `SpiralAppPostSession`): its actions read and heard through the room's [SpiralPostFeed], the
 * state shown to its app with this phone's writes still on the way, and the answers to the app's requests (W9 § 3.2). It outlives any one
 * web view; the host binds an instance to it.
 */
interface SpiralAppPostSession {
    val postEventId: EventId

    /** What the app is shown of the shared state; pushed to it as `state.changed` while it is [SpiralPostShared.Vouched]. */
    val shared: StateFlow<SpiralPostShared>

    /** Takes the post's reader from the room's feed and reads it. Once; a session stopped isn't started again. */
    suspend fun start()

    /** Gives the reader back. Writes on their way still finish. */
    suspend fun stop()

    /** Reads again, unless a read stands as fresh: one that succeeded in the last 60 s, with the feed live since. */
    fun readIfStale()

    /** The feed may have missed something (the app was in the background): the next [readIfStale] reads. */
    fun markStale()

    /** The person asked for the post (it opened full screen, or Retry): the SDK's schedule reads it now. */
    fun personAsked()

    /** The answer, `{"ok":…}` JSON, to the app's request [method] with [argsJson] from [instance] (W9 § 3.2). */
    suspend fun answer(method: String, argsJson: String, instance: SpiralPostInstance): String

    /** `members.changed`'s `data` JSON each time the people in the room change (not their names or pictures), while started. */
    fun membersChanges(): Flow<String>

    fun interface Factory {
        fun create(postEventId: EventId): SpiralAppPostSession
    }
}

/** The shared state as the app may be shown it: never `{}` for «not read yet» (W9 § 12). */
sealed interface SpiralPostShared {
    data object NotRead : SpiralPostShared

    data object Failed : SpiralPostShared

    /**
     * @property stateJson the room's fold with this phone's writes still on the way applied.
     * @property seq the highest `seq`, confirmed or ours on the way.
     * @property isReady nothing missing; false: partial, and vouched.
     * @property catchUp this state came from a re-read that recovered history, not from an action just heard (W9 § 3.3b): the post takes
     *   it as its base and plays nothing for it.
     */
    data class Vouched(val stateJson: String, val seq: Long, val isReady: Boolean, val catchUp: Boolean = false) : SpiralPostShared {
        // The state is what people wrote: kept out of logs
        override fun toString(): String = "Vouched(seq=$seq, isReady=$isReady, catchUp=$catchUp)"
    }
}

/** The app instance a request came from, as the host knows it (W9 § 3.2, § 3.5). */
interface SpiralPostInstance {
    /**
     * What its manifest was granted, by the SDK's wire name of each (`SpiralMountVerdict.Mount`): a method outside it is refused here
     * too, whatever the shell let through.
     */
    val granted: Map<String, SpiralAppCapability>

    /** The reader's touches on this instance; never the frame's word for it. */
    val activation: SpiralPostActivation

    /** `ui.haptic`, already within its bucket. */
    fun playHaptic(strength: SpiralHapticStrength)

    /** `ui.expand`, already backed by a touch: the row decides whether a viewer opens. */
    fun requestExpand()
}
