/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.annotation.StringRes
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.fallbackName
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.session.RingRefusal
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * The alert of a ring refused over [RingRefusal.userId], for the call screen and for the notification a refusal in the background
 * posts (D9): both say the same line. Whom it names: a 1:1's person by the call's title, a group's by the room's name for them.
 */
internal fun RingRefusal.alert(call: CallSnapshot, profiles: Map<String, MemberProfile>): CallAlert.RingRefused {
    val reason = when {
        isOwnDevice(call) -> CallAlert.RingRefused.Reason.OWN_DEVICE
        insecureDevices == null -> CallAlert.RingRefused.Reason.IDENTITY_RESET
        else -> CallAlert.RingRefused.Reason.THEIR_DEVICE
    }
    val name = if (call.scope == CallScope.GROUP) profiles[userId.value]?.displayName ?: fallbackName(userId.value) else call.title
    return CallAlert.RingRefused(reason, name)
}

/** The SDK naming the user's own ID, with devices or as an identity, is the own-device case: there is no resolve step for it. */
internal fun RingRefusal.isOwnDevice(call: CallSnapshot) = userId == call.sessionId

/** The alert's reason line; the person's name is its one argument, except for one's own device, which names nobody. */
@StringRes
internal fun CallAlert.RingRefused.Reason.text(): Int = when (this) {
    CallAlert.RingRefused.Reason.OWN_DEVICE -> SpiralStrings.screen_native_call_ring_refused_own_device
    CallAlert.RingRefused.Reason.IDENTITY_RESET -> SpiralStrings.screen_native_call_ring_refused_identity
    CallAlert.RingRefused.Reason.THEIR_DEVICE -> SpiralStrings.screen_native_call_ring_refused_device
}
