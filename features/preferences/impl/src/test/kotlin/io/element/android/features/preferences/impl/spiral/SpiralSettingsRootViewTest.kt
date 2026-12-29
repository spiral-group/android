/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.preferences.impl.spiral

import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.account.aPreferencesAccountState
import io.element.android.features.preferences.impl.root.PreferencesRootEvent
import io.element.android.features.preferences.impl.root.PreferencesRootState
import io.element.android.features.preferences.impl.root.aPreferencesRootState
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test

class SpiralSettingsRootViewTest : RobolectricTest() {
    @Test
    fun `the title is a heading, and there is no back arrow`() = runAndroidComposeUiTest<ComponentActivity> {
        setView(aPreferencesRootState())
        onNode(isHeading()).assertIsDisplayed()
        onNodeWithText(string(CommonStrings.common_settings)).assertIsDisplayed()
        onNodeWithContentDescription(string(CommonStrings.action_back)).assertDoesNotExist()
    }

    @Test
    fun `every row opens its page`() = runAndroidComposeUiTest<ComponentActivity> {
        val opened = mutableListOf<SettingsTarget>()
        setView(
            state = aPreferencesRootState(
                preferencesAccountState = aPreferencesAccountState(showSecureBackup = true, canDeactivateAccount = true),
                showDeveloperSettings = true,
            ),
            onOpen = { opened += it },
        )
        listOf(
            CommonStrings.common_security to SettingsTarget.Security,
            SpiralStrings.screen_settings_privacy_title to SettingsTarget.Privacy,
            R.string.screen_notification_settings_title to SettingsTarget.Notifications,
            SpiralStrings.screen_your_data_title to SettingsTarget.YourData,
            SpiralStrings.screen_settings_appearance_media_title to SettingsTarget.AppearanceAndMedia,
            CommonStrings.common_about to SettingsTarget.About,
            CommonStrings.common_developer_options to SettingsTarget.DeveloperSettings,
            SpiralStrings.screen_signout_preference_item_spiral to SettingsTarget.SignOut,
            CommonStrings.action_delete_account to SettingsTarget.DeleteAccount,
        ).forEach { (text, target) ->
            onNodeWithText(string(text)).performScrollTo().performClick()
            assertThat(opened).containsExactly(target)
            opened.clear()
        }
        onNodeWithText("Alice").performScrollTo().performClick()
        assertThat(opened).containsExactly(SettingsTarget.EditProfile)
    }

    @Test
    fun `the handle is short, the whole ID is on the profile's page`() = runAndroidComposeUiTest<ComponentActivity> {
        setView(aPreferencesRootState(myUser = aMatrixUser(id = "@olena:spiral.md", displayName = "Olena")))
        onNodeWithText("Olena").assertExists()
        onNodeWithText("@olena").assertExists()
        onNodeWithText("@olena:spiral.md").assertDoesNotExist()
    }

