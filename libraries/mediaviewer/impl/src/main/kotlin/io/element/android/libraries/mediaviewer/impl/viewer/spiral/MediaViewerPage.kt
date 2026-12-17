/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.viewfolder.api.TextFileViewer
import io.element.android.libraries.audio.api.AudioFocus
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeVideo
import io.element.android.libraries.designsystem.atomic.molecules.IconTitleSubtitleMolecule
import io.element.android.libraries.designsystem.components.BigIcon
import io.element.android.libraries.designsystem.components.async.AsyncIndicator
import io.element.android.libraries.designsystem.components.async.AsyncLoading
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.ui.media.contentvalidation.collectMediaState
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import io.element.android.libraries.mediaviewer.impl.R
import io.element.android.libraries.mediaviewer.impl.local.LocalMediaView
import io.element.android.libraries.mediaviewer.impl.local.PlayableState
import io.element.android.libraries.mediaviewer.impl.local.rememberLocalMediaViewState
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.OverzoomEffect
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.rememberZoomableState

/**
 * One page of the viewer (A16 plan § 3.4, 3.5): the media at its final frame from the first moment (the thumbnail stands
 * there until the file is ready), a failure in place with Retry while the pager and the chrome stay, and the drag down that
 * closes it. The drag works only while the page isn't zoomed and the pager isn't moving; [onDragProgress] says how far it
 * has gone towards closing, from 0 to 1, and [onDragClose] that it was let go where it closes the viewer.
 */
@Composable
internal fun MediaViewerPage(
    data: MediaViewerPageData.MediaViewerData,
    isDisplayed: Boolean,
    isPagerMoving: Boolean,
    bottomPaddingInPixels: Int,
    textFileViewer: TextFileViewer,
    audioFocus: AudioFocus?,
    onTap: () -> Unit,
    onVideoControlsVisibilityChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onOpenWith: () -> Unit,
    onDragProgress: (Float) -> Unit,
    onDragClose: () -> Unit,
    navigationBarPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val downloadedMedia by data.downloadedMedia
    val mediaValidation by data.validationState.collectMediaState(data.mediaSource.safeUrl)
    val thumbnailValidation by data.validationState.collectMediaState(data.thumbnailSource?.safeUrl)
    val zoomableState = rememberZoomableState(zoomSpec = ZoomSpec(maxZoomFactor = 4f, overzoomEffect = OverzoomEffect.NoLimits))
    val localMediaViewState = rememberLocalMediaViewState(zoomableState)
    val currentOnVideoControlsVisibilityChange by rememberUpdatedState(onVideoControlsVisibilityChange)
    val playableState = localMediaViewState.playableState
    LaunchedEffect(playableState) {
        // A video's own controls and the chrome come and go together (upstream's rule).
        if (playableState is PlayableState.Playable) currentOnVideoControlsVisibilityChange(playableState.isShowingControls)
    }

    val density = LocalDensity.current
    var heightPx by remember { mutableIntStateOf(0) }
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val drag = with(density) { MediaViewerDrag(x = offset.value.x.toDp().value, y = offset.value.y.toDp().value, height = heightPx.toDp().value) }
    val currentOnDragProgress by rememberUpdatedState(onDragProgress)
    LaunchedEffect(drag.progress) { currentOnDragProgress(drag.progress) }
    val zoomFraction = zoomableState.zoomFraction ?: 0f
    val canDrag = zoomFraction == 0f && !isPagerMoving
    val scope = rememberCoroutineScope()
    val currentOnDragClose by rememberUpdatedState(onDragClose)

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(MediaViewerTestTags.PAGE)
            .onSizeChanged { heightPx = it.height }
            .then(
                if (canDrag) {
                    Modifier.pointerInput(Unit) {
                        val tracker = VelocityTracker()
                        var start = Offset.Zero
                        var dy = 0f
                        detectVerticalDragGestures(
                            onDragStart = { at ->
                                tracker.resetTracking()
                                start = at
                                dy = 0f
                            },
                            onDragEnd = {
                                val velocityDp = tracker.calculateVelocity().y / density.density
                                val ended = MediaViewerDrag(x = 0f, y = with(density) { dy.toDp().value }, height = with(density) { heightPx.toDp().value })
                                if (ended.closes(velocityDp)) {
                                    currentOnDragClose()
                                } else {
                                    scope.launch { offset.animateTo(Offset.Zero, spring()) }
                                }
                            },
                            onDragCancel = { scope.launch { offset.animateTo(Offset.Zero, spring()) } },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dy += dragAmount
                                tracker.addPosition(change.uptimeMillis, change.position)
                                scope.launch { offset.snapTo(Offset(change.position.x - start.x, dy)) }
                            },
                        )
                    }
                } else {
                    Modifier
                }
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = drag.translationX * density.density
                    translationY = drag.translationY * density.density
                    scaleX = drag.scale
                    scaleY = drag.scale
                }
                .padding(bottom = navigationBarPadding),
            contentAlignment = Alignment.Center,
        ) {
            when {
                mediaValidation.isInvalid() || thumbnailValidation.isInvalid() -> IconTitleSubtitleMolecule(
                    iconStyle = BigIcon.Style.AlertSolid,
                    title = stringResource(CommonStrings.content_scanner_unsafe_title),
                    subTitle = stringResource(CommonStrings.content_scanner_unsafe_message),
                )
                mediaValidation.isValid() && thumbnailValidation.isValid() -> {
                    LocalMediaView(
                        modifier = Modifier.fillMaxSize(),
                        isDisplayed = isDisplayed,
                        bottomPaddingInPixels = bottomPaddingInPixels,
                        localMediaViewState = localMediaViewState,
                        localMedia = downloadedMedia.dataOrNull(),
                        mediaInfo = data.mediaInfo,
                        textFileViewer = textFileViewer,
                        onClick = { if (playableState is PlayableState.NotPlayable) onTap() },
                        onOpenWith = onOpenWith,
                        // Every video that settles plays, not only the one opened (W10 § 6.1); audio waits for a tap.
                        isUserSelected = data.mediaInfo.mimeType.isMimeTypeVideo(),
                        audioFocus = audioFocus,
                        forPreview = false,
                    )
                    // The thumbnail at the media's final frame until the file is drawn: nothing moves when it arrives.
                    AnimatedVisibility(visible = !localMediaViewState.isReady, enter = fadeIn(), exit = fadeOut()) {
                        AsyncImage(
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(if (LocalInspectionMode.current) 0.1f else 1f),
                            model = MediaRequestData(
                                source = data.thumbnailSource,
                                kind = MediaRequestData.Kind.File(data.mediaInfo.filename, data.mediaInfo.mimeType),
                            ),
                            contentScale = ContentScale.Fit,
                            contentDescription = null,
                        )
                    }
                    if (downloadedMedia.isFailure()) {
                        MediaViewerPageFailure(onRetry = onRetry)
                    }
                }
            }
        }
        if (mediaValidation.isLoading()) {
            AsyncIndicator.Loading(
                text = stringResource(R.string.content_scanner_scanning),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 72.dp),
            )
        }
    }
}

