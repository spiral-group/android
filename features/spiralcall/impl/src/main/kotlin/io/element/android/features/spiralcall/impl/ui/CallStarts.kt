/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.Inject
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId

/**
 * Where every start of a call goes through, whoever asks for it: the app's buttons and the contact card (`ElementCallEntryPoint`), a redial
 * from the phone's call log, and «Call anyway». A start that would end the call the person is in asks first ([EndCurrentCallActivity];
 * operator, 2026-12-23); any other opens the call's screen at once. In the room of a call this phone is in there is nothing to start: it is
 * a return to that call by its id, as its bar's. So it asks for no permission, and should the call be over by the time its screen shows,
 * the screen closes and nobody is rung.
 */
@Inject
class CallStarts(private val registry: CallRegistry) {
    /** For a visible screen to start, or for the app while one is: only then may Android open it. */
    fun intent(context: Context, sessionId: SessionId, roomId: RoomId, media: CallMedia): Intent =
        registry.calls.value.values.firstOrNull { it.sessionId == sessionId && it.roomId == roomId && !it.state.isOver }
            ?.let { SpiralCallActivity.openIntent(context, it.id, followsCall = true) }
            ?: question(context, sessionId, roomId, media)
            ?: SpiralCallActivity.startIntent(context, sessionId, roomId, media)

    /** The question before a call in [roomId], by the calls there are at this moment; null when there is nothing to ask. */
    fun question(context: Context, sessionId: SessionId, roomId: RoomId, media: CallMedia): Intent? =
        registry.endedByStart(sessionId, roomId).takeIf { it.isNotEmpty() }?.let { EndCurrentCallActivity.intent(context, sessionId, roomId, media, it) }
}
