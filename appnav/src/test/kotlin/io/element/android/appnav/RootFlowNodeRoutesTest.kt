/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.appnav

import android.content.Intent
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.core.net.toUri
import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import com.bumble.appyx.core.plugin.plugins
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.appnav.di.SessionGraphFactory
import io.element.android.appnav.intent.FakePermalinkSessionResolver
import io.element.android.appnav.intent.IntentResolver
import io.element.android.appnav.room.RoomNavigationTarget
import io.element.android.appnav.root.RootNavStateFlowFactory
import io.element.android.appnav.root.RootPresenter
import io.element.android.appnav.session.MatrixSessionCache
import io.element.android.appnav.session.SyncOrchestrator
import io.element.android.appnav.spiral.SpiralNoticeAccountFlowNode
import io.element.android.appnav.spiral.SpiralNoticeFlowNode
import io.element.android.appnav.spiral.SpiralPhoneLinkRoute
import io.element.android.appnav.spiral.catalogueRoomTarget
import io.element.android.appnav.verification.IncomingVerificationRequestObserver
import io.element.android.features.agecheck.api.AgeClosedEntryPoint
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.features.announcement.test.FakeAnnouncementService
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.ftue.api.state.FtueState
import io.element.android.features.ftue.test.FakeFtueService
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.test.FakeHomeTabSelector
import io.element.android.features.links.api.InstallReferrerAdoption
import io.element.android.features.links.test.FakePendingInviteStore
import io.element.android.features.login.test.FakeLoginEntryPoint
import io.element.android.features.logout.api.LogoutEntryPoint
import io.element.android.features.migration.test.FakeAppMigrationRunner
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.features.preferences.api.CacheService
import io.element.android.features.preferences.api.PreferencesEntryPoint
import io.element.android.features.preferences.test.FakeCacheService
import io.element.android.features.preferences.test.FakePreferencesEntryPoint
import io.element.android.features.rageshake.test.FakeBugReportEntryPoint
import io.element.android.features.securebackup.api.SecureBackupEntryPoint
import io.element.android.features.share.api.ShareEntryPoint
import io.element.android.features.share.api.ShareIntentData
import io.element.android.features.share.test.FakeShareIntentHandler
import io.element.android.features.signedout.test.FakeSignedOutEntryPoint
import io.element.android.features.spiralaccount.api.SpiralAccountEntryPoint
import io.element.android.features.spiralcatalog.api.SpiralCatalogLinkTarget
import io.element.android.libraries.accountselect.test.FakeAccountSelectEntryPoint
import io.element.android.libraries.androidutils.browser.OwnLinkIntent
import io.element.android.libraries.androidutils.toast.FakeToastHelper
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.architecture.spiral.KeptForms
import io.element.android.libraries.architecture.waitForChildAttached
import io.element.android.libraries.deeplink.api.DeeplinkData
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID_2
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.FakeSdkMetadata
import io.element.android.libraries.matrix.test.auth.FakeMatrixAuthenticationService
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.matrix.test.room.FakeRoomLeaveWork
import io.element.android.libraries.matrixmedia.test.FakeImageLoaderHolder
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.test.FakeOAuthActionFlow
import io.element.android.libraries.oauth.test.FakeOAuthIntentResolver
import io.element.android.libraries.preferences.test.FakeSessionPreferencesStoreFactory
import io.element.android.libraries.roomselect.api.RoomSelectEntryPoint
import io.element.android.libraries.roomselect.api.RoomSelectMode
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.spiralcontacts.test.FakePhoneLinkAccounts
import io.element.android.libraries.spirallinks.InviteLookup
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.analytics.test.watchers.FakeAnalyticsColdStartWatcher
import io.element.android.services.apperror.test.FakeAppErrorStateService
import io.element.android.services.appnavstate.test.FakeActiveRoomsHolder
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.presenter.NotUsedPresenter
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import timber.log.Timber
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What the app's own routes do to the tabs. */
class RootFlowNodeRoutesTest : RobolectricTest() {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val selector = FakeHomeTabSelector(initialTab = HomeTab.Settings)
    private var shareCallback: ShareEntryPoint.Callback? = null
    private val pendingInviteStore = FakePendingInviteStore()
    private var inviteLookup: suspend (String) -> InviteLookup = { lambdaError() }
    private val openedPages = mutableListOf<String>()
    private val toastHelper = FakeToastHelper()
    private val installReferrerAdoption = FakeInstallReferrerAdoption()
    private val bob = UserId("@bob:spiral.md")
    private val carol = UserId("@carol:spiral.md")

    // I7c: what the catalogue says of a link's template, and the room pickers the links opened, with their callbacks
    private var catalogLinks: suspend (String) -> SpiralCatalogLinkTarget = { lambdaError() }

    // Which account a person's link opens in, with several (upstream's PermalinkSessionResolver)
    private var resolveForUser: (UserId, List<SessionId>) -> SessionId? = { _, _ -> lambdaError() }

    // age-signal-check.md § 3: whether the app is closed, what its screen asks for, and the account pages it opened
    private val appClosed = FakeAppClosed()
    private var closedCallback: AgeClosedEntryPoint.Callback? = null
    private val accountPages = mutableListOf<String>()
    private var accountPageCallback: SpiralAccountEntryPoint.Callback? = null
    private var signOutCallback: LogoutEntryPoint.Callback? = null
    private var secureBackupCallback: SecureBackupEntryPoint.Callback? = null
    private var oAuthAction: OAuthAction? = null
    private val oAuthActionFlow = FakeOAuthActionFlow()

    // 1.0.5: the forms of a chat a route from outside waits for
    private val keptForms = KeptForms()

    // ADR-0100: whose page a confirmed phone number comes from
    private val phoneLinkAccounts = FakePhoneLinkAccounts()
    private var phoneNow = 0.seconds
    private lateinit var phoneLinkRoute: SpiralPhoneLinkRoute
    private val closedPages = mutableListOf<String>()

    private val roomPickers = MutableStateFlow<List<Pair<RoomSelectEntryPoint.Params, RoomSelectEntryPoint.Callback>>>(emptyList())

    @Test
    fun `a share to one room opens it over Chats`() = runTest {
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        val sessionId = fixture.client.sessionId
        rootNode.backstack.push(RootFlowNode.NavTarget.IncomingShare(sessionId, ShareIntentData.PlainText("Hello")))
        runCurrent()
        shareCallback!!.onDone(sessionId, listOf(A_ROOM_ID))
        runCurrent()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        val stack = loggedInNode.stack()
        assertThat(stack.first()).isEqualTo(LoggedInFlowNode.NavTarget.Home)
        assertThat(stack.last()).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
        assertThat(stack).hasSize(2)
    }

