/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalLayoutApi::class)

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.viewfolder.api.TextFileViewer
import io.element.android.libraries.audio.api.AudioFocus
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.preview.ElementPreviewDark
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.ui.media.contentvalidation.collectMediaState
import io.element.android.libraries.mediaviewer.impl.details.MediaBottomSheetState
import io.element.android.libraries.mediaviewer.impl.details.MediaDeleteConfirmationBottomSheet
import io.element.android.libraries.mediaviewer.impl.details.MediaDetailsBottomSheet
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerEvent
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import timber.log.Timber

/** The viewer opens and closes with a 0.22 s fade, the media going 94 % → 100 % (W10 § 6.1; no shared-element zoom). */
private const val FADE_MILLIS = 220
private const val CLOSED_SCALE = 0.94f

/**
 * Spiral's media viewer (W10 § 6.1, A16 plan § 3): a dark pager over the chat's media, oldest first, with the chrome above and
 * below it, toggled together with the system bars by a tap. Swapped in for upstream's view at the node; upstream's presenter,
 * data sources, sheets and media views do the work underneath. [closeRequested] is set when the message was removed: the
 * viewer closes through the same path as ✕, a drag and Back.
 */
@Composable
fun SpiralMediaViewerView(
    state: SpiralMediaViewerState,
    textFileViewer: TextFileViewer,
    audioFocus: AudioFocus?,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    closeRequested: Boolean = false,
    isMeteredNetwork: Boolean = rememberMeteredNetwork().value,
) {
    val viewer = state.viewer
    val scope = rememberCoroutineScope()
    val inPreview = LocalInspectionMode.current
    val appear = remember { Animatable(if (inPreview) 1f else 0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(FADE_MILLIS)) }
    val currentOnBackClick by rememberUpdatedState(onBackClick)
    val closeOnce = remember {
        CloseOnce { beforeLeaving ->
            scope.launch {
                appear.animateTo(0f, tween(FADE_MILLIS))
                beforeLeaving()
                currentOnBackClick()
            }
        }
    }
    LaunchedEffect(closeRequested) { if (closeRequested) closeOnce.close() }
    // Taken while the viewer closes too: a second Back must not reach the screen below during the fade.
    BackHandler { closeOnce.close() }

    val isTalkbackActive = isTalkbackActive()
    var chromeShown by rememberSaveable { mutableStateOf(true) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    // The chrome never hides while TalkBack is on; it steps aside during a drag.
    val chromeVisible = (chromeShown || isTalkbackActive) && dragProgress == 0f
    SystemBarsEffect(visible = chromeShown || isTalkbackActive)

    val pagerState = rememberPagerState(viewer.currentIndex, 0f) { viewer.listData.size }
    PagerFollowsPresenter(
        pagerState = pagerState,
        currentIndex = viewer.currentIndex,
        listData = viewer.listData,
        openedEventId = viewer.initiallySelectedEventId,
        openedMediaSourceUrl = state.openedMediaSourceUrl,
        eventSink = viewer.eventSink,
    )
    val isMetered = isMeteredNetwork
    PrefetchAround(settledPage = pagerState.settledPage, listData = viewer.listData, isMetered = isMetered, eventSink = viewer.eventSink)
    // The page on screen is the one the chrome and its actions are about, whatever moved it (a swipe, a thumbnail, an item
    // that arrived or went); the presenter is told, so its position and controls follow.
    val currentPage = viewer.listData.getOrNull(pagerState.settledPage)
    val currentData = currentPage as? MediaViewerPageData.MediaViewerData
    var bottomChromeHeight by remember { mutableIntStateOf(0) }
    // The bars' height whether or not they show, so nothing moves when the chrome hides them.
    val navigationBarHeight = rememberStableNavigationBarBottom()
    val navigationBarPadding = with(LocalDensity.current) { navigationBarHeight.toDp() }
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = viewer.snackbarMessage)

    CompositionLocalProvider(LocalDoubleClickToZoom provides remember { DoubleClickToZoomListener.cycle(maxZoomFactor = DOUBLE_TAP_ZOOM) }) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = appear.value
                    val scale = CLOSED_SCALE + (1f - CLOSED_SCALE) * appear.value
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ElementTheme.colors.bgCanvasDefault.copy(alpha = 1f - dragProgress)),
            )
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .testTag(MediaViewerTestTags.PAGER)
                    .semantics {
                        isTraversalGroup = true
                        traversalIndex = 0f
                    },
                beyondViewportPageCount = 1,
                key = { index -> viewer.listData[index].pagerKey },
                // Newest first, drawn reversed: the oldest is on the start side, and right to left mirrors it.
                reverseLayout = true,
            ) { page ->
                when (val data = viewer.listData[page]) {
                    is MediaViewerPageData.Failure -> MediaViewerFailurePage(
                        onRetry = { viewer.eventSink(MediaViewerEvent.Retry) },
                        navigationBarPadding = navigationBarPadding
                    )
                    is MediaViewerPageData.Loading -> {
                        LaunchedEffect(data.timestamp) { viewer.eventSink(MediaViewerEvent.LoadMore(data.direction)) }
                        MediaViewerLoadingPage(navigationBarPadding = navigationBarPadding)
                    }
                    is MediaViewerPageData.MediaViewerData -> {
                        val isDisplayed = remember(pagerState.settledPage) { page == pagerState.settledPage }
                        PageLoading(data = data, isSettled = page == pagerState.settledPage, isMetered = isMetered, eventSink = viewer.eventSink)
                        MediaViewerPage(
                            data = data,
                            isDisplayed = isDisplayed,
                            isPagerMoving = pagerState.isScrollInProgress,
                            bottomPaddingInPixels = (bottomChromeHeight - navigationBarHeight).coerceAtLeast(0),
                            textFileViewer = textFileViewer,
                            audioFocus = audioFocus,
                            onTap = { chromeShown = !chromeShown },
                            onVideoControlsVisibilityChange = { chromeShown = it },
                            onRetry = { viewer.eventSink(MediaViewerEvent.LoadMedia(data)) },
                            onOpenWith = { viewer.eventSink(MediaViewerEvent.OpenWith(data)) },
                            onDragProgress = { if (isDisplayed) dragProgress = it },
                            onDragClose = { closeOnce.close() },
                            navigationBarPadding = navigationBarPadding,
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .semantics {
                        isTraversalGroup = true
                        traversalIndex = -1f
                    },
            ) {
                MediaViewerTopChrome(
                    page = currentPage,
                    avatarHeading = state.avatarHeading,
                    position = state.position,
                    controls = state.controls,
                    onClose = { closeOnce.close() },
                    onMoreAction = { action ->
                        val data = currentData ?: return@MediaViewerTopChrome
                        when (action) {
                            MoreAction.ViewInChat -> data.eventId?.let { viewer.eventSink(MediaViewerEvent.ViewInTimeline(it)) }
                            MoreAction.Save -> viewer.eventSink(MediaViewerEvent.SaveOnDisk(data))
                            MoreAction.Delete -> data.eventId?.let { viewer.eventSink(MediaViewerEvent.ConfirmDelete(it, data)) }
                        }
                    },
                )
            }
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .semantics {
                        isTraversalGroup = true
                        traversalIndex = 1f
                    },
            ) {
                MediaViewerBottomChrome(
                    page = currentPage,
                    controls = state.controls,
                    thumbnails = state.thumbnails,
                    currentPagerKey = currentPage?.pagerKey,
                    position = state.position,
                    currentUserId = viewer.currentUserId,
                    onThumbnailClick = { thumbnail -> scope.launch { pagerState.animateScrollToPage(thumbnail.index) } },
                    onShare = { currentData?.let { viewer.eventSink(MediaViewerEvent.Share(it)) } },
                    onReply = {
                        // Closes through the one close path, then asks for the reply: never twice, never after ✕.
                        val eventId = currentData?.eventId
                        if (eventId != null && state.controls.reply) {
                            closeOnce.close { state.eventSink(SpiralMediaViewerEvent.Reply(eventId)) }
                        }
                    },
                    onForward = { currentData?.eventId?.let { viewer.eventSink(MediaViewerEvent.Forward(it)) } },
                    onInfo = { currentData?.let { viewer.eventSink(MediaViewerEvent.OpenInfo(it)) } },
                    onHeightChange = { bottomChromeHeight = it },
                )
            }
            SnackbarHost(snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }

    MediaViewerSheets(state = viewer.mediaBottomSheetState, currentData = currentData, eventSink = viewer.eventSink)
}

/**
 * Fetches the pages two either side of the one the pager settled on, ahead of a swipe, and lets go of those that left that
 * window (W10 § 6.1). A page the content scanner hasn't cleared yet is fetched by [PageLoading] once it is.
 */
@Composable
private fun PrefetchAround(
    settledPage: Int,
    listData: ImmutableList<MediaViewerPageData>,
    isMetered: Boolean,
    eventSink: (MediaViewerEvent) -> Unit,
) {
    val currentEventSink by rememberUpdatedState(eventSink)
    val fetched = remember { mutableMapOf<Long, MediaViewerPageData.MediaViewerData>() }
    LaunchedEffect(settledPage, listData, isMetered) {
        val inWindow = MediaViewerPrefetch.window(settledPage, listData.size)
            .mapNotNull { index -> (listData[index] as? MediaViewerPageData.MediaViewerData)?.let { index to it } }
            // A page already downloading or downloaded stays: letting it go doesn't stop its download, and coming back would
            // start a second one. Only a page not started yet waits for the network (a video next door on mobile data).
            .filter { (index, data) ->
                data.downloadedMedia.value.let { it.isLoading() || it.isSuccess() } ||
                    MediaViewerPrefetch.fetchesAhead(data.mediaInfo.mimeType, isSettled = index == settledPage, isMetered = isMetered)
            }
            .associate { (_, data) -> data.pagerKey to data }
        inWindow.values.forEach { data ->
            currentEventSink(MediaViewerEvent.ValidateMedia(mediaSource = data.mediaSource, thumbnailMediaSource = data.thumbnailSource))
            val isValid = data.validationState.getCurrentMediaState(data.mediaSource.safeUrl).isValid() &&
                data.thumbnailSource?.let { data.validationState.getCurrentMediaState(it.safeUrl).isValid() } != false
            if (isValid) currentEventSink(MediaViewerEvent.LoadMedia(data))
        }
        MediaViewerPrefetch.leaving(fetched.keys.toSet(), inWindow.keys).forEach { key ->
            fetched.remove(key)?.let { currentEventSink(MediaViewerEvent.CancelLoadingMedia(it)) }
        }
        fetched.putAll(inWindow)
    }
}

/** Fetches a page's file once the content scanner lets it; a video next door on a metered network waits until it settles. */
@Composable
private fun PageLoading(
    data: MediaViewerPageData.MediaViewerData,
    isSettled: Boolean,
    isMetered: Boolean,
    eventSink: (MediaViewerEvent) -> Unit,
) {
    val currentEventSink by rememberUpdatedState(eventSink)
    LaunchedEffect(data.mediaSource, data.thumbnailSource) {
        currentEventSink(MediaViewerEvent.ValidateMedia(mediaSource = data.mediaSource, thumbnailMediaSource = data.thumbnailSource))
    }
    val mediaValidation by data.validationState.collectMediaState(data.mediaSource.safeUrl)
    val thumbnailValidation by data.validationState.collectMediaState(data.thumbnailSource?.safeUrl)
    val isValid = mediaValidation.isValid() && thumbnailValidation.isValid()
    LaunchedEffect(isValid, isSettled, isMetered) {
        if (isValid && MediaViewerPrefetch.fetchesAhead(data.mediaInfo.mimeType, isSettled = isSettled, isMetered = isMetered)) {
            currentEventSink(MediaViewerEvent.LoadMedia(data))
        }
    }
}

/**
 * Keeps the presenter's page and the pager's together, by what is on screen rather than how it got there.
 *
 * A page the pager settled on (a swipe, a thumbnail, TalkBack, a key, a wheel, an item arriving or going before it) is told to
 * the presenter. A page the presenter picks itself (the opened item, found once the timeline has loaded, and found again by
 * upstream's presenter whenever a pagination ends) is shown only while the page on screen is not one of the chat's media (a
 * loader, a failure, nothing) or is the opened item itself. Nothing about the person's moves is kept: after process death the
 * list starts from a loader, and the opened item is placed again.
 */
@Composable
private fun PagerFollowsPresenter(
    pagerState: PagerState,
    currentIndex: Int,
    listData: ImmutableList<MediaViewerPageData>,
    openedEventId: EventId?,
    openedMediaSourceUrl: String?,
    eventSink: (MediaViewerEvent) -> Unit,
) {
    val currentEventSink by rememberUpdatedState(eventSink)
    var lastAgreed by remember { mutableIntStateOf(currentIndex) }
    // The page on screen when this last looked; a page that is gone from the list (a loader replaced by the timeline) was not
    // something the person was looking at.
    var shownKey by remember { mutableStateOf<Long?>(null) }
    val isScrolling = pagerState.isScrollInProgress
    LaunchedEffect(currentIndex, pagerState.settledPage, listData, isScrolling) {
        if (isScrolling) return@LaunchedEffect
        val settled = pagerState.settledPage
        val pageCount = listData.size
        val stillShown = shownKey == null || listData.any { it.pagerKey == shownKey }
        val onScreen = listData.getOrNull(settled) as? MediaViewerPageData.MediaViewerData
        val onAnotherMedia = stillShown && onScreen != null &&
            !(onScreen.eventId == openedEventId && (openedMediaSourceUrl == null || onScreen.mediaSource.safeUrl == openedMediaSourceUrl))
        when {
            currentIndex != lastAgreed && !onAnotherMedia -> {
                lastAgreed = currentIndex
                if (settled != currentIndex && currentIndex in 0 until pageCount) pagerState.scrollToPage(currentIndex)
            }
            settled != currentIndex && settled in 0 until pageCount -> {
                lastAgreed = settled
                currentEventSink(MediaViewerEvent.OnNavigateTo(settled))
            }
        }
        shownKey = listData.getOrNull(pagerState.settledPage)?.pagerKey
    }
}

/**
 * Whether the active network is metered, kept up to date while the viewer is open (a move to Wi-Fi fetches the videos next
 * door without another swipe); an unknown or lost network counts as metered.
 */
@Composable
internal fun rememberMeteredNetwork(): State<Boolean> {
    val context = LocalContext.current
    val connectivity = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    val metered = remember(connectivity) { mutableStateOf(connectivity?.isActiveNetworkMetered ?: true) }
    DisposableEffect(connectivity) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var default: Network? = null

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                default = network
                metered.value = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }

            override fun onLost(network: Network) {
                // Only the loss of the network in use; another one going away changes nothing here
                if (network == default) {
                    default = null
                    metered.value = true
                }
            }
        }
        val registered = connectivity != null && runCatchingExceptions { connectivity.registerDefaultNetworkCallback(callback) }
            .onFailure { Timber.w(it, "Can't follow the network for video prefetch") }
            .isSuccess
        onDispose {
            if (registered) runCatchingExceptions { connectivity?.unregisterNetworkCallback(callback) }
        }
    }
    return metered
}

