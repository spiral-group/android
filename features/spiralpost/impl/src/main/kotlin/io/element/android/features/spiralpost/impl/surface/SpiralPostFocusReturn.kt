/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import io.element.android.libraries.matrix.api.core.EventId
import kotlin.math.max

/**
 * Where a screen reader's focus goes as a post's viewer closes (the 1.0.0 accessibility pass, `tb-viewer-close.log`): back to the post
 * the person opened. The viewer's nodes go with it, and TalkBack, its focus gone, started again at the top of the screen (the room's
 * Back). Nothing here touches the keyboard's focus or the viewer's own focus rules ([SpiralPostFullScreen]); it acts only while a screen
 * reader explores by touch, and only on the screen's own nodes.
 *
 * The place is, in this order:
 * 1. the row a screen reader reads as the post: the post's nearest ancestor that merges what it holds (a draft's card), or else the
 *    smallest stop laid over all of it (a room's post row has its own stop under the post, `SpiralPostRowFrame`: «Alice, Interactive, …»);
 * 2. where the post sits in no such row (the catalogue's page), the first stop within it: its «Open full screen», which shows again
 *    once the app is back in its row, so it is waited for a moment;
 * 3. the post gone (its row left the list while it was open), or nothing of 1 or 2 after the wait: the stop nearest to where it showed,
 *    which is what took its place in the list; never simply the top of the screen.
 */
internal class SpiralPostFocusReturn(private val isReaderExploring: () -> Boolean) {
    /** A close to act on: the post [eventId], last seen at [bounds] in the window. Each close is its own. */
    class Request(val eventId: EventId, val bounds: Rect?)

    private val places = HashMap<EventId, PlaceNode>()
    private var opened: EventId? = null
    private var openedBounds: Rect? = null

    /** The close being acted on; the screen's part ([Effect]) places the focus, then clears it. */
    var request: Request? by mutableStateOf(null)
        private set

    /** [eventId] opened full screen; a close still being acted on is dropped, so the focus never moves inside the new viewer. */
    fun opened(eventId: EventId) {
        request = null
        opened = eventId
        openedBounds = places[eventId]?.bounds
    }

    /** The viewer closed: the focus goes back to what was opened, when a screen reader explores; [returnFocus] false leaves it be. */
    fun closed(returnFocus: Boolean) {
        val eventId = opened ?: return
        opened = null
        request = Request(eventId, places[eventId]?.bounds ?: openedBounds).takeIf { returnFocus && isReaderExploring() }
    }

    /**
     * The semantics id of where the focus of [request] goes [millis] after the close, in the screen's tree [root], or null while it isn't
     * there yet. Past [WAIT_MILLIS] without the post's own stop (2), the nearest one (3) does; the nearest to a post that is gone only once
     * the screen has settled.
     */
    internal fun target(request: Request, millis: Long, root: SemanticsNode): Int? {
        val place = places[request.eventId]?.takeIf { it.isAttached }
        if (place != null) {
            val inPlace = place.requireLayoutCoordinates()
            val above = generateSequence(inPlace) { it.parentLayoutCoordinates }.toIdentitySet()
            when (val row = readerRow(root, above)) {
                // Still under the viewer: the screen's nodes come back a frame or two after it goes; hidden for good, the stops around it
                Row.Hidden -> if (millis < WAIT_MILLIS) return null
                is Row.Found -> return row.id
                Row.None -> Unit
            }
            val stops = stops(root)
            val (inside, outside) = stops.partition { (node, _) -> node.isWithin(inPlace) }
            place.bounds?.let { where -> outside.filter { (_, bounds) -> bounds.holds(where) }.minByOrNull { (_, bounds) -> bounds.area } }
                ?.let { return it.first.id }
            inside.firstOrNull()?.let { return it.first.id }
            if (millis < WAIT_MILLIS) return null
        } else if (millis < SETTLE_MILLIS) {
            // The screen's nodes come back as the viewer goes: until then only what is over the screen would be found
            return null
        }
        val where = place?.bounds ?: request.bounds ?: return null
        return nearestStop(stops(root).map { (node, bounds) -> node.id to bounds }, where)
    }

    /** The screen is no longer on show: a close not yet acted on is dropped. */
    fun drop() {
        request = null
    }

    internal fun done(request: Request) {
        if (this.request === request) this.request = null
    }

    private fun moved(node: PlaceNode, bounds: Rect) {
        node.bounds = bounds
        if (node.eventId == opened) openedBounds = bounds
    }

    private fun attach(node: PlaceNode) {
        places[node.eventId] = node
    }

