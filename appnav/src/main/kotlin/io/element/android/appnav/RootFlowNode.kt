/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.appnav

import android.content.Intent
import android.os.Parcelable
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment // AGENT-PLATFORM
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.composable.PermanentChild
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.navigation.NavElements
import com.bumble.appyx.core.navigation.NavKey
import com.bumble.appyx.core.navigation.model.permanent.PermanentNavModel
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.core.state.MutableSavedStateMap
import com.bumble.appyx.core.state.SavedStateMap
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.navmodel.backstack.transitionhandler.rememberBackstackFader
import com.bumble.appyx.navmodel.backstack.transitionhandler.rememberBackstackSlider
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.appnav.intent.IntentResolver
import io.element.android.appnav.intent.PermalinkSessionResolver
import io.element.android.appnav.intent.ResolvedIntent
import io.element.android.appnav.room.RoomFlowNode
import io.element.android.appnav.room.RoomNavigationTarget
import io.element.android.appnav.root.RootNavStateFlowFactory
import io.element.android.appnav.root.RootPresenter
import io.element.android.appnav.root.RootView
import io.element.android.appnav.session.MatrixSessionCache
import io.element.android.appnav.spiral.SpiralLinkLookup // AGENT-PLATFORM
import io.element.android.appnav.spiral.SpiralLinkLookupDialog // AGENT-PLATFORM
import io.element.android.appnav.spiral.SpiralNoticeFlowNode // AGENT-PLATFORM
import io.element.android.appnav.spiral.SpiralPhoneLinkNotice // AGENT-PLATFORM
import io.element.android.appnav.spiral.SpiralPhoneLinkRoute // AGENT-PLATFORM
import io.element.android.appnav.spiral.SpiralSplashNode // AGENT-PLATFORM
import io.element.android.appnav.spiral.catalogueRoomSelect // AGENT-PLATFORM
import io.element.android.appnav.spiral.openCatalogLink // AGENT-PLATFORM
import io.element.android.appnav.spiral.rememberBackstackDissolver // AGENT-PLATFORM
import io.element.android.appnav.verification.IncomingVerificationRequestData
import io.element.android.appnav.verification.IncomingVerificationRequestObserver
import io.element.android.appnav.verification.OtherSessionIncomingVerificationNode
import io.element.android.appnav.verification.OtherSessionVerificationNode
import io.element.android.features.agecheck.api.AppClosed // AGENT-PLATFORM
import io.element.android.features.agecheck.api.AppClosedState // AGENT-PLATFORM
import io.element.android.features.agecheck.api.isClosed // AGENT-PLATFORM
import io.element.android.features.agecheck.api.whileOpen // AGENT-PLATFORM
import io.element.android.features.announcement.api.AnnouncementService
import io.element.android.features.hometabs.api.HomeTab // AGENT-PLATFORM
import io.element.android.features.links.api.InstallReferrerAdoption // AGENT-PLATFORM
import io.element.android.features.links.api.InviteLookupService // AGENT-PLATFORM
import io.element.android.features.links.api.PendingInviteStore // AGENT-PLATFORM
import io.element.android.features.rageshake.api.bugreport.BugReportEntryPoint
import io.element.android.features.share.api.ShareEntryPoint
import io.element.android.features.share.api.ShareIntentData
import io.element.android.features.signedout.api.SignedOutEntryPoint
import io.element.android.features.spiralcatalog.api.SpiralCatalogLinks // AGENT-PLATFORM
import io.element.android.libraries.accountselect.api.AccountSelectEntryPoint
import io.element.android.libraries.androidutils.browser.OwnLinkBrowser
import io.element.android.libraries.androidutils.browser.OwnLinkIntent // AGENT-PLATFORM
import io.element.android.libraries.androidutils.toast.ToastHelper // AGENT-PLATFORM
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.appyx.rememberDelegateTransitionHandler
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.architecture.spiral.KeptForms // AGENT-PLATFORM
import io.element.android.libraries.architecture.waitForChildAttached
import io.element.android.libraries.core.coroutine.withPreviousValue
import io.element.android.libraries.core.extensions.runCatchingExceptions // AGENT-PLATFORM
import io.element.android.libraries.deeplink.api.DeeplinkData
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.MatrixPatterns // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.core.asEventId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.verification.VerificationRequest
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.api.OAuthActionFlow
import io.element.android.libraries.roomselect.api.RoomSelectEntryPoint // AGENT-PLATFORM
import io.element.android.libraries.sessionstorage.api.LoggedInState
import io.element.android.libraries.sessionstorage.api.SessionData // AGENT-PLATFORM
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiral.strings.SpiralStrings // AGENT-PLATFORM
import io.element.android.libraries.spirallinks.PhoneLinkReturn // AGENT-PLATFORM
import io.element.android.libraries.spirallinks.SignedInInviteOutcome // AGENT-PLATFORM
import io.element.android.libraries.spirallinks.SpiralRoute // AGENT-PLATFORM
import io.element.android.libraries.spirallinks.signedInOutcome // AGENT-PLATFORM
import io.element.android.libraries.ui.common.nodes.emptyNode
import io.element.android.libraries.ui.strings.CommonStrings // AGENT-PLATFORM
import io.element.android.services.analytics.api.AnalyticsLongRunningTransaction
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.api.watchers.AnalyticsColdStartWatcher
import io.element.android.services.appnavstate.api.ROOM_OPENED_FROM_NOTIFICATION
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job // AGENT-PLATFORM
import kotlinx.coroutines.async // AGENT-PLATFORM
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.parcelize.Parcelize
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds // AGENT-PLATFORM
import kotlin.time.Duration.Companion.seconds

