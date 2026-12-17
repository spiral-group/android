/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** W7 § 4.9 and § 9's group: who the stage can turn to, and who sits where (iOS `groupVideoFocus`, `NativeCallPeopleSpotlight`). */
class GroupStageTest {
    private val me = person("@me:spiral.md", isLocal = true)
    private val anna = person("@anna:spiral.md")
    private val bohdan = person("@bohdan:spiral.md", isVideoEnabled = true)
    private val agent = person("@agent-mira:spiral.md", isAgent = true)
    private val roster = listOf(me, agent, anna, bohdan)

    @Test
    fun `only the other people can take the stage, never an agent and never me`() {
        assertThat(focusCandidates(roster)).containsExactly("@anna:spiral.md", "@bohdan:spiral.md").inOrder()
    }

    @Test
    fun `the staged person fills the stage, the others in the strip with me last, no agent anywhere`() {
        val layout = groupStage(roster, tilesOf(roster), stagedUserId = "@bohdan:spiral.md")

        assertThat(layout.stage?.participant?.userId).isEqualTo("@bohdan:spiral.md")
        assertThat(layout.strip.map { it.participant.userId }).containsExactly("@anna:spiral.md", "@me:spiral.md").inOrder()
    }

    @Test
    fun `without a staged person the first other takes the stage, and alone I do`() {
        assertThat(groupStage(roster, tilesOf(roster), stagedUserId = null).stage?.participant?.userId).isEqualTo("@anna:spiral.md")
        assertThat(groupStage(roster, tilesOf(roster), stagedUserId = "@gone:spiral.md").stage?.participant?.userId).isEqualTo("@anna:spiral.md")

        val alone = groupStage(listOf(me, agent), tilesOf(listOf(me, agent)), stagedUserId = null)
        assertThat(alone.stage?.participant?.userId).isEqualTo("@me:spiral.md")
        assertThat(alone.strip).isEmpty()
    }

    @Test
    fun `a seat carries its picture, a camera off has none`() {
        val share = VideoSource("@bohdan:spiral.md:B", "TR_share", isLocal = false, source = TrackSource.SCREEN_SHARE_VIDEO)
        val tiles = listOf(VideoTile(anna, null), VideoTile(bohdan, share, isStreamPaused = true), VideoTile(me, null))

        val layout = groupStage(roster, tiles, stagedUserId = "@bohdan:spiral.md")

        assertThat(layout.stage?.video).isEqualTo(share)
        assertThat(layout.stage?.isStreamPaused).isTrue()
        assertThat(layout.strip.map { it.video }).containsExactly(null, null)
    }

    @Test
    fun `the group shows pictures while anybody's camera or screen is live, mine too`() {
        assertThat(groupStage(listOf(me, anna), tilesOf(listOf(me, anna)), null).hasVideo).isFalse()
        val myCamera = me.copy(isVideoEnabled = true)
        val withMine = listOf(VideoTile(anna, null), VideoTile(myCamera, VideoSource("me", "", isLocal = true)))
        assertThat(groupStage(listOf(myCamera, anna), withMine, null).hasVideo).isTrue()
        // A camera said on whose picture hasn't come yet is still a video call: the placeholder, not the faces
        assertThat(groupStage(roster, tilesOf(roster), null).hasVideo).isTrue()
    }

    @Test
    fun `a person's note is the media path first, then a hold, then a reconnection`() {
        assertThat(anna.copy(mediaState = CallParticipant.MediaState.CONNECTING, isOnHold = true).note).isEqualTo(SeatNote.CONNECTING)
        assertThat(anna.copy(mediaState = CallParticipant.MediaState.WAITING_FOR_KEYS).note).isEqualTo(SeatNote.WAITING_FOR_KEYS)
        assertThat(anna.copy(isOnHold = true, isReconnecting = true).note).isEqualTo(SeatNote.ON_HOLD)
        assertThat(anna.copy(isReconnecting = true).note).isEqualTo(SeatNote.RECONNECTING)
        assertThat(anna.note).isNull()
    }

    @Test
    fun `a name nobody gave reads as the user id's local part, in words`() {
        assertThat(fallbackName("@anna-maria:spiral.md")).isEqualTo("Anna Maria")
        assertThat(fallbackName("@bohdan:spiral.md")).isEqualTo("Bohdan")
        assertThat(fallbackName("@:spiral.md")).isEqualTo("@:spiral.md")
    }

    private fun tilesOf(people: List<CallParticipant>) = people.filter { !it.isAgent }.map { VideoTile(it, null) }

    private fun person(userId: String, isLocal: Boolean = false, isAgent: Boolean = false, isVideoEnabled: Boolean = false) = CallParticipant(
        id = "$userId:DEVICE",
        userId = userId,
        isAgent = isAgent,
        mediaState = CallParticipant.MediaState.CONNECTED,
        isSpeaking = false,
        isAudioEnabled = true,
        isLocal = isLocal,
        isVideoEnabled = isVideoEnabled,
    )
}
