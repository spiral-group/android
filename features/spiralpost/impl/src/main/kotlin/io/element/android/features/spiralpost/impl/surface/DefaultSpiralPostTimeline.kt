/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.zacsweers.metro.ContributesBinding
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.themeColors
import io.element.android.features.spiralpost.api.LocalSpiralPostSelecting
import io.element.android.features.spiralpost.api.SpiralAppArtifactStore
import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostFeed
import io.element.android.features.spiralpost.api.SpiralPostNotice
import io.element.android.features.spiralpost.api.SpiralPostNotices
import io.element.android.features.spiralpost.api.SpiralPostPlayability
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState
import io.element.android.features.spiralpost.impl.registry.SpiralPostRegistry
import io.element.android.features.spiralpost.impl.registry.SpiralPostSlotBroker
import io.element.android.features.spiralpost.impl.registry.SpiralPostSource
import io.element.android.features.spiralpost.impl.session.SpiralPostPreviewSession
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.spiral.strings.SpiralLanguage
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import io.element.android.libraries.spiralrules.posts.SpiralPostVisibility
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A timeline's live posts (W9 § 4.1, § 8.9): its own [SpiralPostRegistry] over the phone's shared slots, told when the app leaves the
 * foreground and when memory runs low, and the rows that draw a post's surface under its cover.
 */
