/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralcall.impl.registry.CallService
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import timber.log.Timber
import io.element.android.libraries.spiral.strings.R as SpiralR

/** The registry's view of [CallForeground]. */
@ContributesBinding(AppScope::class)
class DefaultCallService(
    @ApplicationContext private val context: Context,
    private val foreground: CallForeground,
    private val refusedCall: RefusedCallNotification,
) : CallService {
    override val taskRemoved: Flow<Unit> = foreground.taskRemoved

    override fun start(callId: String, title: String): Boolean =
        foreground.start(OngoingCall(callId, title, context.getString(SpiralR.string.screen_native_call_status_connecting)))

    override fun follow(session: CallSession, title: String, scope: CoroutineScope): Job = foreground.follow(session, title, context.resources, scope)

    override fun activate(callId: String) = foreground.activate(callId)

    override fun drop(callId: String) = foreground.end(callId)

    // Opened by the call's id, not as the bar opens it: the end is the screen's to say. In the floating window, the screen comes back
    // to full size for it
    override fun showEnd(callId: String) {
        runCatchingExceptions { context.startActivity(SpiralCallActivity.openIntent(context, callId)) }
            .onFailure { Timber.w("The call screen couldn't open for its end: %s", it.javaClass.simpleName) }
    }

    override suspend fun notifyEnd(call: CallSnapshot) = refusedCall.show(call)

    override fun clearEnd(sessionId: SessionId, roomId: RoomId) = refusedCall.clear(sessionId, roomId)

    override fun clearEnds(sessionId: SessionId) = refusedCall.clearAll(sessionId)
}
