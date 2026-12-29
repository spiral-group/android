/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.navigation.upnavigation.UpNavigationHandler
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.bumble.appyx.testing.unit.common.util.TestIntegrationPoint
import com.bumble.appyx.testing.unit.common.util.TestUpNavigationHandler
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.licenses.test.FakeOpenSourceLicensesEntryPoint
import io.element.android.features.lockscreen.test.FakeLockScreenEntryPoint
import io.element.android.features.logout.api.LogoutEntryPoint
import io.element.android.features.messages.api.timeline.TimelineSampleRenderer
import io.element.android.features.preferences.api.PreferencesEntryPoint
import io.element.android.features.preferences.api.PreferencesEntryPoint.InitialTarget
import io.element.android.features.preferences.impl.PreferencesFlowNode
import io.element.android.features.preferences.impl.PreferencesFlowNode.NavTarget
import io.element.android.features.preferences.impl.media.MediaSettingsNode
import io.element.android.features.preferences.impl.media.MediaSettingsPresenter
import io.element.android.features.preferences.impl.messagetextsize.MessageTextSizeNode
import io.element.android.features.preferences.impl.messagetextsize.MessageTextSizePresenter
import io.element.android.features.preferences.impl.spiral.appearance.SpiralThemePresenter
import io.element.android.features.preferences.impl.spiral.bio.aProfileBioState
import io.element.android.features.preferences.impl.toNavTarget
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileNavigator
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfileNode
import io.element.android.features.preferences.impl.user.editprofile.EditUserProfilePresenter
import io.element.android.features.spiralaccount.api.SpiralAccountEntryPoint
import io.element.android.libraries.androidutils.file.OutgoingFiles
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.mediapickers.test.FakePickerProvider
import io.element.android.libraries.mediaupload.test.FakeMediaOptimizationConfigProvider
import io.element.android.libraries.mediaupload.test.FakeMediaPreProcessor
import io.element.android.libraries.mediaviewer.test.FakeFileViewerEntryPoint
import io.element.android.libraries.permissions.test.FakePermissionsPresenter
import io.element.android.libraries.permissions.test.FakePermissionsPresenterFactory
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.preferences.test.InMemorySessionPreferencesStore
import io.element.android.libraries.troubleshoot.test.FakeNotificationTroubleShootEntryPoint
import io.element.android.libraries.troubleshoot.test.FakePushHistoryEntryPoint
import io.element.android.tests.testutils.fake.FakeTemporaryUriDeleter
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.FakeParentNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test

