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
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import io.element.android.libraries.spiral.strings.R as SpiralR

/** The registry's view of [CallForeground]. */
@ContributesBinding(AppScope::class)
class DefaultCallService(
    @ApplicationContext private val context: Context,
    private val foreground: CallForeground,
) : CallService {
    override val taskRemoved: Flow<Unit> = foreground.taskRemoved

    override fun start(callId: String, title: String): Boolean =
        foreground.start(OngoingCall(callId, title, context.getString(SpiralR.string.screen_native_call_status_connecting)))

    override fun follow(session: CallSession, title: String, scope: CoroutineScope): Job = foreground.follow(session, title, context.resources, scope)

    override fun activate(callId: String) = foreground.activate(callId)

    override fun drop(callId: String) = foreground.end(callId)
}
