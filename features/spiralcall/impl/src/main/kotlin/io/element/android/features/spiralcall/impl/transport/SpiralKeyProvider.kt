/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import io.livekit.android.e2ee.KeyProvider
import livekit.org.webrtc.FrameCryptorFactory
import livekit.org.webrtc.FrameCryptorKeyDerivationAlgorithm
import livekit.org.webrtc.FrameCryptorKeyProvider
import java.util.concurrent.ConcurrentHashMap

/**
 * The media keys of one call, as bytes: LiveKit's own provider takes a String and sends its UTF-8, which isn't our key.
 * The values are the contract with the iPhone and the assistant (W7 § 5.2). Keys may come before any connection exists, and
 * the same key twice. It outlives reconnects; the native provider is let go by [close].
 *
 * K1-K3 § 2. One per call, made before the MatrixRTC join (the first own key arrives inside it) and after `LiveKit.init`
 * (WebRTC's library: without it the native provider can't be made). Over a rejoin's new `E2EEManager` it is the same object,
 * so keys and the sender's index survive. Public for K1's spike until K3-1 deletes it.
 */
class SpiralKeyProvider(
    private val ownIdentity: String,
    override val rtcKeyProvider: FrameCryptorKeyProvider = createNativeProvider(),
) : KeyProvider, AutoCloseable {
    @Volatile
    private var senderIndex = 0
    private val receivedIndexes = ConcurrentHashMap<String, Int>()

    /** Guards the native provider from use after [close]: a key may arrive while the call ends. */
    private val nativeLock = Any()
    private var isClosed = false

    /**
     * Doesn't move a sender: [moveSender] does, after the key is here. After [close] nothing is set and the answer is false,
     * as for a key the native provider refused.
     */
    fun install(identity: String, index: Int, key: ByteArray): Boolean {
        require(index in 0 until KEY_RING_SIZE) { "Key index $index is out of the ring" }
        val isSet = synchronized(nativeLock) { !isClosed && rtcKeyProvider.setKey(identity, index, key) }
        // A key the native provider refused is not one the participant's frames can be read with
        if (isSet && identity != ownIdentity) receivedIndexes[identity] = index
        return isSet
    }

    /** What a cryptor made from now on starts with. Those that exist are moved by the caller, after this. */
    fun moveSender(index: Int) {
        require(index in 0 until KEY_RING_SIZE) { "Key index $index is out of the ring" }
        senderIndex = index
    }

    override fun getLatestKeyIndex(participantId: String): Int =
        if (participantId == ownIdentity) senderIndex else receivedIndexes[participantId] ?: 0

    /** LiveKit calls it when the server names the trailer of frames it makes itself. */
    override fun setSifTrailer(trailer: ByteArray) = synchronized(nativeLock) {
        if (!isClosed) rtcKeyProvider.setSifTrailer(trailer)
    }

    override var enableSharedKey: Boolean
        get() = false
        set(value) = require(!value) { "Media keys are never shared" }

    /** After [io.livekit.android.room.Room.release]: a cryptor may use it until then. A second call does nothing. */
    override fun close() = synchronized(nativeLock) {
        if (!isClosed) {
            isClosed = true
            rtcKeyProvider.dispose()
        }
    }

    override fun setKey(key: String, participantId: String?, keyIndex: Int?) = unsupported()
    override fun setSharedKey(key: String, keyIndex: Int?): Boolean = unsupported()
    override fun ratchetSharedKey(keyIndex: Int?): ByteArray = unsupported()
    override fun exportSharedKey(keyIndex: Int?): ByteArray = unsupported()
    override fun ratchetKey(participantId: String, keyIndex: Int?): ByteArray = unsupported()
    override fun exportKey(participantId: String, keyIndex: Int?): ByteArray = unsupported()

    /** Never the keys: this class is in crash reports. */
    override fun toString() = "SpiralKeyProvider(senderIndex=$senderIndex, participants=${receivedIndexes.size})"

    private fun unsupported(): Nothing = throw UnsupportedOperationException("Media keys are bytes")

    companion object {
        const val KEY_RING_SIZE = 256

        private fun createNativeProvider(): FrameCryptorKeyProvider = FrameCryptorFactory.createFrameCryptorKeyProvider(
            // sharedKey
            false,
            // ratchetSalt
            "LKFrameEncryptionKey".toByteArray(),
            // ratchetWindowSize
            10,
            // uncryptedMagicBytes
            "LK-ROCKS".toByteArray(),
            // failureTolerance
            -1,
            KEY_RING_SIZE,
            // discardFrameWhenCryptorNotReady
            false,
            FrameCryptorKeyDerivationAlgorithm.HKDF,
            // key length in bits
            128,
        )
    }
}