    private fun detach(node: PlaceNode) {
        if (places[node.eventId] === node) places.remove(node.eventId)
    }

    /** What marks a row's post ([LivePost]): where it is, and the way to its row. It adds no node of its own to what a reader reads. */
    fun place(eventId: EventId): Modifier = Modifier.then(PlaceElement(this, eventId))

    /** The screen's part, drawn with the viewer: places the focus once the viewer has gone and the screen's nodes are back. */
    @Composable
    fun Effect() {
        val request = request ?: return
        val view = LocalView.current
        LaunchedEffect(request) {
            // The screen's semantics, as its accessibility nodes are made from them (Compose's own root, which every ComposeView is)
            val owner = (view as? RootForTest)?.semanticsOwner
            val provider = view.accessibilityNodeProvider
            // Whichever way it ends, the close is acted on once: a screen that goes (room details, a thread, the app to the background)
            // takes it with it, and it never pulls the focus when the screen comes back
            try {
                if (owner != null && provider != null) placeFocus(request, owner, provider)
            } finally {
                done(request)
            }
        }
        // A screen that goes in the frame of the close cancels the effect before it starts, and a body never started has no finally
        DisposableEffect(request) { onDispose { done(request) } }
    }

    internal suspend fun placeFocus(request: Request, owner: SemanticsOwner, provider: AccessibilityNodeProvider) {
        val start = withFrameNanos { it }
        // What held the reader's focus as the viewer went (its ✕, while it fades): not a stop the person chose on the screen
        val held = focusedStop(owner.unmergedRootSemanticsNode, provider)
        var millis = 0L
        // Measured in time, not frames, so a 120 Hz screen waits as long as a 60 Hz one
        while (millis <= LAST_MILLIS) {
            val root = owner.unmergedRootSemanticsNode
            // The person has moved on (a swipe, a touch) to a stop of the screen: theirs, never taken back
            if (focusedStop(root, provider).let { it != null && it != held }) return
            // The viewer leaves and the screen's nodes come back over the next frames; a node not there yet refuses the focus
            val id = target(request, millis, root)
            if (id != null && provider.performAction(id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)) return
            millis = (withFrameNanos { it } - start) / NANOS_PER_MILLI
        }
    }

    /**
     * The stop of [root] that holds a reader's focus, if one does. Most frames of the wait nothing does: the screen's provider says so
     * itself, with no node made for each stop; only a focus somewhere is looked for among the stops.
     */
    private fun focusedStop(root: SemanticsNode, provider: AccessibilityNodeProvider): Int? {
        if (provider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.isAccessibilityFocused != true) return null
        return stops(root).firstOrNull { (node, _) -> provider.createAccessibilityNodeInfo(node.id)?.isAccessibilityFocused == true }?.first?.id
    }

    private class PlaceElement(private val owner: SpiralPostFocusReturn, private val eventId: EventId) : ModifierNodeElement<PlaceNode>() {
        override fun create() = PlaceNode(owner, eventId)

        override fun update(node: PlaceNode) {
            if (node.owner === owner && node.eventId == eventId) return
            node.owner.detach(node)
            node.owner = owner
            node.eventId = eventId
            if (node.isAttached) owner.attach(node)
        }

        override fun InspectorInfo.inspectableProperties() {
            name = "spiralPostPlace"
        }

        override fun equals(other: Any?) = other is PlaceElement && other.owner === owner && other.eventId == eventId

        override fun hashCode() = 31 * System.identityHashCode(owner) + eventId.hashCode()
    }

    private class PlaceNode(var owner: SpiralPostFocusReturn, var eventId: EventId) : Modifier.Node(), GlobalPositionAwareModifierNode {
        var bounds: Rect? = null

        override fun onAttach() = owner.attach(this)

        override fun onDetach() = owner.detach(this)

        override fun onGloballyPositioned(coordinates: LayoutCoordinates) = owner.moved(this, coordinates.boundsInWindow())
    }

    internal companion object {
        // The viewer's going and the screen under it coming back to a reader take a frame or two
        const val SETTLE_MILLIS = 50L

        // The app moving back into its row and its «Open full screen» showing
        const val WAIT_MILLIS = 1_000L

        // A screen that never shows the place keeps what TalkBack chose
        const val LAST_MILLIS = 2_000L

        private const val NANOS_PER_MILLI = 1_000_000L
    }
}

private sealed interface Row {
    data class Found(val id: Int) : Row

    /** No row holds it: the post is its own place. */
    data object None : Row

    /** An ancestor clears or hides what it holds (the screen under an open viewer, `underPostViewer`): no reader reaches it now. */
    data object Hidden : Row
}

