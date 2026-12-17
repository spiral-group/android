/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.slider

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcatalog.impl.slider.CatalogNewSliderModel.Touch
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * I7 row 9: the «New» slider's order, one card or none, when it moves on by itself and when it must not. Written from iOS's
 * `InteractivePostCatalogNewSliderModelTests`, with Android's signals: the node's lifecycle for «on screen and active», TalkBack for
 * VoiceOver, animations off for Reduce Motion. iOS's pager copies (slots, transitions) are its SwiftUI paging, not the rule, and are left out.
 */
class CatalogNewSliderModelTest {
    @Test
    fun `the slider starts on the first new post and loops in the catalogue's order`() {
        val model = watched("fishing", "snowman", "backgammon")
        assertThat(model.currentId).isEqualTo("fishing")
        assertThat(model.isSlider).isTrue()

        model.timerFired()
        assertThat(model.currentId).isEqualTo("snowman")
        model.timerFired()
        assertThat(model.currentId).isEqualTo("backgammon")
        model.timerFired()
        assertWithMessage("the first after the last").that(model.currentId).isEqualTo("fishing")
    }

    @Test
    fun `one new post is a card without dots or timer`() {
        val model = watched("fishing")
        assertThat(model.isSlider).isFalse()
        assertThat(model.schedule).isNull()

        model.timerFired()
        assertThat(model.currentId).isEqualTo("fishing")
    }

    @Test
    fun `nothing new is nothing`() {
        val model = watched()
        assertThat(model.currentId).isNull()
        assertThat(model.isSlider).isFalse()
        assertThat(model.schedule).isNull()

        model.timerFired()
        assertThat(model.currentId).isNull()
    }

    @Test
    fun `it waits five seconds a card while someone watches`() {
        val model = watched("a", "b")
        val schedule = model.schedule
        assertThat(schedule?.delay).isEqualTo(5.seconds)

        model.timerFired()
        val next = model.schedule
        assertThat(next?.delay).isEqualTo(5.seconds)
        assertWithMessage("each card restarts the wait").that(next).isNotEqualTo(schedule)
    }

    @Test
    fun `a swipe or a dot pauses it for ten seconds, then it carries on`() {
        val model = watched("a", "b", "c")

        model.show("c")
        assertThat(model.currentId).isEqualTo("c")
        assertThat(model.schedule?.delay).isEqualTo(10.seconds)

        model.timerFired()
        assertThat(model.currentId).isEqualTo("a")
        assertWithMessage("the pause is once").that(model.schedule?.delay).isEqualTo(5.seconds)

        model.show("gone")
        assertWithMessage("an id it doesn't hold changes nothing").that(model.currentId).isEqualTo("a")
    }

    @Test
    fun `a finger on it holds it still until it lifts`() {
        val model = watched("a", "b")

        model.setTouching(true, by = Touch.Press)
        assertThat(model.schedule).isNull()
        model.timerFired()
        assertWithMessage("a late timer moves nothing under a finger").that(model.currentId).isEqualTo("a")

        // A press that turns into a drag: still held while the drag goes on
        model.setTouching(true, by = Touch.Drag)
        model.setTouching(false, by = Touch.Press)
        assertThat(model.schedule).isNull()

        model.setTouching(false, by = Touch.Drag)
        assertThat(model.schedule?.delay).isEqualTo(10.seconds)
    }

    @Test
    fun `TalkBack stops it, and pages it by hand in a loop`() {
        val model = watched("a", "b")
        model.isScreenReaderOn = true
        assertThat(model.schedule).isNull()

        model.timerFired()
        assertThat(model.currentId).isEqualTo("a")

        model.showNext()
        assertWithMessage("TalkBack pages by hand").that(model.currentId).isEqualTo("b")
        model.showNext()
        assertWithMessage("and loops past the last, as a swipe does").that(model.currentId).isEqualTo("a")
        model.showPrevious()
        assertWithMessage("and back past the first").that(model.currentId).isEqualTo("b")
    }

    @Test
    fun `animations off stop it`() {
        val model = watched("a", "b")
        model.isAnimationsOff = true
        assertThat(model.schedule).isNull()

        model.timerFired()
        assertThat(model.currentId).isEqualTo("a")
    }

    @Test
    fun `the timer stops while the node isn't resumed and comes back with it`() {
        val model = CatalogNewSliderModel(listOf("a", "b"))
        model.isScrolledIntoView = true
        assertWithMessage("nothing runs before the slider is on screen").that(model.schedule).isNull()

        model.isResumed = true
        assertThat(model.schedule).isNotNull()

        // A post page pushed over the catalogue, a thread, or the app in the background
        model.isResumed = false
        assertThat(model.schedule).isNull()
        model.timerFired()
        assertWithMessage("a late timer moves nothing offscreen").that(model.currentId).isEqualTo("a")

        model.isResumed = true
        assertThat(model.schedule).isNotNull()
    }

    @Test
    fun `scrolling it out of view stops it`() {
        val model = watched("a", "b")
        model.isScrolledIntoView = false
        assertThat(model.schedule).isNull()
        model.timerFired()
        assertThat(model.currentId).isEqualTo("a")

        model.isScrolledIntoView = true
        assertThat(model.schedule).isNotNull()
    }

    @Test
    fun `under tests and previews it never moves by itself`() {
        val model = CatalogNewSliderModel(listOf("a", "b"), autoAdvances = false)
        model.isResumed = true
        model.isScrolledIntoView = true
        assertThat(model.isSlider).isTrue()
        assertThat(model.schedule).isNull()

        model.timerFired()
        assertThat(model.currentId).isEqualTo("a")
        model.show("b")
        assertWithMessage("a person still pages it").that(model.currentId).isEqualTo("b")
    }

    @Test
    fun `the next and previous cards wrap at the ends`() {
        val model = watched("a", "b", "c")
        assertThat(model.nextId).isEqualTo("b")
        assertThat(model.previousId).isEqualTo("c")

        model.show("c")
        assertThat(model.nextId).isEqualTo("a")
        assertThat(model.previousId).isEqualTo("b")
    }

    @Test
    fun `a changed new list keeps the card on screen when it is still there`() {
        val model = watched("a", "b", "c")
        model.show("b")

        model.update(listOf("c", "b"))
        assertThat(model.currentId).isEqualTo("b")
        assertThat(model.ids).containsExactly("c", "b").inOrder()

        model.update(listOf("c"))
        assertWithMessage("gone: the first").that(model.currentId).isEqualTo("c")
        assertThat(model.isSlider).isFalse()
    }

    /** A slider on screen and scrolled into view, the node resumed, TalkBack off and animations on. */
    private fun watched(vararg ids: String) = CatalogNewSliderModel(ids.toList()).apply {
        isResumed = true
        isScrolledIntoView = true
    }
}