class DefaultSpiralPostTimeline(
    private val registry: SpiralPostRegistry,
    private val context: Context,
    foreground: AppForegroundStateService,
    private val room: BaseRoom,
    private val viewers: DefaultSpiralPostViewers,
    private val notices: SpiralPostNotices,
) : SpiralPostTimeline {
    @ContributesBinding(RoomScope::class)
    class Factory(
        private val broker: SpiralPostSlotBroker,
        private val sessions: SpiralAppPostSession.Factory,
        private val previewSessions: SpiralPostPreviewSession.Factory,
        private val artifacts: SpiralAppArtifactStore,
        private val playability: SpiralPostPlayability,
        private val foreground: AppForegroundStateService,
        private val room: BaseRoom,
        private val viewers: DefaultSpiralPostViewers,
        private val posts: SpiralAppPosts,
        private val rules: SpiralPostArtifacts,
        private val feed: SpiralPostFeed,
        private val notices: SpiralPostNotices,
        @ApplicationContext private val context: Context,
    ) : SpiralPostTimeline.Factory {
        override fun create(cap: SpiralPostTimeline.Cap): SpiralPostTimeline = create(maxLive = maxLiveFor(cap, broker.maxLive))

        private fun create(maxLive: Int): SpiralPostTimeline {
            val registry = SpiralPostRegistry(
                context = Dispatchers.Main,
                slots = broker.borrow(),
                sessions = sessions,
                previewSessions = previewSessions::create,
                artifacts = artifacts,
                rules = rules,
                phone = playability.phone,
                maxLive = maxLive,
                config = SpiralPostRegistry.Config(
                    viewerId = room.sessionId.value,
                    language = { SpiralLanguage.of(context) },
                    textScale = { SpiralPostsConnection.textScale(context.resources.configuration) },
                    density = context.resources.displayMetrics.density,
                ),
                nowMillis = android.os.SystemClock::elapsedRealtime,
                newTouches = posts::newPostTouches,
                personAsked = feed::personAsked,
                isReaderExploring = context::isReaderExploring,
                isAssistiveOn = context::isAssistiveOn,
            )
            return DefaultSpiralPostTimeline(registry, context, foreground, room, viewers, notices)
        }
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // `RUNNING_LOW` and worse while the app runs are a memory warning (W9 § 8.7); leaving the foreground is the foreground service's
    private val memory = object : ComponentCallbacks2 {
        @Suppress("DEPRECATION")
        override fun onTrimMemory(level: Int) {
            if (level in ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW..ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) registry.onMemoryWarning()
        }

        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = registry.onMemoryWarning()
    }

    // The posts the rows show, for the app's own ask to open full screen (`ui.expand`), which names only its event
    private val rows = HashMap<EventId, SpiralPostRef>()

    // The post open full screen; none once the registry closed it (the app went, the room was covered) or the reader did
    private val open = MutableStateFlow<SpiralPostRef?>(null)

    // Back closes the viewer from the moment a post opens, not from its viewer's first frame: a Back in between used to leave the room.
    // Internal for the tests, which press it
    internal val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeViewer()
    }

    // While a post's page holds the keyboard, Back only closes it and lets the page's field go, in the room and in the viewer (I1b § 6)
    private val keyboardBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = registry.dropKeyboard()
    }

    // A screen reader's focus goes back to the post as the viewer closes, not to the top of the screen
    private val focusReturn = SpiralPostFocusReturn(context::isReaderExploring)

    /** The close whose reader's focus is still to be placed, for the tests. */
    internal val focusRequest get() = focusReturn.request

    /** The post open full screen in this timeline, as the viewer draws it. */
    internal val openPost: StateFlow<SpiralPostRef?> = open
    override val isViewerOpen: StateFlow<Boolean> = registry.expanded.map { it != null }.stateIn(scope, SharingStarted.Eagerly, false)

    // Whether this timeline's screen is the one on show (W9 § 4.5.7): until its node starts, and while another screen or the app is over it,
    // it is covered
    private val covered = MutableStateFlow(true)

    init {
        context.registerComponentCallbacks(memory)
        tellNotices()
        scope.launch { foreground.isInForeground.collect(registry::setForeground) }
        scope.launch { registry.expandAsks.collect { eventId -> rows[eventId]?.let(::expand) } }
        scope.launch { registry.expanded.collect { if (it == null) setOpen(null) } }
        // An incoming call rings over the app (W9 § 4.8: it closes the viewer); Spiral's call registry alone writes this
        // The ring's screen comes over the app: a screen reader's focus is left to it
        scope.launch { foreground.hasRingingCall.collect { if (it) closeViewer(returnFocus = false) } }
        scope.launch { isViewerOpen.collect { viewers.report(this@DefaultSpiralPostTimeline, it) } }
        scope.launch { registry.holdsKeyboard.collect { keyboardBack.isEnabled = it } }
    }

    @Composable
    override fun Post(post: SpiralPostRef, modifier: Modifier, onLongClick: (() -> Unit)?, cover: @Composable (SpiralPostCover) -> Unit) {
        if (Build.VERSION.SDK_INT < SpiralPostPlay.MIN_SDK) {
            Box(modifier) { cover(SpiralPostCover()) }
            return
        }
        DisposableEffect(post) { onDispose(track(post)) }
        val place = modifier.then(focusReturn.place(post.eventId))
        LivePost(registry, post, onExpand = { expand(post) }, onLongClick = onLongClick, modifier = place, cover = cover)
    }

    /** A row shows [post], until the returned forget is called: the app's own ask names only its event. */
    internal fun track(post: SpiralPostRef): () -> Unit {
        rows[post.eventId] = post
        return { if (rows[post.eventId] === post) rows.remove(post.eventId) }
    }

    /**
     * ✕, Back or an incoming call's ring: the viewer goes whatever the registry holds, so a close is never a no-op. A screen reader's focus
     * goes back to the post ([returnFocus]), but not under a ringing call.
     */
    internal fun closeViewer(returnFocus: Boolean = true) {
        setOpen(null, returnFocus)
        registry.collapse()
    }

    override fun expand(post: SpiralPostRef) {
        if (registry.expand(post.eventId)) setOpen(post)
    }

    // A close the registry made (the app went, the room was covered) returns the focus too, while the timeline is on show
    private fun setOpen(post: SpiralPostRef?, returnFocus: Boolean = true) {
        val was = open.value
        open.value = post
        when {
            post != null -> focusReturn.opened(post.eventId)
            was != null -> focusReturn.closed(returnFocus && !covered.value)
        }
        // Above whatever Back the room added since the screen started (the composer's emoji picker, left open under the viewer)
        if (post != null) registerBack()
        back.isEnabled = post != null
    }

    // The screen's Back and its life, while the viewer's place is composed
    private var backHost: Pair<OnBackPressedDispatcher, LifecycleOwner>? = null

    // The viewer's Back, then the keyboard's on top of it: with both on, Back closes the keyboard first
    private fun registerBack() {
        val (dispatcher, lifecycleOwner) = backHost ?: return
        back.remove()
        keyboardBack.remove()
        dispatcher.addCallback(lifecycleOwner, back)
        dispatcher.addCallback(lifecycleOwner, keyboardBack)
    }

    @Composable
    override fun Viewer(over: @Composable () -> Unit) {
        if (Build.VERSION.SDK_INT < SpiralPostPlay.MIN_SDK) return over()
        // Registered with the screen, after the room's own Back, and enabled only while a post is open (W9 § 4.8)
        val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(dispatcher, lifecycleOwner) {
            // Bound to the screen's life as the room's own Back is, so both are registered again in the same order on each start; again
            // as each post opens ([setOpen])
            backHost = dispatcher?.let { it to lifecycleOwner }
            registerBack()
            onDispose {
                backHost = null
                back.remove()
                keyboardBack.remove()
            }
        }
        val post = open.collectAsState().value
        SpiralPostViewerLayer(isOpen = post != null, over = over) { line ->
            if (post != null) OpenPost(post, line)
        }
        focusReturn.Effect()
    }

    @androidx.annotation.RequiresApi(SpiralPostPlay.MIN_SDK)
    @Composable
    private fun OpenPost(post: SpiralPostRef, over: @Composable () -> Unit) {
        val sender by produceState(viewerSender(post.senderId.value, null, null), post.senderId) {
            val name = room.userDisplayName(post.senderId).getOrNull()
            val avatar = room.userAvatarUrl(post.senderId).getOrNull()
            value = viewerSender(post.senderId.value, name, avatar)
        }
        SpiralPostFullScreen(sender = sender, onClose = ::closeViewer, over = over, rehearsalTitle = post.title.takeIf { post.isRehearsal }) { modifier ->
            ExpandedPost(registry, post, modifier)
        }
    }

    override fun tapToOpen(post: SpiralPostRef) = registry.tapToOpen(post.eventId)

    override fun retry(post: SpiralPostRef) = registry.retry(post.eventId)

    override fun setCovered(covered: Boolean) {
        this.covered.value = covered
        // Another screen or the app over this one: a close not yet acted on is dropped, so it never pulls the focus on the way back
        if (covered) focusReturn.drop()
        registry.setCovered(covered)
    }

    /**
     * The room's posts' notices, as a toast (iOS lane CD: a toast on the app's own window, over the card and the viewer alike). Only the
     * timeline on show tells them, so a room under a thread says nothing twice; a notice heard while covered, or before, is never told
     * later, nor again after a recreation: the notices replay nothing.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun tellNotices() {
        scope.launch {
            covered.flatMapLatest { if (it) emptyFlow() else notices.notices }.collect { notice ->
                when (notice) {
                    is SpiralPostNotice.MoveDidNotCount -> showToast(SpiralStrings.screen_interactive_post_move_not_counted)
                }
            }
        }
    }

    // The toast on show, which the next one replaces (iOS shows the notice under one id): refusals in a row never queue the same sentence
    private var toast: Toast? = null

    private fun showToast(@StringRes text: Int) {
        toast?.cancel()
        toast = Toast.makeText(context, text, Toast.LENGTH_SHORT).apply { show() }
    }

    override fun close() {
        // A notice belongs to its room: one still on show would outlive it over the room list for up to 2 s
        toast?.cancel()
        toast = null
        back.remove()
        keyboardBack.remove()
        viewers.report(this, false)
        context.unregisterComponentCallbacks(memory)
        scope.cancel()
        registry.close()
    }
}

private val notAttached: StateFlow<SpiralPostLiveState> = MutableStateFlow(SpiralPostLiveState.Initial)

/**
 * What a post's page is drawn on (iOS `SpiralAppPostFrame.surfaceColor`): the kit draws no background, so `:posts` paints this under the
 * page. The theme's, never an own bubble's ink: the page's text follows the theme alone. The cards that cover it in `:features:messages`
 * draw on the same, so nothing changes colour as the post starts.
 */
