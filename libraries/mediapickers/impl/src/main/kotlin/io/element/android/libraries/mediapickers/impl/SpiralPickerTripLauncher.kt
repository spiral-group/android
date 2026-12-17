/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediapickers.impl

import android.content.ActivityNotFoundException
import io.element.android.libraries.core.spiral.SpiralPickerTrip
import io.element.android.libraries.mediapickers.api.PickerLauncher
import timber.log.Timber

/**
 * Element's picker launcher with the trip recorded: [SpiralPickerTrip.begin] right before the
 * picker opens, [SpiralPickerTrip.end] when no app can answer it (the app never leaves then).
 * The result's own end is in [spiralEndingTrip], wrapped around the picker's callback.
 */
internal class SpiralPickerTripLauncher<Input, Output>(
    private val launcher: (Input) -> Unit,
    private val defaultRequest: Input,
) : PickerLauncher<Input, Output> {
    override fun launch() = launch(defaultRequest)

    override fun launch(customInput: Input) {
        SpiralPickerTrip.begin()
        try {
            launcher(customInput)
        } catch (activityNotFoundException: ActivityNotFoundException) {
            SpiralPickerTrip.end()
            Timber.w(activityNotFoundException, "No activity found")
        }
    }
}

/** The picker's callback, ending the trip first: a result or a cancel both come back here. */
internal fun <Output> spiralEndingTrip(onResult: (Output) -> Unit): (Output) -> Unit = { output ->
    SpiralPickerTrip.end()
    onResult(output)
}
