/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import android.annotation.SuppressLint
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import com.bumble.appyx.core.navigation.transition.ModifierTransitionHandler
import com.bumble.appyx.core.navigation.transition.TransitionDescriptor
import com.bumble.appyx.navmodel.backstack.BackStack

/**
 * Fades a screen in as Appyx's fader does. When the screen goes for good it stays whole under the one that fades in over it, so that two
 * screens that draw the same can't be told apart: two half transparent ones let the window's background through.
 */
private class BackstackDissolver<NavTarget>(
    private val animationSpec: FiniteAnimationSpec<Float>,
) : ModifierTransitionHandler<NavTarget, BackStack.State>() {
    @SuppressLint("ModifierFactoryExtensionFunction")
    override fun createModifier(
        modifier: Modifier,
        transition: Transition<BackStack.State>,
        descriptor: TransitionDescriptor<NavTarget, BackStack.State>,
    ): Modifier = modifier.composed {
        // Animated when it goes too, or Appyx would take it away at once
        val alpha = transition.animateFloat(transitionSpec = { animationSpec }, label = "BackstackDissolver") { state ->
            if (state == BackStack.State.ACTIVE) 1f else 0f
        }
        graphicsLayer {
            this.alpha = if (transition.targetState == BackStack.State.DESTROYED) 1f else alpha.value
        }
    }
}

@Composable
fun <NavTarget> rememberBackstackDissolver(
    animationSpec: FiniteAnimationSpec<Float>,
): ModifierTransitionHandler<NavTarget, BackStack.State> = remember { BackstackDissolver(animationSpec) }
