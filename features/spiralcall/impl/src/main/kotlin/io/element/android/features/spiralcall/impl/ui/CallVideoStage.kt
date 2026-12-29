/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.ui.voice.CallTileEdge
import io.element.android.features.spiralcall.impl.ui.voice.FaceInAura
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * A video call's stage (iOS's): the peer's picture in a rounded frame, their avatar there while they have none, a veil over it while the SFU
 * pauses it; our own camera small in its corner, and a tap there swaps the two. Fill for cameras, our own mirrored wherever it stands, the
 * peer's never (W7 § 9). One TalkBack node says the large picture: the peer's name, and «Video paused» while it is (iOS
 * `NativeCallVideoTileView`'s label); nothing announced as it changes.
 */
@Suppress("ContentSlotReused") // The peer's picture and ours, large and small: each drawn once
@Composable
internal fun VideoStage(
    state: CallScreenState,
    tile: CornerTileHand,
    /** How many pixels of the foot under the stage's own margin something covers. */
    coveredBelow: Int,
    modifier: Modifier = Modifier,
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    val isOwnLarge = tile.isOwnLarge(state)
    val description = if (isOwnLarge) stringResource(CommonStrings.common_you) else peerPictureText(state)
    val below = with(LocalDensity.current) { coveredBelow - 8.dp.roundToPx() }.coerceAtLeast(0)
    Box(modifier = modifier.clip(RoundedCornerShape(VIDEO_CORNER)).background(callColors().control)) {
        Box(Modifier.fillMaxSize().clearAndSetSemantics { if (description.isNotEmpty()) contentDescription = description }) {
            val own = state.localVideo
            val remote = state.remoteVideo
            when {
                isOwnLarge && own != null -> video(own, VideoLook(mirror = state.isOwnPictureMirrored, inFrame = false), Modifier.fillMaxSize())
                remote != null -> {
                    video(remote, VideoLook(mirror = false, inFrame = false), Modifier.fillMaxSize())
                    if (state.isRemoteVideoPaused) PausedVeil(isCompact = false, modifier = Modifier.fillMaxSize())
                }
                // The camera is off: the voice call's face, its ring included. Round a picture that fills the stage nothing is drawn
                else -> FaceInAura(state.peer?.userId, Modifier.align(Alignment.Center)) { CallAvatar(state) }
            }
            if (!isOwnLarge) state.heardIn?.let { HeardInBadge(it, Modifier.align(Alignment.BottomStart).padding(12.dp)) }
        }
        state.localVideo?.let { own ->
            CornerTile(
                state = tile,
                home = TileCorner.BottomEnd,
                margin = DpSize(12.dp, 12.dp),
                description = if (isOwnLarge) peerPictureText(state) else stringResource(CommonStrings.common_you),
                onSwap = if (tile.canSwap(state)) tile::swap else null,
                coveredBelow = below,
            ) {
                if (isOwnLarge) PeerTile(state, video = video) else OwnTile(state, own, video = video)
            }
        }
    }
}

/** Who it is, that their picture is paused, and the language they are heard in. */
@Composable
private fun peerPictureText(state: CallScreenState): String = listOfNotNull(
    state.title.ifEmpty { null },
    stringResource(SpiralStrings.screen_native_call_video_paused).takeIf { state.isRemoteVideoPaused },
    state.heardIn?.let { heardInText(it) },
).joinToString(", ")

/** Our own picture in the corner, its edge moved by our own voice as a group's tiles are (operator, 2026-12-24), and kept inside its corners. */
@Composable
internal fun OwnTile(
    state: CallScreenState,
    source: VideoSource,
    modifier: Modifier = Modifier,
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    Box(modifier.fillMaxSize()) {
        video(source, VideoLook(mirror = state.isOwnPictureMirrored, inFrame = true), Modifier.fillMaxSize().clip(RoundedCornerShape(SMALL_CORNER)))
        state.ownUserId?.let { CallTileEdge(it, SMALL_CORNER, Modifier.matchParentSize().clip(RoundedCornerShape(SMALL_CORNER)), callVoiceColor()) }
    }
}

/**
 * The other side in the corner while our own picture is large: a person's picture, or their face with the camera off, in the edge of their
 * voice; an assistant's face in its Aura, as on its page.
 */
@Composable
internal fun PeerTile(state: CallScreenState, modifier: Modifier = Modifier, video: @Composable (VideoSource, VideoLook, Modifier) -> Unit) {
    val peer = state.peer ?: return
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(SMALL_CORNER)).background(callColors().control)) {
            val remote = state.remoteVideo
            if (remote != null) {
                video(remote, VideoLook(mirror = false, inFrame = true), Modifier.fillMaxSize())
                if (state.isRemoteVideoPaused) PausedVeil(isCompact = true, modifier = Modifier.fillMaxSize())
            } else {
                FaceInAura(peer.userId.takeIf { peer.isAgent }, Modifier.align(Alignment.Center)) {
                    CallAvatar(state, size = TILE_FACE, showsAgentBadge = state.assistants.stage == null)
                }
            }
            state.heardIn?.let { HeardInBadge(it, Modifier.align(Alignment.TopStart).padding(4.dp), isCompact = true) }
        }
        if (!peer.isAgent) CallTileEdge(peer.userId, SMALL_CORNER, Modifier.matchParentSize().clip(RoundedCornerShape(SMALL_CORNER)), callVoiceColor())
    }
}

internal val VIDEO_CORNER = 28.dp // raw: iOS's call shapes
private val SMALL_CORNER = 16.dp // raw: iOS's call shapes
private val TILE_FACE = 52.dp
