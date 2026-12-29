/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

/**
 * Whether a post's field [fieldHeight] pixels tall can stay in sight in its timeline's list once the keyboard is open, from what is measured
 * now, in the window's pixels: the list shows from [listTop] to [listBottom]; the keyboard is [keyboardNow] high (0: closed) and will be
 * [keyboardExpected]; the navigation bar holds [navigationBar] of the window's bottom, under the room's composer as the keyboard will. The
 * list loses what the keyboard adds over what already holds the bottom. A room in landscape keeps no room for a row then (on the emulator a
 * keyboard of 686 of 1,080 pixels, 2026-12-07), and its field's keyboard would close again as the row leaves the list.
 */
internal fun fieldFitsAboveKeyboard(
    fieldHeight: Int,
    listTop: Int,
    listBottom: Int,
    keyboardNow: Int,
    keyboardExpected: Int,
    navigationBar: Int,
): Boolean {
    val covered = maxOf(keyboardNow, navigationBar)
    val lost = (keyboardExpected - covered).coerceAtLeast(0)
    return fieldHeight <= listBottom - listTop - lost
}
