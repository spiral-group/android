/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.crypto.sendfailure.resolve

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailureFactory
import io.element.android.features.messages.impl.spiral.sendfailure.SpiralSendFailureResolver
import io.element.android.features.messages.impl.spiral.sendfailure.spiralPendingSendResolver
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.architecture.runUpdatingState
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import kotlinx.coroutines.launch

@Inject
class ResolveVerifiedUserSendFailurePresenter(
    private val room: JoinedRoom,
    private val verifiedUserSendFailureFactory: VerifiedUserSendFailureFactory,
) : Presenter<ResolveVerifiedUserSendFailureState> {
    @Composable
    override fun present(): ResolveVerifiedUserSendFailureState {
        var resolver by remember {
            mutableStateOf<SpiralSendFailureResolver?>(null) // AGENT-PLATFORM (1.0.5): was VerifiedUserSendFailureResolver
        }
        val verifiedUserSendFailure by produceState<VerifiedUserSendFailure>(VerifiedUserSendFailure.None, resolver?.currentSendFailure?.value) {
            val currentSendFailure = resolver?.currentSendFailure?.value
            value = verifiedUserSendFailureFactory.create(currentSendFailure)
        }

        val resolveAction = remember {
            mutableStateOf<AsyncAction<Unit>>(AsyncAction.Uninitialized)
        }
        val retryAction = remember {
            mutableStateOf<AsyncAction<Unit>>(AsyncAction.Uninitialized)
        }
        // AGENT-PLATFORM (1.0.5)
        val discardAction = remember {
            mutableStateOf<AsyncAction<Unit>>(AsyncAction.Uninitialized)
        }
        val coroutineScope = rememberCoroutineScope()

        fun handleEvent(event: ResolveVerifiedUserSendFailureEvent) {
            when (event) {
                is ResolveVerifiedUserSendFailureEvent.ComputeForMessage -> {
                    val sendState = event.messageEvent.localSendState as? LocalEventSendState.Failed.VerifiedUser
                    val transactionId = event.messageEvent.transactionId
                    val sendHandle = event.messageEvent.sendhandle
                    // AGENT-PLATFORM (1.0.5): a new question starts with no answer, failed or not
                    listOf(resolveAction, retryAction, discardAction).forEach { it.value = AsyncAction.Uninitialized }
                    resolver = if (sendState != null && transactionId != null && sendHandle != null) {
                        VerifiedUserSendFailureResolver(
                            room = room,
                            transactionId = transactionId,
                            sendHandle = sendHandle,
                            iterator = VerifiedUserSendFailureIterator.from(sendState)
                        )
                    } else {
                        // AGENT-PLATFORM (1.0.5): a sent message's refused edit, removal or reaction has no send handle: it goes again
                        // by its target, or it blocks the room's queue for good behind a mark that opens nothing (was null)
                        spiralPendingSendResolver(room, event.messageEvent, event.pendingSend)
                    }
                }
                ResolveVerifiedUserSendFailureEvent.Dismiss -> {
                    resolver = null
                }
                ResolveVerifiedUserSendFailureEvent.Retry -> {
                    coroutineScope.launch {
                        resolver?.run {
                            runUpdatingState(retryAction) {
                                resend()
                            }
                        }
                    }
                }
                // AGENT-PLATFORM (1.0.5)
                ResolveVerifiedUserSendFailureEvent.Discard -> {
                    coroutineScope.launch {
                        resolver?.run {
                            runUpdatingState(discardAction) {
                                discard()
                            }
                        }
                    }
                }
                ResolveVerifiedUserSendFailureEvent.ClearFailure -> {
                    listOf(resolveAction, retryAction, discardAction).forEach { if (it.value is AsyncAction.Failure) it.value = AsyncAction.Uninitialized }
                }
                ResolveVerifiedUserSendFailureEvent.ResolveAndResend -> {
                    coroutineScope.launch {
                        resolver?.run {
                            runUpdatingState(resolveAction) {
                                resolveAndResend()
                            }
                        }
                    }
                }
            }
        }

        return ResolveVerifiedUserSendFailureState(
            verifiedUserSendFailure = verifiedUserSendFailure,
            resolveAction = resolveAction.value,
            retryAction = retryAction.value,
            eventSink = ::handleEvent,
            canDiscard = resolver?.canDiscard == true, // AGENT-PLATFORM (1.0.5)
            discardAction = discardAction.value, // AGENT-PLATFORM (1.0.5)
        )
    }
}