private val postGround: Color
    @Composable get() = ElementTheme.themeColors.bgSubtleSecondary

/** The app shows in its row: the cover lifts and the expand disc shows. Open full screen, the app is the viewer's and the row keeps its cover. */
internal val SpiralPostLiveState.showsInRow get() = phase == SpiralPostLiveState.Phase.Ready && !isExpanded

/**
 * Whether a screen reader explores a row's post: only while the app shows there ready (under its cover its nodes are no stops), and never
 * while the timeline selects messages, when the reader's finger selects the row.
 */
internal fun isExplorable(isReady: Boolean, isSelecting: Boolean) = isReady && !isSelecting

/** The app has drawn in the viewer. */
internal val SpiralPostLiveState.showsInViewer get() = phase == SpiralPostLiveState.Phase.Ready && isExpanded

/** What the registry is given of a row's post: its artifact, code and runtime, and its title, which the post's page is named by. */
internal fun SpiralPostRef.source() = SpiralPostSource(eventId, sha256, code, runtime, title)

/**
 * The row (W9 § 8.9): the post's surface at the row's size, the cover above it until the app is ready, then faded out in 200 ms (never
 * in). The row reports where it is after every layout, and leaves the registry when it leaves the list.
 */
@androidx.annotation.RequiresApi(SpiralPostPlay.MIN_SDK)
@Composable
private fun LivePost(
    registry: SpiralPostRegistry,
    post: SpiralPostRef,
    onExpand: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    cover: @Composable (SpiralPostCover) -> Unit,
) {
    val isDark = !ElementTheme.isLightTheme
    val ground = postGround.toArgb()
    val context = LocalContext.current
    // One view per row, never reused for another post: a reused SurfaceView would hold the last post's surface
    val row = remember(context) { SpiralPostRowView(context) }
    var states by remember { mutableStateOf(notAttached) }
    DisposableEffect(post, row) {
        val view = row
        states = registry.attach(post.source(), view)
        // The registry says whether each touch goes: only while this post's app shows here, ready (AD68 (1))
        view.touchSink = SpiralPostTouchSink { touch -> registry.touch(post.eventId, view, touch) }
        view.onKeyboardOver = { shown -> registry.keyboardOver(post.eventId, view, shown) }
        view.hoverSink = SpiralPostHoverSink { hover -> registry.hover(post.eventId, view, hover) }
        onDispose {
            view.touchSink = null
            view.onKeyboardOver = null
            view.hoverSink = null
            registry.detach(post.eventId, view)
            states = notAttached
        }
    }
    val live by states.collectAsState()
    val isReady = live.showsInRow
    val isSelecting = LocalSpiralPostSelecting.current
    val coverAlpha by animateFloatAsState(
        targetValue = if (isReady) 0f else 1f,
        animationSpec = if (isReady) tween(durationMillis = 200) else snap(),
        label = "cover",
    )
    val picture = remember(live.picture) { (live.picture as? Bitmap)?.asImageBitmap() }
    Box(modifier) {
        AndroidView(
            factory = { row },
            update = {
                it.isDark = isDark
                it.ground = ground
                it.onHold = onLongClick
                it.isExplorable = isExplorable(isReady = isReady, isSelecting = isSelecting)
            },
            modifier = Modifier
                .matchParentSize()
                .onGloballyPositioned { coordinates ->
                    val view = row
                    val seen = SpiralPostVisibility.fraction(
                        visibleHeight = coordinates.boundsInWindow().height.roundToInt(),
                        height = coordinates.size.height,
                        isShown = coordinates.isAttached && view.isShown,
                    )
                    val top = coordinates.positionInWindow().y.roundToInt()
                    // Which of its pixel rows show, the rest under the room's bar or past the list's end: a screen reader keeps to them
                    val bounds = coordinates.boundsInWindow()
                    val shown = shownRows(top, bounds.top.roundToInt(), bounds.bottom.roundToInt(), coordinates.size.height)
                    // Never from a layout pass: the registry may open a slot, which reaches `:posts` and the row's SurfaceView
                    view.post { registry.moved(post.eventId, view, seen, top, shown) }
                },
        )
        val coverState = SpiralPostCover(
            isShown = !isReady,
            isLoading = live.phase == SpiralPostLiveState.Phase.Loading,
            failure = live.failure,
            needsNewerApp = live.needsNewerApp,
            waitsForTap = live.waitsForTap,
            picture = picture,
        )
        SpiralPostCoverLayer(isShown = !isReady, alpha = { coverAlpha }, modifier = Modifier.matchParentSize()) {
            cover(coverState)
            if (picture != null && !isReady) {
                Image(bitmap = picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            }
        }
        // The way out of the box, only while the app shows: a card that grows to full screen is an empty page
        if (isReady) SpiralPostExpandDisc(onClick = onExpand, modifier = Modifier.align(Alignment.TopEnd))
    }
}

/**
 * The cover over a post's surface at [alpha]. Once the app shows ([isShown] false) it fades out and leaves TalkBack too: a cover at no alpha
 * still holds its label, which would be read beside what the app's own surface says.
 */
@Composable
internal fun SpiralPostCoverLayer(isShown: Boolean, alpha: () -> Float, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = modifier
            .graphicsLayer { this.alpha = alpha() }
            .then(if (isShown) Modifier else Modifier.clearAndSetSemantics {}),
        content = content,
    )
}

