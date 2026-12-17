/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.call.api.CallData
import io.element.android.features.call.api.ElementCallEntryPoint
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.exception.NotificationResolverException
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.push.impl.db.PushRequest
import io.element.android.libraries.push.impl.history.PushHistoryService
import io.element.android.libraries.push.impl.history.onSuccess
import io.element.android.libraries.push.impl.history.onUnableToResolveEvent
import io.element.android.libraries.push.impl.notifications.channels.NotificationChannels
import io.element.android.libraries.push.impl.notifications.model.FallbackNotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableRingingCallEvent
import io.element.android.libraries.push.impl.notifications.model.ResolvedPushEvent
import io.element.android.libraries.push.impl.push.MutableBatteryOptimizationStore
import io.element.android.libraries.push.impl.push.OnNotifiableEventReceived
import io.element.android.libraries.push.impl.push.OnRedactedEventReceived
import io.element.android.libraries.spiralpush.api.SpiralNotificationChannels
import io.element.android.libraries.spiralrules.push.SpiralMatrixEvent
import io.element.android.libraries.spiralrules.push.SpiralMatrixPushDecision
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import timber.log.Timber

private const val TAG = "NotifResultProcessor"

interface NotificationResultProcessor {
    /**
     * Queue a batch of resolved push events for processing and suspend until it has been processed, so that the caller can keep the process
     * alive (e.g. through a foreground service) until any resulting notification or ringing call has been set up.
     */
    suspend fun emit(results: Map<PushRequest, Result<ResolvedPushEvent>>)
    fun start()
    fun stop()
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class DefaultNotificationResultProcessor(
    private val pushHistoryService: PushHistoryService,
    private val batteryOptimizationStore: MutableBatteryOptimizationStore,
    // AGENT-PLATFORM: the one rule for a Matrix push decides, in place of the fallback line and the switch's own check (A13 § 9)
    private val spiralMatrixPushGate: SpiralMatrixPushGate,
    private val onRedactedEventReceived: OnRedactedEventReceived,
    private val onNotifiableEventReceived: OnNotifiableEventReceived,
    private val elementCallEntryPoint: ElementCallEntryPoint,
    private val notificationChannels: NotificationChannels,
    private val spiralNotificationChannels: SpiralNotificationChannels, // AGENT-PLATFORM: channels before the first notification
    @AppCoroutineScope private val coroutineScope: CoroutineScope,
) : NotificationResultProcessor {
    private data class PendingResults(
        val results: Map<PushRequest, Result<ResolvedPushEvent>>,
        val processed: CompletableDeferred<Unit> = CompletableDeferred(),
    )

    // A channel rather than a shared flow: it keeps the results until the collector takes them, so nothing is dropped if the collector isn't
    // running yet (e.g. the worker runs in a process where no push has been received, after a WorkManager retry) or hasn't subscribed yet.
    private val pendingResults = Channel<PendingResults>(Channel.UNLIMITED)
    private var processJob: Job? = null

    override suspend fun emit(results: Map<PushRequest, Result<ResolvedPushEvent>>) {
        val collector = ensureStarted()
        val pending = PendingResults(results)
        pendingResults.send(pending)
        // Suspend until the batch has been processed, or give up if the collector was stopped in the meantime.
        select<Unit> {
            pending.processed.onAwait {}
            collector.onJoin { Timber.tag(TAG).w("Processing stopped before the results were processed") }
        }
    }

    override fun start() {
        ensureStarted()
    }

    @Synchronized
    private fun ensureStarted(): Job {
        processJob?.takeIf { it.isActive }?.let { return it }
        return pendingResults
            .receiveAsFlow()
            .onEach { pending ->
                try {
                    // Don't let a failing batch cancel the collector, or subsequent batches would never be processed.
                    runCatchingExceptions { processResults(pending.results) }
                        .onFailure { Timber.tag(TAG).e(it, "Failed to process notification results") }
                } finally {
                    pending.processed.complete(Unit)
                }
            }
            .launchIn(coroutineScope)
            .also { processJob = it }
    }

    @Synchronized
    override fun stop() {
        if (processJob?.isActive != true) {
            Timber.tag(TAG).w("Is not processing, not stopping")
            return
        }

        processJob?.cancel()
        processJob = null
    }

    private suspend fun processResults(results: Map<PushRequest, Result<ResolvedPushEvent>>) {
        // AGENT-PLATFORM: a push may start the process without the activity, whose startup hook creates them otherwise
        spiralNotificationChannels.create()
        // TODO what happens with items that weren't reported back?
        for ((request, result) in results) {
            result.fold(
                onSuccess = {
                    if (it is ResolvedPushEvent.Event && it.notifiableEvent is FallbackNotifiableEvent) {
                        pushHistoryService.onUnableToResolveEvent(
                            providerInfo = request.providerInfo,
                            eventId = EventId(request.eventId),
                            roomId = RoomId(request.roomId),
                            sessionId = SessionId(request.sessionId),
                            reason = it.notifiableEvent.cause.orEmpty(),
                        )
                    } else {
                        pushHistoryService.onSuccess(
                            providerInfo = request.providerInfo,
                            eventId = EventId(request.eventId),
                            roomId = RoomId(request.roomId),
                            sessionId = SessionId(request.sessionId),
                            comment = "Push handled successfully",
                        )
                    }
                },
                onFailure = { exception ->
                    if (exception is NotificationResolverException.EventFilteredOut) {
                        pushHistoryService.onSuccess(
                            providerInfo = request.providerInfo,
                            eventId = EventId(request.eventId),
                            roomId = RoomId(request.roomId),
                            sessionId = SessionId(request.sessionId),
                            comment = "Push handled successfully but notification was filtered out",
                        )
                    } else if (exception is NotificationResolverException.EventRedacted) {
                        pushHistoryService.onSuccess(
                            providerInfo = request.providerInfo,
                            eventId = EventId(request.eventId),
                            roomId = RoomId(request.roomId),
                            sessionId = SessionId(request.sessionId),
                            comment = "Push handled successfully but event has been redacted",
                        )
                    } else {
                        val reason = when (exception) {
                            is NotificationResolverException.EventNotFound -> "Event not found"
                            else -> "Unknown error: ${exception.message}"
                        }
                        pushHistoryService.onUnableToResolveEvent(
                            providerInfo = request.providerInfo,
                            eventId = EventId(request.eventId),
                            roomId = RoomId(request.roomId),
                            sessionId = SessionId(request.sessionId),
                            reason = "$reason - Not shown", // AGENT-PLATFORM: nothing for what can't be read (A13 § 9.1)
                        )
                        batteryOptimizationStore.showBatteryOptimizationBanner()
                    }
                }
            )
        }

        val events = mutableListOf<NotifiableEvent>()
        val redactions = mutableListOf<ResolvedPushEvent.Redaction>()
        var generic = false // AGENT-PLATFORM

        // AGENT-PLATFORM: every result through the one rule (A13 § 9): no fallback line for what can't be read (§ 9.1), nothing for an
        // account that signs out, nothing for the room on screen, generic words with the app PIN
        for ((request, result) in results) {
            val resolved = result.getOrNull()
            val notifiable = (resolved as? ResolvedPushEvent.Event)?.notifiableEvent
            val event = when {
                notifiable is NotifiableRingingCallEvent -> SpiralMatrixEvent.Ring
                // Made by the resolver for an undecryptable event
                notifiable is FallbackNotifiableEvent -> SpiralMatrixEvent.Unreadable
                resolved != null -> SpiralMatrixEvent.Shown
                result.exceptionOrNull().let { it is NotificationResolverException.EventFilteredOut || it is NotificationResolverException.EventRedacted } ->
                    SpiralMatrixEvent.NotShown
                else -> SpiralMatrixEvent.Unreadable
            }
            when (val decision = spiralMatrixPushGate.decide(SessionId(request.sessionId), event, notifiable)) {
                is SpiralMatrixPushDecision.Drop -> {
                    if (decision.reason != SpiralMatrixPushDecision.Reason.NotShown) Timber.tag(TAG).d("Push not shown: ${decision.reason}")
                }
                is SpiralMatrixPushDecision.Show -> when (resolved) { // AGENT-PLATFORM
                    is ResolvedPushEvent.Event -> {
                        events.add(resolved.notifiableEvent)
                        // Made generic by the drawer, after it judged what is on screen on the event itself
                        if (decision.generic) generic = true
                    }
                    is ResolvedPushEvent.Redaction -> redactions.add(resolved)
                    null -> Unit
                }
            }
        }

        // Process redactions of messages in background to not block operations with higher priority
        if (redactions.isNotEmpty()) {
            coroutineScope.launch { onRedactedEventReceived.onRedactedEventsReceived(redactions) }
        }

        // Find and process ringing call notifications separately
        val (ringingCallEvents, nonRingingCallEvents) = events.partition { it is NotifiableRingingCallEvent }
        for (ringingCallEvent in ringingCallEvents) {
            // AGENT-PLATFORM: the kind only; the event carries the caller's name and the room's
            Timber.tag(TAG).d("Ringing call event: ${ringingCallEvent.javaClass.simpleName}")
            handleRingingCallEvent(ringingCallEvent as NotifiableRingingCallEvent)
        }

        // Finally, process other notifications (messages, invites, generic notifications, etc.)
        if (nonRingingCallEvents.isNotEmpty()) {
            onNotifiableEventReceived.onNotifiableEventsReceived(nonRingingCallEvents, generic) // AGENT-PLATFORM
        }
    }

    private suspend fun handleRingingCallEvent(notifiableEvent: NotifiableRingingCallEvent) {
        // AGENT-PLATFORM: the rule again just before the ring is handed over: a sign-out may have begun since it was asked (A13 § 9).
        // One that ends the session after this is the ring notice's to take back.
        if (spiralMatrixPushGate.isEnding(notifiableEvent.sessionId)) {
            Timber.tag(TAG).d("Ring not handed over: its account signs out")
            return
        }
        Timber.i("## handleInternal() : Incoming call.")
        elementCallEntryPoint.handleIncomingCall(
            callData = CallData(
                sessionId = notifiableEvent.sessionId,
                roomId = notifiableEvent.roomId,
                isAudioCall = notifiableEvent.callIntent == CallIntent.AUDIO
            ),
            eventId = notifiableEvent.eventId,
            senderId = notifiableEvent.senderId,
            roomName = notifiableEvent.roomName,
            senderName = notifiableEvent.senderDisambiguatedDisplayName,
            avatarUrl = notifiableEvent.roomAvatarUrl,
            timestamp = notifiableEvent.timestamp,
            expirationTimestamp = notifiableEvent.expirationTimestamp,
            notificationChannelId = notificationChannels.getChannelForIncomingCall(ring = true),
            textContent = notifiableEvent.description,
        )
    }
}