/**
 * The navigation bar's bottom height. Below API 30 its height reads 0 while the bars are hidden, which would move the picture
 * each time the chrome hides them; there the largest seen at this screen size while the viewer is open is kept.
 */
@Composable
private fun rememberStableNavigationBarBottom(): Int {
    val current = WindowInsets.navigationBarsIgnoringVisibility.getBottom(LocalDensity.current)
    // From API 30 the insets ignoring visibility are exact, and follow a fold, a taskbar or a navigation mode as they change
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return current
    val configuration = LocalConfiguration.current
    var largest by remember(configuration.orientation, configuration.screenWidthDp, configuration.screenHeightDp) { mutableIntStateOf(0) }
    SideEffect { if (current > largest) largest = current }
    return maxOf(largest, current)
}

@Composable
private fun MediaViewerSheets(
    state: MediaBottomSheetState,
    currentData: MediaViewerPageData.MediaViewerData?,
    eventSink: (MediaViewerEvent) -> Unit,
) {
    when (state) {
        MediaBottomSheetState.Hidden -> Unit
        is MediaBottomSheetState.Details -> MediaDetailsBottomSheet(
            state = state,
            onViewInTimeline = { eventSink(MediaViewerEvent.ViewInTimeline(it)) },
            onShare = { currentData?.let { eventSink(MediaViewerEvent.Share(it)) } },
            onForward = { eventSink(MediaViewerEvent.Forward(it)) },
            onDownload = { currentData?.let { eventSink(MediaViewerEvent.SaveOnDisk(it)) } },
            onOpenWith = { currentData?.let { eventSink(MediaViewerEvent.OpenWith(it)) } },
            onDelete = { eventId -> currentData?.let { eventSink(MediaViewerEvent.ConfirmDelete(eventId, it)) } },
            onDismiss = { eventSink(MediaViewerEvent.CloseBottomSheet) },
        )
        is MediaBottomSheetState.DeleteConfirmation -> MediaDeleteConfirmationBottomSheet(
            state = state,
            onDelete = { eventSink(MediaViewerEvent.Delete(it)) },
            onDeleteWithReason = { eventId, reason -> eventSink(MediaViewerEvent.Delete(eventId, reason)) },
            onDismiss = { eventSink(MediaViewerEvent.CloseBottomSheet) },
        )
    }
}