/**
 * The post in the viewer (W9 § 4.8): a surface of its own in the same window, so `:posts` moves the running app here and back rather than
 * starting it again. Until the app has drawn here, the area keeps the post's ground, with a spinner if the move takes long.
 */
@androidx.annotation.RequiresApi(SpiralPostPlay.MIN_SDK)
@Composable
private fun ExpandedPost(registry: SpiralPostRegistry, post: SpiralPostRef, modifier: Modifier = Modifier) {
    val isDark = !ElementTheme.isLightTheme
    val ground = postGround
    val context = LocalContext.current
    val viewer = remember(context) { SpiralPostRowView(context).apply { isViewer = true } }
    // Gone without a close (its screen went): as a close, so the app goes back to its row
    DisposableEffect(post.eventId, viewer) {
        viewer.touchSink = SpiralPostTouchSink { touch -> registry.touch(post.eventId, viewer, touch) }
        viewer.onKeyboardOver = { shown -> registry.keyboardOver(post.eventId, viewer, shown) }
        viewer.hoverSink = SpiralPostHoverSink { hover -> registry.hover(post.eventId, viewer, hover) }
        onDispose {
            viewer.touchSink = null
            viewer.onKeyboardOver = null
            viewer.hoverSink = null
            if (registry.expanded.value == post.eventId) registry.collapse()
        }
    }
    val live by remember(post.eventId) { registry.liveState(post.eventId) }.collectAsState()
    val isDrawn = live.showsInViewer
    Box(modifier) {
        AndroidView(
            factory = { viewer },
            update = {
                it.isDark = isDark
                it.ground = ground.toArgb()
                it.isExplorable = isDrawn
            },
            modifier = Modifier
                .matchParentSize()
                // Never from a layout pass: the registry may move the slot, which reaches `:posts` and this SurfaceView
                .onGloballyPositioned { viewer.post { registry.viewerMoved(post.eventId, viewer) } },
        )
        if (!isDrawn) {
            Box(Modifier.matchParentSize().background(ground), contentAlignment = Alignment.Center) {
                SpiralPostLateMark()
            }
        }
    }
}

/**
 * Which pixel rows of a post [height] tall, its top at [top] in the window, show between [shownTop] and [shownBottom] (its bounds in the
 * window, cut by the room's bar and the list's end); none when all of them show.
 */
internal fun shownRows(top: Int, shownTop: Int, shownBottom: Int, height: Int): IntRange? =
    (shownTop - top until shownBottom - top).takeUnless { it.first <= 0 && it.last + 1 >= height }

/** The live apps a timeline of [cap] may run on a phone whose budget is [phone]. */
internal fun maxLiveFor(cap: SpiralPostTimeline.Cap, phone: Int): Int = when (cap) {
    SpiralPostTimeline.Cap.Phone -> phone
    SpiralPostTimeline.Cap.One -> 1
}