/**
 * The row a screen reader reads as the post, of the nodes of [root] that hold it (their layout is in [above], the post's layout and
 * those around it): its nearest one that merges what it holds, or replaces it with words of its own (`clearAndSetSemantics {
 * contentDescription = … }`). One above it that clears with nothing to say, or hides, hides it all.
 */
private fun readerRow(root: SemanticsNode, above: Set<LayoutCoordinates>): Row {
    var row: SemanticsNode? = null
    var node: SemanticsNode? = root
    while (node != null) {
        val config = node.config
        when {
            // Below the row, what is hidden is only not read: the row is still where a reader lands
            config.isHiding() || config.isClearingSemantics && !config.says() -> return row?.let { Row.Found(it.id) } ?: Row.Hidden
            // One that merges and says nothing is no stop a reader lands on (TalkBack read only «In list»)
            config.isClearingSemantics || config.isMergingSemanticsOfDescendants && node.saysMerged() -> row = node
        }
        node = node.children.firstOrNull { it.layoutInfo.coordinates in above }
    }
    return row?.let { Row.Found(it.id) } ?: Row.None
}

/**
 * The stops a screen reader may land on in [root], with their bounds in the window, in drawing order: a node that says something (words
 * of its own, a click, or what it merges from those it holds) and isn't inside a merging one; none under a node that clears what it holds
 * or hides.
 */
private fun stops(root: SemanticsNode): List<Pair<SemanticsNode, Rect>> = buildList { collectStops(root, isMerged = false, into = this) }

private fun collectStops(node: SemanticsNode, isMerged: Boolean, into: MutableList<Pair<SemanticsNode, Rect>>) {
    val info = node.layoutInfo
    if (!info.isAttached || !info.isPlaced || info.isDeactivated) return
    val config = node.config
    if (config.isHiding()) return
    if (!isMerged && !node.isRoot && node.saysMerged()) {
        val bounds = node.boundsInWindow
        if (bounds.width > 0f && bounds.height > 0f) into += node to bounds
    }
    if (config.isClearingSemantics) return
    val merges = isMerged || config.isMergingSemanticsOfDescendants
    node.children.forEach { collectStops(it, merges, into) }
}

/** Whether a reader landing on this node hears something: what it says itself, or what it merges from those it holds. */
private fun SemanticsNode.saysMerged(): Boolean = config.says() || config.isMergingSemanticsOfDescendants && children.any { it.saysIntoMerge() }

private fun SemanticsNode.saysIntoMerge(): Boolean = when {
    config.isMergingSemanticsOfDescendants || config.isHiding() -> false
    config.says() -> true
    config.isClearingSemantics -> false
    else -> children.any { it.saysIntoMerge() }
}

private fun SemanticsConfiguration.says() =
    contains(SemanticsProperties.ContentDescription) || contains(SemanticsProperties.Text) || contains(SemanticsActions.OnClick)

// InvisibleToUser is what hideFromAccessibility replaced; older modifiers still set it
@Suppress("DEPRECATION")
private fun SemanticsConfiguration.isHiding() = contains(SemanticsProperties.HideFromAccessibility) || contains(SemanticsProperties.InvisibleToUser)

/** Whether this node is laid out within [place]. */
private fun SemanticsNode.isWithin(place: LayoutCoordinates): Boolean =
    generateSequence(layoutInfo.coordinates) { it.parentLayoutCoordinates }.any { it === place }

// Within a pixel: bounds come from layouts rounded apart
private fun Rect.holds(other: Rect) = left <= other.left + 1f && top <= other.top + 1f && right >= other.right - 1f && bottom >= other.bottom - 1f

private val Rect.area get() = width * height

private fun Sequence<LayoutCoordinates>.toIdentitySet(): Set<LayoutCoordinates> =
    java.util.Collections.newSetFromMap(java.util.IdentityHashMap<LayoutCoordinates, Boolean>()).also { set -> forEach(set::add) }

/**
 * Of [stops] (a node's id and bounds), the one nearest to [where]: the least gap up or down first, as in a list, then sideways, then the
 * smallest, so a stop in the place itself comes before the page around it.
 */
internal fun nearestStop(stops: List<Pair<Int, Rect>>, where: Rect): Int? = stops.minWithOrNull(
    compareBy<Pair<Int, Rect>>(
        { gap(it.second.top, it.second.bottom, where.top, where.bottom) },
        { gap(it.second.left, it.second.right, where.left, where.right) },
        { it.second.width * it.second.height },
    )
)?.first

private fun gap(start: Float, end: Float, otherStart: Float, otherEnd: Float): Float = max(0f, max(start - otherEnd, otherStart - end))
