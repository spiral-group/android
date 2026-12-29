/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.appnav

import android.content.Intent
import android.net.Uri
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat // AGENT-PLATFORM
import com.google.common.truth.Truth.assertWithMessage // AGENT-PLATFORM
import io.element.android.appnav.intent.FakePermalinkSessionResolver
import io.element.android.appnav.intent.IntentResolver
import io.element.android.appnav.intent.PermalinkSessionResolver
import io.element.android.appnav.root.RootNavStateFlowFactory
import io.element.android.appnav.root.RootPresenter
import io.element.android.appnav.session.FakeSyncOrchestratorFactory
import io.element.android.appnav.session.MatrixSessionCache
import io.element.android.appnav.spiral.SpiralPhoneLinkRoute
import io.element.android.appnav.spiral.SpiralSplashNode // AGENT-PLATFORM
import io.element.android.appnav.verification.IncomingVerificationRequestObserver
import io.element.android.features.agecheck.test.FakeAppClosed // AGENT-PLATFORM
import io.element.android.features.announcement.test.FakeAnnouncementService
import io.element.android.features.links.api.InstallReferrerAdoption
import io.element.android.features.links.test.FakePendingInviteStore
import io.element.android.features.login.api.LoginEntryPoint
import io.element.android.features.login.test.FakeLoginEntryPoint
import io.element.android.features.migration.test.FakeAppMigrationRunner
import io.element.android.features.preferences.test.FakeCacheService
import io.element.android.features.rageshake.test.FakeBugReportEntryPoint
import io.element.android.features.share.api.ShareEntryPoint
import io.element.android.features.share.test.FakeShareIntentHandler
import io.element.android.features.signedout.api.SignedOutEntryPoint
import io.element.android.features.signedout.test.FakeSignedOutEntryPoint
import io.element.android.libraries.accountselect.test.FakeAccountSelectEntryPoint
import io.element.android.libraries.androidutils.toast.FakeToastHelper
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.spiral.KeptForms
import io.element.android.libraries.deeplink.api.DeeplinkData // AGENT-PLATFORM
import io.element.android.libraries.deeplink.api.DeeplinkParser // AGENT-PLATFORM
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.core.RoomIdOrAlias
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeSdkMetadata
import io.element.android.libraries.matrix.test.auth.FakeMatrixAuthenticationService
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.matrix.test.room.FakeRoomLeaveWork
import io.element.android.libraries.matrixmedia.test.FakeImageLoaderHolder
import io.element.android.libraries.oauth.test.FakeOAuthActionFlow
import io.element.android.libraries.oauth.test.FakeOAuthIntentResolver
import io.element.android.libraries.preferences.test.FakeSessionPreferencesStoreFactory
import io.element.android.libraries.roomselect.api.RoomSelectEntryPoint
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralcontacts.test.FakePhoneLinkAccounts
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.spiralpush.api.SpiralTarget // AGENT-PLATFORM
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.analytics.test.watchers.FakeAnalyticsColdStartWatcher
import io.element.android.services.apperror.test.FakeAppErrorStateService
import io.element.android.services.appnavstate.test.FakeActiveRoomsHolder
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.node.FakeNodeFactoriesBindings
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.presenter.NotUsedPresenter
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

private const val A_PERMALINK = "https://spiral.md/!aRoomId" // AGENT-PLATFORM: from outside, only Spiral links open

class RootFlowNodeTest : RobolectricTest() {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // AGENT-PLATFORM: no login link tests: an intent never starts a sign-in (W2, § 9.2)

