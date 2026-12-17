/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav

import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.Remove
import com.bumble.appyx.navmodel.backstack.operation.push

/**
 * While [isWanted], [cover] is the element on top, whatever another route did to the stack meanwhile (a new root, a pop to Home, a
 * room pushed over it); otherwise it is nowhere. Call it on every change of the stack and of [isWanted].
 */
fun <T : Any> BackStack<T>.keepCoverOnTop(cover: T, isWanted: Boolean) {
    val covers = elements.value.filter { it.key.navTarget == cover && it.targetState != BackStack.State.DESTROYED }
    if (isWanted && activeElement == cover) return
    // Under something else, or not wanted: the old one goes, and a wanted one comes back on top
    covers.forEach { accept(Remove(it.key)) }
    if (isWanted) push(cover)
}
