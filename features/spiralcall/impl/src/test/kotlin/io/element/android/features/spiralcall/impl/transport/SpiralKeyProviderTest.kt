/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** K1-K3 § 2's tests of the provider, against a fake native provider (the real one needs WebRTC's library). */
class SpiralKeyProviderTest {
    private val native = FakeFrameCryptorKeyProvider()
    private val provider = SpiralKeyProvider(ownIdentity = OWN, rtcKeyProvider = native)

    @Test
    fun `16 bytes that aren't UTF-8 reach the native provider unchanged`() {
        val key = ByteArray(16) { (0x80 + it * 7).toByte() }
        // A String round trip would turn these into replacement characters
        assertThat(String(key, Charsets.UTF_8).toByteArray(Charsets.UTF_8)).isNotEqualTo(key)

        assertThat(provider.install(PEER, 3, key)).isTrue()

        val set = native.keys.single()
        assertThat(set.identity).isEqualTo(PEER)
        assertThat(set.index).isEqualTo(3)
        assertThat(set.key).isEqualTo(key)
    }

    @Test
    fun `the ring is 0 to 255`() {
        assertThat(provider.install(PEER, 255, KEY)).isTrue()
        provider.moveSender(255)
        assertThat(provider.getLatestKeyIndex(OWN)).isEqualTo(255)

        assertThrows(IllegalArgumentException::class.java) { provider.install(PEER, 256, KEY) }
        assertThrows(IllegalArgumentException::class.java) { provider.install(PEER, -1, KEY) }
        assertThrows(IllegalArgumentException::class.java) { provider.moveSender(256) }
        assertThat(native.keys).hasSize(1)
        assertThat(provider.getLatestKeyIndex(OWN)).isEqualTo(255)
    }

    @Test
    fun `the own index moves only by moveSender`() {
        provider.install(OWN, 5, KEY)
        assertThat(provider.getLatestKeyIndex(OWN)).isEqualTo(0)

        provider.moveSender(5)
        assertThat(provider.getLatestKeyIndex(OWN)).isEqualTo(5)
    }

    @Test
    fun `a received key of the own identity doesn't move the sender nor count as a participant`() {
        provider.moveSender(2)
        // A lagging listener gets the own key again, as EncryptionKeyReceived (W7 § 5.1)
        provider.install(OWN, 7, KEY)
        assertThat(provider.getLatestKeyIndex(OWN)).isEqualTo(2)
        assertThat(provider.toString()).isEqualTo("SpiralKeyProvider(senderIndex=2, participants=0)")
    }

    @Test
    fun `a received key sets that participant's index, even before it is known`() {
        assertThat(provider.getLatestKeyIndex(PEER)).isEqualTo(0)
        provider.install(PEER, 9, KEY)
        assertThat(provider.getLatestKeyIndex(PEER)).isEqualTo(9)
        assertThat(provider.getLatestKeyIndex("someone else")).isEqualTo(0)
    }

    @Test
    fun `the same key twice is harmless`() {
        assertThat(provider.install(PEER, 4, KEY)).isTrue()
        assertThat(provider.install(PEER, 4, KEY)).isTrue()
        assertThat(provider.getLatestKeyIndex(PEER)).isEqualTo(4)
        assertThat(native.keys).hasSize(2)
    }

    @Test
    fun `a key the native provider refuses is reported and doesn't move the participant's index`() {
        provider.install(PEER, 1, KEY)
        native.result = false
        assertThat(provider.install(PEER, 2, KEY)).isFalse()
        assertThat(provider.getLatestKeyIndex(PEER)).isEqualTo(1)
    }

    @Test
    fun `every String method and the shared key throw`() {
        assertThrows(UnsupportedOperationException::class.java) { provider.setKey("key", PEER, 0) }
        assertThrows(UnsupportedOperationException::class.java) { provider.setSharedKey("key", 0) }
        assertThrows(UnsupportedOperationException::class.java) { provider.ratchetSharedKey(0) }
        assertThrows(UnsupportedOperationException::class.java) { provider.exportSharedKey(0) }
        assertThrows(UnsupportedOperationException::class.java) { provider.ratchetKey(PEER, 0) }
        assertThrows(UnsupportedOperationException::class.java) { provider.exportKey(PEER, 0) }
        assertThrows(IllegalArgumentException::class.java) { provider.enableSharedKey = true }
        provider.enableSharedKey = false
        assertThat(provider.enableSharedKey).isFalse()
        assertThat(native.keys).isEmpty()
    }

    @Test
    fun `the trailer passes through and close disposes the native provider`() {
        val trailer = byteArrayOf(1, 2, 3)
        provider.setSifTrailer(trailer)
        assertThat(native.trailer).isEqualTo(trailer)

        provider.close()
        provider.close()
        assertThat(native.disposals).isEqualTo(1)
    }

    @Test
    fun `after close no key reaches the native provider`() {
        provider.close()
        assertThat(provider.install(PEER, 1, KEY)).isFalse()
        provider.setSifTrailer(byteArrayOf(9))
        assertThat(native.keys).isEmpty()
        assertThat(native.trailer).isNull()
        assertThat(provider.getLatestKeyIndex(PEER)).isEqualTo(0)
    }

    @Test
    fun `close waits for a key being installed, and no key reaches the provider after it`() {
        val isInside = CountDownLatch(1)
        val mayGoOn = CountDownLatch(1)
        native.onSetKey = {
            isInside.countDown()
            mayGoOn.await(5, TimeUnit.SECONDS)
        }
        val installer = thread { provider.install(PEER, 1, KEY) }
        assertThat(isInside.await(5, TimeUnit.SECONDS)).isTrue()
        val closer = thread { provider.close() }
        closer.join(200)
        // Without the shared lock the native provider would be freed under the key being set
        assertThat(closer.isAlive).isTrue()
        assertThat(native.disposals).isEqualTo(0)

        mayGoOn.countDown()
        installer.join()
        closer.join()
        assertThat(native.disposals).isEqualTo(1)
        assertThat(provider.install(PEER, 2, KEY)).isFalse()
        assertThat(native.isUsedAfterDispose).isFalse()
    }

    @Test
    fun `toString names no key`() {
        val key = "0123456789abcdef".toByteArray()
        provider.install(PEER, 1, key)
        provider.moveSender(1)
        val text = provider.toString()
        assertThat(text).isEqualTo("SpiralKeyProvider(senderIndex=1, participants=1)")
        assertThat(text).doesNotContain("0123")
        assertThat(text).doesNotContain(PEER)
    }

    private companion object {
        const val OWN = "@me:example.org:DEVICE"
        const val PEER = "@peer:example.org:OTHER"
        val KEY = ByteArray(16) { it.toByte() }
    }
}
