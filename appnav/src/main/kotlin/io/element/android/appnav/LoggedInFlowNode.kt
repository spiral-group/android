/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.appnav

import android.os.Parcelable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.children.nodeOrNull // AGENT-PLATFORM
import com.bumble.appyx.core.composable.PermanentChild
import com.bumble.appyx.core.lifecycle.subscribe
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.navigation.NavElements
import com.bumble.appyx.core.navigation.NavKey
import com.bumble.appyx.core.navigation.model.permanent.PermanentNavModel
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.BackStack.State.ACTIVE
import com.bumble.appyx.navmodel.backstack.BackStack.State.CREATED
import com.bumble.appyx.navmodel.backstack.BackStack.State.STASHED
import com.bumble.appyx.navmodel.backstack.BackStackElement
import com.bumble.appyx.navmodel.backstack.BackStackElements
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.BackStackOperation
import com.bumble.appyx.navmodel.backstack.operation.Push
import com.bumble.appyx.navmodel.backstack.operation.Remove // AGENT-PLATFORM
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.navmodel.backstack.operation.replace
import com.bumble.appyx.navmodel.backstack.operation.singleTop
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.appnav.loggedin.LoggedInNode
import io.element.android.appnav.loggedin.MediaPreviewConfigMigration
import io.element.android.appnav.loggedin.SendQueues
import io.element.android.appnav.room.RoomFlowNode
import io.element.android.appnav.room.RoomNavigationTarget
import io.element.android.appnav.room.joined.JoinedRoomLoadedFlowNode
import io.element.android.appnav.spiral.landOnPublishedPost // AGENT-PLATFORM
import io.element.android.appnav.spiral.openAgentInvite // AGENT-PLATFORM
import io.element.android.appnav.spiral.openGenerationThread // AGENT-PLATFORM
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.features.agents.api.AgentsEntryPoint // AGENT-PLATFORM
import io.element.android.features.agents.api.AgentsInitialTarget // AGENT-PLATFORM
import io.element.android.features.aiconsent.api.AiConsentEntryPoint // AGENT-PLATFORM
import io.element.android.features.createroom.api.CreateRoomEntryPoint
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.features.feed.api.FeedEntryPoint // AGENT-PLATFORM
import io.element.android.features.feed.api.FeedTarget // AGENT-PLATFORM
import io.element.android.features.ftue.api.FtueEntryPoint
import io.element.android.features.ftue.api.invitewelcome.InviteWelcomeEntryPoint // AGENT-PLATFORM
import io.element.android.features.ftue.api.invitewelcome.InviteWelcomeOffers // AGENT-PLATFORM
import io.element.android.features.ftue.api.invitewelcome.Inviter // AGENT-PLATFORM
import io.element.android.features.ftue.api.state.FtueService
import io.element.android.features.ftue.api.state.FtueState
import io.element.android.features.ftue.api.state.SpiralFirstRun // AGENT-PLATFORM
import io.element.android.features.home.api.HomeEntryPoint
import io.element.android.features.hometabs.api.HomeRoute // AGENT-PLATFORM
import io.element.android.features.hometabs.api.HomeRoutes // AGENT-PLATFORM
import io.element.android.features.hometabs.api.HomeTab // AGENT-PLATFORM
import io.element.android.features.hometabs.api.HomeTabSelector // AGENT-PLATFORM
import io.element.android.features.hometabs.api.SettingsTarget // AGENT-PLATFORM
import io.element.android.features.linknewdevice.api.LinkNewDeviceEntryPoint
import io.element.android.features.location.api.LocalMapTilerConfig
import io.element.android.features.location.api.LocationService
import io.element.android.features.location.api.live.ActiveLiveLocationShareManager
import io.element.android.features.networkmonitor.api.NetworkMonitor
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.features.preferences.api.PreferencesEntryPoint
import io.element.android.features.roomdirectory.api.RoomDescription
import io.element.android.features.roomdirectory.api.RoomDirectoryEntryPoint
import io.element.android.features.securebackup.api.SecureBackupEntryPoint
import io.element.android.features.securebackup.api.SecureBackupRecoveryKeyEntryPoint
import io.element.android.features.spiralcall.api.CallBarHost // AGENT-PLATFORM
import io.element.android.features.spiralinvite.api.SpiralInviteEntryPoint // AGENT-PLATFORM
import io.element.android.features.startchat.api.StartChatEntryPoint
import io.element.android.features.userprofile.api.UserProfileEntryPoint
import io.element.android.features.verifysession.api.IncomingVerificationEntryPoint
import io.element.android.libraries.agents.api.model.AgentId // AGENT-PLATFORM
import io.element.android.libraries.agents.api.model.ApprovalId // AGENT-PLATFORM
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.architecture.waitForChildAttached
import io.element.android.libraries.architecture.waitForNavTargetAttached
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.theme.ElementThemeApp
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.RoomIdOrAlias
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.asEventId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.verification.VerificationRequest
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import io.element.android.libraries.push.api.notifications.conversations.NotificationConversationService
import io.element.android.libraries.spiralcontacts.api.PhoneLinks // AGENT-PLATFORM
import io.element.android.libraries.spiralpush.api.SpiralTarget // AGENT-PLATFORM
import io.element.android.libraries.ui.common.nodes.spiralLogoNode // AGENT-PLATFORM
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.analytics.api.AnalyticsLongRunningTransaction
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.api.watchers.AnalyticsRoomListStateWatcher
import io.element.android.services.appnavstate.api.AppNavigationStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine // AGENT-PLATFORM
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.parcelize.Parcelize
import timber.log.Timber
import java.util.Optional
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import im.vector.app.features.analytics.plan.JoinedRoom as JoinedRoomAnalyticsEvent

// The maximum number of room nodes that should be kept in the backstack at the same time.
// Having 5 rooms in the backstack seems reasonable and shouldn't grow the saved state size too much.
private const val MAX_ROOM_NODE_COUNT = 5

