/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.publish

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * A catalogue template published by this phone from adb, through the publisher a screen will use (I5's live check; the catalogue and
 * drafts that publish for a person are I6 and I7). Debug builds only, guarded by `android.permission.DUMP`, which the shell has and no
 * app can get:
 *
 * ```
 * R=md.spiral.messenger.dev.debug/io.element.android.features.spiralpost.impl.publish.SpiralPostPublishReceiver
 * adb shell am broadcast -n $R -a md.spiral.posts.PUBLISH --es room_id '!r:localhost' --es title Dice \
 *     --es manifest <manifest.json, base64> --es module <the module, base64>
 * ```
 * The latest session publishes; the log says `PUBLISH: <event id>` or why not.
 */
class SpiralPostPublishReceiver : BroadcastReceiver() {
    @Inject lateinit var sessionStore: SessionStore
    @Inject lateinit var matrixClientProvider: MatrixClientProvider
    @Inject lateinit var dispatchers: CoroutineDispatchers
    @Inject lateinit var posts: SpiralAppPosts
    @Inject lateinit var artifacts: SpiralPostArtifacts

    @AppCoroutineScope
    @Inject lateinit var appCoroutineScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PUBLISH) return
        context.bindings<SpiralPostPublishReceiverBindings>().inject(this)
        val pending = goAsync()
        appCoroutineScope.launch {
            try {
                runCatchingExceptions { publish(intent) }
                    .onSuccess { Timber.tag(TAG).i("PUBLISH: $it") }
                    .onFailure { Timber.tag(TAG).w("PUBLISH failed: ${it.javaClass.simpleName} ${it.cause?.javaClass?.simpleName.orEmpty()}") }
            } finally {
                // Also when the scope is cancelled: the broadcast never outlives its answer
                pending.finish()
            }
        }
    }

    private suspend fun publish(intent: Intent): String {
        val sessionId = sessionStore.getLatestSession()?.userId?.let(::SessionId) ?: error("No session")
        val client = matrixClientProvider.getOrRestore(sessionId).getOrThrow()
        val room = client.getJoinedRoom(RoomId(checkNotNull(intent.getStringExtra("room_id")))) ?: error("Not a room of this user")
        return room.use {
            DefaultSpiralAppPublisher(client, artifacts, dispatchers, posts).publishTemplate(
                manifestJson = intent.decoded("manifest"),
                module = intent.decoded("module"),
                title = checkNotNull(intent.getStringExtra("title")),
                room = it,
            ).getOrThrow().value
        }
    }

    private fun Intent.decoded(key: String) = String(Base64.decode(checkNotNull(getStringExtra(key)), Base64.DEFAULT))

    private companion object {
        const val TAG = "SpiralPostPublisher"
        const val ACTION_PUBLISH = "md.spiral.posts.PUBLISH"
    }
}

@ContributesTo(AppScope::class)
interface SpiralPostPublishReceiverBindings {
    fun inject(receiver: SpiralPostPublishReceiver)
}
