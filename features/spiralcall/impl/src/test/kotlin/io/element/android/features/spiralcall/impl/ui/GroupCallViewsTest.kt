/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A group call drawn (W7 § 9; iOS `groupVideoFocus`, `NativeCallTileStrip`): its pictures, what TalkBack says, the strip's pages. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupCallViewsTest : RobolectricTest() {
    @Test
    fun `a page holds as many whole tiles as fit at their smallest, at least one`() {
        // A 360 dp strip, 80 dp tiles 8 dp apart: four, as on iOS's usual phone
        assertThat(tilesPerPage(length = 360f, minimum = 80f, spacing = 8f)).isEqualTo(4)
        assertThat(tilesPerPage(length = 343f, minimum = 80f, spacing = 8f)).isEqualTo(3)
        // Large text makes the tiles' smallest length 160 dp: two
        assertThat(tilesPerPage(length = 360f, minimum = 160f, spacing = 8f)).isEqualTo(2)
        assertThat(tilesPerPage(length = 60f, minimum = 80f, spacing = 8f)).isEqualTo(1)
        assertThat(tilesPerPage(length = 0f, minimum = 80f, spacing = 8f)).isEqualTo(0)
    }

    @Test
    fun `Focus draws every picture once in its frame, ours mirrored and the others not`() = runAndroidComposeUiTest<ComponentActivity> {
        val share = VideoSource("@taras:spiral.md:B", "TR_share", isLocal = false, source = TrackSource.SCREEN_SHARE_VIDEO)
        val mira = VideoSource("@mira:spiral.md:A", "TR_mira", isLocal = false)
        val own = VideoSource("@me:spiral.md:PHONE", "", isLocal = true)
        val drawn = mutableMapOf<VideoSource, VideoLook>()
        setContent {
            CallScreenView(
                state = groupState(
                    stage = seat("@taras:spiral.md", "Taras", video = share),
                    strip = listOf(seat("@mira:spiral.md", "Mira", video = mira), seat("@me:spiral.md", null, video = own, isLocal = true)),
                    hasVideo = true,
                ),
                onMinimise = {},
                onOpenSettings = {},
                video = { source, look, _ ->
                    DisposableEffect(source) {
                        assertThat(drawn.put(source, look)).isNull()
                        onDispose { drawn.remove(source) }
                    }
                },
            )
        }
        waitForIdle()
        assertThat(drawn).containsExactly(
            share,
            VideoLook(mirror = false, inFrame = true),
            mira,
            VideoLook(mirror = false, inFrame = true),
            own,
            VideoLook(mirror = true, inFrame = true),
        )
    }

    @Test
    fun `our back camera's picture isn't mirrored, in a group or in a 1-1 call`() = runAndroidComposeUiTest<ComponentActivity> {
        val own = VideoSource("@me:spiral.md:PHONE", "", isLocal = true)
        val looks = mutableListOf<VideoLook>()
        var state by mutableStateOf(
            groupState(
                stage = seat("@mira:spiral.md", "Mira"),
                strip = listOf(seat("@me:spiral.md", null, video = own, isLocal = true)),
                hasVideo = true,
            ).copy(isOwnPictureMirrored = false)
        )
        setContent {
            CallScreenView(state = state, onMinimise = {}, onOpenSettings = {}, video = { source, look, _ -> if (source == own) looks += look })
        }
        waitForIdle()
        assertThat(looks.last().mirror).isFalse()

        state = aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), isCameraOn = true, localVideo = own, isOwnPictureMirrored = false)
        waitForIdle()
        assertThat(looks.last()).isEqualTo(VideoLook(mirror = false, inFrame = true))
    }

    @Test
    fun `a strip tile on a page out of sight draws no picture`() = runAndroidComposeUiTest<ComponentActivity> {
        val strip = (1..9).map { seat("@p$it:spiral.md", "P$it", video = VideoSource("@p$it:spiral.md:D", "TR_$it", isLocal = false)) }
        val drawn = mutableSetOf<VideoSource>()
        setContent {
            CallScreenView(
                state = groupState(stage = seat("@mira:spiral.md", "Mira"), strip = strip, hasVideo = true),
                onMinimise = {},
                onOpenSettings = {},
                video = { source, _, _ ->
                    DisposableEffect(source) {
                        drawn += source
                        onDispose { drawn -= source }
                    }
                },
            )
        }
        waitForIdle()
        // The first page only: the others build nothing until swiped to
        assertThat(drawn).isNotEmpty()
        assertThat(drawn.size).isLessThan(strip.size)
        assertThat(drawn).containsExactlyElementsIn(strip.take(drawn.size).map { it.video })
    }

    @Test
    fun `TalkBack hears who a tile is, its camera off, its mute and its speech`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CallScreenView(
                state = groupState(
                    stage = seat("@mira:spiral.md", "Mira", video = VideoSource("@mira:spiral.md:A", "TR_mira", isLocal = false), isSpeaking = true),
                    strip = listOf(seat("@taras:spiral.md", "Taras", isMuted = true), seat("@oksana:spiral.md", "Oksana", note = SeatNote.ON_HOLD)),
                    hasVideo = true,
                ),
                onMinimise = {},
                onOpenSettings = {},
                video = { _, _, _ -> },
            )
        }
        onNodeWithContentDescription("Mira").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Speaking"))
        onNodeWithContentDescription("Taras, Camera off, Muted").assertExists()
        onNodeWithContentDescription("Oksana, On hold, Camera off").assertExists()
    }

    @Test
    fun `without pictures the faces say who they are and what holds them up`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CallScreenView(
                state = groupState(
                    stage = seat("@mira:spiral.md", "Mira", isSpeaking = true),
                    strip = listOf(
                        seat("@taras:spiral.md", "Taras", note = SeatNote.WAITING_FOR_KEYS),
                        seat("@me:spiral.md", null, isLocal = true, isMuted = true)
                    ),
                    hasVideo = false,
                ),
                onMinimise = {},
                onOpenSettings = {},
                video = { _, _, _ -> error("Faces draw no picture") },
            )
        }
        onNodeWithContentDescription("Mira").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Speaking"))
        onNodeWithContentDescription("Taras, Waiting for encryption…").assertExists()
        onNodeWithContentDescription("You, Muted").assertExists()
    }

    @Test
    fun `over a picture the label says media that can't be decrypted yet, not a connection still being made`() = runAndroidComposeUiTest<ComponentActivity> {
        val mira = VideoSource("@mira:spiral.md:A", "TR_mira", isLocal = false)
        val taras = VideoSource("@taras:spiral.md:B", "TR_taras", isLocal = false)
        setContent {
            CallScreenView(
                state = groupState(
                    stage = seat("@mira:spiral.md", "Mira", video = mira, note = SeatNote.WAITING_FOR_KEYS),
                    strip = listOf(seat("@taras:spiral.md", "Taras", video = taras, note = SeatNote.CONNECTING), seat("@me:spiral.md", null, isLocal = true)),
                    hasVideo = true,
                ),
                onMinimise = {},
                onOpenSettings = {},
                video = { _, _, _ -> },
            )
        }
        onNodeWithText("Mira · Waiting for encryption…", useUnmergedTree = true).assertExists()
        onNodeWithText("Taras", useUnmergedTree = true).assertExists()
    }

    // A name that ends in a digit, then its note: a «·» there reads as a zero in Persian
    @Test
    @Config(qualifiers = "fa")
    fun `over a picture a name and its note join with the language's separator`() = runAndroidComposeUiTest<ComponentActivity> {
        val mira = VideoSource("@mira:spiral.md:A", "TR_mira", isLocal = false)
        setContent {
            CallScreenView(
                state = groupState(
                    stage = seat("@mira:spiral.md", "Mira 2", video = mira, note = SeatNote.WAITING_FOR_KEYS),
                    strip = listOf(seat("@me:spiral.md", null, isLocal = true)),
                    hasVideo = true,
                ),
                onMinimise = {},
                onOpenSettings = {},
                video = { _, _, _ -> },
            )
        }
        onNodeWithText("Mira 2\u060C ", substring = true, useUnmergedTree = true).assertExists()
        onNodeWithText("Mira 2 \u00B7", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExists() = assertExists()

    private fun groupState(stage: SeatState, strip: List<SeatState>, hasVideo: Boolean) = aCallScreenState(
        status = CallStatus.Present(people = strip.size + 1, agents = 0),
        title = "Family",
        group = GroupCallState(stage, strip.toImmutableList(), hasVideo),
    )

    private fun seat(
        userId: String,
        name: String?,
        video: VideoSource? = null,
        isLocal: Boolean = false,
        isSpeaking: Boolean = false,
        isMuted: Boolean = false,
        note: SeatNote? = null,
    ) = SeatState(
        userId,
        name,
        avatarName = name ?: "Me",
        avatarUrl = null,
        isLocal = isLocal,
        isSpeaking = isSpeaking,
        isMuted = isMuted,
        note = note,
        video = video,
        isStreamPaused = false,
        heardIn = null,
    )
}