@ContributesNode(SessionScope::class)
@AssistedInject
class LoggedInFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val homeEntryPoint: HomeEntryPoint,
    private val preferencesEntryPoint: PreferencesEntryPoint,
    private val startChatEntryPoint: StartChatEntryPoint,
    private val appNavigationStateService: AppNavigationStateService,
    private val secureBackupEntryPoint: SecureBackupEntryPoint,
    private val secureBackupRecoveryKeyEntryPoint: SecureBackupRecoveryKeyEntryPoint,
    private val userProfileEntryPoint: UserProfileEntryPoint,
    private val ftueEntryPoint: FtueEntryPoint,
    private val linkNewDeviceEntryPoint: LinkNewDeviceEntryPoint,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
    private val ftueService: FtueService,
    private val roomDirectoryEntryPoint: RoomDirectoryEntryPoint,
    private val matrixClient: MatrixClient,
    private val sendingQueue: SendQueues,
    private val incomingVerificationEntryPoint: IncomingVerificationEntryPoint,
    private val mediaPreviewConfigMigration: MediaPreviewConfigMigration,
    private val sessionEnterpriseService: SessionEnterpriseService,
    private val networkMonitor: NetworkMonitor,
    private val notificationConversationService: NotificationConversationService,
    // AGENT-PLATFORM: no sync service here, as no offline banner (operator, 2026-12-12)
    private val enterpriseService: EnterpriseService,
    private val appPreferencesStore: AppPreferencesStore,
    private val featureFlagService: FeatureFlagService,
    private val buildMeta: BuildMeta,
    snackbarDispatcher: SnackbarDispatcher,
    private val analyticsService: AnalyticsService,
    private val analyticsRoomListStateWatcher: AnalyticsRoomListStateWatcher,
    private val createRoomEntryPoint: CreateRoomEntryPoint,
    private val activeLiveLocationShareManager: ActiveLiveLocationShareManager,
    private val locationService: LocationService,
    loggedInEventProcessorFactory: LoggedInEventProcessor.Factory,
    private val homeTabSelector: HomeTabSelector, // AGENT-PLATFORM
    private val spiralFirstRun: SpiralFirstRun, // AGENT-PLATFORM
    private val aiConsentEntryPoint: AiConsentEntryPoint, // AGENT-PLATFORM
    private val agentsEntryPoint: AgentsEntryPoint, // AGENT-PLATFORM
    private val homeRoutes: HomeRoutes, // AGENT-PLATFORM
    private val inviteWelcomeOffers: InviteWelcomeOffers, // AGENT-PLATFORM
    private val inviteWelcomeEntryPoint: InviteWelcomeEntryPoint, // AGENT-PLATFORM
    private val spiralInviteEntryPoint: SpiralInviteEntryPoint, // AGENT-PLATFORM
    private val feedEntryPoint: FeedEntryPoint, // AGENT-PLATFORM
    private val callBarHost: CallBarHost, // AGENT-PLATFORM: the call bar (K1-K3 § 6.7)
    private val phoneLinks: PhoneLinks, // AGENT-PLATFORM: a phone number confirmed in the browser (ADR-0100)
) : BaseFlowNode<LoggedInFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = NavTarget.Placeholder,
        savedStateMap = buildContext.savedStateMap,
    ),
    permanentNavModel = PermanentNavModel(
        navTargets = setOf(NavTarget.LoggedInPermanent),
        savedStateMap = buildContext.savedStateMap,
    ),
    buildContext = buildContext,
    plugins = plugins
) {
    interface Callback : Plugin {
        fun navigateToBugReport()
        fun navigateToAddAccount()
        fun navigateToSession(sessionId: SessionId)
    }

    private val callback: Callback = callback()
    private val loggedInFlowProcessor = loggedInEventProcessorFactory.create(snackbarDispatcher)

    /**
     * Display the incoming verification request, the app is expected to be in foreground.
     */
    fun onIncomingVerificationRequest(verificationRequest: VerificationRequest.Incoming) {
        lifecycleScope.launch {
            // Wait for the RoomList UI to be ready so the incoming verification screen can be displayed on top of it
            // Otherwise, the RoomList UI may be incorrectly displayed on top
            withTimeout(5.seconds) {
                backstack.elements.first { elements ->
                    elements.any { it.key.navTarget == NavTarget.Home }
                }
            }

            backstack.singleTop(NavTarget.IncomingVerificationRequest(verificationRequest))
        }
    }

    override fun onBuilt() {
        super.onBuilt()
        lifecycleScope.launch {
            sessionEnterpriseService.init()
            activeLiveLocationShareManager.setup()
        }
        lifecycle.subscribe(
            onCreate = {
                analyticsRoomListStateWatcher.start()
                appNavigationStateService.onNavigateToSession(id, matrixClient.sessionId)
                loggedInFlowProcessor.observeEvents(sessionCoroutineScope)
                mediaPreviewConfigMigration()
                sessionCoroutineScope.launch {
                    // Wait for the network to be connected before pre-fetching the max file upload size
                    networkMonitor.connectivity.first { networkStatus -> networkStatus == NetworkStatus.Connected }
                    matrixClient.getMaxFileUploadSize()
                }

                analyticsService.startLongRunningTransaction(AnalyticsLongRunningTransaction.FirstRoomsDisplayed)

                ftueService.state
                    .onEach { ftueState ->
                        when (ftueState) {
                            is FtueState.Unknown -> Unit // Nothing to do
                            is FtueState.Incomplete -> backstack.safeRoot(NavTarget.Ftue)
                            is FtueState.Complete -> backstack.safeRoot(NavTarget.Home)
                        }
                    }
                    .launchIn(lifecycleScope)
                // AGENT-PLATFORM: the AI consent asked after the first run covers what is on screen, which stays under it, and stays on top
                // of whatever a link or a notification opens meanwhile (A12-A14 § 6.2)
                combine(spiralFirstRun.lateConsent, backstack.elements) { isAsked, _ -> isAsked }
                    .onEach { isAsked -> backstack.keepCoverOnTop(NavTarget.AiConsent, isAsked) }
                    .launchIn(lifecycleScope)
                // AGENT-PLATFORM: Home's routes asked for by screens outside Home, as a chat's details (A16-2)
                homeRoutes.requests.onEach(::openRoute).launchIn(lifecycleScope)
                // AGENT-PLATFORM: an owed invite welcome covers what is on screen once the first run has settled, Home is there and no
                // other cover is up (W10 § 3.7); it stays on top of what a link opens meanwhile, and goes when it is closed
                combine(inviteWelcomeOffers.offer, spiralFirstRun.isSettled, backstack.elements) { inviter, isSettled, elements ->
                    inviter?.takeIf {
                        isSettled &&
                            elements.any { it.key.navTarget == NavTarget.Home } &&
                            elements.none { it.key.navTarget == NavTarget.AiConsent && it.targetState != BackStack.State.DESTROYED }
                    }
                }
                    // Checked again on every change of the stack, so that a room a link or a notification opens goes under it
                    .onEach(::keepInviteWelcome)
                    .launchIn(lifecycleScope)
            },
            onResume = {
                lifecycleScope.launch {
                    val availableRoomIds = matrixClient.getJoinedRoomIds().getOrNull() ?: return@launch
                    notificationConversationService.onAvailableRoomsChanged(sessionId = matrixClient.sessionId, roomIds = availableRoomIds)
                }
            },
            onDestroy = {
                appNavigationStateService.onLeavingSession(id)
                loggedInFlowProcessor.stopObserving()
                analyticsRoomListStateWatcher.stop()
            }
        )
        setupSendingQueue()
    }

    private fun setupSendingQueue() {
        sendingQueue.launchIn(lifecycleScope)
    }

    sealed interface NavTarget : Parcelable {
        @Parcelize
        data object Placeholder : NavTarget

        @Parcelize
        data object LoggedInPermanent : NavTarget

        @Parcelize
        data object Home : NavTarget

        @Parcelize
        data class Room(
            val roomIdOrAlias: RoomIdOrAlias,
            val serverNames: List<String> = emptyList(),
            val trigger: JoinedRoomAnalyticsEvent.Trigger? = null,
            val roomDescription: RoomDescription? = null,
            val initialElement: RoomNavigationTarget = RoomNavigationTarget.Root(),
            val targetId: UUID = UUID.randomUUID(),
        ) : NavTarget

        @Parcelize
        data class UserProfile(
            val userId: UserId,
        ) : NavTarget

        @Parcelize
        data class Settings(
            val initialElement: PreferencesEntryPoint.InitialTarget = PreferencesEntryPoint.InitialTarget.Root
        ) : NavTarget

        @Parcelize
        data object CreateRoom : NavTarget

        @Parcelize
        data object CreateSpace : NavTarget

        @Parcelize
        data class SecureBackup(
            val initialElement: SecureBackupEntryPoint.InitialTarget = SecureBackupEntryPoint.InitialTarget.Root
        ) : NavTarget

        @Parcelize
        data object SetUpRecovery : NavTarget

        @Parcelize
        data object Ftue : NavTarget

        // AGENT-PLATFORM: the late AI consent's cover
        @Parcelize
        data object AiConsent : NavTarget

        // AGENT-PLATFORM: Invite to Spiral (A16-6)
        @Parcelize
        data object SpiralInvite : NavTarget

        // AGENT-PLATFORM: the invite welcome's cover (A12-4)
        @Parcelize
        data class InviteWelcome(val inviter: Inviter) : NavTarget

        @Parcelize
        data object LinkNewDevice : NavTarget

        @Parcelize
        data object RoomDirectory : NavTarget

        @Parcelize
        data class IncomingVerificationRequest(val data: VerificationRequest.Incoming) : NavTarget

        // AGENT-PLATFORM: the Agents tab's screens over Home
        @Parcelize
        data class Agents(val target: AgentsInitialTarget) : NavTarget

        // AGENT-PLATFORM: the Feed tab's pages over Home
        @Parcelize
        data class Feed(val target: FeedTarget) : NavTarget
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node {
        return when (navTarget) {
            // Rendered while the FtueState is Unknown. Render a loading state rather than nothing at all,
            // since there is no guarantee that this state will be left.
            NavTarget.Placeholder -> spiralLogoNode(buildContext) // AGENT-PLATFORM: as the start screen draws the end of a sign-in
            NavTarget.LoggedInPermanent -> {
                val callback = object : LoggedInNode.Callback {
                    override fun navigateToNotificationTroubleshoot() {
                        backstack.push(NavTarget.Settings(PreferencesEntryPoint.InitialTarget.NotificationTroubleshoot))
                    }
                }
                createNode<LoggedInNode>(buildContext, listOf(callback))
            }
            NavTarget.Home -> {
                val callback = object : HomeEntryPoint.Callback {
                    override fun navigateToRoom(roomId: RoomId, eventId: EventId?, joinedRoom: JoinedRoom?) {
                        lifecycleScope.launch {
                            attachRoom(
                                roomIdOrAlias = roomId.toRoomIdOrAlias(),
                                initialElement = RoomNavigationTarget.Root(joinedRoom = joinedRoom, eventId = eventId),
                                clearBackstack = false,
                            )
                        }
                    }

                    override fun navigateToSettings() {
                        homeTabSelector.select(HomeTab.Settings) // AGENT-PLATFORM: a tab of Home
                    }

                    // AGENT-PLATFORM
                    override fun openRoute(route: HomeRoute) = this@LoggedInFlowNode.openRoute(route)

                    override fun navigateToCreateRoom() {
                        backstack.push(NavTarget.CreateRoom)
                    }

                    override fun navigateToCreateSpace() {
                        backstack.push(NavTarget.CreateSpace)
                    }

                    override fun navigateToSetUpRecovery() {
                        backstack.push(NavTarget.SetUpRecovery)
                    }

                    override fun navigateToEnterRecoveryKey() {
                        backstack.push(NavTarget.SecureBackup(initialElement = SecureBackupEntryPoint.InitialTarget.EnterRecoveryKey))
                    }

                    override fun navigateToRoomSettings(roomId: RoomId) {
                        lifecycleScope.launch {
                            attachRoom(
                                roomIdOrAlias = roomId.toRoomIdOrAlias(),
                                initialElement = RoomNavigationTarget.Details,
                                clearBackstack = false
                            )
                        }
                    }

                    override fun navigateToBugReport() {
                        callback.navigateToBugReport()
                    }

                    override fun navigateToAddAccount() {
                        callback.navigateToAddAccount()
                    }

                    override fun navigateToSession(sessionId: SessionId) {
                        callback.navigateToSession(sessionId)
                    }
                }
                homeEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    callback = callback,
                )
            }
            is NavTarget.Room -> {
                val joinedRoomCallback = object : JoinedRoomLoadedFlowNode.Callback {
                    override fun onDone() {
                        backstack.pop()
                    }

                    override fun navigateToRoom(roomId: RoomId, serverNames: List<String>, clearBackStack: Boolean) {
                        lifecycleScope.launch {
                            attachRoom(roomIdOrAlias = roomId.toRoomIdOrAlias(), serverNames = serverNames, clearBackstack = clearBackStack)
                        }
                    }

                    override fun handlePermalinkClick(data: PermalinkData, pushToBackstack: Boolean) {
                        when (data) {
                            is PermalinkData.UserLink -> {
                                // Should not happen (handled by MessagesNode)
                                Timber.e("User link clicked: ${data.userId}.")
                            }
                            is PermalinkData.RoomLink -> {
                                if (pushToBackstack) {
                                    lifecycleScope.launch {
                                        attachRoom(
                                            roomIdOrAlias = data.roomIdOrAlias,
                                            serverNames = data.viaParameters,
                                            trigger = JoinedRoomAnalyticsEvent.Trigger.Timeline,
                                            initialElement = RoomNavigationTarget.Root(data.eventId),
                                            clearBackstack = false
                                        )
                                    }
                                } else {
                                    backstack.replace(
                                        NavTarget.Room(
                                            roomIdOrAlias = data.roomIdOrAlias,
                                            serverNames = data.viaParameters,
                                            trigger = JoinedRoomAnalyticsEvent.Trigger.Timeline,
                                            initialElement = RoomNavigationTarget.Root(data.eventId),
                                        )
                                    )
                                }
                            }
                            is PermalinkData.FallbackLink,
                            is PermalinkData.RoomEmailInviteLink -> {
                                // Should not happen (handled by MessagesNode)
                            }
                        }
                    }

                    override fun navigateToGlobalNotificationSettings() {
                        backstack.push(NavTarget.Settings(PreferencesEntryPoint.InitialTarget.NotificationSettings))
                    }

                    override fun navigateToDeveloperSettings() {
                        backstack.push(NavTarget.Settings(PreferencesEntryPoint.InitialTarget.DeveloperSettings))
                    }
                }
                val inputs = RoomFlowNode.Inputs(
                    roomIdOrAlias = navTarget.roomIdOrAlias,
                    roomDescription = Optional.ofNullable(navTarget.roomDescription),
                    serverNames = navTarget.serverNames,
                    trigger = Optional.ofNullable(navTarget.trigger),
                    initialElement = navTarget.initialElement
                )
                createNode<RoomFlowNode>(buildContext, plugins = listOf(inputs, joinedRoomCallback))
            }
            is NavTarget.UserProfile -> {
                val callback = object : UserProfileEntryPoint.Callback {
                    override fun navigateToRoom(roomId: RoomId) {
                        lifecycleScope.launch {
                            attachRoom(roomIdOrAlias = roomId.toRoomIdOrAlias(), clearBackstack = false)
                        }
                    }
                }
                userProfileEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    params = UserProfileEntryPoint.Params(userId = navTarget.userId),
                    callback = callback,
                )
            }
            is NavTarget.Settings -> {
                val callback = object : PreferencesEntryPoint.Callback {
                    override fun navigateToAddAccount() {
                        callback.navigateToAddAccount()
                    }

                    override fun navigateToSession(sessionId: SessionId) {
                        callback.navigateToSession(sessionId)
                    }

                    override fun navigateToLinkNewDevice() {
                        backstack.push(NavTarget.LinkNewDevice)
                    }

                    override fun navigateToBugReport() {
                        callback.navigateToBugReport()
                    }

                    override fun navigateToSecureBackup() {
                        backstack.push(NavTarget.SecureBackup())
                    }

                    override fun navigateToRoomNotificationSettings(roomId: RoomId) {
                        lifecycleScope.launch {
                            attachRoom(
                                roomIdOrAlias = roomId.toRoomIdOrAlias(),
                                initialElement = RoomNavigationTarget.NotificationSettings,
                            )
                        }
                    }

                    override fun navigateToEvent(roomId: RoomId, eventId: EventId) {
                        lifecycleScope.launch {
                            attachRoom(
                                roomIdOrAlias = roomId.toRoomIdOrAlias(),
                                initialElement = RoomNavigationTarget.Root(eventId),
                                clearBackstack = false
                            )
                        }
                    }
                }
                val inputs = PreferencesEntryPoint.Params(navTarget.initialElement)
                preferencesEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    params = inputs,
                    callback = callback,
                )
            }
            NavTarget.CreateRoom -> {
                val callback = object : StartChatEntryPoint.Callback {
                    override fun onRoomCreated(roomIdOrAlias: RoomIdOrAlias, serverNames: List<String>) {
                        backstack.replace(NavTarget.Room(roomIdOrAlias = roomIdOrAlias, serverNames = serverNames))
                    }

                    override fun navigateToRoomDirectory() {
                        backstack.push(NavTarget.RoomDirectory)
                    }
                }

                startChatEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    callback = callback,
                )
            }
            is NavTarget.CreateSpace -> {
                val callback = object : CreateRoomEntryPoint.Callback {
                    override fun onRoomCreated(roomId: RoomId) {
                        lifecycleScope.launch {
                            attachRoom(
                                roomIdOrAlias = roomId.toRoomIdOrAlias(),
                                serverNames = emptyList(),
                                clearBackstack = false,
                            )
                        }
                    }
                }
                createRoomEntryPoint
                    .builder(parentNode = this, buildContext = buildContext, callback = callback)
                    .setIsSpace(true)
                    .build()
            }
            is NavTarget.SecureBackup -> {
                secureBackupEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    params = SecureBackupEntryPoint.Params(initialElement = navTarget.initialElement),
                    callback = object : SecureBackupEntryPoint.Callback {
                        override fun onDone() {
                            close(navTarget) // AGENT-PLATFORM: an identity reset can end under a chat opened over it
                        }

                        // The session is already verified here, so signing out is never offered.
                        override fun onSignOut() = Unit
                    },
                )
            }
            NavTarget.SetUpRecovery -> {
                secureBackupRecoveryKeyEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    inputs = SecureBackupRecoveryKeyEntryPoint.Inputs(
                        mode = SecureBackupRecoveryKeyEntryPoint.Mode.Generate(isReplacingExistingKey = false),
                        doneButtonText = CommonStrings.action_done,
                    ),
                    callback = object : SecureBackupRecoveryKeyEntryPoint.Callback {
                        override fun onDone() {
                            backstack.pop()
                        }
                    },
                )
            }
            NavTarget.Ftue -> {
                ftueEntryPoint.createNode(this, buildContext)
            }
            NavTarget.AiConsent -> aiConsentEntryPoint.createNode(this, buildContext) // AGENT-PLATFORM
            is NavTarget.InviteWelcome -> createInviteWelcomeNode(navTarget.inviter, buildContext) // AGENT-PLATFORM
            NavTarget.SpiralInvite -> createSpiralInviteNode(buildContext) // AGENT-PLATFORM
            is NavTarget.Agents -> createAgentsNode(navTarget.target, buildContext) // AGENT-PLATFORM
            is NavTarget.Feed -> createFeedNode(navTarget.target, buildContext) // AGENT-PLATFORM
            NavTarget.LinkNewDevice -> {
                val callback = object : LinkNewDeviceEntryPoint.Callback {
                    override fun onDone() {
                        backstack.pop()
                    }
                }
                linkNewDeviceEntryPoint.createNode(this, buildContext, callback)
            }
            NavTarget.RoomDirectory -> {
                roomDirectoryEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    callback = object : RoomDirectoryEntryPoint.Callback {
                        override fun navigateToRoom(roomDescription: RoomDescription) {
                            lifecycleScope.launch {
                                attachRoom(
                                    roomIdOrAlias = roomDescription.roomId.toRoomIdOrAlias(),
                                    roomDescription = roomDescription,
                                    trigger = JoinedRoomAnalyticsEvent.Trigger.RoomDirectory,
                                )
                            }
                        }
                    },
                )
            }
            is NavTarget.IncomingVerificationRequest -> {
                incomingVerificationEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    params = IncomingVerificationEntryPoint.Params(navTarget.data),
                    callback = object : IncomingVerificationEntryPoint.Callback {
                        override fun onDone() {
                            backstack.pop()
                        }
                    },
                )
            }
        }
    }

    /**
     * Wait for the home screen to be attached, i.e. for the FTUE to be complete.
     */
    internal suspend fun waitForHome() {
        waitForNavTargetAttached { navTarget ->
            navTarget is NavTarget.Home
        }
    }

    suspend fun attachRoom(
        roomIdOrAlias: RoomIdOrAlias,
        serverNames: List<String> = emptyList(),
        trigger: JoinedRoomAnalyticsEvent.Trigger? = null,
        roomDescription: RoomDescription? = null,
        initialElement: RoomNavigationTarget = RoomNavigationTarget.Root(),
        clearBackstack: Boolean = false,
    ): RoomFlowNode {
        waitForNavTargetAttached { navTarget ->
            navTarget is NavTarget.Home
        }
        if (clearBackstack) homeTabSelector.showRoot(HomeTab.Chats) // AGENT-PLATFORM: a link or a notification, and Chats has the rooms
        attachChild<RoomFlowNode> {
            val roomNavTarget = NavTarget.Room(
                roomIdOrAlias = roomIdOrAlias,
                serverNames = serverNames,
                roomDescription = roomDescription,
                trigger = trigger,
                initialElement = initialElement,
            )
            backstack.accept(AttachRoomOperation(roomNavTarget, clearBackstack))
        }

        // If we don't do this check, we might be returning while a previous node with the same type is still displayed
        // This means we may attach some new nodes to that one, which will be quickly replaced by the one instantiated above
        return waitForChildAttached<RoomFlowNode, NavTarget> {
            it is NavTarget.Room &&
                it.roomIdOrAlias == roomIdOrAlias &&
                it.initialElement == initialElement
        }
    }

    suspend fun attachUser(userId: UserId) {
        waitForNavTargetAttached { navTarget ->
            navTarget is NavTarget.Home
        }
        homeTabSelector.showRoot(HomeTab.Chats) // AGENT-PLATFORM: a link, and Chats has the people
        attachChild<Node> {
            backstack.push(
                NavTarget.UserProfile(
                    userId = userId,
                )
            )
        }
    }

    // AGENT-PLATFORM: the routes from outside, of a link or a notification

    /** Shows the root of a tab, without what is over Home or over the tab. */
    suspend fun openTab(tab: HomeTab) = openRoot(tab, isSearchOpen = false)

    /** Shows a page of the settings, over their root. */
    suspend fun openSettings(target: SettingsTarget) {
        openTab(HomeTab.Settings)
        openRoute(HomeRoute.Settings(target))
    }

    /** Sends the code of a confirmed phone number, whatever is on screen. */
    fun finishPhoneLink(code: String) = phoneLinks.finish(code)

    /** As [finishPhoneLink], of a page nobody here asked for: how it ended, for whoever says it. */
    suspend fun finishUnaskedPhoneLink(code: String) = phoneLinks.finishUnasked(code)

    /** The number's page, over what is on screen; it says how a confirmed number went. */
    suspend fun openPhoneNumber() {
        waitForHome()
        // The page the person left for the browser stays as it is: the stack takes no second one on top of it
        openRoute(HomeRoute.Settings(SettingsTarget.PhoneNumber))
    }

    /** Shows Chats' search, with the text it has when it is open. */
    suspend fun openSearch() = openRoot(HomeTab.Chats, isSearchOpen = true)

    private suspend fun openRoot(tab: HomeTab, isSearchOpen: Boolean) {
        waitForHome()
        clearToHome()
        homeTabSelector.showRoot(tab, isSearchOpen)
    }

    // AGENT-PLATFORM: closes [target] where it is: under another screen, that screen stays
    private fun close(target: NavTarget) {
        if (backstack.activeElement == target) {
            backstack.pop()
        } else {
            backstack.elements.value.filter { it.key.navTarget == target }.forEach { backstack.accept(Remove(it.key)) }
        }
    }

    // AGENT-PLATFORM: a recovery key being set up stays over the tab: see [holdsKeySetup]
    private fun clearToHome() {
        val shown = backstack.elements.value.filter { it.targetState != BackStack.State.DESTROYED }
        if (shown.none { it.key.navTarget.holdsKeySetup }) {
            backstack.singleTop(NavTarget.Home)
        } else {
            shown
                .filter { it.key.navTarget != NavTarget.Home && !it.key.navTarget.holdsKeySetup }
                .forEach { backstack.accept(Remove(it.key)) }
        }
    }

    // AGENT-PLATFORM: the welcome is pushed once its moment comes, and taken away when it is closed (it closes itself on its offer)
    private fun keepInviteWelcome(inviter: Inviter?) {
        val shown = backstack.elements.value.filter { it.key.navTarget is NavTarget.InviteWelcome && it.targetState != BackStack.State.DESTROYED }
        if (inviter == null) {
            shown.forEach { backstack.accept(Remove(it.key)) }
        } else {
            backstack.keepCoverOnTop(NavTarget.InviteWelcome(inviter), isWanted = true)
        }
    }

    // AGENT-PLATFORM: a person of the chain opens their profile over it, and Back from there leads to the tab the page was opened from:
    // not [attachUser], a link's way, which shows Chats under the profile
    private fun createSpiralInviteNode(buildContext: BuildContext): Node {
        val callback = object : SpiralInviteEntryPoint.Callback {
            override fun openUser(userId: UserId) = backstack.push(NavTarget.UserProfile(userId))
        }
        return spiralInviteEntryPoint.createNode(this, buildContext, callback)
    }

    // AGENT-PLATFORM: Message opens the chat over Home; the welcome has gone with its offer
    private fun createInviteWelcomeNode(inviter: Inviter, buildContext: BuildContext): Node {
        val callback = object : InviteWelcomeEntryPoint.Callback {
            override fun onLater() = Unit

            override fun onChatOpened(roomId: RoomId) {
                lifecycleScope.launch { attachRoom(roomIdOrAlias = roomId.toRoomIdOrAlias()) }
            }
        }
        return inviteWelcomeEntryPoint.createNode(this, buildContext, inviter, callback)
    }

    // AGENT-PLATFORM: the Agents screens go over Home, and a chat opened from them over them, so that Back returns to them
    private fun createAgentsNode(target: AgentsInitialTarget, buildContext: BuildContext): Node {
        val callback = object : AgentsEntryPoint.Callback {
            override fun openRoom(roomId: RoomId) {
                lifecycleScope.launch { attachRoom(roomIdOrAlias = roomId.toRoomIdOrAlias()) }
            }
        }
        return agentsEntryPoint.createNode(this, buildContext, target, callback)
    }

    // AGENT-PLATFORM: the Feed's pages go over Home and over each other, so that Back returns to the one that opened them. A page closes
    // itself by its identity, never as "the top": its answer may come after another page was pushed over it.
    private fun createFeedNode(target: FeedTarget, buildContext: BuildContext): Node {
        var page: Node? = null
        val callback = object : FeedEntryPoint.Callback {
            override fun close() {
                page?.let(::removeChild)
            }

            override fun open(target: FeedTarget) = openRoute(HomeRoute.Feed(target))

            override fun openRoom(roomId: RoomId) {
                lifecycleScope.launch { attachRoom(roomIdOrAlias = roomId.toRoomIdOrAlias()) }
            }

            override fun openLink(permalink: PermalinkData) = this@LoggedInFlowNode.openLink(permalink)
        }
        return feedEntryPoint.createNode(this, buildContext, target, callback).also { page = it }
    }

    // AGENT-PLATFORM: a person, room or message link tapped where there is no room (the feed's posts and comments): as a link from
    // outside opens it (W12 § 9, W2 § 5.1). The Feed's pages go first, and only they: Back from a profile lands where the person was
    // before the feed, a chat included
    private fun openLink(permalink: PermalinkData) {
        lifecycleScope.launch {
            waitForHome()
            backstack.elements.value
                .filter { it.targetState != BackStack.State.DESTROYED && it.key.navTarget is NavTarget.Feed }
                .forEach { backstack.accept(Remove(it.key)) }
            attachPermalinkData(permalink)
        }
    }

    // AGENT-PLATFORM: moved here from RootFlowNode, which opens a link from outside with it, as the feed's links do
    suspend fun attachPermalinkData(permalinkData: PermalinkData) {
        when (permalinkData) {
            is PermalinkData.FallbackLink -> Unit
            is PermalinkData.RoomEmailInviteLink -> Unit
            is PermalinkData.RoomLink -> {
                // If there is a thread id, focus on it in the main timeline
                val threadId = permalinkData.threadId
                attachRoom(
                    roomIdOrAlias = permalinkData.roomIdOrAlias,
                    trigger = JoinedRoomAnalyticsEvent.Trigger.MobilePermalink,
                    serverNames = permalinkData.viaParameters,
                    initialElement = RoomNavigationTarget.Root(eventId = threadId?.asEventId() ?: permalinkData.eventId),
                    clearBackstack = true
                ).also { if (threadId != null) it.attachThread(threadId, permalinkData.eventId) }
            }
            is PermalinkData.UserLink -> {
                attachUser(permalinkData.userId)
            }
        }
    }

    // AGENT-PLATFORM: the element of [node] goes, wherever it is; a node already gone takes nothing with it
    private fun removeChild(node: Node) {
        val key = children.value.entries.firstOrNull { it.value.nodeOrNull === node }?.key ?: return
        backstack.accept(Remove(key))
    }

    // AGENT-PLATFORM: a link to a post from outside (an App Link, a notification): the Feed tab's root, then the post over it, so that Back
    // lands on Latest (W12 § 6, Navigation [A]). The post on top already stays as it is, with what the person typed.
    suspend fun openFeedPost(postId: String) = openFeedPage(FeedTarget.Post(postId))

    // AGENT-PLATFORM: a page of the Feed from outside, over Latest; the page on top already stays
    private suspend fun openFeedPage(target: FeedTarget) {
        waitForHome()
        if (isFeedPageOnTop(target)) return
        openTab(HomeTab.Feed)
        openRoute(HomeRoute.Feed(target))
    }

    // AGENT-PLATFORM: a direct notification's tap (W1 § 7, A13 § 8): an approval over the Agents tab, the card with the
    // hub under it; a post, the notices and the activity over Latest; no target, the app as it was. Opening is all a tap does.
    // An agent's pages, which the call's screen opens, go over the page the person left for the call: Back lands there
    suspend fun openSpiralTarget(target: SpiralTarget?) {
        when (target) {
            is SpiralTarget.Approval -> openAgents(AgentsInitialTarget.Approval(ApprovalId.of(target.id), viaHub = true))
            is SpiralTarget.Post -> openFeedPost(target.id)
            SpiralTarget.Notices -> openFeedPage(FeedTarget.Notices)
            SpiralTarget.Activity -> openFeedPage(FeedTarget.Activity)
            is SpiralTarget.Agent -> openAgentOver(AgentsInitialTarget.Agent(AgentId.of(target.id)))
            is SpiralTarget.AgentLimit -> openAgentOver(AgentsInitialTarget.Usage(AgentId.of(target.id)))
            null -> Unit
        }
    }

    private suspend fun openAgents(target: AgentsInitialTarget) {
        openTab(HomeTab.Agents)
        openRoute(HomeRoute.Agents(target))
    }

    // AGENT-PLATFORM: over what is on screen; the page on top already isn't pushed again
    private suspend fun openAgentOver(target: AgentsInitialTarget) {
        waitForHome()
        openRoute(HomeRoute.Agents(target))
    }

    // AGENT-PLATFORM: a link to a post tapped inside the app (in a chat, a post, a comment): over the page the person is on, which keeps
    // their place; nothing when it is the page on top already
    suspend fun pushFeedPost(postId: String) {
        waitForHome()
        openRoute(HomeRoute.Feed(FeedTarget.Post(postId)))
    }

    // AGENT-PLATFORM: a post is the same page whatever comment it was opened at: the one on top keeps what was typed there
    private fun isFeedPageOnTop(target: FeedTarget): Boolean {
        val top = (backstack.elements.value.lastOrNull { it.targetState != BackStack.State.DESTROYED }?.key?.navTarget as? NavTarget.Feed)?.target
        return top != null && top.isSamePage(target)
    }

    private fun FeedTarget.isSamePage(other: FeedTarget) = if (this is FeedTarget.Post && other is FeedTarget.Post) postId == other.postId else this == other

    // AGENT-PLATFORM: a page this build hasn't is never pushed, nor the page on top again, as a double tap or a second link would ask
    // for it (W12 § 6)
    private fun pushFeedPage(target: FeedTarget) {
        if (!feedEntryPoint.canOpen(target) || isFeedPageOnTop(target)) return
        // The notices and the activity are one page each: one already in the stack is gone back to, and the pages over it go
        val shown = backstack.elements.value.filter { it.targetState != BackStack.State.DESTROYED }
        val earlier = shown.lastOrNull { it.key.navTarget == NavTarget.Feed(target) }
        if (earlier != null && (target == FeedTarget.Notices || target == FeedTarget.Activity)) {
            shown.dropWhile { it !== earlier }.drop(1).forEach { backstack.accept(Remove(it.key)) }
        } else {
            backstack.push(NavTarget.Feed(target))
        }
    }

    private fun openRoute(route: HomeRoute) {
        when (route) {
            HomeRoute.StartChat -> backstack.push(NavTarget.CreateRoom)
            HomeRoute.ResetEncryption -> backstack.push(NavTarget.SecureBackup(SecureBackupEntryPoint.InitialTarget.ResetIdentity))
            is HomeRoute.Settings -> backstack.push(route.target.toNavTarget(matrixClient.userProfile.value))
            HomeRoute.AgentsTab -> lifecycleScope.launch { openTab(HomeTab.Agents) } // AGENT-PLATFORM: the catalogue's «Create an agent» (I7 § 1.4)
            is HomeRoute.Agents -> backstack.push(NavTarget.Agents(route.target)) // AGENT-PLATFORM
            is HomeRoute.Feed -> pushFeedPage(route.target) // AGENT-PLATFORM
            is HomeRoute.Link -> openLink(route.permalink) // AGENT-PLATFORM
            // AGENT-PLATFORM: over the tab it was asked from, where a link would go to Chats (the Calls tab)
            is HomeRoute.Chat -> lifecycleScope.launch {
                attachRoom(route.roomId.toRoomIdOrAlias(), initialElement = RoomNavigationTarget.Root(eventId = route.eventId))
            }
            is HomeRoute.Thread -> openGenerationThread(route) // AGENT-PLATFORM: over the chat it came from (I6 § 2.2)
            is HomeRoute.PublishedPost -> landOnPublishedPost(route, matrixClient) // AGENT-PLATFORM: that chat on the post (I6 § 2.6.8)
            is HomeRoute.AgentInvite -> openAgentInvite(route) // AGENT-PLATFORM: over the chat the post's start came from
        }
    }

    @Composable
    override fun View(modifier: Modifier) {
        val colors by remember {
            enterpriseService.semanticColorsFlow(sessionId = matrixClient.sessionId)
        }.collectAsState(SemanticColorsLightDark.default)

        val mapTilerConfig by locationService.mapTilerConfig.collectAsState()

        ElementThemeApp(
            appPreferencesStore = appPreferencesStore,
            featureFlagService = featureFlagService,
            compoundLight = colors.light,
            compoundDark = colors.dark,
            buildMeta = buildMeta,
        ) {
            CompositionLocalProvider(LocalMapTilerConfig provides mapTilerConfig) {
                // AGENT-PLATFORM: no element-call host around the flow; Spiral's call bar takes its place (K1-K3 § 6.7)
                callBarHost.Render(modifier) {
                    // AGENT-PLATFORM: no offline banner over the flow (operator, 2026-12-12): the screens that name themselves say
                    // «Connecting…» in their titles instead, as on iOS and in Telegram
                    Box {
                        val ftueState by ftueService.state.collectAsState()
                        BackstackView(transitionHandler = rememberLoggedInFlowTransitionHandler(backstack))
                        if (ftueState is FtueState.Complete) {
                            PermanentChild(permanentNavModel = permanentNavModel, navTarget = NavTarget.LoggedInPermanent)
                        }
                    }
                } // AGENT-PLATFORM: the call bar's host
            }
        }
    }
}

