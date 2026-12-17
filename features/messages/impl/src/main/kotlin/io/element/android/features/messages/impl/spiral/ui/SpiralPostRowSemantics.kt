/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import android.view.ViewConfiguration
import androidx.compose.foundation.gestures.PressGestureScope
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Whether this row is a post's container for a screen reader (TalkBack inside a live post; iOS `TimelineItemAccessibilityModifier`,
 * `.contain`): a running post is a set of controls, so its row isn't merged into one stop, and a reader reaches the post's own nodes one at a
 * time. Every post's row is one, running or not: a card merges itself, and the row needn't know whether its post runs. While selecting,
 * the row is the selection's toggle, merged, as every other row.
 */
internal fun TimelineItem.Event.isSpiralPostContainer(isSelectionToggle: Boolean): Boolean = content is SpiralPostContent && !isSelectionToggle

/**
 * What a post's row says as a reader enters it (iOS: the sender, «Interactive, title», the send info): what the post IS. What it currently
 * says is the post's own, read by moving into it. A post can label its nodes anything («Send», a person's name); its row's own stop comes
 * first and names who sent it.
 */
@Composable
internal fun spiralPostRowLabel(event: TimelineItem.Event, content: SpiralPostContent): String =
    listOf(event.safeSenderName, stringResource(SpiralStrings.a11y_spiral_app_post, content.title), event.sentTime)
        .filter { it.isNotBlank() }
        .joinToString(", ")

/**
 * A row, and for a post's row ([rowStop] set) its own stop: a traversal group holding a leaf over the whole row, under the row's [content],
 * then the content. The leaf comes first in the timeline's order (it starts where the row does) and a finger anywhere the content has no
 * node of its own reaches it; the post's nodes follow, its surface over the leaf where it shows.
 */
@Composable
internal fun SpiralPostRowFrame(rowStop: Modifier?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.then(if (rowStop != null) Modifier.semantics { isTraversalGroup = true } else Modifier)) {
        // First in its group by index: by geometry alone the group's row of nodes narrows to the first node it overlaps, and the stop fell
        // behind the post's own nodes
        if (rowStop != null) Spacer(Modifier.matchParentSize().semantics { traversalIndex = -1f }.then(rowStop))
        content()
    }
}

/**
 * A post's row's own stop: reads [label] and carries the message's actions ([actions]: its actions, reply, its links), a double-tap does
 * what a tap on the row does ([onTap]), a double-tap and hold opens the message's actions ([onOpenMenu], said as [longClickLabel]), as on
 * every other row; the post's nodes follow it.
 */
internal fun Modifier.spiralPostRowStop(
    label: String,
    longClickLabel: String,
    actions: List<CustomAccessibilityAction>,
    onTap: () -> Unit,
    onOpenMenu: () -> Unit,
): Modifier =
    semantics {
        contentDescription = label
        customActions = actions
        onClick {
            onTap()
            true
        }
        onLongClick(label = longClickLabel) {
            onOpenMenu()
            true
        }
    }

/**
 * A post's bubble's tap and long press, by touch and by keyboard (TalkBack inside a live post; operator, 2026-12-09): a clickable would merge
 * the post into one node no accessibility service enters, and whether one is on (a password manager's autofill counts) mustn't decide what a
 * finger can do. So the bubble adds no semantics, whatever services are on; a service reaches the message's tap and actions through the
 * row's own stop ([spiralPostRowStop]) and the post's controls through the post's own nodes.
 *
 * What a clickable gave the bubble besides is kept: a focus Tab reaches (a focus target, which adds no semantics, unlike `focusable`), Enter
 * or Space as the tap and Shift+F10 or the context-menu key as the long press, a ripple for a press, the focus and a hover, the press shown
 * only after the tap timeout, as a clickable in a scrolling list does, so a scroll that starts on a post doesn't flash it.
 */
@Composable
internal fun Modifier.spiralPostBubbleTouch(onClick: () -> Unit, onLongClick: () -> Unit): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    var focus by remember { mutableStateOf<FocusInteraction.Focus?>(null) }
    val keys = remember { SpiralPostBubbleKeys() }
    return this
        .indication(interactions, ripple())
        .hoverable(interactions)
        .onFocusChanged { state ->
            val was = focus
            if (state.isFocused && was == null) {
                focus = FocusInteraction.Focus().also { interactions.tryEmit(it) }
            } else if (!state.isFocused && was != null) {
                interactions.tryEmit(FocusInteraction.Unfocus(was))
                focus = null
            }
        }
        .focusTarget()
        .onKeyEvent { event -> keys.handle(event, click = { click() }, longClick = { longClick() }) }
        .pointerInput(interactions) {
            detectTapGestures(
                onPress = { offset -> pressShownAfterTapTimeout(interactions, offset) },
                onTap = { click() },
                onLongPress = { longClick() },
            )
        }
}

/**
 * Enter, Space or the D-pad's centre is the tap, Shift+F10 or the context-menu key the long press, on the key's release, and only when its
 * press came to the bubble too: the press is taken, and a release whose press went elsewhere (an IME's «Next» that moved the focus onto
 * the bubble) does nothing.
 */
private class SpiralPostBubbleKeys {
    private var pressed: Key? = null

    fun handle(event: KeyEvent, click: () -> Unit, longClick: () -> Unit): Boolean {
        val isMenu = event.key == Key.Menu || event.key == Key.F10 && (event.isShiftPressed || pressed == Key.F10)
        val isTap = event.key in SpiralPostBubbleTapKeys
        if (!isMenu && !isTap) return false
        return when (event.type) {
            KeyEventType.KeyDown -> {
                pressed = event.key
                true
            }
            KeyEventType.KeyUp -> {
                val wasOurs = pressed == event.key
                pressed = null
                when {
                    !wasOurs -> false
                    isMenu -> longClick()
                    else -> click()
                }
                wasOurs
            }
            else -> false
        }
    }
}

private val SpiralPostBubbleTapKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/**
 * A press shown once it outlasts the tap timeout: a scroll that starts on the bubble cancels it before, and shows nothing. A tap released
 * sooner is shown then, a press and its release at once, as a clickable does.
 */
private suspend fun PressGestureScope.pressShownAfterTapTimeout(interactions: MutableInteractionSource, offset: Offset) = coroutineScope {
    val press = PressInteraction.Press(offset)
    val shown = launch {
        delay(ViewConfiguration.getTapTimeout().toLong())
        interactions.emit(press)
    }
    val released = tryAwaitRelease()
    if (shown.isActive) {
        shown.cancel()
        if (released) {
            interactions.emit(press)
            interactions.emit(PressInteraction.Release(press))
        }
    } else {
        interactions.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
    }
}
