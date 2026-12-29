/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.pusher.UnsetHttpPusherData
import io.element.android.libraries.push.impl.BuildConfig
import io.element.android.libraries.push.impl.DefaultPusherSubscriber
import io.element.android.libraries.pushproviders.api.PusherSubscriber
import io.element.android.libraries.pushstore.api.UserPushStoreFactory
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecret
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralpush.api.SpiralNotificationsAllowed
import timber.log.Timber

/**
 * Upstream's pusher registration, with the platform's registry beside it (A13 § 5.3). Every caller of upstream's — every start of
 * a verified session, a new Firebase id, the switch, the provider's choice, the troubleshooter's rotation — goes through here, so
 * the registry learns each change of the session's push key and applies its one rule ([SpiralPushDevices]).
 *
 * One for the whole app, as upstream's is: its lock lets one registration through at a time, and a first sign-in makes two at once (the
 * sign-in's own and the new Firebase id's). With a lock each, both made a client secret, and when the server kept the one the app didn't,
 * every push was dropped, calls too, until the app was started again (found on Android 9, 2026-12-28).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [DefaultPusherSubscriber::class])
class SpiralPusherSubscriber(
    buildMeta: BuildMeta,
    pushClientSecret: PushClientSecret,
    private val userPushStoreFactory: UserPushStoreFactory,
    sessionStore: SessionStore,
    private val enterpriseService: EnterpriseService,
    private val spiralPushDevices: SpiralPushDevices,
    private val notificationsAllowed: SpiralNotificationsAllowed,
) : PusherSubscriber {
    // Built here, from the same arguments, rather than injected: nothing depends on Metro still injecting a replaced class
    private val delegate = DefaultPusherSubscriber(buildMeta, pushClientSecret, userPushStoreFactory, sessionStore)

    override suspend fun registerPusher(matrixClient: MatrixClient, pushKey: String, gateway: String): Result<Unit> {
        // Read before upstream overwrites it
        val previous = userPushStoreFactory.getOrCreate(matrixClient.sessionId).getCurrentRegisteredPushKey()
        // Upstream registers at every start whatever the switch says, and nobody watches the system's permission (C3, C4): a phone
        // that shows nothing has no pusher, so it isn't woken for nothing and the platform's priority for it isn't spent
        if (!notificationsAllowed(matrixClient.sessionId)) {
            previous?.let { unregisterPusher(matrixClient, it, gateway) }
            spiralPushDevices.setPushKey(matrixClient, null)
            return Result.success(Unit)
        }
        return delegate.registerPusher(matrixClient, pushKey, gateway).onSuccess {
            if (previous != null && previous != pushKey) dropOldPusher(matrixClient, previous)
            // A UnifiedPush endpoint is never sent to the platform: only Firebase's key at our own gateway
            spiralPushDevices.setPushKey(matrixClient, pushKey.takeIf { isSpiralGateway(gateway, it) })
        }
    }

    override suspend fun unregisterPusher(matrixClient: MatrixClient, pushKey: String, gateway: String): Result<Unit> {
        // Also when Matrix fails: the platform's pushes must stop
        spiralPushDevices.removePushKey(matrixClient, pushKey)
        return delegate.unregisterPusher(matrixClient, pushKey, gateway)
    }

    private fun isSpiralGateway(gateway: String, pushKey: String): Boolean =
        gateway == enterpriseService.firebasePushGateway() && !pushKey.startsWith("http://") && !pushKey.startsWith("https://")

    /** A rotated key: upstream replaces a pusher by key only, so the old one would live until FCM rejects it (W1 § 12). */
    private suspend fun dropOldPusher(matrixClient: MatrixClient, previous: String) {
        matrixClient.pushersService.unsetHttpPusher(UnsetHttpPusherData(pushKey = previous, appId = BuildConfig.PUSHER_APP_ID))
            .onFailure { Timber.w("The previous pusher could not be removed: ${it.javaClass.simpleName}") }
    }
}
