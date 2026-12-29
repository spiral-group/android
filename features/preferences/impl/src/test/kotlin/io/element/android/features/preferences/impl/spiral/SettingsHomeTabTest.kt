/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)

package io.element.android.features.preferences.impl.spiral

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import app.cash.molecule.RecompositionMode
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.Theme
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.location.test.FakeLocationService
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.account.aPreferencesAccountState
import io.element.android.features.preferences.impl.root.FakeVersionFormatter
import io.element.android.features.preferences.impl.root.PreferencesRootPresenter
import io.element.android.features.preferences.impl.root.VersionFormatter
import io.element.android.features.preferences.impl.spiral.report.SpiralLogReportState
import io.element.android.features.preferences.impl.userstatus.aUserStatusState
import io.element.android.features.preferences.impl.utils.ShowDeveloperSettingsProvider
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.emoji.api.picker.NoOpEmojiPickerRenderer
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.api.user.UserStatus
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.test.FakeOwnPhoneNumber
import io.element.android.libraries.spiralcontacts.test.aKnownNumber
import io.element.android.libraries.spiralcontacts.test.noNumber
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import java.util.Locale
import kotlin.coroutines.EmptyCoroutineContext

class SettingsHomeTabTest : RobolectricTest() {
    private val testScope = TestScope()
    private var client = FakeMatrixClient()
    private var presentations = 0

    @Test
    fun `the settings have no badge and no button`() {
        val tab = createTab()
        assertThat(tab.tab).isEqualTo(HomeTab.Settings)
        assertThat(tab.fab).isNull()
    }

    @Test
    fun `in the app the presenter recomposes on Android's frames`() {
        // In Molecule's Immediate mode every list of the app kept its stretch after a pull to an end, and took no tap (2026-12-17)
        val tab = createAppTab()
        assertThat(tab.recomposition.first).isSameInstanceAs(AndroidUiDispatcher.Main)
        assertThat(tab.recomposition.second).isEqualTo(RecompositionMode.ContextClock)
    }

