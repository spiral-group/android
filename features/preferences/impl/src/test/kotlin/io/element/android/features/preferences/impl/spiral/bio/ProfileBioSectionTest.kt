/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileEvent
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileState
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileView
import io.element.android.features.preferences.impl.user.editprofile.aEditUserProfileState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.profile.FeedBio
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import io.element.android.features.preferences.impl.R as PreferencesR

/** The bio's part of the profile editor, on the editor itself. */
@OptIn(ExperimentalTestApi::class)
class ProfileBioSectionTest : RobolectricTest() {
    private fun AndroidComposeUiTest<ComponentActivity>.setView(state: () -> EditUserProfileState) = setContent {
        EditUserProfileView(state = state(), onEditProfileSuccess = EnsureNeverCalled())
    }

    private fun AndroidComposeUiTest<ComponentActivity>.string(id: Int, vararg args: Any) = activity!!.getString(id, *args)

    @Test
    fun `a loaded bio is a field that stops at the limit, with its footer and its count`() = runAndroidComposeUiTest<ComponentActivity> {
        val bio = aProfileBioState(ProfileBioField.Loaded("Gardener"))
        val state = aEditUserProfileState(bio = bio)
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_edit_profile_bio_footer)).assertExists()
        onNodeWithContentDescription(string(SpiralStrings.a11y_edit_profile_bio_count, 8, FeedBio.MAX_LENGTH)).assertExists()
        onNode(hasSetTextAction() and hasText("Gardener")).performTextInput("b".repeat(200))
        waitForIdle()
        assertThat(FeedBio.count(bio.text.text.toString())).isEqualTo(FeedBio.MAX_LENGTH)
        assertThat(bio.text.text.toString()).contains("Gardener")
    }

    @Test
    fun `an empty bio says what it is for`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aEditUserProfileState(bio = aProfileBioState(ProfileBioField.Loaded(null)))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_edit_profile_bio_placeholder), substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `nothing moves when the bio has loaded`() = runAndroidComposeUiTest<ComponentActivity> {
        var bio by mutableStateOf(aProfileBioState(ProfileBioField.Loading))
        setContent { ProfileBioSection(bio) }
        onNodeWithContentDescription(string(CommonStrings.common_loading)).assertExists()
        val loading = onRoot().getBoundsInRoot()
        val footer = onNodeWithText(string(SpiralStrings.screen_edit_profile_bio_footer), useUnmergedTree = true)
        val footerLoading = footer.getBoundsInRoot()
        // As long a count as there is: the footer beside it keeps its width
        bio = aProfileBioState(ProfileBioField.Loaded("a".repeat(FeedBio.MAX_LENGTH)))
        waitForIdle()
        assertThat(footer.getBoundsInRoot()).isEqualTo(footerLoading)
        assertThat(onRoot().getBoundsInRoot()).isEqualTo(loading)
    }

    @Test
    fun `a bio that failed to load says so and is tried again, with no field and no footer`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ProfileBioEvent>()
        val state = aEditUserProfileState(bio = aProfileBioState(ProfileBioField.LoadFailed, eventSink = events))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_edit_profile_bio_load_failed)).assertExists()
        onAllNodesWithText(string(SpiralStrings.screen_edit_profile_bio_footer)).fetchSemanticsNodes().let { assertThat(it).isEmpty() }
        // The name's alone
        assertThat(onAllNodes(hasSetTextAction()).fetchSemanticsNodes()).hasSize(1)
        onNodeWithText(string(CommonStrings.action_try_again)).assertHeightIsAtLeast(48.dp).performClick()
        events.assertSingle(ProfileBioEvent.Retry)
    }

    @Test
    fun `without the field there is no word of a bio`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aEditUserProfileState(bio = aProfileBioState(ProfileBioField.Unavailable))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_edit_profile_bio), useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText(string(SpiralStrings.screen_edit_profile_bio_footer)).assertDoesNotExist()
    }

    @Test
    fun `a failed save says whether it was the bio`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<EditUserProfileEvent>(expectEvents = false)
        var state by mutableStateOf(aEditUserProfileState(saveAction = AsyncAction.Failure(ProfileBioSaveException(AN_EXCEPTION)), eventSink = events))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_edit_profile_bio_save_failed)).assertIsDisplayed()
        state = aEditUserProfileState(saveAction = AsyncAction.Failure(AN_EXCEPTION), eventSink = events)
        onNodeWithText(string(PreferencesR.string.screen_edit_profile_error)).assertIsDisplayed()
        onNodeWithText(string(SpiralStrings.screen_edit_profile_bio_save_failed)).assertDoesNotExist()
    }
}