/** The pages that the Settings tab opens over Home, each alone in its flow. */
class SettingsTabTargetsTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `every target is its page`() {
        val user = aMatrixUser()
        assertThat(InitialTarget.EditProfile(user).toNavTarget()).isEqualTo(NavTarget.UserProfile(user))
        assertThat(InitialTarget.ModerationAndSafety.toNavTarget()).isEqualTo(NavTarget.ModerationAndSafety)
        assertThat(InitialTarget.MediaSettings.toNavTarget()).isEqualTo(NavTarget.MediaSettings)
        assertThat(InitialTarget.ScreenLock.toNavTarget()).isEqualTo(NavTarget.LockScreenSettings)
        assertThat(InitialTarget.About.toNavTarget()).isEqualTo(NavTarget.About)
        assertThat(InitialTarget.SignOut.toNavTarget()).isEqualTo(NavTarget.SignOut)
        assertThat(InitialTarget.AccountDeactivation.toNavTarget()).isEqualTo(NavTarget.AccountDeactivation)
        assertThat(InitialTarget.Security.toNavTarget()).isEqualTo(NavTarget.Security)
        assertThat(InitialTarget.YourData.toNavTarget()).isEqualTo(NavTarget.YourData)
    }

    @Test
    fun `a profile that was opened alone and is finished leaves the flow`() {
        val upNavigationHandler = TestUpNavigationHandler()
        val user = aMatrixUser()
        val flowNode = createFlowNode(
            initialTarget = InitialTarget.EditProfile(user),
            upNavigationHandler = upNavigationHandler,
        )
        flowNode.parentNodeTestHelper()
        upNavigationHandler.assertNotInvoked()
        val editNode = flowNode.childNode(NavTarget.UserProfile(user)) as EditUserProfileNode
        editNode.close()
        upNavigationHandler.assertInvoked()
    }

    /** Since Element X 26.11 the flow opens a sign-out as an overlay, and its Cancel hides that overlay (A22 § 2.6). */
    @Test
    fun `a sign-out that was opened alone can be left`() {
        val upNavigationHandler = TestUpNavigationHandler()
        val flowNode = createFlowNode(
            initialTarget = InitialTarget.SignOut,
            upNavigationHandler = upNavigationHandler,
        )
        flowNode.parentNodeTestHelper()
        val signOutNode = flowNode.childNode(NavTarget.SignOut)!!
        upNavigationHandler.assertNotInvoked()
        signOutNode.navigateUp()
        upNavigationHandler.assertInvoked()
    }

    @Test
    fun `a sign-out that was opened alone and is cancelled leaves the flow`() {
        val upNavigationHandler = TestUpNavigationHandler()
        val flowNode = createFlowNode(
            initialTarget = InitialTarget.SignOut,
            upNavigationHandler = upNavigationHandler,
        )
        flowNode.parentNodeTestHelper()
        flowNode.childNode(NavTarget.SignOut)!!
        upNavigationHandler.assertNotInvoked()
        checkNotNull(logoutCallback).onDismiss()
        upNavigationHandler.assertInvoked()
    }

    // AGENT-PLATFORM: Appearance & media opens Element's «Message text size» (operator, 2026-12-21)
    @Test
    fun `the message text size row of Appearance & media opens Element's page in the flow`() {
        val flowNode = createFlowNode(initialTarget = InitialTarget.MediaSettings, upNavigationHandler = TestUpNavigationHandler())
        flowNode.parentNodeTestHelper()
        flowNode.childNode(NavTarget.MediaSettings)!!
        checkNotNull(mediaSettingsCallback).navigateToMessageTextSize()
        assertThat(flowNode.backstack.elements.value.map { it.key.navTarget })
            .containsExactly(NavTarget.MediaSettings, NavTarget.MessageTextSize)
            .inOrder()
        assertThat(flowNode.childNode(NavTarget.MessageTextSize)).isNotNull()
    }

    private var mediaSettingsCallback: MediaSettingsNode.Callback? = null
    private val testScope = CoroutineScope(Dispatchers.Unconfined)
    private var logoutCallback: LogoutEntryPoint.Callback? = null
    private val spiralPages = mutableListOf<SpiralAccountEntryPoint.Page>()
    private var spiralCallback: SpiralAccountEntryPoint.Callback? = null

    // AGENT-PLATFORM: A16-5
    @Test
    fun `Security, Your data and Delete account are Spiral's pages, and Back leaves a page opened alone`() {
        for ((target, page) in listOf(
            InitialTarget.Security to SpiralAccountEntryPoint.Page.Security,
            InitialTarget.YourData to SpiralAccountEntryPoint.Page.YourData,
            InitialTarget.AccountDeactivation to SpiralAccountEntryPoint.Page.DeleteAccount,
        )) {
            val upNavigationHandler = TestUpNavigationHandler()
            val flowNode = createFlowNode(initialTarget = target, upNavigationHandler = upNavigationHandler)
            flowNode.parentNodeTestHelper()
            assertThat(spiralPages.last()).isEqualTo(page)
            upNavigationHandler.assertNotInvoked()
            checkNotNull(spiralCallback).onDone()
            upNavigationHandler.assertInvoked()
        }
    }

    private fun createFlowNode(
        initialTarget: InitialTarget,
        upNavigationHandler: UpNavigationHandler,
    ): PreferencesFlowNode {
        val parentNode = FakeParentNode(
            graph = NodeFactoriesBindings {
                mapOf(
                    EditUserProfileNode::class to AssistedNodeFactory { buildContext, plugins ->
                        EditUserProfileNode(
                            buildContext = buildContext,
                            plugins = plugins,
                            presenterFactory = FakeEditUserProfilePresenterFactory,
                        )
                    },
                    // AGENT-PLATFORM: the real pages, over in-memory stores; their views aren't drawn here, only the callback is looked at
                    MediaSettingsNode::class to AssistedNodeFactory { buildContext, plugins ->
                        mediaSettingsCallback = plugins.filterIsInstance<MediaSettingsNode.Callback>().single()
                        MediaSettingsNode(
                            buildContext = buildContext,
                            plugins = plugins,
                            presenter = MediaSettingsPresenter(InMemorySessionPreferencesStore(), testScope, FakeFeatureFlagService()),
                            themePresenter = SpiralThemePresenter(InMemoryAppPreferencesStore(), FakeFeatureFlagService(), testScope),
                        )
                    },
                    MessageTextSizeNode::class to AssistedNodeFactory { buildContext, plugins ->
                        MessageTextSizeNode(
                            buildContext = buildContext,
                            plugins = plugins,
                            presenter = MessageTextSizePresenter(InMemoryAppPreferencesStore(), testScope),
                            timelineSampleRenderer = object : TimelineSampleRenderer {
                                @Composable
                                override fun Render(textSizeSp: Int, modifier: Modifier) = Unit
                            },
                        )
                    },
                )
            }
        )
        parentNode.integrationPoint = TestIntegrationPoint(upNavigationHandler)
        return PreferencesFlowNode(
            buildContext = BuildContext(
                ancestryInfo = AncestryInfo.Child(anchor = parentNode),
                savedStateMap = null,
                customisations = NodeCustomisationDirectoryImpl(),
            ),
            plugins = listOf(
                PreferencesEntryPoint.Params(initialTarget),
                FakeCallback,
            ),
            lockScreenEntryPoint = FakeLockScreenEntryPoint(),
            notificationTroubleShootEntryPoint = FakeNotificationTroubleShootEntryPoint(),
            pushHistoryEntryPoint = FakePushHistoryEntryPoint(),
            fileViewerEntryPoint = FakeFileViewerEntryPoint(),
            logoutEntryPoint = object : LogoutEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext, callback: LogoutEntryPoint.Callback): Node {
                    logoutCallback = callback
                    return node(buildContext) {}
                }
            },
            openSourceLicensesEntryPoint = FakeOpenSourceLicensesEntryPoint(),
            spiralAccountEntryPoint = object : SpiralAccountEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    page: SpiralAccountEntryPoint.Page,
                    callback: SpiralAccountEntryPoint.Callback,
                ): Node {
                    spiralPages += page
                    spiralCallback = callback
                    return node(buildContext) {}
                }
            },
        )
    }
}