    // The operator, 2026-11-28: «Як на iOS» — SettingsScreen.userSection shows `displayName ?? ""` with the ID below
    @Test
    fun `a person without a name has an empty name line, the whole ID below, and the row keeps its height`() = runAndroidComposeUiTest<ComponentActivity> {
        var name by mutableStateOf<String?>(null)
        setView { aPreferencesRootState(myUser = aMatrixUser(id = "@olena:spiral.md", displayName = name)) }
        onNodeWithText("@olena:spiral.md").assertExists()
        val row = onNodeWithTag(TestTags.settingsUserProfile.value)
        // TalkBack hears the ID once: no empty node
        assertThat(row.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.map { it.text }).containsExactly("@olena:spiral.md")
        assertThat(onAllNodesWithText("", useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
        val withoutName = row.fetchSemanticsNode().size.height
        // The name comes: nothing below moves
        name = "Olena"
        waitForIdle()
        onNodeWithText("Olena").assertExists()
        assertThat(row.fetchSemanticsNode().size.height).isEqualTo(withoutName)
    }

    @Test
    fun `the rows that have no page are not there`() = runAndroidComposeUiTest<ComponentActivity> {
        setView(
            hasPlatform = false,
            state = aPreferencesRootState(
                preferencesAccountState = aPreferencesAccountState(
                    accountManagementUrl = "aUrl",
                    canReportBug = true,
                    showLinkNewDevice = true,
                    showSecureBackup = false,
                    canDeactivateAccount = false,
                ),
                isMultiAccountEnabled = true,
                showAnalyticsSettings = true,
                showLabsItem = true,
                showLocationSettings = true,
            )
        )
        listOf(
            CommonStrings.action_manage_account_and_devices,
            CommonStrings.common_link_new_device,
            CommonStrings.common_add_another_account,
            CommonStrings.common_analytics,
            CommonStrings.common_location_sharing,
            CommonStrings.common_developer_options,
            CommonStrings.action_delete_account,
            SpiralStrings.screen_your_data_title,
            // Inside Security (A16-5)
            SpiralStrings.common_encryption_spiral,
            CommonStrings.common_screen_lock,
            R.string.screen_labs_title,
        ).forEach { onNodeWithText(string(it)).assertDoesNotExist() }
    }

    // 1.0.5, operator 2026-12-18 («Лист із файлом»): always there, as on iOS; the logs go by email, Element's rageshake server is never asked
    @Test
    fun `Report a problem is there without a rageshake server, and a tap asks for the report`() = runAndroidComposeUiTest<ComponentActivity> {
        var asked = 0
        setView(
            state = aPreferencesRootState(preferencesAccountState = aPreferencesAccountState(canReportBug = false)),
            onReportProblem = { asked++ },
        )
        onNodeWithTag(TestTags.spiralSettingsReportProblem.value).performScrollTo().assertIsDisplayed()
        onNodeWithText(string(CommonStrings.common_report_a_problem)).performClick()
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `taps on the version are told until the developer options are there`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<PreferencesRootEvent>()
        setView(aPreferencesRootState(version = "Version 1.1", eventSink = events))
        onNodeWithText("Version 1.1").performScrollTo().performClick()
        events.assertSingle(PreferencesRootEvent.OnVersionInfoClick)
    }

    @Test
    fun `a second tap on the tab scrolls to the top`() = runAndroidComposeUiTest<ComponentActivity> {
        val reselections = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        setView(aPreferencesRootState(version = "Version 1.1"), reselections = reselections)
        onNodeWithText("Version 1.1").performScrollTo().assertIsDisplayed()
        reselections.tryEmit(Unit)
        waitForIdle()
        onNodeWithText("Alice").assertIsDisplayed()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.string(@StringRes id: Int) = activity!!.getString(id)

    @Test
    fun `the version says which device this is, and taps on the ID count too`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<PreferencesRootEvent>()
        setView(aPreferencesRootState(version = "Version 1.1", eventSink = events), deviceId = "ABCDEFGHIJ")
        onNodeWithText("ABCDEFGHIJ").performScrollTo().assertIsDisplayed().performClick()
        events.assertSingle(PreferencesRootEvent.OnVersionInfoClick)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setView(state: @Composable () -> PreferencesRootState) {
        setSafeContent {
            SpiralSettingsRootView(
                state = state(),
                scope = object : HomeTabScope {
                    override val bottomBarPadding: PaddingValues = PaddingValues()
                    override val reselections: Flow<Unit> = emptyFlow()
                    override fun open(route: HomeRoute) = lambdaError()
                },
                onOpen = { lambdaError() },
                onReportProblem = { lambdaError() },
                deviceId = null,
            )
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setView(
        state: PreferencesRootState,
        reselections: Flow<Unit> = emptyFlow(),
        onOpen: (SettingsTarget) -> Unit = { lambdaError() },
        deviceId: String? = null,
        hasPlatform: Boolean = true,
        onReportProblem: () -> Unit = { lambdaError() },
    ) {
        setSafeContent {
            SpiralSettingsRootView(
                state = state,
                scope = object : HomeTabScope {
                    override val bottomBarPadding: PaddingValues = PaddingValues()
                    override val reselections: Flow<Unit> = reselections
                    override fun open(route: HomeRoute) = lambdaError()
                },
                onOpen = onOpen,
                deviceId = deviceId,
                hasPlatform = hasPlatform,
                onReportProblem = onReportProblem,
            )
        }
    }
}