/** A page whose file didn't come: what went wrong and Retry, in the page; the pager and the chrome stay (W10 § 6.1). */
@Composable
private fun MediaViewerPageFailure(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .padding(horizontal = 32.dp)
            // On a card, so that it reads over whatever thumbnail stands behind it.
            .background(ElementTheme.colors.bgCanvasDefault.copy(alpha = 0.85f), RoundedCornerShape(SpiralRadius.block))
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = CompoundIcons.ErrorSolid(),
            contentDescription = null,
            tint = ElementTheme.colors.iconCriticalPrimary,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(CommonStrings.error_unknown),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            text = stringResource(CommonStrings.action_retry),
            onClick = onRetry,
            size = ButtonSize.Medium,
            modifier = Modifier.testTag(MediaViewerTestTags.RETRY),
        )
    }
}

/**
 * The chat's media couldn't be read at all: what went wrong and Retry (W10 rule 5, A16 plan § 3.7 commit 3), in the pager, with
 * the chrome's close still there.
 */
@Composable
internal fun MediaViewerFailurePage(
    onRetry: () -> Unit,
    navigationBarPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(bottom = navigationBarPadding)
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IconTitleSubtitleMolecule(
            iconStyle = BigIcon.Style.AlertSolid,
            title = stringResource(CommonStrings.common_something_went_wrong),
            subTitle = stringResource(CommonStrings.error_unknown),
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            text = stringResource(CommonStrings.action_retry),
            onClick = onRetry,
            size = ButtonSize.Medium,
            modifier = Modifier.testTag(MediaViewerTestTags.RETRY),
        )
    }
}

/** A page still being fetched from the timeline: no shape to hold, so a spinner. */
@Composable
internal fun MediaViewerLoadingPage(navigationBarPadding: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize().padding(bottom = navigationBarPadding),
        contentAlignment = Alignment.Center
    ) {
        AsyncLoading()
    }
}
