/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.shared.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.userprofile.api.UserProfileEvent
import io.element.android.features.userprofile.shared.R
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.features.userprofile.shared.blockuser.BlockUserSection
import io.element.android.libraries.architecture.AsyncData
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** W10 § 7.4: the person's own agents have no Block; one blocked before keeps Unblock. */
@OptIn(ExperimentalTestApi::class)
class BlockUserSectionOfferTest : RobolectricTest() {
    @Test
    fun `no Block where it isn't offered`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { BlockUserSection(aUserProfileState().copy(offersBlock = false)) }
        val block = activity!!.getString(R.string.screen_dm_details_block_user)
        onNodeWithText(block).assertDoesNotExist()
    }

    @Test
    fun `Unblock stays for one blocked before`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { BlockUserSection(aUserProfileState(isBlocked = AsyncData.Success(true)).copy(offersBlock = false)) }
        onNodeWithText(activity!!.getString(R.string.screen_dm_details_unblock_user)).assertIsDisplayed()
    }

    @Test
    fun `while whose the agent is is read, the row is there and does nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<UserProfileEvent>(expectEvents = false)
        setContent { BlockUserSection(aUserProfileState(eventSink = events).copy(offersBlock = null)) }
        onNodeWithText(activity!!.getString(R.string.screen_dm_details_block_user)).assertIsDisplayed()
        clickOn(R.string.screen_dm_details_block_user)
    }
}
