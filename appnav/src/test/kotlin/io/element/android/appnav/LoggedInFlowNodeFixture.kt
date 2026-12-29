/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import io.element.android.appnav.loggedin.LoggedInNode
import io.element.android.appnav.loggedin.LoggedInPresenter
import io.element.android.appnav.loggedin.MediaPreviewConfigMigration
import io.element.android.appnav.loggedin.SendQueues
import io.element.android.appnav.room.RoomFlowNode
import io.element.android.appnav.spiral.DefaultHomeRoutes
import io.element.android.features.agents.test.FakeAgentsEntryPoint
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.features.createroom.test.FakeCreateRoomEntryPoint
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.features.enterprise.test.FakeSessionEnterpriseService
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.test.FakeFeedEntryPoint
import io.element.android.features.ftue.api.FtueEntryPoint
import io.element.android.features.ftue.api.invitewelcome.InviteWelcomeEntryPoint
import io.element.android.features.ftue.api.invitewelcome.Inviter
import io.element.android.features.ftue.api.state.FtueState
import io.element.android.features.ftue.api.state.SpiralFirstRun
import io.element.android.features.ftue.test.FakeFtueService
import io.element.android.features.ftue.test.FakeInviteWelcomeOffers
import io.element.android.features.home.api.HomeEntryPoint
import io.element.android.features.hometabs.api.HomeTabSelector
import io.element.android.features.joinroom.api.JoinRoomEntryPoint
import io.element.android.features.linknewdevice.api.LinkNewDeviceEntryPoint
import io.element.android.features.location.test.FakeActiveLiveLocationShareManager
import io.element.android.features.location.test.FakeLocationService
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.features.preferences.api.PreferencesEntryPoint
import io.element.android.features.roomaliasresolver.api.RoomAliasResolverEntryPoint
import io.element.android.features.roomdirectory.api.RoomDirectoryEntryPoint
import io.element.android.features.securebackup.api.SecureBackupEntryPoint
import io.element.android.features.securebackup.api.SecureBackupRecoveryKeyEntryPoint
import io.element.android.features.spiralcall.api.CallBarHost
import io.element.android.features.spiralinvite.api.SpiralInviteEntryPoint
import io.element.android.features.startchat.api.StartChatEntryPoint
import io.element.android.features.userprofile.api.UserProfileEntryPoint
import io.element.android.features.verifysession.test.FakeIncomingVerificationEntryPoint
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembershipObserver
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.media.FakeMediaPreviewService
import io.element.android.libraries.matrix.test.sync.FakeSyncService
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.libraries.permissions.test.FakeLocalNetworkPermissionAdvisor
import io.element.android.libraries.permissions.test.FakePermissionsPresenterFactory
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.push.test.FakePushService
import io.element.android.libraries.push.test.notifications.FakeNotificationCleaner
import io.element.android.libraries.push.test.notifications.conversations.FakeNotificationConversationService
import io.element.android.libraries.spiralcontacts.test.FakePhoneLinks
import io.element.android.services.analytics.api.watchers.AnalyticsRoomListStateWatcher
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.appnavstate.test.FakeAppNavigationStateService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope

