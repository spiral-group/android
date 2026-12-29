/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import org.junit.Test
import uniffi.matrix_sdk_base.EncryptionState
import org.matrix.rustcomponents.sdk.SpiralPostOpening as RustSpiralPostOpening

/**
 * The two mappings around Rust's `spiral_post_opening` (rings-and-clear-posts-1.0.5 § B1): a swapped case on either side would open a
 * post sent in the clear. The rule's own six cases are tested in Rust.
 */
class SpiralPostOpeningMapperTest {
    @Test
    fun `the room's encryption reaches Rust as it is, unknown staying unknown`() {
        assertThat(true.toEncryptionState()).isEqualTo(EncryptionState.ENCRYPTED)
        assertThat(false.toEncryptionState()).isEqualTo(EncryptionState.NOT_ENCRYPTED)
        assertThat((null as Boolean?).toEncryptionState()).isEqualTo(EncryptionState.UNKNOWN)
    }

    @Test
    fun `Rust's answer comes back as it is`() {
        assertThat(RustSpiralPostOpening.OPENS.map()).isEqualTo(SpiralPostOpening.Opens)
        assertThat(RustSpiralPostOpening.ROOM_NOT_KNOWN.map()).isEqualTo(SpiralPostOpening.RoomNotKnown)
        assertThat(RustSpiralPostOpening.SENT_IN_CLEAR.map()).isEqualTo(SpiralPostOpening.SentInClear)
    }
}