/** Hides the status and navigation bars with the chrome, and brings them back when the viewer goes. */
@Composable
private fun SystemBarsEffect(visible: Boolean) {
    val activity = LocalActivity.current ?: return
    val window = activity.window ?: return
    val controller = remember(window) { WindowCompat.getInsetsController(window, window.decorView) }
    // The window's own behaviour, given back when the viewer goes.
    val behaviourBefore = remember(controller) { controller.systemBarsBehavior }
    LaunchedEffect(visible) {
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(controller) {
        onDispose {
            controller.systemBarsBehavior = behaviourBefore
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

// Dark only: the node forces the dark theme.
@Preview
@Composable
internal fun SpiralMediaViewerViewPreview(@PreviewParameter(SpiralMediaViewerStatePreviewParam::class) state: SpiralMediaViewerState) = ElementPreviewDark {
    SpiralMediaViewerView(state = state, textFileViewer = { _, _ -> }, audioFocus = null, onBackClick = {})
}

@Preview(device = "${Devices.PHONE}, orientation=landscape")
@Composable
internal fun SpiralMediaViewerViewLandscapePreview() = ElementPreviewDark {
    SpiralMediaViewerView(state = aSpiralMediaViewerStateAlbumMiddle(), textFileViewer = { _, _ -> }, audioFocus = null, onBackClick = {})
}
