/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Whether a post's field keeps a place above the keyboard in its list, from the space measured (the emulator's room, 1,080 × 2,400 at
 * 420 dpi, 2026-12-21: the chat background's box, the room's bar above it and the composer below left out): a phone in portrait does,
 * one in landscape doesn't, and the field then goes full screen.
 */
class SpiralPostFieldFitTest {
    @Test
    fun `in portrait the list keeps room above the keyboard for a field`() {
        // 1,080 × 2,400: the list from under the room's bar (231) to above the composer (2,076), a keyboard of 883 over a navigation bar of 63
        assertThat(fits(fieldHeight = 126, listTop = 231, listBottom = 2_076, keyboardExpected = 883)).isTrue()
    }

    @Test
    fun `in landscape the keyboard leaves the list no room for a field`() {
        // 2,400 × 1,080: the same room's list is 231 to 756, and a keyboard of 686 would take more than all of it
        assertThat(fits(fieldHeight = 126, listTop = 231, listBottom = 756, keyboardExpected = 686)).isFalse()
    }

    @Test
    fun `a field fits exactly the room the list keeps, and not a pixel more`() {
        // 600 of list, the keyboard adds 400 over the navigation bar: 200 left
        assertThat(fits(fieldHeight = 200, listTop = 100, listBottom = 700, keyboardExpected = 463)).isTrue()
        assertThat(fits(fieldHeight = 201, listTop = 100, listBottom = 700, keyboardExpected = 463)).isFalse()
    }

    @Test
    fun `a keyboard already open takes nothing more from the list`() {
        // The composer's keyboard is up in portrait: the list shrank from 2,076 to 1,256 (883 less the navigation bar's 63) and is what
        // is left, so a field shown in it stays. (In landscape the composer's keyboard edits full screen: the room isn't resized or seen.)
        assertThat(fits(fieldHeight = 1_025, listTop = 231, listBottom = 1_256, keyboardNow = 883, keyboardExpected = 883)).isTrue()
        assertThat(fits(fieldHeight = 1_026, listTop = 231, listBottom = 1_256, keyboardNow = 883, keyboardExpected = 883)).isFalse()
    }

    @Test
    fun `the navigation bar's part of the window's bottom is lost already, a gesture bar's or none`() {
        // Three buttons at the side in landscape: no bar at the bottom, the whole keyboard is the list's loss
        assertThat(fits(fieldHeight = 100, listTop = 0, listBottom = 500, keyboardExpected = 450, navigationBar = 0)).isFalse()
        assertThat(fits(fieldHeight = 100, listTop = 0, listBottom = 500, keyboardExpected = 450, navigationBar = 63)).isTrue()
    }

    private fun fits(fieldHeight: Int, listTop: Int, listBottom: Int, keyboardNow: Int = 0, keyboardExpected: Int, navigationBar: Int = 63) =
        fieldFitsAboveKeyboard(
            fieldHeight = fieldHeight,
            listTop = listTop,
            listBottom = listBottom,
            keyboardNow = keyboardNow,
            keyboardExpected = keyboardExpected,
            navigationBar = navigationBar,
        )
}