    @Test
    fun `given several sessions, when a room permalink is handled and a session has joined the room, then this session is used`() = runTest {
        val setLatestSessionResult = lambdaRecorder<String, Unit> { }
        val resolveResult = lambdaRecorder<RoomIdOrAlias, List<SessionId>, SessionId?> { _, _ -> SessionId("@bob:example.com") }
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint(),
            sessionStore = twoSessionsStore(setLatestSessionResult),
            permalinkParser = FakePermalinkParser { aRoomLink() },
            permalinkSessionResolver = FakePermalinkSessionResolver(
                resolveForRoomResult = { roomIdOrAlias, sessionIds -> resolveResult(roomIdOrAlias, sessionIds) },
            ),
        )
        rootFlowNode.parentNodeTestHelper()
        // handleIntent suspends until the logged in flow is attached, which never happens here
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rootFlowNode.handleIntent(aPermalinkIntent()) }
        resolveResult.assertions().isCalledOnce().with(
            value(RoomIdOrAlias.Id(A_ROOM_ID)),
            value(listOf(SessionId("@alice:example.com"), SessionId("@bob:example.com"))),
        )
        setLatestSessionResult.assertions().isCalledOnce().with(value("@bob:example.com"))
    }

    @Test
    fun `given several sessions, when a room permalink is handled and no session has joined the room, then the latest session is used`() = runTest {
        val setLatestSessionResult = lambdaRecorder<String, Unit> { }
        val resolveResult = lambdaRecorder<RoomIdOrAlias, List<SessionId>, SessionId?> { _, _ -> null }
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint(),
            sessionStore = twoSessionsStore(setLatestSessionResult),
            permalinkParser = FakePermalinkParser { aRoomLink() },
            permalinkSessionResolver = FakePermalinkSessionResolver(
                resolveForRoomResult = { roomIdOrAlias, sessionIds -> resolveResult(roomIdOrAlias, sessionIds) },
            ),
        )
        rootFlowNode.parentNodeTestHelper()
        // handleIntent suspends until the logged in flow is attached, which never happens here
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rootFlowNode.handleIntent(aPermalinkIntent()) }
        resolveResult.assertions().isCalledOnce()
        setLatestSessionResult.assertions().isCalledOnce().with(value("@alice:example.com"))
    }

    @Test
    fun `given several sessions, when a user permalink is handled and a session has a DM with the user, then this session is used`() = runTest {
        val setLatestSessionResult = lambdaRecorder<String, Unit> { }
        val resolveResult = lambdaRecorder<UserId, List<SessionId>, SessionId?> { _, _ -> SessionId("@bob:example.com") }
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint(),
            sessionStore = twoSessionsStore(setLatestSessionResult),
            permalinkParser = FakePermalinkParser { PermalinkData.UserLink(A_USER_ID) },
            permalinkSessionResolver = FakePermalinkSessionResolver(
                resolveForUserResult = { userId, sessionIds -> resolveResult(userId, sessionIds) },
            ),
        )
        rootFlowNode.parentNodeTestHelper()
        // handleIntent suspends until the logged in flow is attached, which never happens here
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rootFlowNode.handleIntent(aPermalinkIntent()) }
        resolveResult.assertions().isCalledOnce().with(
            value(A_USER_ID),
            value(listOf(SessionId("@alice:example.com"), SessionId("@bob:example.com"))),
        )
        setLatestSessionResult.assertions().isCalledOnce().with(value("@bob:example.com"))
    }

    @Test
    fun `given several sessions, when a user permalink is handled and no session has a DM with the user, then the latest session is used`() = runTest {
        val setLatestSessionResult = lambdaRecorder<String, Unit> { }
        val resolveResult = lambdaRecorder<UserId, List<SessionId>, SessionId?> { _, _ -> null }
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint(),
            sessionStore = twoSessionsStore(setLatestSessionResult),
            permalinkParser = FakePermalinkParser { PermalinkData.UserLink(A_USER_ID) },
            permalinkSessionResolver = FakePermalinkSessionResolver(
                resolveForUserResult = { userId, sessionIds -> resolveResult(userId, sessionIds) },
            ),
        )
        rootFlowNode.parentNodeTestHelper()
        // handleIntent suspends until the logged in flow is attached, which never happens here
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rootFlowNode.handleIntent(aPermalinkIntent()) }
        resolveResult.assertions().isCalledOnce()
        setLatestSessionResult.assertions().isCalledOnce().with(value("@alice:example.com"))
    }

    // AGENT-PLATFORM: A13 § 8, C12
    @Test
    fun `a direct notification of a session that is gone opens nothing and doesn't wait for it`() = runTest {
        val setLatestSessionResult = lambdaRecorder<String, Unit> { }
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint(),
            sessionStore = twoSessionsStore(setLatestSessionResult),
            deeplinkParser = { DeeplinkData.Spiral(SessionId("@carol:example.com"), SpiralTarget.Approval("a1")) },
        )
        rootFlowNode.parentNodeTestHelper()
        // Ended at once: the other links suspend until the session's flow is attached
        val tap = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rootFlowNode.handleIntent(aSpiralIntent()) }
        assertThat(tap.isCompleted).isTrue()
        setLatestSessionResult.assertions().isNeverCalled()
    }

    // AGENT-PLATFORM: A13 § 8
    @Test
    fun `a direct notification of a signed-in session makes it the current one`() = runTest {
        val setLatestSessionResult = lambdaRecorder<String, Unit> { }
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint(),
            sessionStore = twoSessionsStore(setLatestSessionResult),
            deeplinkParser = { DeeplinkData.Spiral(SessionId("@bob:example.com"), SpiralTarget.Post("p1")) },
        )
        rootFlowNode.parentNodeTestHelper()
        // handleIntent suspends until the logged in flow is attached, which never happens here
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rootFlowNode.handleIntent(aSpiralIntent()) }
        setLatestSessionResult.assertions().isCalledOnce().with(value("@bob:example.com"))
    }

    // AGENT-PLATFORM: security baseline F5. MainActivity is exported, so any app can send `elementx://open/…`: a link for an account
    // that isn't signed in now opens nothing, switches no account and doesn't wait for a later sign-in.
    @Test
    fun `a room or root link of an account that isn't signed in opens nothing and doesn't wait for it`() = runTest {
        listOf(
            DeeplinkData.Room(SessionId("@carol:example.com"), A_ROOM_ID, null, null),
            DeeplinkData.Root(SessionId("@carol:example.com")),
        ).forEach { link ->
            val setLatestSessionResult = lambdaRecorder<String, Unit> { }
            val rootFlowNode = createRootFlowNode(
                loginEntryPoint = FakeLoginEntryPoint(),
                sessionStore = twoSessionsStore(setLatestSessionResult),
                deeplinkParser = { link },
            )
            rootFlowNode.parentNodeTestHelper()
            val tap = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rootFlowNode.handleIntent(aSpiralIntent()) }
            assertWithMessage(link.javaClass.simpleName).that(tap.isCompleted).isTrue()
            setLatestSessionResult.assertions().isNeverCalled()
        }
    }

    // AGENT-PLATFORM: F5, a notification's own link still opens its signed-in account
    @Test
    fun `a room link of a signed-in account makes it the current one`() = runTest {
        val setLatestSessionResult = lambdaRecorder<String, Unit> { }
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint(),
            sessionStore = twoSessionsStore(setLatestSessionResult),
            deeplinkParser = { DeeplinkData.Room(SessionId("@bob:example.com"), A_ROOM_ID, null, null) },
        )
        rootFlowNode.parentNodeTestHelper()
        // handleIntent suspends until the logged in flow is attached, which never happens here
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { rootFlowNode.handleIntent(aSpiralIntent()) }
        setLatestSessionResult.assertions().isCalledOnce().with(value("@bob:example.com"))
    }

    private fun aSpiralIntent() = Intent(Intent.ACTION_VIEW, Uri.parse("elementx://spiral/%40bob%3Aexample.com/post/p1"))

    @Test
    fun `the nav state is observed once the root is restored`() = runTest {
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint { buildContext, _ -> node(buildContext) {} },
        )
        rootFlowNode.parentNodeTestHelper()
        // The restoration of the sessions and of the root has not run yet, the signed out screens must not be displayed
        assertThat(rootFlowNode.isNavStateObserved.value).isFalse()
        runCurrent()
        assertThat(rootFlowNode.isNavStateObserved.value).isTrue()
    }

    @Test
    fun `the signed out sessions node is always attached`() = runTest {
        val createSignedOutNodeResult = lambdaRecorder<BuildContext, Node> { buildContext -> node(buildContext) {} }
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint { buildContext, _ -> node(buildContext) {} },
            signedOutEntryPoint = FakeSignedOutEntryPoint(createSignedOutNodeResult),
        )
        rootFlowNode.parentNodeTestHelper()
        runCurrent()
        // AGENT-PLATFORM: Spiral's sign-in takes no login params
        assertThat(rootFlowNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        createSignedOutNodeResult.assertions().isCalledOnce()
    }

    @Test
    fun `given the active session is signed out, then the root is the splash screen until the session is removed`() = runTest {
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = "@alice:example.com", isTokenValid = false)),
        )
        val rootFlowNode = createRootFlowNode(
            loginEntryPoint = FakeLoginEntryPoint { buildContext, _ -> node(buildContext) {} },
            sessionStore = sessionStore,
        )
        rootFlowNode.parentNodeTestHelper()
        runCurrent()
        assertThat(rootFlowNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.SplashScreen)
        // Done by the signed out screen
        sessionStore.removeSession("@alice:example.com")
        runCurrent()
        // AGENT-PLATFORM: Spiral's sign-in takes no login params
        assertThat(rootFlowNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    private fun twoSessionsStore(setLatestSessionResult: (String) -> Unit) = InMemorySessionStore(
        // AGENT-PLATFORM: signed in; a refused token's notice holds every link until it is read (1.0.5, iOS Q9)
        initialList = listOf(
            aSessionData(sessionId = "@alice:example.com", isTokenValid = true),
            aSessionData(sessionId = "@bob:example.com", isTokenValid = true),
        ),
        setLatestSessionResult = setLatestSessionResult,
    )

    private fun aRoomLink() = PermalinkData.RoomLink(
        roomIdOrAlias = RoomIdOrAlias.Id(A_ROOM_ID),
        eventId = null,
        threadId = null,
        viaParameters = persistentListOf(),
    )

    // AGENT-PLATFORM: A12-3, the cold start's splash
    @Test
    fun `the root's splash target resolves to SpiralSplashNode, not Element's empty node`() = runTest {
        val rootFlowNode = createRootFlowNode(loginEntryPoint = FakeLoginEntryPoint())
        assertThat(rootFlowNode.resolve(RootFlowNode.NavTarget.SplashScreen, BuildContext.root(null))).isInstanceOf(SpiralSplashNode::class.java)
    }

    private fun aPermalinkIntent() = Intent(Intent.ACTION_VIEW, Uri.parse(A_PERMALINK))

    private fun TestScope.createRootFlowNode(
        loginEntryPoint: LoginEntryPoint,
        sessionStore: SessionStore = InMemorySessionStore(),
        permalinkParser: PermalinkParser = FakePermalinkParser(),
        permalinkSessionResolver: PermalinkSessionResolver = FakePermalinkSessionResolver(),
        deeplinkParser: DeeplinkParser = DeeplinkParser { null }, // AGENT-PLATFORM
        signedOutEntryPoint: SignedOutEntryPoint = FakeSignedOutEntryPoint(createNodeResult = { buildContext -> node(buildContext) {} }),
    ): RootFlowNode {
        val matrixSessionCache = MatrixSessionCache(
            authenticationService = FakeMatrixAuthenticationService(),
            syncOrchestratorFactory = FakeSyncOrchestratorFactory(),
            analyticsService = FakeAnalyticsService(),
            appMigrationRunner = FakeAppMigrationRunner(),
            activeRoomsHolder = FakeActiveRoomsHolder(), // AGENT-PLATFORM: a session's held rooms end with it
            roomLeaveWork = FakeRoomLeaveWork(), // AGENT-PLATFORM: and its left rooms
            spiralClientTasks = emptySet(), // AGENT-PLATFORM
        )
        val parentNode = FakeParentNode(
            graph = FakeNodeFactoriesBindings(
                mapOf(
                    NotLoggedInFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                        NotLoggedInFlowNode(
                            buildContext = buildContext,
                            plugins = plugins,
                            loginEntryPoint = loginEntryPoint,
                            imageLoaderHolder = FakeImageLoaderHolder(),
                            analyticsColdStartWatcher = FakeAnalyticsColdStartWatcher(),
                            featureFlagService = FakeFeatureFlagService(),
                            announcementService = FakeAnnouncementService(),
                        )
                    }
                )
            )
        )
        return RootFlowNode(
            buildContext = BuildContext(
                ancestryInfo = AncestryInfo.Child(anchor = parentNode),
                savedStateMap = null,
                customisations = NodeCustomisationDirectoryImpl(),
            ),
            plugins = emptyList(),
            sessionStore = sessionStore,
            navStateFlowFactory = RootNavStateFlowFactory(
                sessionStore = sessionStore,
                cacheService = FakeCacheService(),
                matrixSessionCache = matrixSessionCache,
                imageLoaderHolder = FakeImageLoaderHolder(),
                sessionPreferencesStoreFactory = FakeSessionPreferencesStoreFactory(),
            ),
            matrixSessionCache = matrixSessionCache,
            presenter = RootPresenter(
                crashDetectionPresenter = NotUsedPresenter(),
                rageshakeDetectionPresenter = NotUsedPresenter(),
                appErrorStateService = FakeAppErrorStateService(),
                analyticsService = FakeAnalyticsService(),
                sdkMetadata = FakeSdkMetadata("sha"),
            ),
            bugReportEntryPoint = FakeBugReportEntryPoint(),
            signedOutEntryPoint = signedOutEntryPoint,
            accountSelectEntryPoint = FakeAccountSelectEntryPoint(),
            intentResolver = IntentResolver(
                deeplinkParser = deeplinkParser, // AGENT-PLATFORM
                oAuthIntentResolver = FakeOAuthIntentResolver { null },
                permalinkParser = permalinkParser,
                shareIntentHandler = FakeShareIntentHandler(),
                spiralLinks = SpiralLinks("spiral.md"), // AGENT-PLATFORM
                identityPageReturns = { false },
            ),
            permalinkSessionResolver = permalinkSessionResolver,
            oAuthActionFlow = FakeOAuthActionFlow(),
            announcementService = FakeAnnouncementService(),
            analyticsService = FakeAnalyticsService(),
            analyticsColdStartWatcher = FakeAnalyticsColdStartWatcher(),
            incomingVerificationRequestObserver = IncomingVerificationRequestObserver(
                matrixSessionCache = matrixSessionCache,
                appForegroundStateService = FakeAppForegroundStateService(),
            ),
            appCoroutineScope = backgroundScope,
            shareEntryPoint = object : ShareEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    params: ShareEntryPoint.Params,
                    callback: ShareEntryPoint.Callback,
                ): Node = lambdaError()
            },
            // AGENT-PLATFORM
            pendingInviteStore = FakePendingInviteStore(),
            inviteLookupService = { lambdaError() },
            ownLinkBrowser = { lambdaError() },
            toastHelper = FakeToastHelper(),
            installReferrerAdoption = object : InstallReferrerAdoption {
                override suspend fun adopt() = Unit
                override suspend fun claimFirstLaunchHold() = false
            },
            spiralCatalogLinks = { lambdaError() },
            appClosed = FakeAppClosed(),
            keptForms = KeptForms(),
            phoneLinkRoute = SpiralPhoneLinkRoute(FakePhoneLinkAccounts(), sessionStore, {}),
            roomSelectEntryPoint = object : RoomSelectEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    params: RoomSelectEntryPoint.Params,
                    callback: RoomSelectEntryPoint.Callback,
                ): Node = lambdaError()
            },
        )
    }
}