private object FakeEditUserProfilePresenterFactory : EditUserProfilePresenter.Factory {
    override fun create(matrixUser: MatrixUser, navigator: EditUserProfileNavigator) = EditUserProfilePresenter(
        matrixUser = matrixUser,
        navigator = navigator,
        matrixClient = FakeMatrixClient(),
        mediaPickerProvider = FakePickerProvider(),
        mediaPreProcessor = FakeMediaPreProcessor(),
        outgoingFiles = OutgoingFiles(java.io.File(System.getProperty("java.io.tmpdir"))), // AGENT-PLATFORM: never written here
        temporaryUriDeleter = FakeTemporaryUriDeleter(),
        mediaOptimizationConfigProvider = FakeMediaOptimizationConfigProvider(),
        permissionsPresenterFactory = FakePermissionsPresenterFactory(FakePermissionsPresenter()),
        bioPresenter = { aProfileBioState() },
    )
}

private object FakeCallback : PreferencesEntryPoint.Callback {
    override fun navigateToAddAccount() = lambdaError()
    override fun navigateToSession(sessionId: SessionId) = lambdaError()
    override fun navigateToLinkNewDevice() = lambdaError()
    override fun navigateToBugReport() = lambdaError()
    override fun navigateToSecureBackup() = lambdaError()
    override fun navigateToRoomNotificationSettings(roomId: RoomId) = lambdaError()
    override fun navigateToEvent(roomId: RoomId, eventId: EventId) = lambdaError()
}