    @Test
    fun `a share to one room opens it over a recovery key being set up, which stays`() = runTest {
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.SecureBackup())
        val sessionId = fixture.client.sessionId
        rootNode.backstack.push(RootFlowNode.NavTarget.IncomingShare(sessionId, ShareIntentData.PlainText("Hello")))
        runCurrent()
        shareCallback!!.onDone(sessionId, listOf(A_ROOM_ID))
        runCurrent()
        val stack = loggedInNode.stack()
        assertThat(stack.dropLast(1))
            .containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.SecureBackup())
            .inOrder()
        assertThat(stack.last()).isInstanceOf(LoggedInFlowNode.NavTarget.Room::class.java)
    }

    @Test
    fun `a notification of the session opens Chats`() = runTest {
        val (rootNode, loggedInNode, fixture) = createLoggedIn { DeeplinkData.Root(it.client.sessionId) }
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        rootNode.handleIntent(Intent(Intent.ACTION_VIEW))
        runCurrent()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(fixture.homeCallback).isNotNull()
    }

    // W2 § 3 and § 5.3: a link opened while nobody is signed in

    @Test
    fun `signed out, a person's link waits on the start screen and opens after the sign-in, over Chats`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        val loggedInNode = rootNode.signIn(sessionStore, fixture)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
    }

    @Test
    fun `signed out, a newer link replaces the stored one, and it opens once`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        rootNode.handleIntent(aView("spiral:///@carol"))
        runCurrent()
        val loggedInNode = rootNode.signIn(sessionStore, fixture)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(carol)).inOrder()
        val saved = rootNode.saveInstanceState { true }
        assertThat(saved).doesNotContainKey("spiral.pendingPermalink")
    }

    // ADR-0100 § 1: a phone number confirmed in the browser

    private val phonePage = LoggedInFlowNode.NavTarget.Settings(PreferencesEntryPoint.InitialTarget.PhoneNumber)

    private fun aPhoneLink(code: String = PHONE_CODE, nonce: String = PHONE_NONCE) = aView("https://spiral.md/phone/linked#code=$code&nonce=$nonce")

    @Test
    fun `a confirmed number goes to the account that asked, which comes on screen, and shows its page over what is there`() = runTest {
        val second = LoggedInFlowNodeFixture(this, selector, sessionId = A_SESSION_ID_2)
        val (rootNode, _, fixture) = createLoggedInWith(otherFixtures = listOf(second), extraSession = second)
        phoneLinkAccounts.byNonce[PHONE_NONCE] = A_SESSION_ID_2
        val link = backgroundScope.launch { rootNode.handleIntent(aPhoneLink()) }
        rootNode.backstack.elements.first { elements ->
            elements.any { (it.key.navTarget as? RootFlowNode.NavTarget.LoggedInFlow)?.sessionId == A_SESSION_ID_2 }
        }
        link.join()
        assertThat(second.phoneLinks.finished).containsExactly(PHONE_CODE)
        assertThat(fixture.phoneLinks.finished).isEmpty()
        assertThat(rootNode.loggedIn().stack().last()).isEqualTo(phonePage)
    }

    @Test
    fun `a page nobody here asked for goes with the account on screen, takes the person nowhere, and its refusal is said there`() = runTest {
        val second = LoggedInFlowNodeFixture(this, selector, sessionId = A_SESSION_ID_2)
        val (rootNode, _, fixture) = createLoggedInWith(otherFixtures = listOf(second), extraSession = second)
        val loggedInNode = rootNode.loggedIn()
        phoneLinkAccounts.byNonce["another".padEnd(43, '-')] = A_SESSION_ID_2
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        val shown = rootNode.stack()
        val answer = CompletableDeferred<PhoneLinkEnd?>()
        fixture.phoneLinks.unaskedResult = { answer.await() }
        rootNode.handleIntent(aPhoneLink())
        runCurrent()
        assertThat(phoneLinkRoute.notice.value).isNull()
        answer.complete(PhoneLinkEnd.OtherAccount)
        runCurrent()
        val first = checkNotNull(phoneLinkRoute.notice.value)
        assertThat(first.end).isEqualTo(PhoneLinkEnd.OtherAccount)
        // Another that ends the same is said again, and the first one's time doesn't take it away
        rootNode.handleIntent(aView("https://spiral.md/phone/linked#code=${PHONE_CODE.reversed()}"))
        runCurrent()
        assertThat(phoneLinkRoute.notice.value).isNotSameInstanceAs(first)
        phoneLinkRoute.onNoticeGone(first)
        assertThat(phoneLinkRoute.notice.value?.end).isEqualTo(PhoneLinkEnd.OtherAccount)
        phoneLinkRoute.onNoticeGone(checkNotNull(phoneLinkRoute.notice.value))
        assertThat(phoneLinkRoute.notice.value).isNull()

        assertThat(fixture.phoneLinks.unasked).containsExactly(PHONE_CODE, PHONE_CODE.reversed()).inOrder()
        assertThat(fixture.phoneLinks.finished + second.phoneLinks.finished + second.phoneLinks.unasked).isEmpty()
        assertThat(rootNode.stack()).isEqualTo(shown)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.CreateRoom).inOrder()
        assertThat(closedPages).isEmpty()
    }

    @Test
    fun `a page nobody here asked for whose number the server adds all the same is told of nowhere`() = runTest {
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        rootNode.handleIntent(aPhoneLink())
        runCurrent()
        assertThat(fixture.phoneLinks.unasked).containsExactly(PHONE_CODE)
        assertThat(phoneLinkRoute.notice.value).isNull()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `the number's page the person left for the browser isn't opened twice, and what else is on screen stays under it`() = runTest {
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        phoneLinkAccounts.byNonce[PHONE_NONCE] = fixture.client.sessionId
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        rootNode.handleIntent(aPhoneLink())
        rootNode.handleIntent(aPhoneLink())
        runCurrent()
        assertThat(loggedInNode.stack())
            .containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.CreateRoom, phonePage)
            .inOrder()
        // Whether the second is the same is for the one that sends them
        assertThat(fixture.phoneLinks.finished).containsExactly(PHONE_CODE, PHONE_CODE)
        assertThat(fixture.phoneLinks.unasked).isEmpty()
    }

    @Test
    fun `a cancelled page changes nothing on screen, and opens no browser`() = runTest {
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        rootNode.handleIntent(aView("https://spiral.md/phone/linked#result=cancelled&nonce=$PHONE_NONCE"))
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(fixture.phoneLinks.finished + fixture.phoneLinks.unasked).isEmpty()
        assertThat(openedPages).isEmpty()
    }

    @Test
    fun `the browser's page closes when it comes back, finished or cancelled, and no link of a stranger's closes it`() = runTest {
        val (rootNode, _, fixture) = createLoggedIn()
        phoneLinkAccounts.byNonce[PHONE_NONCE] = fixture.client.sessionId
        val stranger = PHONE_NONCE.reversed()
        for (tail in listOf("", "#result=cancelled", "#result=cancelled&nonce=$stranger", "#code=$PHONE_CODE", "#code=$PHONE_CODE&nonce=$stranger")) {
            rootNode.handleIntent(aView("https://spiral.md/phone/linked$tail"))
        }
        assertThat(closedPages).isEmpty()
        rootNode.handleIntent(aView("https://spiral.md/phone/linked#result=cancelled&nonce=$PHONE_NONCE"))
        rootNode.handleIntent(aPhoneLink())
        assertThat(closedPages).containsExactly(fixture.client.sessionId.value, fixture.client.sessionId.value)
    }

    @Test
    fun `signed out, a confirmed number waits for the sign-in beside a newer link, and is in no saved state`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aPhoneLink())
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        val saved = rootNode.saveInstanceState { true }
        assertThat(saved["spiral.pendingPermalink"]).isEqualTo(PermalinkData.UserLink(bob))
        assertThat(saved.toString()).doesNotContain(PHONE_CODE)
        assertThat(saved.toString()).doesNotContain(PHONE_NONCE)
        rootNode.signIn(sessionStore, fixture)
        runCurrent()
        assertThat(fixture.phoneLinks.unasked).containsExactly(PHONE_CODE)
    }

    @Test
    fun `a confirmed number held by the sign-out notice isn't dropped for a newer link`() = runTest {
        val second = LoggedInFlowNodeFixture(this, selector, sessionId = A_SESSION_ID_2)
        val (rootNode, sessionStore, fixture) = createLoggedInWith(otherFixtures = listOf(second), extraSession = second)
        sessionStore.updateData(aSessionData(sessionId = second.client.sessionId.value, isTokenValid = false))
        runCurrent()
        val held = backgroundScope.launch { rootNode.handleIntent(aPhoneLink()) }
        backgroundScope.launch { rootNode.handleIntent(aView("spiral:///@carol")) }
        runCurrent()
        assertThat(fixture.phoneLinks.finished + fixture.phoneLinks.unasked).isEmpty()
        // OK on the notice
        sessionStore.removeSession(second.client.sessionId.value)
        held.join()
        assertThat(fixture.phoneLinks.unasked).containsExactly(PHONE_CODE)
    }

    @Test
    fun `a confirmed number is sent at once while a chat keeps a form, and only its page waits`() = runTest {
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        phoneLinkAccounts.byNonce[PHONE_NONCE] = fixture.client.sessionId
        val form = Any()
        keptForms.hold(form, true)
        val held = backgroundScope.launch { rootNode.handleIntent(aPhoneLink()) }
        runCurrent()
        assertThat(fixture.phoneLinks.finished).containsExactly(PHONE_CODE)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        keptForms.hold(form, false)
        held.join()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, phonePage).inOrder()
    }

    @Test
    fun `a number confirmed before the sign-in is sent before the first run is over, which goes on, and its refusal is said over it`() = runTest {
        val ftue = FakeFtueService()
        val (rootNode, sessionStore, fixture) = createSignedOut(ftue = ftue)
        fixture.phoneLinks.unaskedResult = { PhoneLinkEnd.Expired }
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        rootNode.handleIntent(aPhoneLink())
        runCurrent()
        phoneNow += 9.minutes
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        assertThat(fixture.phoneLinks.unasked).containsExactly(PHONE_CODE)
        assertThat(phoneLinkRoute.notice.value?.end).isEqualTo(PhoneLinkEnd.Expired)
        ftue.state.value = FtueState.Complete
        // The other link goes on; the number's page doesn't come
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it == LoggedInFlowNode.NavTarget.UserProfile(bob) }
        assertThat(loggedInNode.stack()).doesNotContain(phonePage)
    }

    @Test
    fun `whoever signs in once a code is dead hears nothing of it`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aPhoneLink())
        runCurrent()
        phoneNow += 10.minutes
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        assertThat(fixture.phoneLinks.finished + fixture.phoneLinks.unasked).isEmpty()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `a confirmed number that waits for a sign-in goes when the app closes`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aPhoneLink())
        runCurrent()
        appClosed.close()
        runCurrent()
        appClosed.open()
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        assertThat(fixture.phoneLinks.finished + fixture.phoneLinks.unasked).isEmpty()
    }

    @Test
    fun `neither the code nor the nonce is ever in the log`() = runTest {
        val lines = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += "$tag $message ${t?.stackTraceToString().orEmpty()}"
            }
        }
        Timber.plant(tree)
        try {
            val (rootNode, _, _) = createLoggedIn()
            rootNode.handleIntent(aPhoneLink())
            runCurrent()
            rootNode.saveInstanceState { true }
        } finally {
            Timber.uproot(tree)
        }
        assertThat(lines).isNotEmpty()
        assertThat(lines.filter { PHONE_CODE in it || PHONE_NONCE in it }).isEmpty()
    }

    // W2 § 11 rule 9: the invitation Play carries across the install

    @Test
    fun `the first launch waits for Play's answer before the start screen`() = runTest {
        val answer = CompletableDeferred<Unit>()
        installReferrerAdoption.adopt = { answer.await() }
        val (rootNode, _, _) = createSignedOut()
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.SplashScreen)
        answer.complete(Unit)
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    @Test
    fun `and no longer than 700 ms`() = runTest {
        installReferrerAdoption.adopt = { awaitCancellation() }
        val (rootNode, _, _) = createSignedOut()
        advanceTimeBy(699)
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.SplashScreen)
        advanceTimeBy(2)
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    @Test
    fun `an answer after 700 ms still reaches the start screen`() = runTest {
        installReferrerAdoption.adopt = {
            delay(1_000)
            pendingInviteStore.open("Qz8Hf72Kd91")
        }
        val (rootNode, _, _) = createSignedOut()
        advanceTimeBy(701)
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        assertThat(pendingInviteStore.openedTokens).isEmpty()
        advanceTimeBy(300)
        runCurrent()
        assertThat(pendingInviteStore.openedTokens).containsExactly("Qz8Hf72Kd91")
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    @Test
    fun `a later launch asks Play again but doesn't wait for it`() = runTest {
        installReferrerAdoption.adopt = { awaitCancellation() }
        installReferrerAdoption.isFirstLaunch = false
        val (rootNode, _, _) = createSignedOut()
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        assertThat(installReferrerAdoption.adoptions).isEqualTo(1)
    }

    @Test
    fun `a signed-in start neither waits nor asks about the first launch`() = runTest {
        installReferrerAdoption.adopt = { awaitCancellation() }
        val (rootNode, _, _) = createLoggedIn()
        assertThat(rootNode.backstack.activeElement).isInstanceOf(RootFlowNode.NavTarget.LoggedInFlow::class.java)
        assertThat(installReferrerAdoption.claims).isEqualTo(0)
    }

    @Test
    fun `a sign-out after a signed-in start neither waits for Play nor takes the first launch's hold`() = runTest {
        installReferrerAdoption.adopt = { awaitCancellation() }
        val fixture = LoggedInFlowNodeFixture(this, selector)
        val sessionId = fixture.client.sessionId.value
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = sessionId, isTokenValid = true)),
            setLatestSessionResult = {},
        )
        val rootNode = createRootFlowNode(fixture, sessionStore) { null }
        rootNode.parentNodeTestHelper()
        runCurrent()
        rootNode.waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.LoggedInFlow }
        sessionStore.removeSession(sessionId)
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        assertThat(installReferrerAdoption.claims).isEqualTo(0)
    }

    @Test
    fun `an adoption that fails doesn't keep the start screen away`() = runTest {
        installReferrerAdoption.adopt = { error("disk") }
        val (rootNode, _, _) = createSignedOut()
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    @Test
    fun `signed out, a link doesn't start a sign-in in progress again`() = runTest {
        val (rootNode, _, _) = createSignedOut()
        runCurrent()
        val loginElement = rootNode.backstack.elements.value.single { it.key.navTarget is RootFlowNode.NavTarget.NotLoggedInFlow }
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        assertThat(rootNode.backstack.elements.value.single { it.key.navTarget is RootFlowNode.NavTarget.NotLoggedInFlow }.key)
            .isEqualTo(loginElement.key)
    }

    @Test
    fun `the stored link is in the saved state, and a new process opens it after the sign-in`() = runTest {
        val (rootNode, _, _) = createSignedOut()
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        val saved = rootNode.saveInstanceState { true }
        assertThat(saved["spiral.pendingPermalink"]).isEqualTo(PermalinkData.UserLink(bob))

        val (restored, sessionStore, fixture) = createSignedOut(savedState = saved)
        runCurrent()
        val loggedInNode = restored.signIn(sessionStore, fixture)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
    }

    @Test
    fun `signed out, an invitation is stored first, and the start screen shows`() = runTest {
        val (rootNode, _, _) = createSignedOut()
        rootNode.handleIntent(aView("https://spiral.md/join/Qz8Hf72Kd91"))
        runCurrent()
        assertThat(pendingInviteStore.openedTokens).containsExactly("Qz8Hf72Kd91")
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    @Test
    fun `the first run finishes before the stored link opens`() = runTest {
        val ftue = FakeFtueService()
        val (rootNode, sessionStore, fixture) = createSignedOut(ftue = ftue)
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        assertThat(loggedInNode.stack()).doesNotContain(LoggedInFlowNode.NavTarget.UserProfile(bob))
        ftue.state.value = FtueState.Complete
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it is LoggedInFlowNode.NavTarget.UserProfile }
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
    }

    @Test
    fun `a session that ends before Home takes its link along, and the next one opens nothing`() = runTest {
        val ftue = FakeFtueService()
        val (rootNode, sessionStore, fixture) = createSignedOut(ftue = ftue)
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        sessionStore.removeSession(fixture.client.sessionId.value)
        runCurrent()
        assertThat(rootNode.saveInstanceState { true }).doesNotContainKey("spiral.pendingPermalink")
        ftue.state.value = FtueState.Complete
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `a session that is refused takes its link along`() = runTest {
        val ftue = FakeFtueService()
        val (rootNode, sessionStore, fixture) = createSignedOut(ftue = ftue)
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        sessionStore.addSession(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = false))
        runCurrent()
        assertThat(rootNode.saveInstanceState { true }).doesNotContainKey("spiral.pendingPermalink")
    }

    /**
     * 1.0.5 (iOS Q9), the routing this lane relies on and didn't change: a refused token puts the root on the splash, so the account's
     * screens leave from under the signed-out page; once the session is removed (what the page's OK does), the root goes to the sign-in.
     */
    @Test
    fun `a refused token leaves only the splash, and once the session is removed the sign-in`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        sessionStore.addSession(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = false))
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SplashScreen)
        sessionStore.removeSession(fixture.client.sessionId.value)
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    // 1.0.5 (iOS Q9, `3fc70f2f4d`): a link waits while the server's sign-out is told, then opens in what is left

    @Test
    fun `a link that comes while the server's sign-out is told waits for OK, then for the next sign-in`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        sessionStore.updateData(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = false))
        runCurrent()
        val link = backgroundScope.launch { rootNode.handleIntent(aView("https://spiral.md/@bob")) }
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SplashScreen)
        // OK on the notice
        sessionStore.removeSession(fixture.client.sessionId.value)
        runCurrent()
        assertThat(link.isCompleted).isTrue()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.NotLoggedInFlow)
        assertThat(rootNode.saveInstanceState { true }["spiral.pendingPermalink"]).isEqualTo(PermalinkData.UserLink(bob))
        val loggedInNode = rootNode.signIn(sessionStore, fixture)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
    }

    @Test
    fun `with two accounts, a link waits while the other's sign-out is told, then opens in the account left`() = runTest {
        val second = LoggedInFlowNodeFixture(this, selector, sessionId = A_SESSION_ID_2)
        val (rootNode, sessionStore, fixture) = createLoggedInWith(otherFixtures = listOf(second), extraSession = second)
        val loggedInNode = rootNode.loggedIn()
        // Before the change the two accounts were asked, and the first one had a chat with Bob
        resolveForUser = { _, _ -> fixture.client.sessionId }
        sessionStore.updateData(aSessionData(sessionId = second.client.sessionId.value, isTokenValid = false))
        runCurrent()
        backgroundScope.launch { rootNode.handleIntent(aView("https://spiral.md/@bob")) }
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        // OK on the notice
        sessionStore.removeSession(second.client.sessionId.value)
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it is LoggedInFlowNode.NavTarget.UserProfile }
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
    }

    @Test
    fun `a share waits while the server's sign-out is told too`() = runTest {
        val (rootNode, loggedInNode, second) = createWithOtherRefused()
        backgroundScope.launch { rootNode.handleIntent(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "Hello")) }
        runCurrent()
        assertThat(rootNode.stack().filterIsInstance<RootFlowNode.NavTarget.IncomingShare>()).isEmpty()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        second.removeSession()
        runCurrent()
        assertThat(rootNode.stack().filterIsInstance<RootFlowNode.NavTarget.IncomingShare>()).hasSize(1)
    }

    @Test
    fun `a post's link waits while the server's sign-out is told too`() = runTest {
        val (rootNode, loggedInNode, second) = createWithOtherRefused()
        backgroundScope.launch { rootNode.handleIntent(aView("spiral:///feed/$FEED_POST")) }
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        second.removeSession()
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post(FEED_POST)))
            .inOrder()
    }

    /** Two accounts, the second one's token refused: its notice is up over the first. Its OK is the returned call. */
    private suspend fun TestScope.createWithOtherRefused(): Triple<RootFlowNode, LoggedInFlowNode, OkOnNotice> {
        val second = LoggedInFlowNodeFixture(this, selector, sessionId = A_SESSION_ID_2)
        val (rootNode, sessionStore, _) = createLoggedInWith(otherFixtures = listOf(second), extraSession = second)
        val loggedInNode = rootNode.loggedIn()
        sessionStore.updateData(aSessionData(sessionId = second.client.sessionId.value, isTokenValid = false))
        runCurrent()
        return Triple(rootNode, loggedInNode, OkOnNotice { sessionStore.removeSession(second.client.sessionId.value) })
    }

    private fun interface OkOnNotice {
        suspend fun removeSession()
    }

    @Test
    fun `with two links held by the notice, only the newer opens after OK`() = runTest {
        val second = LoggedInFlowNodeFixture(this, selector, sessionId = A_SESSION_ID_2)
        val (rootNode, sessionStore, _) = createLoggedInWith(otherFixtures = listOf(second), extraSession = second)
        val loggedInNode = rootNode.loggedIn()
        sessionStore.updateData(aSessionData(sessionId = second.client.sessionId.value, isTokenValid = false))
        runCurrent()
        val older = backgroundScope.launch { rootNode.handleIntent(aView("https://spiral.md/@bob")) }
        backgroundScope.launch { rootNode.handleIntent(aView("spiral:///@carol")) }
        runCurrent()
        sessionStore.removeSession(second.client.sessionId.value)
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it is LoggedInFlowNode.NavTarget.UserProfile }
        runCurrent()
        assertThat(older.isCompleted).isTrue()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(carol)).inOrder()
    }

    @Test
    fun `a notification tap under the notice waits, and opens nothing once its account is gone`() = runTest {
        val (rootNode, sessionStore, fixture) = createWithAccount(deeplink = { DeeplinkData.Root(it.client.sessionId) })
        runCurrent()
        rootNode.loggedIn()
        sessionStore.updateData(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = false))
        runCurrent()
        val tap = backgroundScope.launch { rootNode.handleIntent(Intent(Intent.ACTION_VIEW)) }
        runCurrent()
        assertThat(tap.isCompleted).isFalse()
        // OK on the notice
        sessionStore.removeSession(fixture.client.sessionId.value)
        runCurrent()
        assertThat(tap.isCompleted).isTrue()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    @Test
    fun `the way back from the browser's sign-in is never held by the notice`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        sessionStore.updateData(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = false))
        runCurrent()
        val posted = mutableListOf<OAuthAction?>()
        backgroundScope.launch { oAuthActionFlow.collect { posted += it } }
        oAuthAction = OAuthAction.Success("io.element.android:/?code=a")
        rootNode.handleIntent(Intent(Intent.ACTION_VIEW))
        runCurrent()
        assertThat(posted).containsExactly(oAuthAction)
    }

    // 1.0.5 (iOS `75c427dfeb`): a route from outside waits only behind a form a chat keeps (Report a message, the recovery key or reset
    // of this session's verification); the chat side, which forms hold it, is in ChatFormsKeptFromRoutesTest

    @Test
    fun `a notification tap for another chat waits behind a kept form, which stays, and opens the chat once it closes`() = runTest {
        val (rootNode, loggedInNode, _) = createLoggedIn { DeeplinkData.Room(it.client.sessionId, A_ROOM_ID, null, null) }
        val openChat = LoggedInFlowNode.NavTarget.Room(A_ROOM_ID_2.toRoomIdOrAlias())
        loggedInNode.backstack.push(openChat)
        keptForms.hold("report", isHeld = true)
        val tap = backgroundScope.launch { rootNode.handleIntent(Intent(Intent.ACTION_VIEW)) }
        runCurrent()
        assertThat(tap.isCompleted).isFalse()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, openChat).inOrder()

        // The report sent or cancelled
        keptForms.hold("report", isHeld = false)
        runCurrent()
        assertThat(tap.isCompleted).isTrue()
        val stack = loggedInNode.stack()
        assertThat(stack.first()).isEqualTo(LoggedInFlowNode.NavTarget.Home)
        assertThat((stack.last() as LoggedInFlowNode.NavTarget.Room).roomIdOrAlias).isEqualTo(A_ROOM_ID.toRoomIdOrAlias())
        assertThat(stack).doesNotContain(openChat)
    }

    @Test
    fun `a link waits behind a kept form, and of two that waited only the newer opens`() = runTest {
        val (rootNode, loggedInNode, _) = createLoggedIn()
        keptForms.hold("recovery key", isHeld = true)
        val older = backgroundScope.launch { rootNode.handleIntent(aView("https://spiral.md/@bob")) }
        backgroundScope.launch { rootNode.handleIntent(aView("spiral:///@carol")) }
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)

        keptForms.hold("recovery key", isHeld = false)
        runCurrent()
        assertThat(older.isCompleted).isTrue()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(carol)).inOrder()
    }

    @Test
    fun `a tap that waited behind a kept form waits again for the sign-out notice, and opens nothing once its account is gone`() = runTest {
        val (rootNode, sessionStore, fixture) = createWithAccount(deeplink = { DeeplinkData.Room(it.client.sessionId, A_ROOM_ID, null, null) })
        runCurrent()
        rootNode.loggedIn()
        keptForms.hold("report", isHeld = true)
        val tap = backgroundScope.launch { rootNode.handleIntent(Intent(Intent.ACTION_VIEW)) }
        runCurrent()
        // Signed out from another device: the notice comes, and the chat's flow goes with its report
        sessionStore.updateData(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = false))
        keptForms.hold("report", isHeld = false)
        runCurrent()
        assertThat(tap.isCompleted).isFalse()

        // OK on the notice
        sessionStore.removeSession(fixture.client.sessionId.value)
        runCurrent()
        assertThat(tap.isCompleted).isTrue()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.NotLoggedInFlow)
    }

    @Test
    fun `a page of the site and the browser sign-in's way back never wait for a kept form`() = runTest {
        val (rootNode, _, _) = createLoggedIn()
        keptForms.hold("report", isHeld = true)
        val posted = mutableListOf<OAuthAction?>()
        backgroundScope.launch { oAuthActionFlow.collect { posted += it } }
        val page = backgroundScope.launch { rootNode.handleIntent(aView("https://spiral.md/catalog/")) }
        runCurrent()
        assertThat(page.isCompleted).isTrue()
        assertThat(openedPages).containsExactly("https://spiral.md/catalog/")

        oAuthAction = OAuthAction.Success("io.element.android:/?code=a")
        val back = backgroundScope.launch { rootNode.handleIntent(Intent(Intent.ACTION_VIEW)) }
        runCurrent()
        assertThat(back.isCompleted).isTrue()
        assertThat(posted.filterNotNull()).containsExactly(oAuthAction)
    }

    @Test
    fun `with no kept form a notification tap replaces the open chat at once`() = runTest {
        val (rootNode, loggedInNode, _) = createLoggedIn { DeeplinkData.Room(it.client.sessionId, A_ROOM_ID, null, null) }
        val openChat = LoggedInFlowNode.NavTarget.Room(A_ROOM_ID_2.toRoomIdOrAlias())
        loggedInNode.backstack.push(openChat)
        rootNode.handleIntent(Intent(Intent.ACTION_VIEW))
        runCurrent()
        assertThat(loggedInNode.stack()).doesNotContain(openChat)
        assertThat((loggedInNode.stack().last() as LoggedInFlowNode.NavTarget.Room).roomIdOrAlias).isEqualTo(A_ROOM_ID.toRoomIdOrAlias())
    }

    @Test
    fun `restored with a session during the first run, the stored link opens when it is over`() = runTest {
        val ftue = FakeFtueService()
        val (rootNode, sessionStore, fixture) = createSignedOut(ftue = ftue)
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        val saved = rootNode.saveInstanceState { true }
        assertThat(saved["spiral.pendingPermalink"]).isEqualTo(PermalinkData.UserLink(bob))

        val restoredFixture = LoggedInFlowNodeFixture(this, selector)
        val restored = createRootFlowNode(restoredFixture, sessionStore, saved) { null }
        restored.parentNodeTestHelper()
        val loggedInNode = restored
            .waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.LoggedInFlow }
            .attachSession()
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it is LoggedInFlowNode.NavTarget.UserProfile }
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
    }

    // W2 § 4.4: signed in, an invitation takes no seat

    @Test
    fun `signed in, an invitation opens the inviter's profile and stores nothing`() = runTest {
        inviteLookup = { InviteLookup.Valid(InviteLookup.Inviter("Bob", bob.value)) }
        pendingInviteStore.isSignedIn = true
        val (rootNode, loggedInNode, _) = createLoggedIn()
        rootNode.handleIntent(aView("spiral://join/Qz8Hf72Kd91"))
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
        assertThat(pendingInviteStore.openedTokens).isEmpty()
    }

    @Test
    fun `signed in, a dead invitation or a campaign's says that the person is here already`() = runTest {
        pendingInviteStore.isSignedIn = true
        val (rootNode, loggedInNode, _) = createLoggedIn()
        for (answer in listOf(InviteLookup.Dead.UsedUp, InviteLookup.Valid(inviter = null))) {
            inviteLookup = { answer }
            rootNode.handleIntent(aView("https://spiral.md/join/Qz8Hf72Kd91"))
            runCurrent()
        }
        assertThat(toastHelper.shownToasts).containsExactly(
            SpiralStrings.invite_link_opened_while_signed_in,
            SpiralStrings.invite_link_opened_while_signed_in,
        )
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `signed in, an invitation that couldn't be checked is an error`() = runTest {
        pendingInviteStore.isSignedIn = true
        inviteLookup = { InviteLookup.Failed }
        val (rootNode, loggedInNode, _) = createLoggedIn()
        rootNode.handleIntent(aView("https://spiral.md/join/Qz8Hf72Kd91"))
        runCurrent()
        assertThat(toastHelper.shownToasts).containsExactly(CommonStrings.error_unknown)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    // W2 § 5.5 and § 5.6

    @Test
    fun `a page of our host the app can't open goes to a named browser, and nothing opens here`() = runTest {
        val (rootNode, loggedInNode, _) = createLoggedIn()
        for (url in listOf("https://spiral.md/@Alice", "https://spiral.md/join/abc", "https://spiral.md/catalog/")) {
            rootNode.handleIntent(aView(url))
        }
        runCurrent()
        assertThat(openedPages).containsExactly(
            "https://spiral.md/@Alice",
            "https://spiral.md/join/abc",
            "https://spiral.md/catalog/",
        ).inOrder()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    // A21 F3: a post from a link, over Latest

    @Test
    fun `a link to a post opens it over Latest, whatever was open, Back lands on Latest, and a second link pushes nothing`() = runTest {
        val (rootNode, loggedInNode, _) = createLoggedIn()
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        val post = LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post(FEED_POST))
        rootNode.handleIntent(aView("https://spiral.md/feed/01933F2A-7C2E-7B44-9A51-3F1E2D4C5B01"))
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, post).inOrder()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Feed)
        rootNode.handleIntent(aView("spiral:///feed/$FEED_POST"))
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, post).inOrder()
        loggedInNode.backstack.pop()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Feed)
        assertThat(openedPages).isEmpty()
    }

    @Test
    fun `a link to a post tapped inside the app opens over the page the person is on`() = runTest {
        val (rootNode, loggedInNode, _) = createLoggedIn()
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.CreateRoom)
        rootNode.handleIntent(aView("https://spiral.md/feed/$FEED_POST").putExtra(OwnLinkIntent.EXTRA_FROM_INSIDE, true))
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(
            LoggedInFlowNode.NavTarget.Home,
            LoggedInFlowNode.NavTarget.CreateRoom,
            LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post(FEED_POST)),
        ).inOrder()
    }

    // W12 § 9, W2 § 5.3: a post's link while nobody is signed in waits in the one slot

    @Test
    fun `signed out, a link to a post waits on the start screen and opens over Latest after the sign-in`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("spiral:///feed/$FEED_POST"))
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        assertThat(openedPages).isEmpty()
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it is LoggedInFlowNode.NavTarget.Feed }
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post(FEED_POST)))
            .inOrder()
        assertThat(selector.selected.value).isEqualTo(HomeTab.Feed)
        assertThat(rootNode.saveInstanceState { true }).doesNotContainKey("spiral.pendingFeedPost")
    }

    @Test
    fun `a session that ends before Home takes a post's link along too, and the next one opens nothing`() = runTest {
        val ftue = FakeFtueService()
        val (rootNode, sessionStore, fixture) = createSignedOut(ftue = ftue)
        rootNode.handleIntent(aView("spiral:///feed/$FEED_POST"))
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        sessionStore.removeSession(fixture.client.sessionId.value)
        runCurrent()
        assertThat(rootNode.saveInstanceState { true }).doesNotContainKey("spiral.pendingFeedPost")
        ftue.state.value = FtueState.Complete
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `signed out, the newer of a post's link and a person's wins, and the post's is in the saved state`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("spiral:///feed/$FEED_POST"))
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        assertThat(rootNode.saveInstanceState { true }).doesNotContainKey("spiral.pendingFeedPost")
        rootNode.handleIntent(aView("spiral:///feed/$FEED_POST"))
        runCurrent()
        val saved = rootNode.saveInstanceState { true }
        assertThat(saved).doesNotContainKey("spiral.pendingPermalink")
        assertThat(saved["spiral.pendingFeedPost"]).isEqualTo(FEED_POST)

        val (restored, restoredStore, restoredFixture) = createSignedOut(savedState = saved)
        runCurrent()
        val loggedInNode = restored.addSessionAndAttach(restoredStore, restoredFixture)
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it is LoggedInFlowNode.NavTarget.Feed }
        assertThat(loggedInNode.stack()).doesNotContain(LoggedInFlowNode.NavTarget.UserProfile(bob))
        assertThat(loggedInNode.stack().last()).isEqualTo(LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post(FEED_POST)))
    }

    // I7 rows 23 and 24: a link to a template of the catalogue (§ 5)

    @Test
    fun `a catalogue link in either form asks which chat, then opens the chosen one with the catalogue on its template`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        val sessionId = fixture.client.sessionId
        for ((index, url) in listOf("https://spiral.md/catalog/dots", "spiral:///catalog/dots").withIndex()) {
            rootNode.handleIntent(aView(url))
            val (params, callback) = awaitRoomPicker(index + 1)
            assertThat(params.sessionId).isEqualTo(sessionId)
            assertThat(params.maxNumberOfRooms).isEqualTo(1)
            assertThat((params.mode as RoomSelectMode.Spiral).confirmRes).isEqualTo(CommonStrings.action_continue)
            callback.onRoomSelected(sessionId, listOf(A_ROOM_ID))
            loggedInNode.awaitRoomOnTop(A_ROOM_ID, catalogueRoomTarget("dots"))
            assertThat(rootNode.backstack.activeElement).isInstanceOf(RootFlowNode.NavTarget.LoggedInFlow::class.java)
        }
        assertThat(openedPages).isEmpty()
        assertThat(toastHelper.shownToasts).isEmpty()
    }

    @Test
    fun `the room the link opens carries its template, unlike the room alone`() {
        assertThat(catalogueRoomTarget("dots")).isNotEqualTo(RoomNavigationTarget.Root())
        assertThat(catalogueRoomTarget("dots")).isNotEqualTo(catalogueRoomTarget("later"))
        assertThat(catalogueRoomTarget("dots")).isEqualTo(catalogueRoomTarget("dots"))
    }

    @Test
    fun `Cancel in the room picker opens nothing`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, loggedInNode, _) = createLoggedIn()
        rootNode.handleIntent(aView("spiral:///catalog/dots"))
        awaitRoomPicker(1).second.onCancel()
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isInstanceOf(RootFlowNode.NavTarget.LoggedInFlow::class.java)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `a template the catalogue doesn't list, one that needs a newer app, or a catalogue that can't be fetched says so and asks nothing`() = runTest {
        catalogLinks = { id ->
            when (id) {
                "tpl-dots" -> SpiralCatalogLinkTarget.NotInCatalogue
                "later" -> SpiralCatalogLinkTarget.NeedsUpdate
                else -> SpiralCatalogLinkTarget.Failed
            }
        }
        val (rootNode, loggedInNode, _) = createLoggedIn()
        for (url in listOf("https://spiral.md/catalog/tpl-dots", "spiral:///catalog/later", "https://spiral.md/catalog/dots")) {
            rootNode.handleIntent(aView(url))
            runCurrent()
        }
        assertThat(toastHelper.shownToasts).containsExactly(
            SpiralStrings.screen_room_interactive_post_link_not_in_catalogue,
            SpiralStrings.screen_room_interactive_post_link_needs_update,
            CommonStrings.error_unknown,
        ).inOrder()
        assertThat(roomPickers.value).isEmpty()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(openedPages).isEmpty()
    }

    @Test
    fun `signed out, a catalogue link waits on the start screen and asks which chat after the sign-in`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("spiral:///catalog/dots"))
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        assertThat(roomPickers.value).isEmpty()
        assertThat(openedPages).isEmpty()
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        val (params, callback) = awaitRoomPicker(1)
        assertThat(params.sessionId).isEqualTo(fixture.client.sessionId)
        callback.onRoomSelected(fixture.client.sessionId, listOf(A_ROOM_ID))
        loggedInNode.awaitRoomOnTop(A_ROOM_ID, catalogueRoomTarget("dots"))
        // Run once: nothing is left to run again
        assertThat(roomPickers.value).hasSize(1)
    }

    @Test
    fun `the stored catalogue link survives a new process, and asks which chat after the sign-in`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, _, _) = createSignedOut()
        rootNode.handleIntent(aView("https://spiral.md/catalog/dots"))
        runCurrent()
        val saved = rootNode.saveInstanceState { true }

        val (restored, sessionStore, fixture) = createSignedOut(savedState = saved)
        runCurrent()
        val loggedInNode = restored.addSessionAndAttach(sessionStore, fixture)
        awaitRoomPicker(1).second.onRoomSelected(fixture.client.sessionId, listOf(A_ROOM_ID))
        loggedInNode.awaitRoomOnTop(A_ROOM_ID, catalogueRoomTarget("dots"))
    }

    @Test
    fun `signed out, a person's link after a catalogue link takes the one slot`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("spiral:///catalog/dots"))
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        val loggedInNode = rootNode.signIn(sessionStore, fixture)
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
        assertThat(roomPickers.value).isEmpty()
    }

    @Test
    fun `signed out, a catalogue link after a person's link takes the one slot`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        rootNode.handleIntent(aView("spiral:///catalog/dots"))
        runCurrent()
        assertThat(rootNode.saveInstanceState { true }).doesNotContainKey("spiral.pendingPermalink")
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        awaitRoomPicker(1)
        assertThat(loggedInNode.stack()).doesNotContain(LoggedInFlowNode.NavTarget.UserProfile(bob))
    }

    @Test
    fun `signed out, a post's link after a catalogue link takes the one slot`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("spiral:///catalog/dots"))
        rootNode.handleIntent(aView("spiral:///feed/$FEED_POST"))
        runCurrent()
        assertThat(rootNode.saveInstanceState { true }).doesNotContainKey("spiral.pendingCatalogTemplate")
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it is LoggedInFlowNode.NavTarget.Feed }
        runCurrent()
        assertThat(roomPickers.value).isEmpty()
    }

    @Test
    fun `signed out, a catalogue link after a post's link takes the one slot`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("spiral:///feed/$FEED_POST"))
        rootNode.handleIntent(aView("spiral:///catalog/dots"))
        runCurrent()
        assertThat(rootNode.saveInstanceState { true }).doesNotContainKey("spiral.pendingFeedPost")
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        awaitRoomPicker(1)
        runCurrent()
        assertThat(loggedInNode.stack()).doesNotContain(LoggedInFlowNode.NavTarget.Feed(FeedTarget.Post(FEED_POST)))
    }

    @Test
    fun `a second catalogue link while the room picker is up replaces it, so one choice opens one room`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        val sessionId = fixture.client.sessionId
        rootNode.handleIntent(aView("spiral:///catalog/dots"))
        awaitRoomPicker(1)
        rootNode.handleIntent(aView("https://spiral.md/catalog/later"))
        val (_, callback) = awaitRoomPicker(2)
        runCurrent()
        assertThat(rootNode.livePickers()).containsExactly(RootFlowNode.NavTarget.CatalogueRoomSelect(sessionId, "later"))
        callback.onRoomSelected(sessionId, listOf(A_ROOM_ID))
        loggedInNode.awaitRoomOnTop(A_ROOM_ID, catalogueRoomTarget("later"))
        runCurrent()
        assertThat(rootNode.livePickers()).isEmpty()
        assertThat(rootNode.backstack.activeElement).isInstanceOf(RootFlowNode.NavTarget.LoggedInFlow::class.java)
    }

    @Test
    fun `a session that ends before Home takes a catalogue link along, and the next one asks nothing`() = runTest {
        catalogLinks = { SpiralCatalogLinkTarget.Template(it) }
        val ftue = FakeFtueService()
        val (rootNode, sessionStore, fixture) = createSignedOut(ftue = ftue)
        rootNode.handleIntent(aView("spiral:///catalog/dots"))
        runCurrent()
        rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        sessionStore.removeSession(fixture.client.sessionId.value)
        runCurrent()
        ftue.state.value = FtueState.Complete
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        assertThat(roomPickers.value).isEmpty()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `a hostile intent opens nothing`() = runTest {
        val (rootNode, loggedInNode, _) = createLoggedIn()
        for (url in listOf(
            "https://matrix.to/#/!room:matrix.org",
            "https://app.element.io/#/room/!room:spiral.md",
            "https://evil.example/@bob",
            "http://spiral.md/@bob",
            "https://other.spiral.md/@bob",
            "spiral://phrase-changed?result=changed",
            "spiral://google-linked?result=linked",
            "spiral://google-linked?result=linked&nonce=2xtKImuvMg2MXo6288fS38BAfc7oakLkkhzTCCv2g80",
            "element://user/@bob:spiral.md",
        )) {
            rootNode.handleIntent(aView(url))
        }
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(openedPages).isEmpty()
        assertThat(toastHelper.shownToasts).isEmpty()
    }

    /**
     * The premise of the Security flows' stop rule: each of these takes the signed-in screens, and so Security's flow with its composition, away. The
     * pages' own stop is proven in `SecurityPresenterTest`; sign-out is
     * `a sign-out after a signed-in start neither waits for Play nor takes the first launch's hold`, which ends on the start screen.
     */
    @Test
    fun `clearing the cache replaces the signed-in screens of the session with new ones`() = runTest {
        val cleared = MutableSharedFlow<SessionId>()
        val (rootNode, _, fixture) = createLoggedInWith(FakeCacheService(cleared))
        val before = rootNode.backstack.activeElement
        assertThat(before).isInstanceOf(RootFlowNode.NavTarget.LoggedInFlow::class.java)
        assertThat(cleared.subscriptionCount.value).isEqualTo(1)
        cleared.emit(fixture.client.sessionId)
        rootNode.waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.LoggedInFlow && it.navId == 1 }
        val after = rootNode.backstack.activeElement
        assertThat(after).isInstanceOf(RootFlowNode.NavTarget.LoggedInFlow::class.java)
        assertThat(after).isNotEqualTo(before)
        assertThat(rootNode.backstack.elements.value.single { it.key.navTarget == before }.targetState).isEqualTo(BackStack.State.DESTROYED)
    }

    @Test
    fun `switching to another account replaces the signed-in screens of the first`() = runTest {
        val second = LoggedInFlowNodeFixture(this, selector, sessionId = A_SESSION_ID_2)
        val (rootNode, sessionStore, fixture) = createLoggedInWith(otherFixtures = listOf(second), extraSession = second)
        val before = rootNode.backstack.activeElement
        // The account switcher's own path: the callback of the signed-in flow, which sets the latest session in the store
        rootNode.waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it == before }
            .plugins<LoggedInAppScopeFlowNode.Callback>()
            .single()
            .navigateToSession(second.client.sessionId)
        rootNode.waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> {
            it is RootFlowNode.NavTarget.LoggedInFlow && it.sessionId == second.client.sessionId
        }
        val after = rootNode.backstack.activeElement as RootFlowNode.NavTarget.LoggedInFlow
        assertThat(after.sessionId).isEqualTo(second.client.sessionId)
        assertThat(rootNode.backstack.elements.value.single { it.key.navTarget == before }.targetState).isEqualTo(BackStack.State.DESTROYED)
        assertThat(fixture.client.sessionId).isNotEqualTo(second.client.sessionId)
    }

    @Test
    fun `Add account takes the signed-in screens off the screen`() = runTest {
        val (rootNode, _, _) = createLoggedInWith()
        val before = rootNode.backstack.activeElement
        val appScope = rootNode.waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it == before }
        appScope.plugins<LoggedInAppScopeFlowNode.Callback>().single().navigateToAddAccount()
        runCurrent()
        assertThat(rootNode.backstack.activeElement).isEqualTo(RootFlowNode.NavTarget.NotLoggedInFlow)
        assertThat(rootNode.backstack.elements.value.single { it.key.navTarget == before }.targetState).isNotEqualTo(BackStack.State.ACTIVE)
    }

    private fun aView(url: String) = Intent(Intent.ACTION_VIEW, url.toUri())

    /** The room pickers on the root stack that are not on their way out. */
    private fun RootFlowNode.livePickers() = backstack.elements.value
        .filter { it.targetState != BackStack.State.DESTROYED }
        .map { it.key.navTarget }
        .filterIsInstance<RootFlowNode.NavTarget.CatalogueRoomSelect>()

    /** The [count]th room picker a link opened, once it is up. */
    private suspend fun awaitRoomPicker(count: Int) = roomPickers.first { it.size >= count }[count - 1]

    /** The room [roomId] on top of the stack, opened on [initialElement], once it is. */
    private suspend fun LoggedInFlowNode.awaitRoomOnTop(roomId: RoomId, initialElement: RoomNavigationTarget) {
        backstack.elements.first { elements ->
            val top = elements.lastOrNull { it.targetState != BackStack.State.DESTROYED }?.key?.navTarget as? LoggedInFlowNode.NavTarget.Room
            top?.roomIdOrAlias == roomId.toRoomIdOrAlias() && top.initialElement == initialElement
        }
    }

    private suspend fun TestScope.createSignedOut(
        savedState: Map<String, Any?>? = null,
        ftue: FakeFtueService = FakeFtueService().apply { state.value = FtueState.Complete },
    ): Triple<RootFlowNode, InMemorySessionStore, LoggedInFlowNodeFixture> {
        val fixture = LoggedInFlowNodeFixture(this, selector, ftueService = ftue)
        val sessionStore = InMemorySessionStore(setLatestSessionResult = {})
        val rootNode = createRootFlowNode(fixture, sessionStore, savedState) { null }
        rootNode.parentNodeTestHelper()
        return Triple(rootNode, sessionStore, fixture)
    }

    private suspend fun RootFlowNode.signIn(sessionStore: InMemorySessionStore, fixture: LoggedInFlowNodeFixture): LoggedInFlowNode {
        val loggedInNode = addSessionAndAttach(sessionStore, fixture)
        loggedInNode.waitForChildAttached<Node, LoggedInFlowNode.NavTarget> { it is LoggedInFlowNode.NavTarget.UserProfile }
        return loggedInNode
    }

    private suspend fun RootFlowNode.addSessionAndAttach(sessionStore: InMemorySessionStore, fixture: LoggedInFlowNodeFixture): LoggedInFlowNode {
        sessionStore.addSession(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = true))
        return waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.LoggedInFlow }
            .attachSession()
    }

    private fun LoggedInFlowNode.stack() = backstack.elements.value
        .filter { it.targetState != BackStack.State.DESTROYED }
        .map { it.key.navTarget }

    private suspend fun TestScope.createLoggedInWith(
        cacheService: CacheService = FakeCacheService(),
        otherFixtures: List<LoggedInFlowNodeFixture> = emptyList(),
        extraSession: LoggedInFlowNodeFixture? = null,
    ): Triple<RootFlowNode, InMemorySessionStore, LoggedInFlowNodeFixture> {
        val fixture = LoggedInFlowNodeFixture(this, selector)
        lateinit var sessionStore: InMemorySessionStore
        sessionStore = InMemorySessionStore(
            initialList = listOfNotNull(
                aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = true),
                extraSession?.let { aSessionData(sessionId = it.client.sessionId.value, isTokenValid = true) },
            ),
            // The real store moves the chosen session to the front: here the others go behind it
            setLatestSessionResult = { id -> runBlocking { sessionStore.getAllSessions().filter { it.userId != id }.forEach { sessionStore.addSession(it) } } },
        )
        val rootNode = createRootFlowNode(fixture, sessionStore, cacheService = cacheService, otherFixtures = otherFixtures) { null }
        rootNode.parentNodeTestHelper()
        runCurrent()
        rootNode.waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.LoggedInFlow }
        return Triple(rootNode, sessionStore, fixture)
    }

    // age-signal-check.md § 3: the closed app

    @Test
    fun `an app that starts closed shows its screen, and no chat before it`() = runTest {
        appClosed.close()
        val (rootNode, _, _) = createWithAccount()
        val shown = mutableListOf<RootFlowNode.NavTarget>()
        backgroundScope.launch { rootNode.backstack.elements.collect { elements -> shown += elements.map { it.key.navTarget } } }
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SpiralNotice)
        assertThat(shown.distinct()).containsExactly(RootFlowNode.NavTarget.SplashScreen, RootFlowNode.NavTarget.SpiralNotice)
    }

    @Test
    fun `nothing is shown before the phone's record is read`() = runTest {
        appClosed.state.value = null
        val (rootNode, _, _) = createWithAccount()
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SplashScreen)
        appClosed.close()
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SpiralNotice)
    }

    @Test
    fun `a process that died with a chat open starts closed, without the chat`() = runTest {
        val (rootNode, loggedInNode, _) = createLoggedIn()
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.UserProfile(bob))
        runCurrent()
        val saved = rootNode.saveInstanceState { true }

        appClosed.close()
        val (restored, _, _) = createWithAccount(savedState = saved)
        val shown = mutableListOf<RootFlowNode.NavTarget>()
        backgroundScope.launch { restored.backstack.elements.collect { elements -> shown += elements.map { it.key.navTarget } } }
        runCurrent()
        assertThat(shown.distinct()).containsExactly(RootFlowNode.NavTarget.SplashScreen, RootFlowNode.NavTarget.SpiralNotice)

        // What the person had open themselves is theirs again
        appClosed.open()
        runCurrent()
        assertThat(restored.loggedIn().stack()).containsExactly(LoggedInFlowNode.NavTarget.Home, LoggedInFlowNode.NavTarget.UserProfile(bob)).inOrder()
    }

    @Test
    fun `a process that died closed and starts open opens the app, not the closed screen`() = runTest {
        appClosed.close()
        val (rootNode, _, _) = createWithAccount()
        runCurrent()
        val saved = rootNode.saveInstanceState { true }
        appClosed.open()
        val (restored, _, _) = createWithAccount(savedState = saved)
        runCurrent()
        assertThat(restored.loggedIn().stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(restored.stack()).doesNotContain(RootFlowNode.NavTarget.SpiralNotice)
    }

    // The signed-out pages are an overlay over the whole app (RootFlowNode.View): never over the closed app's screen
    @Test
    fun `the signed-out overlay is off while the app is closed, and on again when it opens`() = runTest {
        val (rootNode, _, _) = createLoggedIn()
        runCurrent()
        assertThat(rootNode.isNavStateObserved.value).isTrue()
        appClosed.close()
        runCurrent()
        assertThat(rootNode.isNavStateObserved.value).isFalse()
        appClosed.open()
        runCurrent()
        assertThat(rootNode.isNavStateObserved.value).isTrue()
    }

    @Test
    fun `an app that starts closed has no signed-out overlay until it opens`() = runTest {
        appClosed.close()
        val (rootNode, _, _) = createWithAccount()
        runCurrent()
        assertThat(rootNode.isNavStateObserved.value).isFalse()
        appClosed.open()
        runCurrent()
        assertThat(rootNode.isNavStateObserved.value).isTrue()
    }

    @Test
    fun `the running app closes over whatever is open, and opens again on Home`() = runTest {
        val (rootNode, loggedInNode, fixture) = createLoggedIn()
        loggedInNode.backstack.push(LoggedInFlowNode.NavTarget.UserProfile(bob))
        rootNode.backstack.push(RootFlowNode.NavTarget.IncomingShare(fixture.client.sessionId, ShareIntentData.PlainText("Hello")))
        runCurrent()
        appClosed.close()
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SpiralNotice)
        appClosed.open()
        runCurrent()
        assertThat(rootNode.loggedIn().stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(rootNode.stack()).hasSize(1)
    }

    @Test
    fun `a session that was still being restored when the app closed opens no chats`() = runTest {
        val gate = CompletableDeferred<Unit>()
        beforeRestore = { gate.await() }
        val (rootNode, _, _) = createWithAccount()
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SplashScreen)
        appClosed.close()
        gate.complete(Unit)
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SpiralNotice)
    }

    @Test
    fun `a link, a share and a notification tap while closed open nothing, now or after`() = runTest {
        appClosed.close()
        val (rootNode, _, _) = createWithAccount { DeeplinkData.Room(it.client.sessionId, A_ROOM_ID, null, null) }
        runCurrent()
        // A notification's tap, by the deep link the parser gives; then the links without one
        rootNode.handleIntent(Intent(Intent.ACTION_VIEW))
        hasDeeplink = false
        for (url in listOf("https://spiral.md/@bob", "https://spiral.md/join/Qz8Hf72Kd91", "https://spiral.md/p/$FEED_POST")) {
            rootNode.handleIntent(aView(url))
        }
        rootNode.handleIntent(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Hello"))
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SpiralNotice)
        assertThat(pendingInviteStore.openedTokens).isEmpty()
        assertThat(rootNode.saveInstanceState { true }.keys.filter { it.startsWith("spiral.pending") }).isEmpty()

        appClosed.open()
        runCurrent()
        assertThat(rootNode.loggedIn().stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(rootNode.stack()).hasSize(1)
        assertThat(toastHelper.shownToasts).isEmpty()
    }

    @Test
    fun `a link and a share that still waited for Home when the app closed are dropped`() = runTest {
        val ftue = FakeFtueService()
        val (rootNode, _, _) = createWithAccount(ftue = ftue)
        runCurrent()
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Hello")
        val opening = listOf(aView("https://spiral.md/@bob"), share).map { launch { rootNode.handleIntent(it) } }
        runCurrent()
        assertThat(opening.all { it.isActive }).isTrue()
        appClosed.close()
        runCurrent()
        appClosed.open()
        ftue.state.value = FtueState.Complete
        runCurrent()
        assertThat(rootNode.loggedIn().stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
        assertThat(rootNode.stack()).hasSize(1)
        assertThat(opening.all { it.isCompleted }).isTrue()
    }

    @Test
    fun `a link that waits for the sign-in is gone once the app has been closed`() = runTest {
        val (rootNode, sessionStore, fixture) = createSignedOut()
        rootNode.handleIntent(aView("https://spiral.md/@bob"))
        runCurrent()
        appClosed.close()
        runCurrent()
        // Nothing draws here, so what left the stack is taken out of it by hand
        rootNode.backstack.onTransitionFinished(rootNode.backstack.elements.value.map { it.key })
        appClosed.open()
        runCurrent()
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.NotLoggedInFlow)
        val loggedInNode = rootNode.addSessionAndAttach(sessionStore, fixture)
        runCurrent()
        assertThat(loggedInNode.stack()).containsExactly(LoggedInFlowNode.NavTarget.Home)
    }

    @Test
    fun `the way back from the browser's sign-in works in a closed app`() = runTest {
        appClosed.close()
        val (rootNode, _, _) = createSignedOut()
        runCurrent()
        oAuthAction = OAuthAction.Success("io.element.android:/?code=a")
        rootNode.handleIntent(Intent(Intent.ACTION_VIEW))
        val posted = mutableListOf<OAuthAction?>()
        backgroundScope.launch { oAuthActionFlow.collect { posted += it } }
        runCurrent()
        assertThat(posted).containsExactly(oAuthAction)
    }

    @Test
    fun `export, sign-out and deletion open in the closed app, in the account's session, and go with it`() = runTest {
        appClosed.close()
        val (rootNode, sessionStore, fixture) = createWithAccount()
        runCurrent()
        val sessionId = fixture.client.sessionId
        val closedNode = rootNode.waitForChildAttached<SpiralNoticeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.SpiralNotice }
        for (page in AgeClosedEntryPoint.AccountPage.entries) {
            closedCallback!!.navigateToAccount(sessionId, page)
            runCurrent()
            val accountNode = closedNode.waitForChildAttached<SpiralNoticeAccountFlowNode, SpiralNoticeFlowNode.NavTarget> {
                it == SpiralNoticeFlowNode.NavTarget.Account(sessionId, page)
            }
            assertThat(accountNode.graph).isSameInstanceAs(fixture.graph)
            assertThat(appClosed.isAccountOpen.value).isTrue()
            if (page != AgeClosedEntryPoint.AccountPage.SignOut) {
                accountPageCallback!!.onDone()
                runCurrent()
                assertThat(closedNode.stack()).containsExactly(SpiralNoticeFlowNode.NavTarget.Root)
            } else {
                closedNode.backstack.pop()
                runCurrent()
            }
            assertThat(appClosed.isAccountOpen.value).isFalse()
        }
        assertThat(accountPages).containsExactly("YourData", "SignOut", "DeleteAccount").inOrder()

        closedCallback!!.navigateToAccount(sessionId, AgeClosedEntryPoint.AccountPage.DeleteAccount)
        runCurrent()
        sessionStore.removeSession(sessionId.value)
        runCurrent()
        assertThat(closedNode.stack()).containsExactly(SpiralNoticeFlowNode.NavTarget.Root)
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SpiralNotice)
    }

    @Test
    fun `a process that died on an account's page of the closed app starts on the closed screen`() = runTest {
        appClosed.close()
        val (rootNode, _, fixture) = createWithAccount()
        runCurrent()
        val closedNode = rootNode.waitForChildAttached<SpiralNoticeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.SpiralNotice }
        closedCallback!!.navigateToAccount(fixture.client.sessionId, AgeClosedEntryPoint.AccountPage.ExportData)
        runCurrent()
        assertThat(closedNode.stack()).hasSize(2)

        val (restored, _, _) = createWithAccount(savedState = rootNode.saveInstanceState { true })
        runCurrent()
        val restoredNode = restored.waitForChildAttached<SpiralNoticeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.SpiralNotice }
        assertThat(restoredNode.stack()).containsExactly(SpiralNoticeFlowNode.NavTarget.Root)
    }

    @Test
    fun `the backup's settings open from the sign-out's question in the closed app`() = runTest {
        appClosed.close()
        val (rootNode, _, fixture) = createWithAccount()
        runCurrent()
        val closedNode = rootNode.waitForChildAttached<SpiralNoticeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.SpiralNotice }
        closedCallback!!.navigateToAccount(fixture.client.sessionId, AgeClosedEntryPoint.AccountPage.SignOut)
        runCurrent()
        closedNode.waitForChildAttached<SpiralNoticeAccountFlowNode, SpiralNoticeFlowNode.NavTarget> { it is SpiralNoticeFlowNode.NavTarget.Account }
            .waitForChildAttached<Node, SpiralNoticeAccountFlowNode.NavTarget> { true }
        // The sign-out's flow says both, in this order
        signOutCallback!!.onDismiss()
        signOutCallback!!.navigateToSecureBackup()
        runCurrent()
        closedNode.waitForChildAttached<SpiralNoticeAccountFlowNode, SpiralNoticeFlowNode.NavTarget> { it is SpiralNoticeFlowNode.NavTarget.SecureBackup }
            .waitForChildAttached<Node, SpiralNoticeAccountFlowNode.NavTarget> { true }
        assertThat(accountPages).containsExactly("SignOut", "SecureBackup").inOrder()
        secureBackupCallback!!.onDone()
        runCurrent()
        assertThat(closedNode.stack()).containsExactly(SpiralNoticeFlowNode.NavTarget.Root)
    }

    @Test
    fun `an account whose session has ended says so in the closed app, and can be signed in again`() = runTest {
        appClosed.close()
        val (rootNode, sessionStore, fixture) = createWithAccount()
        val sessionId = fixture.client.sessionId
        sessionStore.updateData(sessionStore.getSession(sessionId.value)!!.copy(isTokenValid = false))
        runCurrent()
        val closedNode = rootNode.waitForChildAttached<SpiralNoticeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.SpiralNotice }
        for (page in AgeClosedEntryPoint.AccountPage.entries) {
            closedCallback!!.navigateToAccount(sessionId, page)
            runCurrent()
            assertThat(closedNode.stack().last()).isEqualTo(SpiralNoticeFlowNode.NavTarget.SignedOut(sessionId))
        }
        assertThat(accountPages).isEmpty()
        // Its button removes the session: the closed screen then offers «Sign in to export or delete»
        sessionStore.removeSession(sessionId.value)
        runCurrent()
        assertThat(closedNode.stack()).containsExactly(SpiralNoticeFlowNode.NavTarget.Root)
    }

    @Test
    fun `a sign-in of the closed app ends on its screen, with no chat`() = runTest {
        appClosed.close()
        val (rootNode, sessionStore, fixture) = createSignedOut()
        runCurrent()
        val closedNode = rootNode.waitForChildAttached<SpiralNoticeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.SpiralNotice }
        closedCallback!!.navigateToSignIn()
        runCurrent()
        assertThat(closedNode.stack()).containsExactly(SpiralNoticeFlowNode.NavTarget.Root, SpiralNoticeFlowNode.NavTarget.SignIn).inOrder()
        sessionStore.addSession(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = true))
        runCurrent()
        assertThat(closedNode.stack()).containsExactly(SpiralNoticeFlowNode.NavTarget.Root)
        assertThat(rootNode.stack()).containsExactly(RootFlowNode.NavTarget.SpiralNotice)
    }

    @Test
    fun `the log of a closed app names neither the age nor the closing`() = runTest {
        val lines = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += "$tag $message ${t?.stackTraceToString().orEmpty()}"
            }
        }
        Timber.plant(tree)
        try {
            val (rootNode, _, fixture) = createLoggedIn()
            appClosed.close()
            runCurrent()
            rootNode.handleIntent(aView("https://spiral.md/@bob"))
            closedCallback!!.navigateToAccount(fixture.client.sessionId, AgeClosedEntryPoint.AccountPage.DeleteAccount)
            runCurrent()
            rootNode.saveInstanceState { true }
            appClosed.open()
            runCurrent()
        } finally {
            Timber.uproot(tree)
        }
        assertThat(lines).isNotEmpty()
        assertThat(lines.filter { Regex("""\bage|Age[A-Z]|[Cc]losed|[Rr]efus""").containsMatchIn(it) }).isEmpty()
    }

    private fun RootFlowNode.stack() = backstack.elements.value.filter { it.targetState != BackStack.State.DESTROYED }.map { it.key.navTarget }

    private fun SpiralNoticeFlowNode.stack() = backstack.elements.value.filter { it.targetState != BackStack.State.DESTROYED }.map { it.key.navTarget }

    private suspend fun RootFlowNode.loggedIn(): LoggedInFlowNode =
        waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.LoggedInFlow }.attachSession()

    private var hasDeeplink = true

    // What a session's restore waits for
    private var beforeRestore: suspend () -> Unit = {}

    private fun TestScope.createWithAccount(
        savedState: Map<String, Any?>? = null,
        ftue: FakeFtueService = FakeFtueService().apply { state.value = FtueState.Complete },
        deeplink: (LoggedInFlowNodeFixture) -> DeeplinkData? = { null },
    ): Triple<RootFlowNode, InMemorySessionStore, LoggedInFlowNodeFixture> {
        val fixture = LoggedInFlowNodeFixture(this, selector, ftueService = ftue)
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = true)),
            setLatestSessionResult = {},
        )
        val rootNode = createRootFlowNode(fixture, sessionStore, savedState) { if (hasDeeplink) deeplink(fixture) else null }
        rootNode.parentNodeTestHelper()
        return Triple(rootNode, sessionStore, fixture)
    }

    private suspend fun TestScope.createLoggedIn(
        deeplink: (LoggedInFlowNodeFixture) -> DeeplinkData? = { null },
    ): Triple<RootFlowNode, LoggedInFlowNode, LoggedInFlowNodeFixture> {
        val fixture = LoggedInFlowNodeFixture(this, selector)
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = fixture.client.sessionId.value, isTokenValid = true)),
            setLatestSessionResult = {},
        )
        val rootNode = createRootFlowNode(fixture, sessionStore) { deeplink(fixture) }
        rootNode.parentNodeTestHelper()
        runCurrent()
        val loggedInNode = rootNode
            .waitForChildAttached<LoggedInAppScopeFlowNode, RootFlowNode.NavTarget> { it is RootFlowNode.NavTarget.LoggedInFlow }
            .attachSession()
        return Triple(rootNode, loggedInNode, fixture)
    }

    private fun TestScope.createRootFlowNode(
        fixture: LoggedInFlowNodeFixture,
        sessionStore: InMemorySessionStore,
        savedState: Map<String, Any?>? = null,
        cacheService: CacheService = FakeCacheService(),
        otherFixtures: List<LoggedInFlowNodeFixture> = emptyList(),
        deeplink: () -> DeeplinkData?,
    ): RootFlowNode {
        val fixtures = listOf(fixture) + otherFixtures
        val matrixSessionCache = MatrixSessionCache(
            authenticationService = FakeMatrixAuthenticationService().apply {
                matrixClientResult = { id -> Result.success(fixtures.first { it.client.sessionId == id }.client) }
            },
            syncOrchestratorFactory = object : SyncOrchestrator.Factory {
                override fun create(matrixClient: MatrixClient, sessionCoroutineScope: CoroutineScope) = SyncOrchestrator(
                    matrixClient = matrixClient,
                    sessionCoroutineScope = backgroundScope,
                    appForegroundStateService = FakeAppForegroundStateService(),
                    networkMonitor = FakeNetworkMonitor(),
                    dispatchers = testCoroutineDispatchers(),
                    analyticsService = FakeAnalyticsService(),
                    appClosed = appClosed,
                )
            },
            analyticsService = FakeAnalyticsService(),
            appMigrationRunner = FakeAppMigrationRunner(runPendingMigrationsResult = { beforeRestore() }),
            activeRoomsHolder = FakeActiveRoomsHolder(), // AGENT-PLATFORM: a session's held rooms end with it
            roomLeaveWork = FakeRoomLeaveWork(), // AGENT-PLATFORM: and its left rooms
            spiralClientTasks = emptySet(), // AGENT-PLATFORM
        )
        val appGraph = NodeFactoriesBindings {
            mapOf(
                LoggedInAppScopeFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                    LoggedInAppScopeFlowNode(
                        buildContext = buildContext,
                        plugins = plugins,
                        sessionGraphFactory = object : SessionGraphFactory {
                            override fun create(client: MatrixClient) = fixtures.first { it.client === client }.graph
                        },
                        imageLoaderHolder = FakeImageLoaderHolder(),
                    )
                },
                SpiralNoticeFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                    SpiralNoticeFlowNode(
                        buildContext = buildContext,
                        plugins = plugins,
                        ageClosedEntryPoint = object : AgeClosedEntryPoint {
                            override fun createNode(parentNode: Node, buildContext: BuildContext, callback: AgeClosedEntryPoint.Callback): Node {
                                closedCallback = callback
                                return node(buildContext) {}
                            }
                        },
                        preferencesEntryPoint = FakePreferencesEntryPoint(),
                        matrixSessionCache = matrixSessionCache,
                        sessionStore = sessionStore,
                        signedOutEntryPoint = FakeSignedOutEntryPoint { buildContext, _ -> node(buildContext) {} },
                        toastHelper = toastHelper,
                        appClosed = appClosed,
                    )
                },
                SpiralNoticeAccountFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                    SpiralNoticeAccountFlowNode(
                        buildContext = buildContext,
                        plugins = plugins,
                        sessionGraphFactory = object : SessionGraphFactory {
                            override fun create(client: MatrixClient) = fixtures.first { it.client === client }.graph
                        },
                        spiralAccountEntryPoint = object : SpiralAccountEntryPoint {
                            override fun createNode(
                                parentNode: Node,
                                buildContext: BuildContext,
                                page: SpiralAccountEntryPoint.Page,
                                callback: SpiralAccountEntryPoint.Callback,
                            ): Node {
                                accountPages += page.name
                                accountPageCallback = callback
                                return node(buildContext) {}
                            }
                        },
                        logoutEntryPoint = object : LogoutEntryPoint {
                            override fun createNode(parentNode: Node, buildContext: BuildContext, callback: LogoutEntryPoint.Callback): Node {
                                accountPages += "SignOut"
                                signOutCallback = callback
                                return node(buildContext) {}
                            }
                        },
                        secureBackupEntryPoint = object : SecureBackupEntryPoint {
                            override fun createNode(
                                parentNode: Node,
                                buildContext: BuildContext,
                                params: SecureBackupEntryPoint.Params,
                                callback: SecureBackupEntryPoint.Callback,
                            ): Node {
                                accountPages += "SecureBackup"
                                secureBackupCallback = callback
                                return node(buildContext) {}
                            }
                        },
                    )
                },
                NotLoggedInFlowNode::class to AssistedNodeFactory { buildContext, plugins ->
                    NotLoggedInFlowNode(
                        buildContext = buildContext,
                        plugins = plugins,
                        loginEntryPoint = FakeLoginEntryPoint { childContext, _ -> node(childContext) {} },
                        imageLoaderHolder = FakeImageLoaderHolder(),
                        analyticsColdStartWatcher = FakeAnalyticsColdStartWatcher(),
                        featureFlagService = FakeFeatureFlagService(),
                        announcementService = FakeAnnouncementService(),
                    )
                },
            )
        }
        return RootFlowNode(
            buildContext = BuildContext(
                ancestryInfo = AncestryInfo.Child(anchor = FakeParentNode(appGraph)),
                savedStateMap = savedState,
                customisations = NodeCustomisationDirectoryImpl(),
            ),
            plugins = emptyList(),
            sessionStore = sessionStore,
            navStateFlowFactory = RootNavStateFlowFactory(
                sessionStore = sessionStore,
                cacheService = cacheService,
                matrixSessionCache = matrixSessionCache,
                imageLoaderHolder = FakeImageLoaderHolder(),
                sessionPreferencesStoreFactory = FakeSessionPreferencesStoreFactory(removeLambda = lambdaRecorder { _ -> }),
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
            signedOutEntryPoint = FakeSignedOutEntryPoint(createNodeResult = { buildContext -> node(buildContext) {} }),
            accountSelectEntryPoint = FakeAccountSelectEntryPoint(),
            intentResolver = IntentResolver(
                deeplinkParser = { deeplink() },
                oAuthIntentResolver = FakeOAuthIntentResolver { oAuthAction },
                permalinkParser = FakePermalinkParser { url -> spiralPermalinks.getValue(url) },
                shareIntentHandler = FakeShareIntentHandler { intent -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let(ShareIntentData::PlainText) },
                spiralLinks = SpiralLinks("spiral.md"),
                identityPageReturns = { false },
            ),
            oAuthActionFlow = oAuthActionFlow,
            announcementService = FakeAnnouncementService(),
            analyticsService = FakeAnalyticsService(),
            analyticsColdStartWatcher = FakeAnalyticsColdStartWatcher(),
            incomingVerificationRequestObserver = IncomingVerificationRequestObserver(
                matrixSessionCache = matrixSessionCache,
                appForegroundStateService = FakeAppForegroundStateService(),
            ),
            appCoroutineScope = backgroundScope,
            permalinkSessionResolver = FakePermalinkSessionResolver(resolveForUserResult = { userId, sessionIds -> resolveForUser(userId, sessionIds) }),
            shareEntryPoint = object : ShareEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    params: ShareEntryPoint.Params,
                    callback: ShareEntryPoint.Callback,
                ): Node {
                    shareCallback = callback
                    return node(buildContext) {}
                }
            },
            pendingInviteStore = pendingInviteStore,
            inviteLookupService = { inviteLookup(it) },
            ownLinkBrowser = { openedPages += it },
            toastHelper = toastHelper,
            installReferrerAdoption = installReferrerAdoption,
            spiralCatalogLinks = { catalogLinks(it) },
            appClosed = appClosed,
            keptForms = keptForms,
            phoneLinkRoute = SpiralPhoneLinkRoute(phoneLinkAccounts, sessionStore, { closedPages += it }, { phoneNow }).also { phoneLinkRoute = it },
            roomSelectEntryPoint = object : RoomSelectEntryPoint {
                override fun createNode(
                    parentNode: Node,
                    buildContext: BuildContext,
                    params: RoomSelectEntryPoint.Params,
                    callback: RoomSelectEntryPoint.Callback,
                ): Node {
                    roomPickers.value += params to callback
                    return node(buildContext) {}
                }
            },
        )
    }
}

private const val PHONE_CODE = "Zk3aB_-9xKq0LmN1oPq2RsT3uVw4XyZ5aBc6DeF7gHi"
private const val PHONE_NONCE = "Q2xtKImuvMg2MXo6288fS38BAfc7oakLkkhzTCCv2g8"

/** What the shared parser makes of the links above, as SpiralPermalinkParser does. */
private val spiralPermalinks = mapOf(
    "https://spiral.md/@bob" to PermalinkData.UserLink(UserId("@bob:spiral.md")),
    "spiral:///@carol" to PermalinkData.UserLink(UserId("@carol:spiral.md")),
)

private class FakeInstallReferrerAdoption : InstallReferrerAdoption {
    var adopt: suspend () -> Unit = {}
    var isFirstLaunch = true
    var adoptions = 0
    var claims = 0

    override suspend fun adopt() {
        adoptions++
        adopt.invoke()
    }

    override suspend fun claimFirstLaunchHold(): Boolean {
        claims++
        return isFirstLaunch
    }
}

private const val FEED_POST = "01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01"
