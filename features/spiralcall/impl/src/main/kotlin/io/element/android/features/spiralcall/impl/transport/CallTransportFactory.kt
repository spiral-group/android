/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.CoroutineScope

/** Makes one call's transport (K1–K3 § 4.2). The session makes it before the MatrixRTC join: the first own key comes inside it. */
fun interface CallTransportFactory {
    /**
     * @param ownIdentity the MatrixRTC session's: our keys are installed, and looked up by every peer, under it.
     * @param encryptMedia the room is encrypted.
     * @param scope the call's work scope, on the session's dispatcher; it outlives the call's screen.
     */
    fun create(ownIdentity: String, encryptMedia: Boolean, scope: CoroutineScope): CallTransport
}

/** LiveKit's: [LiveKitCallTransport.create] loads LiveKit before the key provider, which needs WebRTC's library (K1). */
@ContributesBinding(AppScope::class)
class DefaultCallTransportFactory(
    @ApplicationContext private val context: Context,
) : CallTransportFactory {
    override fun create(ownIdentity: String, encryptMedia: Boolean, scope: CoroutineScope): CallTransport =
        LiveKitCallTransport.create(context, ownIdentity, encryptMedia, scope)
}
