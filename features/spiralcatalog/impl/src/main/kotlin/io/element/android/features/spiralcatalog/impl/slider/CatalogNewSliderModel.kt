/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.slider

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The catalogue's «New» slider (I7 § 1.3; iOS `InteractivePostCatalogNewSliderModel`): every new template in P4's order, moving on by
 * itself calmly and in a loop only while someone can watch it, and paged by hand in a loop too. The one rule of the catalogue that is the
 * app's: its timing.
 *
 * @param ids the templates of P4's `new_items()`, in order.
 * @param autoAdvances false under tests and previews, where a slide would land in a snapshot.
 * @param startId the card to start on: the one the pager kept when the catalogue comes back on screen. Not a person's choice, so no pause.
 */
class CatalogNewSliderModel(
    ids: List<String>,
    val autoAdvances: Boolean = true,
    startId: String? = null,
) {
    /** When the next card comes. A new value restarts the wait, so it carries a generation as well as the delay. */
    data class Schedule(val delay: Duration, val generation: Int)

    enum class Touch {
        /** A finger down on the card. */
        Press,

        /** The pager being dragged, or settling after a drag. */
        Drag,
    }

    private var slides by mutableStateOf(ids)
    private var current by mutableStateOf(startId?.takeIf { it in ids } ?: ids.firstOrNull())
    private var generation by mutableIntStateOf(0)

    // The next wait is the longer one: the person just moved it
    private var isPaused by mutableStateOf(false)
    private var touches by mutableStateOf(emptySet<Touch>())

    val ids: List<String> get() = slides
    val currentId: String? get() = current

    /** The node's lifecycle is RESUMED: on screen, not covered by a pushed page or a thread, the app in the foreground. */
    var isResumed: Boolean by mutableStateOf(false)

    /** At least half of it is inside the catalogue's scroll: scrolled away is no pause of the node. */
    var isScrolledIntoView: Boolean by mutableStateOf(false)

    /** TalkBack: `AccessibilityManager.isTouchExplorationEnabled`. */
    var isScreenReaderOn: Boolean by mutableStateOf(false)

    /** Animations off: `Settings.Global.ANIMATOR_DURATION_SCALE` is 0. */
    var isAnimationsOff: Boolean by mutableStateOf(false)

    /** One card needs no dots and no timer. */
    val isSlider: Boolean get() = slides.size > 1

    /** The wait before the next card, or none when nothing may move on its own. */
    val schedule: Schedule?
        get() {
            val mayMove = autoAdvances && isSlider && isResumed && isScrolledIntoView && !isScreenReaderOn && !isAnimationsOff && touches.isEmpty()
            return if (mayMove) Schedule(if (isPaused) PAUSE_AFTER_TOUCH else INTERVAL, generation) else null
        }

    /** The card the timer brings next: the first after the last. */
    val nextId: String? get() = step(1)

    /** The card before: the last before the first. */
    val previousId: String? get() = step(-1)

    /** The wait ran out. */
    fun timerFired() {
        if (schedule == null) return
        current = nextId
        isPaused = false
        generation++
    }

    /** The person chose a card: a swipe, a dot, or TalkBack's adjust. */
    fun show(id: String) {
        if (id !in slides) return
        current = id
        paused()
    }

    /** TalkBack's adjustable step forward, looping as a swipe does. */
    fun showNext() {
        nextId?.let(::show)
    }

    fun showPrevious() {
        previousId?.let(::show)
    }

    fun setTouching(isTouching: Boolean, by: Touch) {
        val wasTouched = touches.isNotEmpty()
        touches = if (isTouching) touches + by else touches - by
        // The wait after a touch starts when the last finger lifts
        if (wasTouched && touches.isEmpty()) paused()
    }

    /** The catalogue's new list changed: the card on screen stays when it is still there. */
    fun update(ids: List<String>) {
        slides = ids
        if (current !in ids) current = ids.firstOrNull()
        generation++
    }

    private fun paused() {
        isPaused = true
        generation++
    }

    private fun step(by: Int): String? {
        if (slides.isEmpty()) return null
        val index = slides.indexOf(current).coerceAtLeast(0)
        return slides[(index + by).mod(slides.size)]
    }

    companion object {
        /** How long a card stays before the next one slides in. */
        val INTERVAL: Duration = 5.seconds

        /** How long it waits after the person last touched it. */
        val PAUSE_AFTER_TOUCH: Duration = 10.seconds
    }
}
