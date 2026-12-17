/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.api

import android.app.Activity
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw

/** The app store's two questions. Contributed by the build that has a store: the F-Droid build has none, and nothing is ever asked. */
interface AgeStore {
    /** Whether a law on app stores and age applies to the person. Never shows anything; any error is [SpiralAgeLaw.Unknown]. */
    suspend fun law(): SpiralAgeLaw

    /** The person's age range, asked only where the law applies. The store may show its own page over [activity]. */
    suspend fun age(activity: Activity): SpiralAgeAnswer
}

/** A made-up store in place of the real one, for a walk: only the debug app contributes one, from a source set no other build has. */
fun interface AgeStoreOverride {
    /** `null`: ask the real store. */
    suspend fun store(): AgeStore?
}
