/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import livekit.org.webrtc.FrameCryptorKeyProvider

/** WebRTC's provider without its native half (pointer 0): records what reaches it. */
internal class FakeFrameCryptorKeyProvider : FrameCryptorKeyProvider(0L) {
    class SetKey(val identity: String, val index: Int, val key: ByteArray)

    val keys = mutableListOf<SetKey>()
    var result = true
    var trailer: ByteArray? = null
    var disposals = 0

    /** Runs inside [setKey], before it records the key. */
    var onSetKey: () -> Unit = {}

    /** A key reached the provider after [dispose]: a use of freed native memory in the real one. */
    var isUsedAfterDispose = false

    override fun setKey(participantId: String, index: Int, key: ByteArray): Boolean {
        onSetKey()
        if (disposals > 0) isUsedAfterDispose = true
        keys += SetKey(participantId, index, key.copyOf())
        return result
    }

    override fun setSifTrailer(sifTrailer: ByteArray) {
        trailer = sifTrailer
    }

    override fun dispose() {
        disposals++
    }
}