/** A [LoggedInFlowNode] whose screens are empty nodes, and the graph of its session. */
internal class LoggedInFlowNodeFixture(
    private val testScope: TestScope,
    private val selector: HomeTabSelector,
    private val ftueService: FakeFtueService = FakeFtueService().apply { state.value = FtueState.Complete },
    private val firstRun: SpiralFirstRun = object : SpiralFirstRun {
        override val lateConsent = MutableStateFlow(false)
        override val isSettled = MutableStateFlow(true)
    },
    feedCanOpen: (FeedTarget) -> Boolean = { true },
    sessionId: SessionId = A_SESSION_ID,
) {
    val client = FakeMatrixClient(
        sessionId = sessionId,
        getMaxUploadSizeResult = { Result.success(0L) },
        userIdServerNameLambda = { "domain" },
    )
    var homeCallback: HomeEntryPoint.Callback? = null
    var secureBackupCallback: SecureBackupEntryPoint.Callback? = null
    var spiralInviteCallback: SpiralInviteEntryPoint.Callback? = null
    val agentsEntryPoint = FakeAgentsEntryPoint()
    val homeRoutes = DefaultHomeRoutes()
    val phoneLinks = FakePhoneLinks()
    val inviteWelcomeOffers = FakeInviteWelcomeOffers()
    val inviteWelcomeEntryPoint = object : InviteWelcomeEntryPoint {
        var callback: InviteWelcomeEntryPoint.Callback? = null
        override fun createNode(parentNode: Node, buildContext: BuildContext, inviter: Inviter, callback: InviteWelcomeEntryPoint.Callback): Node {
            this.callback = callback
            return node(buildContext) {}
        }
    }

    /** Every profile page made, in order: a node made twice is a page popped and pushed again. */
    val profileNodes = mutableListOf<UserId>()

    /** As the build: every page, unless a test leaves one out. */
    val feedEntryPoint = FakeFeedEntryPoint(feedCanOpen)
    private val analyticsService = FakeAnalyticsService()

    val graph = NodeFactoriesBindings {
        mapOf(
            LoggedInFlowNode::class to AssistedNodeFactory { buildContext, plugins -> createNode(buildContext, plugins) },
            LoggedInNode::class to AssistedNodeFactory { buildContext, plugins -> createLoggedInNode(buildContext, plugins) },
            RoomFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                RoomFlowNode(
                    buildContext = buildContext,
                    plugins = plugins,
                    client = client,
                    joinRoomEntryPoint = object : JoinRoomEntryPoint {
                        override fun createNode(
                            parentNode: Node,
                            buildContext: BuildContext,
                            inputs: JoinRoomEntryPoint.Inputs,
                        ): Node = node(buildContext) {}
                    },
                    roomAliasResolverEntryPoint = object : RoomAliasResolverEntryPoint {
                        override fun createNode(
                            parentNode: Node,
                            buildContext: BuildContext,
                            params: RoomAliasResolverEntryPoint.Params,
                            callback: RoomAliasResolverEntryPoint.Callback,
                        ): Node = lambdaError()
                    },
                    membershipObserver = RoomMembershipObserver(),
                    analyticsService = analyticsService,
                )
            },
        )
    }

    /** Alone, with the graph over it. */
    fun createNode(): LoggedInFlowNode = createNode(
        buildContext = BuildContext(
            ancestryInfo = AncestryInfo.Child(anchor = FakeParentNode(graph)),
            savedStateMap = null,
            customisations = NodeCustomisationDirectoryImpl(),
        ),
        plugins = listOf(FakeCallback),
    )

    private fun createNode(buildContext: BuildContext, plugins: List<Plugin>): LoggedInFlowNode {
        return LoggedInFlowNode(
            phoneLinks = phoneLinks,
            buildContext = buildContext,
            plugins = plugins,
            homeEntryPoint = object : HomeEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext, callback: HomeEntryPoint.Callback): Node {
                    homeCallback = callback
                    return node(buildContext) {}
                }
            },
            preferencesEntryPoint = object : PreferencesEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    params: PreferencesEntryPoint.Params,
                    callback: PreferencesEntryPoint.Callback,
                ): Node = node(buildContext) {}

                override fun createAppDeveloperSettingsNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    callback: PreferencesEntryPoint.DeveloperSettingsCallback,
                ): Node = lambdaError()
            },
            startChatEntryPoint = object : StartChatEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext, callback: StartChatEntryPoint.Callback): Node = node(buildContext) {}
            },
            appNavigationStateService = FakeAppNavigationStateService(),
            secureBackupEntryPoint = object : SecureBackupEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    params: SecureBackupEntryPoint.Params,
                    callback: SecureBackupEntryPoint.Callback,
                ): Node = node(buildContext) {}.also { secureBackupCallback = callback }
            },
            userProfileEntryPoint = object : UserProfileEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    params: UserProfileEntryPoint.Params,
                    callback: UserProfileEntryPoint.Callback,
                ): Node = node(buildContext) {}.also { profileNodes += params.userId }
            },
            ftueEntryPoint = object : FtueEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext): Node = lambdaError()
            },
            linkNewDeviceEntryPoint = object : LinkNewDeviceEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext, callback: LinkNewDeviceEntryPoint.Callback): Node = lambdaError()
            },
            sessionCoroutineScope = testScope.backgroundScope,
            ftueService = ftueService,
            roomDirectoryEntryPoint = object : RoomDirectoryEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext, callback: RoomDirectoryEntryPoint.Callback): Node = lambdaError()
            },
            matrixClient = client,
            sendingQueue = SendQueues(client, FakeSyncService()),
            incomingVerificationEntryPoint = FakeIncomingVerificationEntryPoint(),
            mediaPreviewConfigMigration = MediaPreviewConfigMigration(FakeMediaPreviewService(), InMemoryAppPreferencesStore(), testScope.backgroundScope),
            sessionEnterpriseService = FakeSessionEnterpriseService(),
            networkMonitor = FakeNetworkMonitor(),
            notificationConversationService = FakeNotificationConversationService(),
            enterpriseService = FakeEnterpriseService(),
            appPreferencesStore = InMemoryAppPreferencesStore(),
            featureFlagService = FakeFeatureFlagService(),
            buildMeta = aBuildMeta(),
            snackbarDispatcher = SnackbarDispatcher(),
            analyticsService = analyticsService,
            analyticsRoomListStateWatcher = object : AnalyticsRoomListStateWatcher {
                override fun start() = Unit
                override fun stop() = Unit
            },
            createRoomEntryPoint = FakeCreateRoomEntryPoint(),
            activeLiveLocationShareManager = FakeActiveLiveLocationShareManager(setupLambda = {}),
            locationService = FakeLocationService(isServiceAvailable = false),
            loggedInEventProcessorFactory = object : LoggedInEventProcessor.Factory {
                override fun create(snackbarDispatcher: SnackbarDispatcher) = LoggedInEventProcessor(
                    snackbarDispatcher = snackbarDispatcher,
                    roomMembershipObserver = RoomMembershipObserver(),
                    matrixClient = client,
                    notificationCleaner = FakeNotificationCleaner(),
                    dispatchers = testScope.testCoroutineDispatchers(),
                )
            },
            homeTabSelector = selector,
            spiralFirstRun = firstRun,
            aiConsentEntryPoint = object : AiConsentEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext): Node = node(buildContext) {}
                override fun createToolNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    toolName: Int,
                    callback: AiConsentEntryPoint.ToolCallback,
                ): Node = node(buildContext) {}
            },
            agentsEntryPoint = agentsEntryPoint,
            homeRoutes = homeRoutes,
            inviteWelcomeOffers = inviteWelcomeOffers,
            inviteWelcomeEntryPoint = inviteWelcomeEntryPoint,
            spiralInviteEntryPoint = object : SpiralInviteEntryPoint {
                override fun createNode(parentNode: Node, buildContext: BuildContext, callback: SpiralInviteEntryPoint.Callback): Node {
                    spiralInviteCallback = callback
                    return node(buildContext) {}
                }
            },
            feedEntryPoint = feedEntryPoint,
            callBarHost = object : CallBarHost {
                @Composable
                override fun Render(modifier: Modifier, content: @Composable () -> Unit) = content()
            },
            secureBackupRecoveryKeyEntryPoint = object : SecureBackupRecoveryKeyEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    inputs: SecureBackupRecoveryKeyEntryPoint.Inputs,
                    callback: SecureBackupRecoveryKeyEntryPoint.Callback,
                ): Node = node(buildContext) {}
            },
        )
    }

    private fun createLoggedInNode(buildContext: BuildContext, plugins: List<Plugin>) = LoggedInNode(
        buildContext = buildContext,
        plugins = plugins,
        loggedInPresenter = LoggedInPresenter(
            matrixClient = FakeMatrixClient(),
            syncService = FakeSyncService(),
            pushService = FakePushService(),
            sessionVerificationService = FakeSessionVerificationService(),
            analyticsService = FakeAnalyticsService(),
            encryptionService = FakeEncryptionService(),
            networkMonitor = FakeNetworkMonitor(),
            localNetworkPermissionAdvisor = FakeLocalNetworkPermissionAdvisor(),
            permissionsPresenterFactory = FakePermissionsPresenterFactory(),
        ),
    )
}

private object FakeCallback : LoggedInFlowNode.Callback {
    override fun navigateToBugReport() = lambdaError()
    override fun navigateToAddAccount() = lambdaError()
    override fun navigateToSession(sessionId: SessionId) = lambdaError()
}
