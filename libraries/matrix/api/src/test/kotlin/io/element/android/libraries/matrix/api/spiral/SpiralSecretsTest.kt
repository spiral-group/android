/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import org.junit.Test

class SpiralSecretsTest {
    @Test
    fun `the token does not show`() {
        val credentials = SpiralRtcCredentials(url = "wss://sfu", token = "s3cr3t", identity = "me")
        assertThat(credentials.toString()).isEqualTo("SpiralRtcCredentials(url=wss://sfu, token=<redacted>, identity=me)")
    }

    @Test
    fun `a media key does not show, in an update either`() {
        val key = SpiralRtcKey("me", 255, byteArrayOf(101, 102))
        assertThat(key.toString()).isEqualTo("SpiralRtcKey(participantIdentity=me, index=255, key=<redacted>)")
        assertThat(SpiralRtcUpdate.OwnEncryptionKeyChanged(key).toString()).doesNotContain("101")
    }

    @Test
    fun `the file key of an upload does not show`() {
        assertThat(SpiralEncryptedUpload("mxc://a/b", """{"k":"s3cr3t"}""").toString()).doesNotContain("s3cr3t")
    }

    @Test
    fun `media keys are equal by content`() {
        val key = SpiralRtcKey("me", 1, byteArrayOf(1, 2))
        assertThat(key).isEqualTo(SpiralRtcKey("me", 1, byteArrayOf(1, 2)))
        assertThat(key.hashCode()).isEqualTo(SpiralRtcKey("me", 1, byteArrayOf(1, 2)).hashCode())
        assertThat(key).isNotEqualTo(SpiralRtcKey("me", 1, byteArrayOf(1, 3)))
        assertThat(key).isNotEqualTo(SpiralRtcKey("me", 2, byteArrayOf(1, 2)))
        assertThat(key).isNotEqualTo(SpiralRtcKey("you", 1, byteArrayOf(1, 2)))
    }
}
