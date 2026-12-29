/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

/** What a call's screen does with its translation; the call's session does it, whatever comes of the screen. */
interface CallTranslationControls {
    /**
     * What the person hears: the call in [language], for as long as somebody's assistant translates into it, or the original voices when
     * null. For this call only, and through its reconnects.
     */
    fun listenTo(language: String?)

    /** The menu showed the languages there are: the button's dot goes. */
    fun markLanguagesSeen()

    /** The person sees the call's screen, where the capsule is, or left it (minimised, in its window, the phone locked). */
    fun setCapsuleSeen(seen: Boolean)

    /** The person used the button of capsule event [id]: the next one shows. */
    fun capsuleDone(id: Long)
}
