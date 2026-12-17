/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.api.AgeClosedEntryPoint.AccountPage
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTag
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AgeClosedViewTest : RobolectricTest() {
    private val opened = mutableListOf<String>()

    @Test
    fun `refused offers Check again, where it comes from and each account's three ways out`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AgeClosedEvent>()
        show(anAgeClosedState(accountNames = listOf("Olena", "Second"), eventSink = events))
        click(TestTags.spiralClosedCheckAgain)
        click(TestTags.spiralClosedSource)
        events.assertList(listOf(AgeClosedEvent.CheckAgain, AgeClosedEvent.ShowSource))
        for (tag in listOf(TestTags.spiralClosedExport, TestTags.spiralClosedSignOut, TestTags.spiralClosedDelete)) {
            onAllNodesWithTag(tag.value).assertCountEquals(2)
            onAllNodesWithTag(tag.value)[1].performScrollTo().performClick()
        }
        assertThat(opened).containsExactly("@account1:spiral.md ExportData", "@account1:spiral.md SignOut", "@account1:spiral.md DeleteAccount").inOrder()
        onNodeWithText(activity!!.getString(SpiralStrings.screen_age_check_account_kept)).assertExists()
    }

    @Test
    fun `without an account there is a way in to export or delete, and no word of an account`() = runAndroidComposeUiTest<ComponentActivity> {
        show(anAgeClosedState(accountNames = emptyList()))
        click(TestTags.spiralClosedSignIn)
        assertThat(opened).containsExactly("sign in")
        onAllNodesWithTag(TestTags.spiralClosedDelete.value).assertCountEquals(0)
        onNodeWithText(activity!!.getString(SpiralStrings.screen_age_check_account_kept)).assertDoesNotExist()
    }

    @Test
    fun `not shared has Share and the guardian's line, and the accounts behind Data and account`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AgeClosedEvent>()
        show(anAgeClosedState(reason = SpiralAgeClosedReason.NotShared, eventSink = events))
        onNodeWithText(activity!!.getString(SpiralStrings.screen_age_check_share_supervised)).assertExists()
        onAllNodesWithTag(TestTags.spiralClosedDelete.value).assertCountEquals(0)
        click(TestTags.spiralClosedCheckAgain)
        click(TestTags.spiralClosedAccounts)
        events.assertList(listOf(AgeClosedEvent.CheckAgain, AgeClosedEvent.ShowAccounts))
    }

    @Test
    fun `verification opens the store's app`() = runAndroidComposeUiTest<ComponentActivity> {
        show(anAgeClosedState(reason = SpiralAgeClosedReason.VerificationNeeded))
        click(TestTags.spiralClosedOpenStore)
        assertThat(opened).containsExactly("store")
    }

    @Test
    fun `Data and account has the accounts, and Back leaves it for the question`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AgeClosedEvent>()
        show(anAgeClosedState(reason = SpiralAgeClosedReason.NotShared, areAccountsShown = true, eventSink = events))
        click(TestTags.spiralClosedExport)
        assertThat(opened).containsExactly("@account0:spiral.md ExportData")
        activity!!.onBackPressedDispatcher.onBackPressed()
        events.assertSingle(AgeClosedEvent.HideAccounts)
    }

    @Test
    fun `where the age comes from names our support, which a tap writes to`() = runAndroidComposeUiTest<ComponentActivity> {
        show(anAgeClosedState(isSourceShown = true))
        onNodeWithText(activity!!.getString(SpiralStrings.screen_age_check_source_message)).performFirstLinkClick()
        assertThat(opened).containsExactly("support")
    }

    @Test
    fun `an age that couldn't be checked says so as the start screen does`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<AgeClosedEvent>()
        show(anAgeClosedState(isAgeUnknown = true, eventSink = events))
        onNodeWithText(activity!!.getString(SpiralStrings.screen_age_check_failed)).assertExists()
        onNodeWithText(activity!!.getString(SpiralStrings.screen_age_check_try_again)).performClick()
        onNodeWithText(activity!!.getString(CommonStrings.action_cancel)).performClick()
        events.assertList(listOf(AgeClosedEvent.CheckAgain, AgeClosedEvent.ClearError))
    }

    @Test
    fun `while the store is asked the button waits`() = runAndroidComposeUiTest<ComponentActivity> {
        show(anAgeClosedState(isChecking = true))
        onNodeWithTag(TestTags.spiralClosedCheckAgain.value).assertIsNotEnabled()
    }

    @Test
    fun `the developer options have a way in only where the state says so`() = runAndroidComposeUiTest<ComponentActivity> {
        show(anAgeClosedState(showDeveloperSettings = false))
        onAllNodesWithTag(TestTags.spiralClosedDeveloperSettings.value).assertCountEquals(0)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.click(tag: TestTag) {
        onNodeWithTag(tag.value).performScrollTo().performClick()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(state: AgeClosedState) = setContent {
        AgeClosedView(
            state = state,
            onAccountPageClick = { sessionId: SessionId, page: AccountPage -> opened += "$sessionId $page" },
            onSignInClick = { opened += "sign in" },
            onOpenStoreClick = { opened += "store" },
            onSupportClick = { opened += "support" },
            onDeveloperSettingsClick = { opened += "developer" },
        )
    }
}
