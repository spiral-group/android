/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.sendfailure

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureEvent
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureState
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.aResolveVerifiedUserSendFailureState
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.sendfailure.SendFailureDialogState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.timeline.item.SendTarget
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.launch
import timber.log.Timber

@Immutable
data class SpiralSendFailuresState(
    val sendFailureDialogState: SendFailureDialogState,
    val resolveState: ResolveVerifiedUserSendFailureState,
    val eventSink: (SpiralSendFailuresEvent) -> Unit,
)

sealed interface SpiralSendFailuresEvent {
    /** A failed mark was tapped. */
    data class ShowSendFailure(val event: TimelineItem.Event) : SpiralSendFailuresEvent

    /** The menu's «not sent because…» banner was tapped. */
    data class ComputeVerifiedUserSendFailure(val event: TimelineItem.Event) : SpiralSendFailuresEvent

    data object HideDialog : SpiralSendFailuresEvent

    data class Retry(val event: TimelineItem.Event) : SpiralSendFailuresEvent

    data class Remove(val event: TimelineItem.Event) : SpiralSendFailuresEvent
}

/**
 * What a list of messages outside the room's timeline answers when a failed mark or the menu's banner is tapped (1.0.5; the pinned
 * list, as iOS's): the room's timeline's answer, through that list's own timeline, [retry] and [abort]. A verified user's refusal puts
 * up Element's resolve sheet for the request; anything else the plain «Sending failed» dialog, with Retry and Remove.
 */
class SpiralSendFailuresPresenter(
    private val resolvePresenter: Presenter<ResolveVerifiedUserSendFailureState>,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val retry: suspend (EventOrTransactionId, SendTarget) -> Result<Boolean>,
    private val abort: suspend (EventOrTransactionId, SendTarget) -> Result<Boolean>,
) : Presenter<SpiralSendFailuresState> {
    @Composable
    override fun present(): SpiralSendFailuresState {
        val coroutineScope = rememberCoroutineScope()
        val resolveState = resolvePresenter.present()
        var sendFailureDialogState by remember { mutableStateOf<SendFailureDialogState>(SendFailureDialogState.Hidden) }

        fun resolve(event: TimelineItem.Event) {
            resolveState.eventSink(ResolveVerifiedUserSendFailureEvent.ComputeForMessage(event, event.spiralPendingSend(retry, abort)))
        }

        fun send(event: TimelineItem.Event, how: suspend (EventOrTransactionId, SendTarget) -> Result<Boolean>) {
            sendFailureDialogState = SendFailureDialogState.Hidden
            val target = event.pendingSend()?.first ?: return
            coroutineScope.launch {
                how(event.eventOrTransactionId, target).onFailure {
                    Timber.e(it, "Failed to answer a send failure of ${target.kind()}")
                    snackbarDispatcher.post(SnackbarMessage(CommonStrings.error_unknown))
                }
            }
        }

        fun handleEvent(event: SpiralSendFailuresEvent) {
            when (event) {
                is SpiralSendFailuresEvent.ShowSendFailure -> {
                    val failure = event.event.pendingSend()?.second as? LocalEventSendState.Failed ?: return
                    if (failure is LocalEventSendState.Failed.VerifiedUser && !failure.namesNoOne()) {
                        resolve(event.event)
                    } else {
                        sendFailureDialogState = SendFailureDialogState.Show(event.event, failure.dialogType())
                    }
                }
                is SpiralSendFailuresEvent.ComputeVerifiedUserSendFailure -> resolve(event.event)
                SpiralSendFailuresEvent.HideDialog -> sendFailureDialogState = SendFailureDialogState.Hidden
                is SpiralSendFailuresEvent.Retry -> send(event.event, retry)
                is SpiralSendFailuresEvent.Remove -> send(event.event, abort)
            }
        }

        return SpiralSendFailuresState(
            sendFailureDialogState = sendFailureDialogState,
            resolveState = resolveState,
            eventSink = ::handleEvent,
        )
    }
}

/** The plain dialog's words for a failure, as the room's timeline picks them. */
private fun LocalEventSendState.Failed.dialogType(): SendFailureDialogState.SendFailureType = when (this) {
    is LocalEventSendState.Failed.InvalidMimeType -> SendFailureDialogState.SendFailureType.InvalidMimeType(mimeType)
    is LocalEventSendState.Failed.MissingMediaContent -> SendFailureDialogState.SendFailureType.MissingMediaContent
    is LocalEventSendState.Failed.SendingFromUnverifiedDevice -> SendFailureDialogState.SendFailureType.SendingFromUnverifiedDevice
    is LocalEventSendState.Failed.Unknown if error.isNotBlank() -> SendFailureDialogState.SendFailureType.Error(error)
    is LocalEventSendState.Failed.Unknown,
    is LocalEventSendState.Failed.VerifiedUser -> SendFailureDialogState.SendFailureType.Unknown
}

/** The kind of request, for a log: never a reaction's key. */
internal fun SendTarget.kind(): String = when (this) {
    SendTarget.Event -> "message"
    SendTarget.Edit -> "edit"
    SendTarget.Redaction -> "removal"
    is SendTarget.Reaction -> "reaction"
}

fun aSpiralSendFailuresState(
    sendFailureDialogState: SendFailureDialogState = SendFailureDialogState.Hidden,
    resolveState: ResolveVerifiedUserSendFailureState = aResolveVerifiedUserSendFailureState(),
    eventSink: (SpiralSendFailuresEvent) -> Unit = {},
) = SpiralSendFailuresState(sendFailureDialogState = sendFailureDialogState, resolveState = resolveState, eventSink = eventSink)
