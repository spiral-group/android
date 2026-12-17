/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/** The simulcast layer to ask for. */
enum class VideoQuality { LOW, MEDIUM, HIGH }

/**
 * The layer for one sender (iOS `LiveKitCallTransport.preferredVideoQuality`). With a group's stage: the staged person's
 * devices the top layer, the strip's thumbnails the lowest. Without one, by how many video publications are subscribed:
 * up to two tiles cover most of the screen each, past four they are small.
 */
fun videoQuality(identity: String, stagedVideoIdentities: Set<String>, subscribedVideoCount: Int): VideoQuality = when {
    stagedVideoIdentities.isNotEmpty() -> if (identity in stagedVideoIdentities) VideoQuality.HIGH else VideoQuality.LOW
    subscribedVideoCount < 3 -> VideoQuality.HIGH
    subscribedVideoCount <= 4 -> VideoQuality.MEDIUM
    else -> VideoQuality.LOW
}

/** A 1:1 video call's two tiles (W7 § 4.10, iOS `NativeCallVideoStage`). */
data class VideoStageTiles(val large: VideoTile?, val small: VideoTile?)

/** The peer is "settled" on their first picture, or after their camera stayed off this long while connected. */
const val PEER_SETTLE_MS = 3_000L

/**
 * Large is the peer once settled or showing a picture, else me; [isSelfVideoLarge] is the person's swap by tap.
 * Without a local tile the peer fills the stage alone.
 */
fun videoStage(remote: VideoTile?, local: VideoTile?, isPeerSettled: Boolean, isSelfVideoLarge: Boolean): VideoStageTiles {
    val selfLeads = isSelfVideoLarge || !(isPeerSettled || remote?.source != null)
    return if (selfLeads && local != null) VideoStageTiles(local, remote) else VideoStageTiles(remote ?: local, remote?.let { local })
}

/** The peer is connected and has no camera on: their camera is off, not on its way. */
fun isCameraOff(peer: VideoTile): Boolean =
    peer.source == null && peer.participant.mediaState == CallParticipant.MediaState.CONNECTED && !peer.participant.isVideoEnabled
