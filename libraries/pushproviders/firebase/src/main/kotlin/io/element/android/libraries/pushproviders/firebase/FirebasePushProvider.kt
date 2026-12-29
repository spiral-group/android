/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.pushproviders.firebase

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.log.logger.LoggerTag
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.pushproviders.api.Config
import io.element.android.libraries.pushproviders.api.Distributor
import io.element.android.libraries.pushproviders.api.PushProvider
import io.element.android.libraries.pushproviders.api.PushTokenNotKnownException // AGENT-PLATFORM
import io.element.android.libraries.pushproviders.api.PusherSubscriber
import timber.log.Timber

private val loggerTag = LoggerTag("FirebasePushProvider", LoggerTag.PushLoggerTag)

@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class)
class FirebasePushProvider(
    private val firebaseStore: FirebaseStore,
    private val pusherSubscriber: PusherSubscriber,
    private val isPlayServiceAvailable: IsPlayServiceAvailable,
    private val rotateFirebaseSession: RotateFirebaseSession,
    private val firebaseGatewayProvider: FirebaseGatewayProvider,
    private val spiralFirebaseRegistration: SpiralFirebaseRegistration, // AGENT-PLATFORM: auto-init is off (A13 § 5.2)
) : PushProvider {
    override val index = FirebaseConfig.INDEX
    override val name = FirebaseConfig.NAME
    override val supportMultipleDistributors = false

    override fun getDistributors(): List<Distributor> {
        return listOfNotNull(
            firebaseDistributor.takeIf { isPlayServiceAvailable.isAvailable() }
        )
    }

    override suspend fun registerWith(matrixClient: MatrixClient, distributor: Distributor): Result<Unit> {
        // AGENT-PLATFORM: with auto-init off the id is asked for here, at each registration (A13 § 5.2)
        val pushKey = spiralFirebaseRegistration.installationId() ?: return Result.failure<Unit>(
            PushTokenNotKnownException( // AGENT-PLATFORM: told apart from a refusal, which a person is told of
                "Unable to register pusher, Firebase token is not known."
            )
        ).also {
            Timber.tag(loggerTag.value).w("Unable to register pusher, Firebase token is not known.")
        }
        return pusherSubscriber.registerPusher(
            matrixClient = matrixClient,
            pushKey = pushKey,
            gateway = firebaseGatewayProvider.getFirebaseGateway(),
        )
    }

    // AGENT-PLATFORM: upstream's requestInstallationId() is SpiralFirebaseRegistration.installationId(), which asks Firebase at
    // every registration since auto-init is off (A13 § 5.2)

    override suspend fun getCurrentDistributorValue(sessionId: SessionId): String = firebaseDistributor.value

    override suspend fun getCurrentDistributor(sessionId: SessionId) = firebaseDistributor

    override suspend fun unregister(matrixClient: MatrixClient): Result<Unit> {
        val pushKey = firebaseStore.getInstallationId()
        return if (pushKey == null) {
            Timber.tag(loggerTag.value).w("Unable to unregister pusher, Firebase token is not known.")
            Result.success(Unit)
        } else {
            pusherSubscriber.unregisterPusher(matrixClient, pushKey, firebaseGatewayProvider.getFirebaseGateway())
        }
    }

    /**
     * AGENT-PLATFORM: the last account gone, Google forgets this install (W1 § 9.2); launched, never awaited (A13 C9).
     */
    override suspend fun onSessionDeleted(sessionId: SessionId) = spiralFirebaseRegistration.forgetIfLast()

    override suspend fun getPushConfig(sessionId: SessionId): Config? {
        return firebaseStore.getInstallationId()?.let { fcmToken ->
            Config(
                url = firebaseGatewayProvider.getFirebaseGateway(),
                pushKey = fcmToken
            )
        }
    }

    override fun canRotateToken(): Boolean = true

    override suspend fun rotateToken(): Result<Unit> {
        return rotateFirebaseSession()
    }

    companion object {
        private val firebaseDistributor = Distributor("Firebase", "Firebase")
    }
}