@ContributesNode(AppScope::class)
@AssistedInject
class RootFlowNode(
    @Assisted val buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val sessionStore: SessionStore,
    private val navStateFlowFactory: RootNavStateFlowFactory,
    private val matrixSessionCache: MatrixSessionCache,
    private val presenter: RootPresenter,
    private val bugReportEntryPoint: BugReportEntryPoint,
    private val signedOutEntryPoint: SignedOutEntryPoint,
    private val accountSelectEntryPoint: AccountSelectEntryPoint,
    private val intentResolver: IntentResolver,
    private val permalinkSessionResolver: PermalinkSessionResolver,
    private val oAuthActionFlow: OAuthActionFlow,
    private val announcementService: AnnouncementService,
    private val analyticsService: AnalyticsService,
    private val analyticsColdStartWatcher: AnalyticsColdStartWatcher,
    private val incomingVerificationRequestObserver: IncomingVerificationRequestObserver,
    private val shareEntryPoint: ShareEntryPoint,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val pendingInviteStore: PendingInviteStore, // AGENT-PLATFORM
    private val inviteLookupService: InviteLookupService, // AGENT-PLATFORM
    private val ownLinkBrowser: OwnLinkBrowser, // AGENT-PLATFORM
    private val toastHelper: ToastHelper, // AGENT-PLATFORM
    private val installReferrerAdoption: InstallReferrerAdoption, // AGENT-PLATFORM
    private val spiralCatalogLinks: SpiralCatalogLinks, // AGENT-PLATFORM: what a catalogue link's template is to this build (I7 § 5)
    private val roomSelectEntryPoint: RoomSelectEntryPoint, // AGENT-PLATFORM: the catalogue link's room picker
    private val appClosed: AppClosed, // AGENT-PLATFORM: age-signal-check.md § 3
    private val keptForms: KeptForms, // AGENT-PLATFORM: 1.0.5, the forms of a chat a route waits for
    private val phoneLinkRoute: SpiralPhoneLinkRoute, // AGENT-PLATFORM: a phone number confirmed in the browser (ADR-0100)
) : BaseFlowNode<RootFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = NavTarget.SplashScreen,
        savedStateMap = null,
    ),
    permanentNavModel = PermanentNavModel(
        navTargets = setOf(NavTarget.SignedOutSessions),
        savedStateMap = null,
    ),
    buildContext = buildContext,
    plugins = plugins
) {
    // AGENT-PLATFORM: no login params: an intent never starts a sign-in (W2, § 9.2)

    // AGENT-PLATFORM: a link opened while nobody is signed in, opened once the sign-in has made a session and its first run is over
    // (W2, § 5.3). In the saved state too: a Custom Tab is over the app during the sign-in, and the process may be killed meanwhile.
    private var pendingPermalink: PermalinkData? = null
    private var pendingFeedPost: String? = null // AGENT-PLATFORM: a feed post's link, in the same one slot (W12 § 9)
    private var pendingCatalogTemplate: String? = null // AGENT-PLATFORM: a catalogue link's template, in the same one slot (I7 § 5 step 5)
    private var pendingPermalinkReplay: Job? = null
    private val spiralLinkLookup = SpiralLinkLookup() // AGENT-PLATFORM
    private var navStateJob: Job? = null // AGENT-PLATFORM: ended while the app is closed

    /**
     * Whether the root has been restored, if needed, and the nav state is observed. Until then, the changes of the logged in state
     * may not be applied to the root, see [observeNavState].
     */
    @VisibleForTesting
    internal val isNavStateObserved = MutableStateFlow(false)

    override fun onBuilt() {
        pendingPermalink = buildContext.savedStateMap?.get(PENDING_PERMALINK_KEY) as? PermalinkData // AGENT-PLATFORM
        pendingFeedPost = buildContext.savedStateMap?.get(PENDING_FEED_POST_KEY) as? String // AGENT-PLATFORM
        pendingCatalogTemplate = buildContext.savedStateMap?.get(PENDING_CATALOG_TEMPLATE_KEY) as? String // AGENT-PLATFORM
        analyticsColdStartWatcher.start()
        appCoroutineScope.launch {
            // AGENT-PLATFORM: read before anything is restored, so that a closed app never shows a chat first
            if (appClosed.isClosed()) return@launch observeAppClosed()
            matrixSessionCache.restoreWithSavedState(buildContext.savedStateMap)
            if (buildContext.savedStateMap != null && !wasClosedWhenSaved()) { // AGENT-PLATFORM: the second condition
                restoreSavedState(buildContext.savedStateMap)
                observeNavState(true)
                // AGENT-PLATFORM: the restored nav state switches to nothing, so a session already there gets its link here
                replayPendingPermalink()
            } else {
                startInstallReferrerAdoption() // AGENT-PLATFORM
                observeNavState(false)
            }
            isNavStateObserved.value = true
            observeAppClosed() // AGENT-PLATFORM: last, so that a closing meanwhile takes the place of what was restored
        }
        observeIncomingVerificationRequests()
        observeRemovedSessions()
        super.onBuilt()
    }

    // AGENT-PLATFORM: the age check closes the app and opens it again (age-signal-check.md §§ 3, 13): its screen takes the place of
    // whatever is there, and what waited to be opened is dropped
    private fun observeAppClosed() {
        var isShowingClosed = false
        appClosed.state
            .filterNotNull()
            .map { it is AppClosedState.Closed }
            .distinctUntilChanged()
            .onEach { isClosed ->
                if (isClosed) {
                    isNavStateObserved.value = false // AGENT-PLATFORM: no signed-out screen over the closed one
                    navStateJob?.cancel()
                    dropPendingPermalink()
                    spiralLinkLookup.cancel()
                    backstack.safeRoot(NavTarget.SpiralNotice)
                } else if (isShowingClosed) {
                    observeNavState(false)
                    isNavStateObserved.value = true // AGENT-PLATFORM
                }
                isShowingClosed = isClosed
            }
            .launchIn(lifecycleScope)
    }

    // AGENT-PLATFORM: its saved screen is the closed one, which an open app has no use for
    private fun wasClosedWhenSaved(): Boolean {
        @Suppress("UNCHECKED_CAST")
        val savedElements = buildContext.savedStateMap?.get("NavModel") as? NavElements<NavTarget, BackStack.State>
        return savedElements?.any { it.key.navTarget == NavTarget.SpiralNotice } == true
    }

    /**
     * AGENT-PLATFORM: W2, § 11. Play is asked in the background on every cold start until it has answered once; nothing waits for it, but
     * the start screen of the install's first launch (see [holdForInstallReferrer]).
     */
    private var installReferrerJob: Job? = null

    private fun startInstallReferrerAdoption() {
        installReferrerJob = appCoroutineScope.launch {
            runCatchingExceptions { installReferrerAdoption.adopt() }
                .onFailure { Timber.w(it, "The install referrer couldn't be adopted") }
        }
    }

    /**
     * AGENT-PLATFORM: W2, § 11 rule 9. Only the first start screen of an install, signed out, waits a moment for Play's answer, so that an
     * invitation is there as the screen opens and nothing moves under the finger; a later answer still adds it. A signed-in start, a
     * restored one and every later launch never wait.
     */
    private suspend fun holdForInstallReferrer(isSignedOut: Boolean) {
        // Only the launch's first navigation: a sign-out later in the same process is no start screen of a launch
        val adoption = installReferrerJob ?: return
        installReferrerJob = null
        if (!isSignedOut) return
        // Claimed even when Play has already answered: the first signed-out start is the one, whether it had to wait or not
        val isFirstLaunch = runCatchingExceptions { installReferrerAdoption.claimFirstLaunchHold() }.getOrDefault(false)
        // Timed on the app's scope, as the adoption is, not on the main thread's
        if (isFirstLaunch) appCoroutineScope.async { withTimeoutOrNull(INSTALL_REFERRER_HOLD) { adoption.join() } }.await()
    }

    override fun onSaveInstanceState(state: MutableSavedStateMap) {
        super.onSaveInstanceState(state)
        matrixSessionCache.saveIntoSavedState(state)
        navStateFlowFactory.saveIntoSavedState(state)
        pendingPermalink?.let { state[PENDING_PERMALINK_KEY] = it } // AGENT-PLATFORM
        pendingFeedPost?.let { state[PENDING_FEED_POST_KEY] = it } // AGENT-PLATFORM
        pendingCatalogTemplate?.let { state[PENDING_CATALOG_TEMPLATE_KEY] = it } // AGENT-PLATFORM
    }

    private fun observeNavState(skipFirst: Boolean) {
        navStateJob = navStateFlowFactory.create(buildContext.savedStateMap) // AGENT-PLATFORM: kept, to end it
            .distinctUntilChanged()
            .drop(if (skipFirst) 1 else 0)
            .onEach { navState ->
                Timber.v("navState=$navState")
                holdForInstallReferrer(isSignedOut = navState.loggedInState == LoggedInState.NotLoggedIn) // AGENT-PLATFORM
                when (navState.loggedInState) {
                    is LoggedInState.LoggedIn -> {
                        if (navState.loggedInState.isTokenValid) {
                            val sessionId = SessionId(navState.loggedInState.sessionId)
                            if (matrixSessionCache.getOrNull(sessionId) != null) {
                                switchToLoggedInFlow(sessionId, navState.cacheIndex)
                            } else {
                                tryToRestoreLatestSession(
                                    onSuccess = { sessionId -> switchToLoggedInFlow(sessionId, navState.cacheIndex) },
                                    onFailure = { switchToNotLoggedInFlow() } // AGENT-PLATFORM
                                )
                            }
                        } else {
                            onActiveSessionSignedOut()
                        }
                    }
                    LoggedInState.NotLoggedIn -> {
                        switchToNotLoggedInFlow() // AGENT-PLATFORM
                    }
                }
            }
            .launchIn(lifecycleScope)
    }

    /**
     * Restore the saved state for navigation in the current backstack.
     *
     * **WARNING:** this is an unsafe operation abusing the internals of the Appyx library, but it's the only way allow async state
     * restoration and not having to block the main thread when the app starts.
     *
     * Modify with utmost care and double check any possible Appyx updates that might break this.
     */
    @Suppress("UNCHECKED_CAST")
    private fun restoreSavedState(savedStateMap: SavedStateMap?) {
        if (savedStateMap == null) return

        // 'NavModel' is the key used for storing the nav model state data in the map in Appyx
        val savedElements = buildContext.savedStateMap?.get("NavModel") as? NavElements<NavTarget, BackStack.State>
        if (savedElements != null) {
            backstack.accept(ReplaceAllOperation(savedElements))
        }
    }

    /**
     * Extract the saved state for navigation in the [navTarget].
     *
     * **WARNING:** this is an unsafe operation abusing the internals of the Appyx library, but it's the only way allow async state
     * restoration and not having to block the main thread when the app starts.
     *
     * Modify with utmost care and double check any possible Appyx updates that might break this.
     */
    @Suppress("UNCHECKED_CAST")
    private fun extractSavedStateForNavTarget(navTarget: NavTarget, savedStateMap: SavedStateMap?): SavedStateMap? {
        // 'ChildrenState' is the key used for storing the children state data in the map in Appyx
        val childrenState = savedStateMap?.get("ChildrenState") as? Map<NavKey<NavTarget>, SavedStateMap> ?: return null
        return childrenState.entries.find { (key, _) -> key.navTarget == navTarget }?.value
    }

    private fun switchToLoggedInFlow(sessionId: SessionId, navId: Int) {
        setRoot(NavTarget.LoggedInFlow(sessionId, navId))
        restoreAllSessions()
        replayPendingPermalink() // AGENT-PLATFORM
    }

    // AGENT-PLATFORM: navigateTo waits for Home, so for the first-run flow. Only for a session: signed out it would be stored again.
    private fun replayPendingPermalink() {
        val hasPendingLink = pendingPermalink != null || pendingFeedPost != null || pendingCatalogTemplate != null || phoneLinkRoute.hasWaiting()
        if (!hasPendingLink || pendingPermalinkReplay?.isActive == true) return
        pendingPermalinkReplay = lifecycleScope.launch {
            val sessionId = sessionStore.getLatestSessionId() ?: return@launch
            // Sent before anything waits for Home, and so for the first run: its code dies in ten minutes
            phoneLinkRoute.sendWaiting(lifecycleScope, ::attachSession)
            pendingPermalink?.let { permalink ->
                navigateTo(permalink)
                if (pendingPermalink == permalink) pendingPermalink = null
            }
            // A feed post over Latest, as from outside (A21 F4)
            pendingFeedPost?.let { postId ->
                attachSession(sessionId).openFeedPost(postId)
                if (pendingFeedPost == postId) pendingFeedPost = null
            }
            // A catalogue link: the catalogue says what its template is, then the room picker (I7 § 5)
            pendingCatalogTemplate?.let { templateId ->
                openCatalogLink(sessionId, spiralCatalogLinks.resolve(templateId), toastHelper, ::attachSession)
                if (pendingCatalogTemplate == templateId) pendingCatalogTemplate = null
            }
        }
    }

    // AGENT-PLATFORM: a session that ends before Home takes its link along: it was not opened for whoever signs in next
    private fun dropPendingPermalink() {
        pendingPermalinkReplay?.cancel()
        pendingPermalinkReplay = null
        pendingPermalink = null
        pendingFeedPost = null
        pendingCatalogTemplate = null
        phoneLinkRoute.drop()
    }

    /**
     * Restore all the sessions with a valid token, so that they sync and can receive incoming verification requests.
     */
    private fun restoreAllSessions() = lifecycleScope.launch {
        sessionStore.getAllSessions()
            .filter { it.isTokenValid }
            .forEach { sessionData ->
                matrixSessionCache.getOrRestore(SessionId(sessionData.userId)).onFailure {
                    Timber.e(it, "Failed to restore session ${sessionData.userId}")
                }
            }
    }

    /**
     * Remove from the cache the sessions which have been removed from the session store, for instance after a logout.
     */
    private fun observeRemovedSessions() {
        sessionStore.sessionsFlow()
            .map { sessions -> sessions.map { SessionId(it.userId) }.toSet() }
            .withPreviousValue()
            .onEach { (previous, current) ->
                (previous.orEmpty() - current).forEach { sessionId ->
                    // The verification of a removed session cannot continue, for instance if the user has signed out from it
                    backstack.removeLast(NavTarget.OtherAccountSessionVerification(sessionId))
                    Timber.d("Session $sessionId removed, remove it from the cache")
                    matrixSessionCache.remove(sessionId)
                }
            }
            .launchIn(lifecycleScope)
    }

    private fun observeIncomingVerificationRequests() {
        incomingVerificationRequestObserver.incomingVerificationRequests()
            .onEach(::onIncomingVerificationRequest)
            .launchIn(lifecycleScope)
    }

    private fun onIncomingVerificationRequest(data: IncomingVerificationRequestData) = lifecycleScope.launch {
        // Wait for a logged in flow to be displayed
        val currentSessionId = withTimeoutOrNull(5.seconds) {
            backstack.elements.map { elements ->
                elements.firstNotNullOfOrNull { (it.key.navTarget as? NavTarget.LoggedInFlow)?.sessionId }
            }.filterNotNull().first()
        }
        if (currentSessionId == null) {
            Timber.w("Incoming verification request ${data.verificationRequest.details.flowId} discarded, no logged in flow.")
            return@launch
        }
        if (currentSessionId == data.sessionId) {
            waitForChildAttached<LoggedInAppScopeFlowNode, NavTarget> { navTarget ->
                navTarget is NavTarget.LoggedInFlow && navTarget.sessionId == currentSessionId
            }
                .attachSession()
                .onIncomingVerificationRequest(data.verificationRequest)
        } else {
            // Display the request on top of the current session, without switching session
            backstack.push(NavTarget.OtherAccountIncomingVerificationRequest(data.sessionId, data.verificationRequest))
        }
    }

    private fun switchToNotLoggedInFlow() { // AGENT-PLATFORM: no login params
        Timber.d("switchToNotLoggedInFlow")
        if (isShown<NavTarget.LoggedInFlow>()) dropPendingPermalink() // AGENT-PLATFORM
        matrixSessionCache.removeAll()
        backstack.safeRoot(NavTarget.NotLoggedInFlow)
    }

    /**
     * The signed out screen is displayed on top of everything by [NavTarget.SignedOutSessions], for this session and the other ones.
     * Just leave the logged in flow of the session, once the signed out session is removed, the nav state will change.
     */
    private fun onActiveSessionSignedOut() {
        dropPendingPermalink() // AGENT-PLATFORM
        setRoot(NavTarget.SplashScreen)
    }

    /**
     * Set the root of the backstack. If an incoming share is displayed, keep it on top of the new root, so that the user can
     * finish sharing, for instance with another account if the current one has been signed out.
     */
    private fun setRoot(navTarget: NavTarget) {
        val hasIncomingShare = backstack.elements.value.any { it.key.navTarget is NavTarget.IncomingShare }
        if (hasIncomingShare) {
            backstack.replaceRoot(navTarget)
        } else {
            backstack.safeRoot(navTarget)
        }
    }

    private suspend fun restoreSessionIfNeeded(
        sessionId: SessionId,
        onFailure: () -> Unit,
        onSuccess: (SessionId) -> Unit,
    ) {
        matrixSessionCache.getOrRestore(sessionId).onSuccess {
            Timber.v("Succeed to restore session $sessionId")
            onSuccess(sessionId)
        }.onFailure {
            Timber.e(it, "Failed to restore session $sessionId")
            onFailure()
        }
    }

    private suspend fun tryToRestoreLatestSession(
        onSuccess: (SessionId) -> Unit, onFailure: () -> Unit
    ) {
        val latestSessionId = sessionStore.getLatestSessionId()
        if (latestSessionId == null) {
            onFailure()
            return
        }
        restoreSessionIfNeeded(latestSessionId, onFailure, onSuccess)
    }

    private fun onOpenBugReport() {
        backstack.push(NavTarget.BugReport)
    }

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        RootView(
            state = state,
            modifier = modifier,
            onOpenBugReport = this::onOpenBugReport,
        ) {
            val backstackSlider = rememberBackstackSlider<NavTarget>(
                transitionSpec = { spring(stiffness = Spring.StiffnessMediumLow) },
            )
            val backstackFader = rememberBackstackFader<NavTarget>(
                transitionSpec = { spring(stiffness = Spring.StiffnessMediumLow) },
            )
            val backstackDissolver = rememberBackstackDissolver<NavTarget>(spring(stiffness = Spring.StiffnessMediumLow)) // AGENT-PLATFORM
            val transitionHandler = rememberDelegateTransitionHandler<NavTarget, BackStack.State> { navTarget ->
                when (navTarget) {
                    is NavTarget.SplashScreen,
                    is NavTarget.SpiralNotice, // AGENT-PLATFORM
                    is NavTarget.LoggedInFlow -> backstackFader
                    is NavTarget.NotLoggedInFlow -> backstackDissolver // AGENT-PLATFORM: the logo is on both sides of a sign-in
                    is NavTarget.AccountSelect,
                    NavTarget.SignedOutSessions,
                    NavTarget.BugReport,
                    is NavTarget.IncomingShare,
                    is NavTarget.OtherAccountIncomingVerificationRequest,
                    is NavTarget.OtherAccountSessionVerification,
                    is NavTarget.CatalogueRoomSelect -> backstackSlider // AGENT-PLATFORM: the catalogue's room picker
                }
            }
            BackstackView(transitionHandler = transitionHandler)
            announcementService.Render(Modifier)
            SpiralLinkLookupDialog(spiralLinkLookup) // AGENT-PLATFORM
            SpiralPhoneLinkNotice(phoneLinkRoute, Modifier.align(Alignment.BottomCenter)) // AGENT-PLATFORM
            // Displayed on top of everything else, renders nothing when no session is signed out.
            // Wait for the nav state to be observed: on process recreation, the root is restored asynchronously and the first
            // logged in state is skipped, so removing the active session from the signed out screen before that would be missed.
            val isNavStateObserved by isNavStateObserved.collectAsState()
            if (isNavStateObserved) {
                PermanentChild(permanentNavModel = permanentNavModel, navTarget = NavTarget.SignedOutSessions)
            }
        }
    }

    sealed interface NavTarget : Parcelable {
        @Parcelize data object SplashScreen : NavTarget

        @Parcelize data class AccountSelect(
            val currentSessionId: SessionId,
            val permalinkData: PermalinkData,
        ) : NavTarget

        @Parcelize data object NotLoggedInFlow : NavTarget // AGENT-PLATFORM: no login params

        @Parcelize data class LoggedInFlow(
            val sessionId: SessionId, val navId: Int
        ) : NavTarget

        /**
         * Permanent child displaying the signed out screens of all the signed out sessions, see [SignedOutEntryPoint].
         */
        @Parcelize data object SignedOutSessions : NavTarget

        @Parcelize data object BugReport : NavTarget

        @Parcelize data class IncomingShare(
            val sessionId: SessionId,
            val shareIntentData: ShareIntentData,
        ) : NavTarget

        @Parcelize data class OtherAccountIncomingVerificationRequest(
            val sessionId: SessionId,
            val verificationRequest: VerificationRequest.Incoming,
        ) : NavTarget

        @Parcelize data class OtherAccountSessionVerification(
            val sessionId: SessionId,
        ) : NavTarget

        // AGENT-PLATFORM: a catalogue link's room picker, the room [templateId]'s page opens over (I7 § 5 step 3)
        @Parcelize data class CatalogueRoomSelect(
            val sessionId: SessionId,
            val templateId: String,
        ) : NavTarget

        // AGENT-PLATFORM: the closed app (age-signal-check.md § 3); see SpiralNoticeFlowNode for its name
        @Parcelize data object SpiralNotice : NavTarget
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node {
        return when (navTarget) {
            is NavTarget.LoggedInFlow -> {
                val matrixClient = matrixSessionCache.getOrNull(navTarget.sessionId)
                    ?: return emptyNode(buildContext).also {
                        Timber.w("Couldn't find any session, go through SplashScreen")
                    }
                val inputs = LoggedInAppScopeFlowNode.Inputs(matrixClient)
                val callback = object : LoggedInAppScopeFlowNode.Callback {
                    override fun navigateToBugReport() {
                        backstack.push(NavTarget.BugReport)
                    }

                    override fun navigateToAddAccount() {
                        backstack.push(NavTarget.NotLoggedInFlow) // AGENT-PLATFORM
                    }

                    override fun navigateToSession(sessionId: SessionId) {
                        lifecycleScope.launch {
                            sessionStore.setLatestSession(sessionId.value)
                        }
                    }
                }
                val savedNavState = extractSavedStateForNavTarget(navTarget, this.buildContext.savedStateMap)
                val loggedInBuildContext = if (savedNavState != null) {
                    Timber.d("Creating a $navTarget with restored saved state")
                    buildContext.copy(savedStateMap = savedNavState)
                } else {
                    buildContext.copy(savedStateMap = savedNavState)
                }
                createNode<LoggedInAppScopeFlowNode>(loggedInBuildContext, plugins = listOf(inputs, callback))
            }
            is NavTarget.NotLoggedInFlow -> {
                val callback = object : NotLoggedInFlowNode.Callback {
                    override fun navigateToBugReport() {
                        backstack.push(NavTarget.BugReport)
                    }

                    override fun onDone() {
                        backstack.pop()
                    }
                }
                createNode<NotLoggedInFlowNode>(buildContext, plugins = listOf(callback)) // AGENT-PLATFORM: no login params
            }
            NavTarget.SignedOutSessions -> {
                signedOutEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                )
            }
            // AGENT-PLATFORM
            NavTarget.SpiralNotice -> {
                val callback = object : SpiralNoticeFlowNode.Callback {
                    override fun navigateToBugReport() = onOpenBugReport()
                }
                createNode<SpiralNoticeFlowNode>(buildContext, plugins = listOf(callback))
            }
            NavTarget.SplashScreen -> SpiralSplashNode(buildContext, sessionStore) // AGENT-PLATFORM: the splash's logo, not the empty canvas
            is NavTarget.OtherAccountIncomingVerificationRequest -> {
                if (matrixSessionCache.getOrNull(navTarget.sessionId) == null) {
                    Timber.w("Couldn't find session ${navTarget.sessionId} for the incoming verification request")
                    lifecycleScope.launch { backstack.pop() }
                    return emptyNode(buildContext)
                }
                val inputs = OtherSessionIncomingVerificationNode.Inputs(
                    sessionId = navTarget.sessionId,
                    verificationRequest = navTarget.verificationRequest,
                )
                val callback = object : OtherSessionIncomingVerificationNode.Callback {
                    override fun onDone() {
                        backstack.pop()
                    }
                }
                createNode<OtherSessionIncomingVerificationNode>(buildContext, plugins = listOf(inputs, callback))
            }
            is NavTarget.OtherAccountSessionVerification -> {
                if (matrixSessionCache.getOrNull(navTarget.sessionId) == null) {
                    Timber.w("Couldn't find session ${navTarget.sessionId} to verify")
                    lifecycleScope.launch { backstack.pop() }
                    return emptyNode(buildContext)
                }
                val inputs = OtherSessionVerificationNode.Inputs(sessionId = navTarget.sessionId)
                val callback = object : OtherSessionVerificationNode.Callback {
                    override fun onDone() {
                        backstack.pop()
                    }
                }
                createNode<OtherSessionVerificationNode>(buildContext, plugins = listOf(inputs, callback))
            }
            is NavTarget.IncomingShare -> {
                val callback = object : ShareEntryPoint.Callback {
                    override fun onDone(sessionId: SessionId, roomIds: List<RoomId>) {
                        // Remove the incoming share screen
                        backstack.pop()
                        lifecycleScope.launch {
                            // Switch to the session which has been used to share the data, if necessary,
                            // and navigate to the room if the data was shared to a single one.
                            val loggedInFlowNode = attachSession(sessionId)
                            roomIds.singleOrNull()?.let { roomId ->
                                loggedInFlowNode.attachRoom(roomId.toRoomIdOrAlias(), clearBackstack = true) // AGENT-PLATFORM: over Chats, as a link
                            }
                        }
                    }

                    override fun onCancel() {
                        backstack.pop()
                    }

                    override fun onSessionVerificationRequired(sessionId: SessionId) {
                        val navTarget = NavTarget.OtherAccountSessionVerification(sessionId)
                        if (backstack.elements.value.lastOrNull()?.key?.navTarget != navTarget) {
                            backstack.push(navTarget)
                        }
                    }
                }
                shareEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    params = ShareEntryPoint.Params(
                        sessionId = navTarget.sessionId,
                        shareIntentData = navTarget.shareIntentData,
                    ),
                    callback = callback,
                )
            }
            NavTarget.BugReport -> {
                val callback = object : BugReportEntryPoint.Callback {
                    override fun onDone() {
                        backstack.pop()
                    }
                }
                bugReportEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    callback = callback,
                )
            }
            is NavTarget.CatalogueRoomSelect -> catalogueRoomSelect(navTarget, buildContext, roomSelectEntryPoint, ::attachSession) // AGENT-PLATFORM
            is NavTarget.AccountSelect -> {
                val callback: AccountSelectEntryPoint.Callback = object : AccountSelectEntryPoint.Callback {
                    override fun onAccountSelected(sessionId: SessionId) {
                        lifecycleScope.launch {
                            if (sessionId == navTarget.currentSessionId) {
                                // Ensure that the account selection Node is removed from the backstack
                                // Do not pop when the account is changed to avoid a UI flicker.
                                backstack.pop()
                            }
                            attachSession(sessionId).attachPermalinkData(navTarget.permalinkData)
                        }
                    }

                    override fun onCancel() {
                        backstack.pop()
                    }
                }
                accountSelectEntryPoint.createNode(
                    parentNode = this,
                    buildContext = buildContext,
                    params = AccountSelectEntryPoint.Params(
                        permalinkData = navTarget.permalinkData,
                    ),
                    callback = callback,
                )
            }
        }
    }

    suspend fun handleIntent(intent: Intent) {
        val resolvedIntent = intentResolver.resolve(intent) ?: return
        // AGENT-PLATFORM: a closed app opens nothing, and what was on its way when it closed ends: it isn't kept for later. A sign-in's
        // way back from the browser goes on, since a closed app has one (age-signal-check.md § 3).
        if (resolvedIntent is ResolvedIntent.OAuth) return onOAuthAction(resolvedIntent.oAuthAction)
        appClosed.whileOpen { handleIntent(intent, resolvedIntent) }
    }

    private suspend fun handleIntent(intent: Intent, resolvedIntent: ResolvedIntent) { // AGENT-PLATFORM: upstream's, as its own function
        if (resolvedIntent is ResolvedIntent.SpiralPhoneLink) return onPhoneLink(resolvedIntent.link) // AGENT-PLATFORM
        if (!waitWhileSignedOutIsTold()) return // AGENT-PLATFORM: 1.0.5, iOS Q9
        // AGENT-PLATFORM: 1.0.5 (iOS `75c427dfeb`): a route waits while a chat keeps a form the person is in (Report a message, the recovery
        // key or reset of this session's verification), and goes on when it closes; of the routes that waited, the newest. A page of the
        // site opens in the browser and moves nothing here. A form that went because its session was signed out on the server lets the
        // route go under the notice: the route waits for the notice again.
        if (resolvedIntent !is ResolvedIntent.SpiralWebPage && !waitForKeptForms()) return
        when (resolvedIntent) {
            is ResolvedIntent.Navigation -> {
                val openingRoomFromNotification = intent.getBooleanExtra(ROOM_OPENED_FROM_NOTIFICATION, false)
                if (openingRoomFromNotification && resolvedIntent.deeplinkData is DeeplinkData.Room) {
                    analyticsService.startLongRunningTransaction(AnalyticsLongRunningTransaction.NotificationToMessage)
                }
                navigateTo(resolvedIntent.deeplinkData)
            }
            is ResolvedIntent.OAuth -> onOAuthAction(resolvedIntent.oAuthAction)
            is ResolvedIntent.Permalink -> navigateTo(resolvedIntent.permalinkData)
            is ResolvedIntent.IncomingShare -> onIncomingShare(resolvedIntent.shareIntentData)
            // AGENT-PLATFORM: W2, §§ 3–5
            is ResolvedIntent.SpiralInvite -> onInviteLink(resolvedIntent.route)
            is ResolvedIntent.SpiralFeedPost -> onFeedPostLink(resolvedIntent, isFromInside = intent.getBooleanExtra(OwnLinkIntent.EXTRA_FROM_INSIDE, false))
            is ResolvedIntent.SpiralWebPage -> ownLinkBrowser.open(resolvedIntent.url)
            is ResolvedIntent.SpiralCatalogTemplate -> onCatalogLink(resolvedIntent.route.id)
            is ResolvedIntent.SpiralPhoneLink -> Unit // AGENT-PLATFORM: it has gone above
        }
    }

    private suspend fun waitForKeptForms() = keptForms.awaitNone() && waitWhileSignedOutIsTold() // AGENT-PLATFORM

    // AGENT-PLATFORM: 1.0.5 (iOS Q9, `3fc70f2f4d`). The server's sign-out notice ([NavTarget.SignedOutSessions]) shows while a session's
    // token is refused, and its OK removes the session. Nothing a link, a share or a notification opens comes under it: it waits for the
    // notice, then goes by the accounts left. With none left a link takes the sign-in's slot, and a share or a notification is dropped.
    // A refused session is never one an intent opens in or waits for. Of the intents held, only the newest goes on, as on iOS.
    private var heldIntents = 0

    /** Whether the intent goes on: no notice, or none held after it. On the main thread, as [handleIntent]. */
    private suspend fun waitWhileSignedOutIsTold(): Boolean {
        val isRefused: (List<SessionData>) -> Boolean = { sessions -> sessions.any { !it.isTokenValid } }
        if (!isRefused(sessionStore.sessionsFlow().first())) return true
        val held = ++heldIntents
        sessionStore.sessionsFlow().first { !isRefused(it) }
        return held == heldIntents
    }

    // AGENT-PLATFORM: an invitation never takes a seat here. Signed out it is stored, and the start screen shows who invites; signed in
    // the inviter's profile opens, or a notice says that the person has joined already (W2, § 4).
    private suspend fun onInviteLink(invite: SpiralRoute.Invite) {
        // Stored only while nobody is signed in, checked under the store's lock, which a session that starts takes too
        if (pendingInviteStore.open(invite.token)) {
            showStartScreen()
            return
        }
        val sessionId = sessionStore.getLatestSessionId() ?: return
        spiralLinkLookup.launch(
            scope = lifecycleScope,
            ask = { inviteLookupService.lookup(invite.token).signedInOutcome() },
            then = { outcome ->
                when (outcome) {
                    is SignedInInviteOutcome.OpenProfile -> openInviter(sessionId, outcome.userId)
                    SignedInInviteOutcome.AlreadyMember -> toastHelper.show(SpiralStrings.invite_link_opened_while_signed_in)
                    SignedInInviteOutcome.Failed -> toastHelper.show(CommonStrings.error_unknown)
                }
            },
        )
    }

    // AGENT-PLATFORM: in the latest session a post from outside opens over Latest, one tapped inside over the page the person is on; signed
    // out it waits in the one slot on the start screen and opens over Latest after the sign-in (W12 § 9, W2 § 5.3)
    private suspend fun onFeedPostLink(link: ResolvedIntent.SpiralFeedPost, isFromInside: Boolean) {
        val sessionId = sessionStore.getLatestSessionId() ?: run {
            pendingFeedPost = link.route.id
            pendingPermalink = null
            pendingCatalogTemplate = null
            showStartScreen()
            return
        }
        val loggedIn = attachSession(sessionId)
        if (isFromInside) loggedIn.pushFeedPost(link.route.id) else loggedIn.openFeedPost(link.route.id)
    }

    // AGENT-PLATFORM: a template of the catalogue (I7 § 5). In the latest session the catalogue says what the id is to this build, then the
    // room picker asks which chat it goes to; signed out it waits in the one slot on the start screen and runs after the sign-in.
    private suspend fun onCatalogLink(templateId: String) {
        val sessionId = sessionStore.getLatestSessionId() ?: run {
            pendingCatalogTemplate = templateId
            pendingPermalink = null
            pendingFeedPost = null
            showStartScreen()
            return
        }
        spiralLinkLookup.launch(
            scope = lifecycleScope,
            ask = { spiralCatalogLinks.resolve(templateId) },
            then = { target -> openCatalogLink(sessionId, target, toastHelper, ::attachSession) },
        )
    }

    // AGENT-PLATFORM: ADR-0100 § 1. Its code is sent whatever a newer route does, as one that is dropped stays alive in the browser, and before a
    // chat's form is waited for; the number's page then waits for the form as any route, and leaves the place to a newer one
    private suspend fun onPhoneLink(received: PhoneLinkReturn) {
        val link = phoneLinkRoute.receive(received) ?: return
        waitWhileSignedOutIsTold()
        val asked = phoneLinkRoute.send(link, lifecycleScope, ::attachSession)
        if (phoneLinkRoute.hasWaiting()) return showStartScreen()
        // Only a page this phone asked for takes the person anywhere
        if (asked != null && waitForKeptForms()) asked.openPhoneNumber()
    }

    // AGENT-PLATFORM: the inviter's profile, over Chats
    private suspend fun openInviter(sessionId: SessionId, userId: String) {
        if (!MatrixPatterns.isUserId(userId)) return toastHelper.show(CommonStrings.error_unknown)
        attachSession(sessionId).attachUser(UserId(userId))
    }

    // AGENT-PLATFORM: the start screen, without starting a sign-in in progress again
    private fun showStartScreen() {
        if (!isShown<NavTarget.NotLoggedInFlow>()) switchToNotLoggedInFlow()
    }

    // AGENT-PLATFORM: in the stack, and not on its way out
    private inline fun <reified T : NavTarget> isShown() = backstack.elements.value.any {
        it.key.navTarget is T && it.targetState != BackStack.State.DESTROYED
    }

    private suspend fun onIncomingShare(shareIntentData: ShareIntentData) {
        // Is there a session already?
        val latestSessionId = sessionStore.getLatestSessionId()
        if (latestSessionId == null) {
            // No session, open login
            switchToNotLoggedInFlow() // AGENT-PLATFORM
        } else {
            // Wait for the current session to be restored and for the FTUE to be complete, so that the session is verified,
            // then display the incoming share on top of it.
            // The incoming share does not belong to the current session: in case of multiple accounts, the user can switch account
            // from the room select screen, and the share is kept if the current session is signed out in the meantime.
            attachSession(latestSessionId).waitForHome()
            backstack.push(NavTarget.IncomingShare(latestSessionId, shareIntentData))
        }
    }

    private suspend fun navigateTo(permalinkData: PermalinkData) {
        Timber.d("Navigating to $permalinkData")
        // Is there a session already?
        val sessionIds = sessionStore.getAllSessions().map { SessionId(it.userId) }
        val latestSessionId = sessionIds.firstOrNull()
        if (latestSessionId == null) {
            // No session, open login
            pendingPermalink = permalinkData // AGENT-PLATFORM: upstream drops the link; it opens after the sign-in (W2, § 5.3)
            pendingFeedPost = null // AGENT-PLATFORM: one slot, the newer link wins
            pendingCatalogTemplate = null // AGENT-PLATFORM
            showStartScreen() // AGENT-PLATFORM: a sign-in in progress goes on
            return
        }
        when (permalinkData) {
            is PermalinkData.FallbackLink,
            is PermalinkData.RoomEmailInviteLink -> {
                // wait for the current session to be restored
                attachSession(latestSessionId)
            }
            is PermalinkData.RoomLink -> openPermalink(permalinkData, sessionIds) {
                // Several accounts, use the most recently used one which has joined the room, if any.
                permalinkSessionResolver.resolveForRoom(permalinkData.roomIdOrAlias, sessionIds)
            }
            is PermalinkData.UserLink -> openPermalink(permalinkData, sessionIds) {
                // Several accounts, use the most recently used one which has a direct message room with the user, if any.
                permalinkSessionResolver.resolveForUser(permalinkData.userId, sessionIds)
            }
        }
    }

    /**
     * Open a room or a user permalink.
     *
     * @param permalinkData the permalink to open.
     * @param sessionIds the session ids, ordered from the most recently used to the least recently used. Must not be empty.
     * @param resolveSessionId invoked when there are several sessions, to find the session to use. If it returns null, the user is asked
     * to choose the session.
     */
    private suspend fun openPermalink(
        permalinkData: PermalinkData,
        sessionIds: List<SessionId>,
        resolveSessionId: suspend () -> SessionId?,
    ) {
        val latestSessionId = sessionIds.first()
        val sessionId = if (sessionIds.size == 1) {
            // Only one account, use it.
            latestSessionId
        } else {
            resolveSessionId()
        }
        if (sessionId != null) {
            // Directly attach the room or the user node.
            attachSession(sessionId).attachPermalinkData(permalinkData)
        } else {
            // Let the user choose which account to use
            attachSession(latestSessionId)
            backstack.push(
                NavTarget.AccountSelect(
                    currentSessionId = latestSessionId,
                    permalinkData = permalinkData,
                )
            )
        }
    }

    // AGENT-PLATFORM: attachPermalinkData is LoggedInFlowNode's now: the feed's person and room links open the same way (W12 § 9)

    private suspend fun RoomFlowNode.maybeAttachThread(threadId: ThreadId?, focusedEventId: EventId?) {
        if (threadId != null) {
            attachThread(threadId, focusedEventId)
        }
    }

    private suspend fun navigateTo(deeplinkData: DeeplinkData) {
        Timber.d("Navigating to $deeplinkData")
        // AGENT-PLATFORM: a link of an account that isn't signed in now opens nothing: attachSession would wait for it for good (C12), and
        // any app can send this link, MainActivity being exported (security baseline F5), so it never switches to, or waits for, an account
        if (sessionStore.getSession(deeplinkData.sessionId.value) == null) return
        attachSession(deeplinkData.sessionId).let { loggedInFlowNode ->
            when (deeplinkData) {
                is DeeplinkData.Root -> loggedInFlowNode.openTab(HomeTab.Chats) // AGENT-PLATFORM: a notification of the session, and Chats has it
                is DeeplinkData.Room -> {
                    loggedInFlowNode.attachRoom(
                        roomIdOrAlias = deeplinkData.roomId.toRoomIdOrAlias(),
                        initialElement = RoomNavigationTarget.Root(eventId = deeplinkData.threadId?.asEventId() ?: deeplinkData.eventId),
                        clearBackstack = true,
                    ).maybeAttachThread(deeplinkData.threadId, deeplinkData.eventId)
                }
                is DeeplinkData.Spiral -> loggedInFlowNode.openSpiralTarget(deeplinkData.target) // AGENT-PLATFORM: A13 § 8
            }
        }
    }

    private fun onOAuthAction(oAuthAction: OAuthAction) {
        oAuthActionFlow.post(oAuthAction)
    }

    private suspend fun attachSession(sessionId: SessionId): LoggedInFlowNode {
        // Ensure that the session is the latest one
        sessionStore.setLatestSession(sessionId.value)
        return waitForChildAttached<LoggedInAppScopeFlowNode, NavTarget> { navTarget ->
            navTarget is NavTarget.LoggedInFlow && navTarget.sessionId == sessionId
        }.attachSession()
    }
}

private suspend fun SessionStore.getLatestSessionId() = getLatestSession()?.userId?.let(::SessionId)

private const val PENDING_PERMALINK_KEY = "spiral.pendingPermalink" // AGENT-PLATFORM
private const val PENDING_FEED_POST_KEY = "spiral.pendingFeedPost" // AGENT-PLATFORM
private const val PENDING_CATALOG_TEMPLATE_KEY = "spiral.pendingCatalogTemplate" // AGENT-PLATFORM

// AGENT-PLATFORM: W2, § 11 rule 9, the proposed number
private val INSTALL_REFERRER_HOLD = 700.milliseconds
