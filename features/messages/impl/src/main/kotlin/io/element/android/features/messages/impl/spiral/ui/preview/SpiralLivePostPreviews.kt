/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.element.android.features.messages.impl.spiral.posts.SpiralPostCardState
import io.element.android.features.messages.impl.spiral.ui.SpiralPostView
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostFailure
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A live post's row in its states (W9 § 4.3): while it starts (the card, the spinner once it is late), when it couldn't start (with
 * Retry), and running (the app where the card was, here a stand-in drawing, since a preview has no `:posts`). Always the card's size.
 */
@PreviewsDayNight
@Composable
internal fun SpiralLivePostPreview() = ElementPreview {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            SpiralPostCover(isLoading = true),
            SpiralPostCover(failure = SpiralPostFailure.FailedToStart),
            SpiralPostCover(isShown = false),
        ).forEach { SpiralLivePost(it) }
    }
}

/**
 * A live post's row when a moment may cure it (W9 § 4.10): «try again», then the same while a try loads (Retry held); and a post waiting
 * for a slot, «Tap to open» (W9 § 8.7). Not named SpiralLivePost…, so recorded.txt's SpiralLivePost leaves it out until the operator
 * approves the look.
 */
@PreviewsDayNight
@Composable
internal fun SpiralLiveRowWaitingPreview() = ElementPreview {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            SpiralPostCover(failure = SpiralPostFailure.Temporary),
            SpiralPostCover(failure = SpiralPostFailure.Temporary, isLoading = true),
            SpiralPostCover(waitsForTap = true),
        ).forEach { SpiralLivePost(it) }
    }
}

/** A published post whose file the server no longer has (D10): it says so, as a draft's gone file, and offers no Retry. */
@PreviewsDayNight
@Composable
internal fun SpiralLiveRowFileGonePreview() = ElementPreview {
    SpiralLivePost(SpiralPostCover(failure = SpiralPostFailure.FileGone))
}

/** The same states in a wide post (4:1), which lays its words out in a row, Retry at the end; a file gone has none (D10). */
@PreviewsDayNight
@Composable
internal fun SpiralLiveRowWidePreview() = ElementPreview {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            SpiralPostCover(failure = SpiralPostFailure.FailedToStart),
            SpiralPostCover(failure = SpiralPostFailure.Temporary),
            SpiralPostCover(failure = SpiralPostFailure.FileGone),
            SpiralPostCover(waitsForTap = true),
        ).forEach { SpiralLivePost(it, aspect = 4.0 / 1) }
    }
}

/** A post's row in a timeline whose live posts are in [cover]'s state. */
@Composable
private fun SpiralLivePost(cover: SpiralPostCover, aspect: Double = 4.0 / 3) {
    CompositionLocalProvider(LocalSpiralPostTimeline provides PreviewTimeline(cover)) {
        SpiralPostView(aLivePost(aspect), SpiralPostCardState.NotRead, onContentLayoutChange = {})
    }
}

/** A timeline whose posts all show [shown]: the cover, or a stand-in drawing for a running app. */
internal class PreviewTimeline(private val shown: SpiralPostCover) : SpiralPostTimeline {
    @Composable
    override fun Post(post: SpiralPostRef, modifier: Modifier, onLongClick: (() -> Unit)?, cover: @Composable (SpiralPostCover) -> Unit) {
        Box(modifier) {
            if (shown.isShown) {
                cover(shown)
            } else {
                Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFF8B5CF6)))))
            }
        }
    }

    override fun tapToOpen(post: SpiralPostRef) = Unit

    override fun retry(post: SpiralPostRef) = Unit

    override fun expand(post: SpiralPostRef) = Unit

    @Composable
    override fun Viewer(over: @Composable () -> Unit) = over()

    override val isViewerOpen = MutableStateFlow(false)

    override fun setCovered(covered: Boolean) = Unit

    override fun close() = Unit
}

private fun aLivePost(aspect: Double) = SpiralPostContent(
    title = "Where shall we eat on Friday?",
    appId = "tpl-poll",
    displayAspect = aspect,
    runtime = "1.3",
    isRuntimeSupported = true,
    plainBody = "",
    eventId = EventId("\$post"),
    senderId = UserId("@alice:server.org"),
    artifactSha256 = "0".repeat(64),
    artifactSource = MediaSource("mxc://server.org/post"),
)
