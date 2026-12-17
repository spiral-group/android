/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.pushproviders.api.PushData
import io.element.android.libraries.pushproviders.api.PushHandler
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecret
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralpush.api.SpiralPushReceiver
import io.element.android.libraries.spiralpush.impl.registration.SpiralPushDevices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * What Firebase would deliver, from adb, on a debug build with no Firebase (A13 § 14). Guarded by `android.permission.DUMP`,
 * which the shell has and no app can get:
 *
 * ```
 * R=md.spiral.messenger.dev.debug/io.element.android.libraries.spiralpush.impl.SpiralPushInjectReceiver
 * adb shell am broadcast -n $R -a md.spiral.push.INJECT --es spiral_kind approval --es spiral_id a1 --es cs auto
 * adb shell am broadcast -n $R -a md.spiral.push.MATRIX --es event_id '$e' --es room_id '!r:spiral.local'
 * adb shell am broadcast -n $R -a md.spiral.push.REGISTER --es key <a 22-character Firebase-shaped key>
 * adb shell am broadcast -n $R -a md.spiral.push.REMOVE --es key <the same>
 * ```
 * The latest session is used; `cs auto` is its secret. REGISTER and REMOVE go to the registry directly, no Matrix pusher.
 */
class SpiralPushInjectReceiver : BroadcastReceiver() {
    @Inject lateinit var sessionStore: SessionStore
    @Inject lateinit var matrixClientProvider: MatrixClientProvider
    @Inject lateinit var pushClientSecret: PushClientSecret
    @Inject lateinit var spiralPushReceiver: SpiralPushReceiver
    @Inject lateinit var pushHandler: PushHandler
    @Inject lateinit var spiralPushDevices: SpiralPushDevices

    @AppCoroutineScope
    @Inject lateinit var appCoroutineScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        context.bindings<SpiralPushInjectReceiverBindings>().inject(this)
        val pending = goAsync()
        appCoroutineScope.launch {
            runCatchingExceptions { handle(intent) }
                .onSuccess { Timber.tag(TAG).i("${intent.action}: done") }
                .onFailure { Timber.tag(TAG).w("${intent.action}: ${it.javaClass.simpleName}") }
            pending.finish()
        }
    }

    private suspend fun handle(intent: Intent) {
        val sessionId = sessionStore.getLatestSession()?.userId?.let(::SessionId) ?: error("No session")
        when (intent.action) {
            ACTION_INJECT -> {
                val data = intent.extras?.keySet().orEmpty().associateWith { intent.getStringExtra(it) }.toMutableMap()
                if (data["cs"] == "auto") data["cs"] = pushClientSecret.getSecretForUser(sessionId)
                Timber.tag(TAG).i("Claimed: ${spiralPushReceiver.claims(data)}")
                if (spiralPushReceiver.claims(data)) spiralPushReceiver.receive(data, "Injector", intent.getStringExtra("sent_at")?.toLongOrNull())
            }
            ACTION_MATRIX -> pushHandler.handle(
                PushData(
                    eventId = EventId(checkNotNull(intent.getStringExtra("event_id"))),
                    roomId = RoomId(checkNotNull(intent.getStringExtra("room_id"))),
                    unread = null,
                    clientSecret = pushClientSecret.getSecretForUser(sessionId),
                ),
                "Injector",
            )
            ACTION_REGISTER -> spiralPushDevices.setPushKey(client(sessionId), checkNotNull(intent.getStringExtra("key")))
            ACTION_REMOVE -> spiralPushDevices.removePushKey(client(sessionId), checkNotNull(intent.getStringExtra("key")))
            else -> error("Unknown action")
        }
    }

    private suspend fun client(sessionId: SessionId) = matrixClientProvider.getOrRestore(sessionId).getOrThrow()

    private companion object {
        const val TAG = "SpiralPushInjector"
        const val ACTION_INJECT = "md.spiral.push.INJECT"
        const val ACTION_MATRIX = "md.spiral.push.MATRIX"
        const val ACTION_REGISTER = "md.spiral.push.REGISTER"
        const val ACTION_REMOVE = "md.spiral.push.REMOVE"
    }
}

@ContributesTo(AppScope::class)
interface SpiralPushInjectReceiverBindings {
    fun inject(receiver: SpiralPushInjectReceiver)
}
