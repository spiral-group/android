/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import android.accessibilityservice.AccessibilityServiceInfo
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.element.android.features.login.impl.screens.start.StartStoryClock.PauseReason

/** Keeps [clock] still for whoever can't follow moving content or stop it with a finger, and while nobody sees it. */
@Composable
internal fun StartStoryPauses(
    clock: StartStoryClock,
    isReduceMotion: Boolean,
) {
    val isInspection = LocalInspectionMode.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isAssisted = isAssistedByService()
    LaunchedEffect(clock, isReduceMotion, isInspection, lifecycleState, isAssisted) {
        clock.setPaused(PauseReason.ReduceMotion, isReduceMotion)
        clock.setPaused(PauseReason.Inspection, isInspection)
        clock.setPaused(PauseReason.NotResumed, !lifecycleState.isAtLeast(Lifecycle.State.RESUMED))
        clock.setPaused(PauseReason.ScreenReader, isAssisted)
    }
}

/** Whether animations are removed on this device. Read again whenever the screen comes back from the settings. */
@Composable
internal fun isReduceMotion(): Boolean {
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return remember(context, lifecycleState) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** TalkBack, or a service that acts for the person, as Switch Access and Voice Access do. */
@Composable
private fun isAssistedByService(): Boolean {
    val context = LocalContext.current
    val accessibilityManager = remember(context) { context.getSystemService<AccessibilityManager>() } ?: return false
    var isAssisted by remember(accessibilityManager) { mutableStateOf(accessibilityManager.isAssisting()) }
    DisposableEffect(accessibilityManager) {
        val touchListener = AccessibilityManager.TouchExplorationStateChangeListener { isAssisted = accessibilityManager.isAssisting() }
        val stateListener = AccessibilityManager.AccessibilityStateChangeListener { isAssisted = accessibilityManager.isAssisting() }
        accessibilityManager.addTouchExplorationStateChangeListener(touchListener)
        accessibilityManager.addAccessibilityStateChangeListener(stateListener)
        onDispose {
            accessibilityManager.removeTouchExplorationStateChangeListener(touchListener)
            accessibilityManager.removeAccessibilityStateChangeListener(stateListener)
        }
    }
    return isAssisted
}

private fun AccessibilityManager.isAssisting(): Boolean = isTouchExplorationEnabled ||
    isEnabled && getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_GENERIC).isNotEmpty()
