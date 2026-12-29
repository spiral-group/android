/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiralrules.profile.FeedBio
import timber.log.Timber

/** One's own bio in the profile editor (`UserDetailsEditScreenViewModel`'s part of it); the editor's Save and Exit ask its state. */
@Inject
class ProfileBioPresenter(
    private val matrixClient: MatrixClient,
) : Presenter<ProfileBioState> {
    @Composable
    override fun present(): ProfileBioState {
        // Saved with the text: a recreated page has what was typed and what it is a change of, and reads nothing over it
        var field by rememberSaveable { mutableStateOf<ProfileBioField>(ProfileBioField.Loading) }
        val text = rememberTextFieldState()
        if (field == ProfileBioField.Loading) {
            LaunchedEffect(Unit) { field = load(text) }
        }

        val typed = text.text.toString()
        val normalised = remember(typed) { FeedBio.normalised(typed) }
        val length = remember(typed) { FeedBio.count(typed) }
        val saved = (field as? ProfileBioField.Loaded)?.saved.orEmpty()

        fun handleEvent(event: ProfileBioEvent) {
            when (event) {
                ProfileBioEvent.Retry -> if (field == ProfileBioField.LoadFailed) field = ProfileBioField.Loading
            }
        }

        return ProfileBioState(
            field = field,
            text = text,
            // Untouched is no change, even when the saved bio isn't normalised; nor is what normalises back to it
            didChange = field is ProfileBioField.Loaded && typed != saved && normalised != saved,
            length = length,
            save = { save(text).onSuccess { field = it }.map {} },
            eventSink = ::handleEvent,
        )
    }

    /** A failed check reads as not allowed, as on iOS: no field this time, and the next opening of the page checks again. */
    private suspend fun load(text: TextFieldState): ProfileBioField {
        val fields = matrixClient.spiral.profileFields
        val canSet = fields.canSet(FeedBio.FIELD_NAME)
            .onFailure { Timber.e(it, "Failed to check whether the bio can be set, not offering it") }
            .getOrDefault(false)
        if (!canSet) return ProfileBioField.Unavailable
        return fields.get(FeedBio.FIELD_NAME).fold(
            onSuccess = { bio ->
                text.setTextAndPlaceCursorAtEnd(bio.orEmpty())
                ProfileBioField.Loaded(bio)
            },
            onFailure = {
                Timber.e(it, "Failed to read the bio")
                ProfileBioField.LoadFailed
            },
        )
    }

    private suspend fun save(text: TextFieldState): Result<ProfileBioField> {
        val fields = matrixClient.spiral.profileFields
        val bio = FeedBio.normalised(text.text.toString())
        val result = if (bio.isEmpty()) fields.delete(FeedBio.FIELD_NAME) else fields.set(FeedBio.FIELD_NAME, bio)
        return result
            .map {
                text.setTextAndPlaceCursorAtEnd(bio)
                ProfileBioField.Loaded(bio.ifEmpty { null })
            }
            .mapFailure {
                Timber.e(it, "Failed to save the bio")
                ProfileBioSaveException(it)
            }
    }
}
