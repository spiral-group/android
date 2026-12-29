/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileState
import io.element.android.features.preferences.impl.user.editprofile.aEditUserProfileState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.spiralrules.profile.FeedBio

internal class SpiralEditUserProfileStatePreviewParam : PreviewParameterProvider<EditUserProfileState> {
    override val values = sequenceOf(
        aEditUserProfileState(bio = aProfileBioState(ProfileBioField.Loading), saveButtonEnabled = false),
        aEditUserProfileState(bio = aProfileBioState(ProfileBioField.Loaded(null)), saveButtonEnabled = false),
        aEditUserProfileState(bio = aProfileBioState(ProfileBioField.Loaded(null), text = A_BIO)),
        // A stored longer one: neither red nor in the way of the rest
        aEditUserProfileState(bio = aProfileBioState(ProfileBioField.Loaded(A_LONG_BIO)), saveButtonEnabled = false),
        aEditUserProfileState(bio = aProfileBioState(ProfileBioField.Loaded(null), text = A_LONG_BIO), saveButtonEnabled = false),
        aEditUserProfileState(bio = aProfileBioState(ProfileBioField.LoadFailed), saveButtonEnabled = false),
        aEditUserProfileState(
            bio = aProfileBioState(ProfileBioField.Loaded(null), text = A_BIO),
            saveAction = AsyncAction.Failure(ProfileBioSaveException(Exception("No network"))),
        ),
    )
}

private const val A_BIO = "Gardener, hiker, bad at chess."
private val A_LONG_BIO = "Gardener, hiker. ".repeat(10).trim()

internal fun aProfileBioState(
    field: ProfileBioField = ProfileBioField.Unavailable,
    text: String = (field as? ProfileBioField.Loaded)?.saved.orEmpty(),
    didChange: Boolean = field is ProfileBioField.Loaded && text != field.saved.orEmpty(),
    save: suspend () -> Result<Unit> = { Result.success(Unit) },
    eventSink: (ProfileBioEvent) -> Unit = {},
) = ProfileBioState(
    field = field,
    text = TextFieldState(text),
    didChange = didChange,
    length = FeedBio.count(text),
    save = save,
    eventSink = eventSink,
)