/**
 * AGENT-PLATFORM: the recovery is on before its key shows, so what opens from outside (a share's Done, a notification, a link) never
 * closes these screens: the key not saved yet would be gone. They stay under what opens, and Back returns to them.
 */
private val LoggedInFlowNode.NavTarget.holdsKeySetup: Boolean
    get() = this is LoggedInFlowNode.NavTarget.SecureBackup || this == LoggedInFlowNode.NavTarget.SetUpRecovery

@Parcelize
private class AttachRoomOperation(
    val roomTarget: LoggedInFlowNode.NavTarget.Room,
    val clearBackstack: Boolean,
) : BackStackOperation<LoggedInFlowNode.NavTarget> {
    /**
     * Returns a list containing last [count] elements that match [predicate] while preserving other elements.
     */
    private fun <T> List<T>.keepingLast(count: Int, predicate: (T) -> Boolean): List<T> {
        val matchingIndices = indices.filter { predicate(this[it]) }
        val indicesToRemove = matchingIndices.dropLast(count).toSet()
        return filterIndexed { index, _ -> index !in indicesToRemove }
    }

    override fun isApplicable(elements: NavElements<LoggedInFlowNode.NavTarget, BackStack.State>) = true

    override fun invoke(elements: BackStackElements<LoggedInFlowNode.NavTarget>): BackStackElements<LoggedInFlowNode.NavTarget> {
        return if (clearBackstack) {
            // Makes sure the room list target is alone in the backstack and stashed
            elements.mapNotNull { element ->
                // AGENT-PLATFORM: a key being set up may not be saved yet
                if (element.key.navTarget == LoggedInFlowNode.NavTarget.Home || element.key.navTarget.holdsKeySetup) {
                    element.transitionTo(STASHED, this)
                } else {
                    null
                }
            } + BackStackElement(
                key = NavKey(roomTarget),
                fromState = CREATED,
                targetState = ACTIVE,
                operation = this
            )
        } else {
            val existingRoomElement = elements.find {
                val roomNavTarget = it.key.navTarget as? LoggedInFlowNode.NavTarget.Room
                roomNavTarget?.roomIdOrAlias == roomTarget.roomIdOrAlias
            }

            // Make sure the backstack of rooms can't grow indefinitely when opening permalinks.
            val roomElementCount = elements.count { it.key.navTarget is LoggedInFlowNode.NavTarget.Room }

            Timber.d("Current room nodes: $roomElementCount/$MAX_ROOM_NODE_COUNT")
            // Crate a new list keeping all the elements, but for Room ones just keep the last MAX_ROOM_NODE_COUNT
            val currentElements = elements.keepingLast(MAX_ROOM_NODE_COUNT) { element ->
                element.key.navTarget is LoggedInFlowNode.NavTarget.Room
            }

            // If the room already existed, remove it from the stack and add a new node at the end
            if (existingRoomElement != null) {
                currentElements.mapNotNull { element ->
                    if (element == existingRoomElement) {
                        null
                    } else {
                        element.transitionTo(STASHED, this)
                    }
                } + // Always create a new element, otherwise we wouldn't be navigating to the target event id or child node
                    BackStackElement(
                        key = NavKey(roomTarget),
                        fromState = CREATED,
                        targetState = ACTIVE,
                        operation = this
                    )
            } else {
                // Otherwise, just push the new node to the end of the backstack
                Push<LoggedInFlowNode.NavTarget>(roomTarget).invoke(currentElements)
            }
        }
    }
}
