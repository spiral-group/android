/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import android.os.Parcelable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import io.element.android.libraries.spiralrules.profile.FeedBio
import kotlinx.parcelize.Parcelize

/**
 * One's own bio in the profile editor (iOS's `UserDetailsEditBioState` and what its view state reads from it).
 *
 * @property field what the editor has in the bio's place.
 * @property text what is typed; the saved bio once it is loaded.
 * @property didChange whether saving would write anything. Only a loaded bio can change: one that failed to load is never overwritten.
 * @property length how many characters it saves as, counted as a person counts them.
 * @property save writes the bio as others see it, or removes the field when nothing is left. A failure is a [ProfileBioSaveException].
 * @property eventSink the person's taps.
 */
@Immutable
data class ProfileBioState(
    val field: ProfileBioField,
    val text: TextFieldState,
    val didChange: Boolean,
    val length: Int,
    val save: suspend () -> Result<Unit>,
    val eventSink: (ProfileBioEvent) -> Unit,
) {
    /** The field stops at the limit, so this is a guard; a stored longer bio, untouched, holds nothing back. */
    val isTooLongToSave = didChange && length > FeedBio.MAX_LENGTH
}

/** Kept with the typed text, so that a recreated page doesn't read the bio again over it. */
@Immutable
sealed interface ProfileBioField : Parcelable {
    /** The server doesn't allow the field, or the check failed: no field. */
    @Parcelize
    data object Unavailable : ProfileBioField

    @Parcelize
    data object Loading : ProfileBioField

    /** The read failed: the editor says so and offers a retry, never an empty bio to save. */
    @Parcelize
    data object LoadFailed : ProfileBioField

    /** The server's bio, null when none is set. */
    @Parcelize
    data class Loaded(val saved: String?) : ProfileBioField {
        override fun toString() = "Loaded"
    }
}

sealed interface ProfileBioEvent {
    data object Retry : ProfileBioEvent
}

/** The bio wasn't saved, which has its own words. */
class ProfileBioSaveException(cause: Throwable) : Exception(cause)
