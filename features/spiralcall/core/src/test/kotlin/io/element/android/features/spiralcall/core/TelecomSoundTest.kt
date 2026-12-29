/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** What is asked of Telecom, and whose a move of the sound is (2026-12-27: a call's sound went to a watch by itself). */
class TelecomSoundTest {
    private val ear = SoundEndpoint("ear", SoundPlace.EARPIECE)
    private val speaker = SoundEndpoint("spk", SoundPlace.SPEAKER)

    /** Buds or a watch: Telecom's list doesn't say which. */
    private val device = SoundEndpoint("bt", SoundPlace.DEVICE)
    private val phone = listOf(ear, speaker)
    private val all = phone + device

    @Test
    fun `a device nobody picked is never asked for, listed or not`() {
        for (current in listOf(null, ear, speaker, device)) {
            for (isSettling in listOf(true, false)) {
                assertThat(askOfTelecom(all, current, isSpeakerEnabled = true, pick = null, isSettling)).isNotEqualTo(device)
                assertThat(askOfTelecom(all, current, isSpeakerEnabled = false, pick = null, isSettling)).isNotEqualTo(device)
            }
        }
    }

    @Test
    fun `the default speaker is asked at once with nothing listed, and waits for Telecom beside a device`() {
        assertThat(askOfTelecom(phone, ear, isSpeakerEnabled = true, pick = null, isSettling = true)).isEqualTo(speaker)
        assertThat(askOfTelecom(all, ear, isSpeakerEnabled = true, pick = null, isSettling = true)).isNull()
        assertThat(askOfTelecom(all, device, isSpeakerEnabled = true, pick = null, isSettling = true)).isNull()
        assertThat(askOfTelecom(all, ear, isSpeakerEnabled = true, pick = null, isSettling = false)).isEqualTo(speaker)
        assertThat(askOfTelecom(all, speaker, isSpeakerEnabled = true, pick = null, isSettling = false)).isNull()
    }

    @Test
    fun `with nothing wished for, only a speaker nobody chose is left, for the earpiece`() {
        assertThat(askOfTelecom(phone, speaker, isSpeakerEnabled = false, pick = null, isSettling = true)).isEqualTo(ear)
        assertThat(askOfTelecom(all, speaker, isSpeakerEnabled = false, pick = null, isSettling = true)).isNull()
        assertThat(askOfTelecom(all, speaker, isSpeakerEnabled = false, pick = null, isSettling = false)).isEqualTo(ear)
        for (current in listOf(null, ear, device)) {
            assertThat(askOfTelecom(all, current, isSpeakerEnabled = false, pick = null, isSettling = false)).isNull()
        }
        // A tablet
        assertThat(askOfTelecom(listOf(speaker), speaker, isSpeakerEnabled = false, pick = null, isSettling = false)).isNull()
    }

    @Test
    fun `the person's pick is asked at once, one that a new device may take waits, and one that is gone isn't asked`() {
        for (isPersons in listOf(true, false)) {
            val picks = listOf(ear to SoundPick(SoundPlace.EARPIECE, isPersons = isPersons), device to SoundPick(SoundPlace.DEVICE, "bt", isPersons))
            for ((endpoint, pick) in picks) {
                assertThat(askOfTelecom(all, speaker, isSpeakerEnabled = false, pick, isSettling = true)).isEqualTo(endpoint.takeIf { isPersons })
                assertThat(askOfTelecom(all, speaker, isSpeakerEnabled = false, pick, isSettling = false)).isEqualTo(endpoint)
            }
        }
        val gone = SoundPick(SoundPlace.DEVICE, "gone", isPersons = true)
        assertThat(askOfTelecom(all, ear, isSpeakerEnabled = false, gone, isSettling = false)).isNull()
    }

    @Test
    fun `a move outside the app is the person's, unless Telecom is settling, we asked for it or a phone call has the sound`() {
        fun isPicked(
            from: SoundEndpoint?,
            to: SoundEndpoint?,
            asked: String? = null,
            pick: SoundPick? = null,
            isSettling: Boolean = false,
            isHeld: Boolean = false,
        ) = isPickedOutside(from, to, asked, pick, isSettling, isHeld)

        for (to in listOf(speaker, device)) assertThat(isPicked(ear, to)).isTrue()
        assertThat(isPicked(device, ear)).isTrue()
        assertThat(isPicked(ear, ear)).isFalse()
        assertThat(isPicked(null, ear)).isFalse()
        assertThat(isPicked(ear, null)).isFalse()
        assertThat(isPicked(ear, speaker, asked = "spk")).isFalse()
        assertThat(isPicked(ear, speaker, isHeld = true)).isFalse()
        assertThat(isPicked(device, ear, isSettling = true)).isFalse()
        assertThat(isPicked(ear, device, isSettling = true)).isFalse()
        assertThat(isPicked(ear, speaker, isSettling = true)).isTrue()
        assertThat(isPicked(ear, speaker, pick = SoundPick(SoundPlace.EARPIECE, isPersons = true), isSettling = true)).isFalse()
    }

    @Test
    fun `the call goes with a device Telecom left the sound on, unless the person picked meanwhile or it is gone`() {
        assertThat(followsDevice(all, device, pick = null)).isTrue()
        assertThat(followsDevice(all, device, SoundPick(SoundPlace.SPEAKER, isPersons = false))).isTrue()
        assertThat(followsDevice(all, device, SoundPick(SoundPlace.SPEAKER, isPersons = true))).isFalse()
        assertThat(followsDevice(phone, device, pick = null)).isFalse()
        assertThat(followsDevice(all, ear, pick = null)).isFalse()
    }
}