    @Test
    fun `the rows are not read again on a second visit, the profile is`() = runAndroidComposeUiTest<ComponentActivity> {
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        var isShown by mutableStateOf(true)
        client.givenGetProfileResult(client.sessionId, Result.success(MatrixUser(client.sessionId, "Olena")))
        setSafeContent {
            if (isShown) tab.Render(FakeHomeTabScope(), Modifier)
        }
        fun settle() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                testScope.advanceTimeBy(100)
                mainClock.advanceTimeBy(100)
                waitForIdle()
            }
        }
        settle()
        onNodeWithText("Olena").assertIsDisplayed()
        onNodeWithText(activity!!.getString(R.string.theme_dark)).performScrollTo().assertIsDisplayed()
        isShown = false
        settle()
        // Changed on another device
        client.givenGetProfileResult(client.sessionId, Result.success(MatrixUser(client.sessionId, "Olena K.")))
        isShown = true
        settle()
        onNodeWithText("Olena K.").assertIsDisplayed()
        assertThat(presentations).isEqualTo(1)
    }

    @Test
    fun `when Home is there the first frame has the theme and the rows`() = runAndroidComposeUiTest<ComponentActivity> {
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        testScope.runCurrent()
        Snapshot.sendApplyNotifications()
        testScope.runCurrent()
        mainClock.autoAdvance = false
        setSafeContent { tab.Render(FakeHomeTabScope(), Modifier) }
        onNodeWithText(activity!!.getString(R.string.theme_dark)).assertExists()
        onNodeWithText(activity!!.getString(R.string.theme_system)).assertDoesNotExist()
        onNodeWithText(activity!!.getString(CommonStrings.action_delete_account)).assertExists()
        assertThat(presentations).isEqualTo(1)
    }

    // A16-4: Appearance & media is one row that says the theme, and opens one page (W10 § 8.1, 8.6)
    @Test
    fun `Appearance and media is one row with the theme, which opens its page`() = runAndroidComposeUiTest<ComponentActivity> {
        val open = lambdaRecorder<HomeRoute, Unit> {}
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(open), Modifier) }
        onNodeWithText(activity!!.getString(SpiralStrings.screen_settings_appearance_media_title)).performScrollTo().performClick()
        open.assertions().isCalledOnce().with(value(HomeRoute.Settings(SettingsTarget.AppearanceAndMedia)))
        onNodeWithText(activity!!.getString(CommonStrings.common_media_upload_quality)).assertDoesNotExist()
    }

    // A16-4 (A17's leftover): the person's own link in the bar; an ID no link can carry has no Share
    @Test
    fun `Share my profile is in the bar for a link this server can carry`() = runAndroidComposeUiTest<ComponentActivity> {
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(), Modifier) }
        onNodeWithContentDescription(activity!!.getString(SpiralStrings.a11y_settings_share_profile)).assertExists()
    }

    @Test
    fun `no Share my profile for an account of another server`() = runAndroidComposeUiTest<ComponentActivity> {
        val tab = createTab(links = SpiralLinks("other.example"))
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(), Modifier) }
        onNodeWithContentDescription(activity!!.getString(SpiralStrings.a11y_settings_share_profile)).assertDoesNotExist()
    }

    @Test
    fun `the presenter ends with its Home, and the next Home has its own`() {
        val tab = createTab()
        val firstHome = CoroutineScope(StandardTestDispatcher(testScope.testScheduler) + Job())
        tab.onHomeBuilt(firstHome)
        assertThat(presentations).isEqualTo(1)
        val presenterJobs = firstHome.coroutineContext[Job]!!.children.toList()
        assertThat(presenterJobs).isNotEmpty()
        firstHome.cancel()
        testScope.runCurrent()
        assertThat(presenterJobs.none { it.isActive }).isTrue()
        tab.onHomeBuilt(testScope.backgroundScope)
        assertThat(presentations).isEqualTo(2)
    }

    @Test
    fun `the version is in the language of now`() = runAndroidComposeUiTest<ComponentActivity> {
        var version = "Version 1"
        val tab = createTab(versionFormatter = object : VersionFormatter {
            override fun get() = version
        })
        tab.onHomeBuilt(testScope.backgroundScope)
        var configuration by mutableStateOf(Configuration())
        setSafeContent {
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                tab.Render(FakeHomeTabScope(), Modifier)
            }
        }
        onNodeWithText("Version 1").assertExists()
        version = "Версія 1"
        configuration = Configuration().apply { setLocale(Locale.forLanguageTag("uk")) }
        waitForIdle()
        onNodeWithText("Версія 1").assertExists()
        onNodeWithText("Version 1").assertDoesNotExist()
    }

    @Test
    fun `a row asks the shell for its page`() = runAndroidComposeUiTest<ComponentActivity> {
        val open = lambdaRecorder<HomeRoute, Unit> {}
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(open), Modifier) }
        onNodeWithText(activity!!.getString(CommonStrings.common_about)).performScrollTo().performClick()
        open.assertions().isCalledOnce().with(value(HomeRoute.Settings(SettingsTarget.About)))
    }

    // AGENT-PLATFORM: A16-5
    @Test
    fun `Security, Your data and Delete account open their pages`() = runAndroidComposeUiTest<ComponentActivity> {
        val open = lambdaRecorder<HomeRoute, Unit> {}
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(open), Modifier) }
        onNodeWithTag(TestTags.spiralSettingsSecurity.value).performClick()
        onNodeWithTag(TestTags.spiralSettingsYourData.value).performScrollTo().performClick()
        onNodeWithTag(TestTags.spiralSettingsDeleteAccount.value).performScrollTo().performClick()
        open.assertions().isCalledExactly(3).withSequence(
            listOf(value(HomeRoute.Settings(SettingsTarget.Security))),
            listOf(value(HomeRoute.Settings(SettingsTarget.YourData))),
            listOf(value(HomeRoute.Settings(SettingsTarget.DeleteAccount))),
        )
    }

    @Test
    fun `without the platform there is no Your data and no Delete account`() = runAndroidComposeUiTest<ComponentActivity> {
        val tab = createTab(hasPlatform = false)
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(), Modifier) }
        onNodeWithTag(TestTags.spiralSettingsSecurity.value).assertExists()
        onNodeWithTag(TestTags.spiralSettingsYourData.value).assertDoesNotExist()
        onNodeWithTag(TestTags.spiralSettingsDeleteAccount.value).assertDoesNotExist()
    }

    // User status on in 1.0.4 (DECISIONS 2026-11-30): the row under the profile when the server has it, nothing when it hasn't; while
    // it is asked, an unseen row holds the place
    @Test
    fun `the status row is under the profile when the server has user status`() = runAndroidComposeUiTest<ComponentActivity> {
        client.isUserStatusSupportedResult = Result.success(true)
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(), Modifier) }
        onNodeWithTag(TestTags.spiralSettingsUserStatusPlaceholder.value).assertExists()
        settleStatus()
        onNodeWithTag(TestTags.spiralSettingsUserStatusPlaceholder.value).assertDoesNotExist()
        val profile = onNodeWithTag(TestTags.settingsUserProfile.value).getUnclippedBoundsInRoot()
        val row = onNodeWithTag(TestTags.spiralSettingsUserStatus.value).getUnclippedBoundsInRoot()
        assertThat(row.top).isAtLeast(profile.bottom)
        assertThat(row.bottom).isAtMost(onNodeWithTag(TestTags.spiralSettingsInvite.value).getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `no status row when the server has no user status`() = runAndroidComposeUiTest<ComponentActivity> {
        client.isUserStatusSupportedResult = Result.success(false)
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(), Modifier) }
        onNodeWithTag(TestTags.spiralSettingsUserStatusPlaceholder.value).assertExists()
        settleStatus()
        onNodeWithTag(TestTags.spiralSettingsUserStatusPlaceholder.value).assertDoesNotExist()
        onNodeWithTag(TestTags.spiralSettingsUserStatus.value).assertDoesNotExist()
        onNodeWithText(activity!!.getString(R.string.screen_settings_user_status_placeholder)).assertDoesNotExist()
    }

    @Test
    fun `the person's own status emoji stands after their name`() = runAndroidComposeUiTest<ComponentActivity> {
        client = FakeMatrixClient(userDisplayedStatus = DisplayedStatus.UserSet(UserStatus(emoji = "💡", text = "Focus time")))
        val tab = createTab()
        tab.onHomeBuilt(testScope.backgroundScope)
        setSafeContent { tab.Render(FakeHomeTabScope(), Modifier) }
        settleStatus()
        // The profile row is one element to a screen reader: the emoji is among its texts
        onNode(hasTestTag(TestTags.settingsUserProfile.value).and(hasText("💡"))).assertIsDisplayed()
    }

    private val ownNumber = FakeOwnPhoneNumber()

    private fun androidx.compose.ui.test.AndroidComposeUiTest<*>.settleStatus() {
        repeat(4) {
            Snapshot.sendApplyNotifications()
            testScope.advanceTimeBy(100)
            mainClock.advanceTimeBy(100)
            waitForIdle()
        }
    }

    @Test
    fun `the number's row is there on a server with phone numbers, with a number or without, and read at each visit`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val opened = mutableListOf<HomeRoute>()
            val tab = createTab()
            tab.onHomeBuilt(testScope.backgroundScope)
            var isShown by mutableStateOf(true)
            setSafeContent { if (isShown) tab.Render(FakeHomeTabScope { opened += it }, Modifier) }
            waitForIdle()
            val row = hasTestTag(TestTags.spiralSettingsPhoneNumber.value)
            onNode(row).assertDoesNotExist()
            assertThat(ownNumber.refreshes).isEqualTo(1)
            ownNumber.state.value = aKnownNumber()
            waitForIdle()
            onNode(row).performScrollTo().performClick()
            assertThat(opened).containsExactly(HomeRoute.Settings(SettingsTarget.PhoneNumber))
            isShown = false
            waitForIdle()
            // Another account took it meanwhile: it can be added again
            ownNumber.refreshResult = {
                state.value = noNumber()
                true
            }
            isShown = true
            waitForIdle()
            onNode(row).performScrollTo().assertIsDisplayed()
            assertThat(ownNumber.refreshes).isEqualTo(2)
            ownNumber.state.value = OwnPhoneNumberState.Unavailable
            waitForIdle()
            onNode(row).assertDoesNotExist()
        }

    /** The presenter recomposes on the test's dispatcher, which the tests drive. */
    private fun createTab(
        versionFormatter: VersionFormatter = FakeVersionFormatter(),
        hasPlatform: Boolean = true,
        links: SpiralLinks = SpiralLinks("server.org"),
    ) = createAppTab(versionFormatter, hasPlatform, links).apply { recomposition = EmptyCoroutineContext to RecompositionMode.Immediate }

    private fun createAppTab(
        versionFormatter: VersionFormatter = FakeVersionFormatter(),
        hasPlatform: Boolean = true,
        links: SpiralLinks = SpiralLinks("server.org"),
    ) = SettingsHomeTab(
        presenter = PreferencesRootPresenter(
            matrixClient = client,
            analyticsService = FakeAnalyticsService(),
            versionFormatter = FakeVersionFormatter(),
            snackbarDispatcher = SnackbarDispatcher(),
            showDeveloperSettingsProvider = ShowDeveloperSettingsProvider(aBuildMeta(BuildType.DEBUG)),
            featureFlagService = FakeFeatureFlagService(),
            locationService = FakeLocationService(isServiceAvailable = false),
            sessionStore = InMemorySessionStore(),
            matrixClientProvider = FakeMatrixClientProvider(),
            appPreferencesStore = InMemoryAppPreferencesStore(theme = Theme.Dark.name),
            userStatusPresenter = { aUserStatusState() },
            preferencesAccountPresenter = Presenter {
                remember { presentations++ }
                aPreferencesAccountState(canDeactivateAccount = true)
            },
            networkMonitor = FakeNetworkMonitor(),
            sessionCoroutineScope = testScope.backgroundScope,
        ),
        matrixClient = client,
        versionFormatter = versionFormatter,
        spiralLinks = links,
        platformAvailability = { hasPlatform },
        emojiPickerRenderer = NoOpEmojiPickerRenderer,
        logReportPresenter = { SpiralLogReportState(archive = AsyncAction.Uninitialized, appLine = "Spiral 1.0.5 (105)", eventSink = {}) },
        ownPhoneNumber = ownNumber,
    )
}

private class FakeHomeTabScope(private val openLambda: (HomeRoute) -> Unit = {}) : HomeTabScope {
    override val bottomBarPadding: PaddingValues = PaddingValues()
    override val reselections: Flow<Unit> = emptyFlow()
    override fun open(route: HomeRoute) = openLambda(route)
}
