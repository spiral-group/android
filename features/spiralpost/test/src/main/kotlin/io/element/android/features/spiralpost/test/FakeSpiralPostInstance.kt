/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.test

import io.element.android.features.spiralpost.api.SpiralPostActivation
import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostTouches

/** A [SpiralPostInstance] granted [granted], on [activation] (its touches answer what a test scripts); records haptics and expands. */
class FakeSpiralPostInstance(
    override val granted: Map<String, SpiralAppCapability> = ALL_GRANTED,
    override val activation: SpiralPostActivation = SpiralPostActivation(nowMillis = { 0L }, touches = FakeSpiralPostTouches()),
) : SpiralPostInstance {
    val haptics = mutableListOf<SpiralHapticStrength>()
    var expands = 0
        private set

    override fun playHaptic(strength: SpiralHapticStrength) {
        haptics += strength
    }

    override fun requestExpand() {
        expands++
    }
}

/** All nine, by the wire names the SDK gives them (W9 vectors `capability_names`): test data, not a list the app keeps. */
val ALL_GRANTED: Map<String, SpiralAppCapability> = linkedMapOf(
    "app.context.read" to SpiralAppCapability.AppContextRead,
    "members.basic.read" to SpiralAppCapability.MembersBasicRead,
    "state.shared.read" to SpiralAppCapability.StateSharedRead,
    "state.shared.write" to SpiralAppCapability.StateSharedWrite,
    "state.private.read" to SpiralAppCapability.StatePrivateRead,
    "state.private.write" to SpiralAppCapability.StatePrivateWrite,
    "time.read" to SpiralAppCapability.TimeRead,
    "ui.haptic" to SpiralAppCapability.UiHaptic,
    "ui.expand" to SpiralAppCapability.UiExpand,
)
