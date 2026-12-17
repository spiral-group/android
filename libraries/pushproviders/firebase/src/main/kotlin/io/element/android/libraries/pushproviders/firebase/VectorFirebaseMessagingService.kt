/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.pushproviders.firebase

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.google.firebase.messaging.RemoteMessage.PRIORITY_HIGH
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.log.logger.LoggerTag
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.push.api.push.FetchPushForegroundServiceManager
import io.element.android.libraries.pushproviders.api.PushHandler
import io.element.android.libraries.spiralpush.api.SpiralPushReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

private val loggerTag = LoggerTag("VectorFirebaseMessagingService", LoggerTag.PushLoggerTag)

/** AGENT-PLATFORM: how long a direct push may hold FCM's thread (A13 § 4.2). */
private val SPIRAL_PUSH_BOUND = 8.seconds

class VectorFirebaseMessagingService : FirebaseMessagingService() {
    @Inject lateinit var firebaseNewInstallationIdHandler: FirebaseNewInstallationIdHandler
    @Inject lateinit var pushParser: FirebasePushParser
    @Inject lateinit var pushHandler: PushHandler
    @Inject lateinit var fetchPushForegroundServiceManager: FetchPushForegroundServiceManager
    @Inject lateinit var spiralPushReceiver: SpiralPushReceiver // AGENT-PLATFORM: W1 § 1.2
    @AppCoroutineScope
    @Inject lateinit var coroutineScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        bindings<VectorFirebaseMessagingServiceBindings>().inject(this)
    }

    override fun onRegistered(installationId: String) {
        super.onRegistered(installationId)

        Timber.tag(loggerTag.value).w("New Firebase installation id")
        coroutineScope.launch {
            firebaseNewInstallationIdHandler.handle(installationId)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        Timber.tag(loggerTag.value).w("New Firebase message. Priority: ${message.priority}/${message.originalPriority}")

        // AGENT-PLATFORM: Spiral's own pushes are not Matrix events: before the foreground service and the parser (W1 § 1.2).
        // FCM calls this on its own handler thread, never on main, so blocking it keeps FCM's hold on the process.
        if (spiralPushReceiver.claims(message.data)) {
            // Its sent time takes the buttons off an approval older than a day (W1 § 8); 0 when Firebase doesn't say
            val sentAtMillis = message.sentTime.takeIf { it > 0 }
            runBlocking { withTimeoutOrNull(SPIRAL_PUSH_BOUND) { spiralPushReceiver.receive(message.data, FirebaseConfig.NAME, sentAtMillis) } }
            return
        }

        val isHighPriority = message.priority == PRIORITY_HIGH
        if (isHighPriority) {
            // Acquire wakelock to ensure the device stays awake while we handle the push and schedule and run the work
            fetchPushForegroundServiceManager.start()
        }

        coroutineScope.launch {
            // AGENT-PLATFORM: a malformed id throws in debug builds (EventId, RoomId init): it is invalid data, not a crash
            val pushData = runCatchingExceptions { pushParser.parse(message.data) }.getOrNull()
            if (pushData == null) {
                Timber.tag(loggerTag.value).w("Invalid data received from Firebase")
                pushHandler.handleInvalid(
                    providerInfo = FirebaseConfig.NAME,
                    // AGENT-PLATFORM: keys only, no value reaches the push history (A13 § 4.4)
                    data = message.data.keys.sorted().joinToString(),
                )
                if (isHighPriority) {
                    fetchPushForegroundServiceManager.stop()
                }
            } else {
                val handled = pushHandler.handle(
                    pushData = pushData,
                    providerInfo = FirebaseConfig.NAME,
                )

                // If we failed to handle the push, we should release the wakelock early to avoid keeping the device awake for too long.
                if (!handled && isHighPriority) {
                    fetchPushForegroundServiceManager.stop()
                }
            }
        }
    }

    // AGENT-PLATFORM: Firebase dropped what it kept for the phone (A13 § 9.4); not on FCM's only thread (C5)
    override fun onDeletedMessages() {
        super.onDeletedMessages()
        coroutineScope.launch { spiralPushReceiver.onDeletedMessages() }
    }
}
