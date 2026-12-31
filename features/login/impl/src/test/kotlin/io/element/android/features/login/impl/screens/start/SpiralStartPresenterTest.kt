/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import android.net.Uri
import androidx.compose.runtime.BroadcastFrameClock
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.test.FakeAgeCheck
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.features.links.test.FakePendingInviteStore
import io.element.android.features.login.impl.accountprovider.anAccountProviderDataSource
import io.element.android.features.login.impl.login.LoginMode
import io.element.android.features.login.impl.screens.onboarding.createLoginModePresenter
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.matrix.api.accountprovider.AccountProvider
import io.element.android.libraries.matrix.api.auth.AuthenticationException
import io.element.android.libraries.matrix.api.auth.MatrixAuthenticationService
import io.element.android.libraries.matrix.api.auth.MatrixHomeServerDetails
import io.element.android.libraries.matrix.api.auth.OAuthDetails
import io.element.android.libraries.matrix.api.auth.OAuthPrompt
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeSituation
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.auth.FakeMatrixAuthenticationService
import io.element.android.libraries.matrix.test.auth.aMatrixHomeServerDetails
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.impl.SpiralOAuthActionFlow
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spirallinks.InviteLookup
import io.element.android.libraries.spirallinks.PendingInvite
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.simulateLongTask
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val A_SDK_URL = "https://auth.example/authorize?state=s%2Bt&prompt=consent"
private const val A_CALLBACK = "md.spiral.dev:/?code=a&state=b"
private const val AN_ERROR_CALLBACK = "md.spiral.dev:/?error=server_error&state=b"
private val provider = AccountProvider.Managed(serverName = "localhost", baseUrl = "http://localhost:8008", canUseServerName = false)

@OptIn(ExperimentalCoroutinesApi::class)
class SpiralStartPresenterTest : RobolectricTest() {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val authentication = RecordingAuthenticationService()
    private val invites = MutableStateFlow<PendingInvite?>(null)
    private val inviteStore = FakePendingInviteStore(invites)
    private val request = SpiralSignInRequest()
    private val sessionStore = InMemorySessionStore()
    private val actions = SpiralOAuthActionFlow(request, sessionStore, CoroutineScope(Dispatchers.Unconfined))
    private var ageDecision: suspend () -> SpiralAgeDecision = { SpiralAgeDecision.Allow }
    private val ageCheck = FakeAgeCheck { ageDecision() }
    private val appClosed = FakeAppClosed()
    private var providers: List<AccountProvider> = listOf(provider)

    @Test
    fun `present - initial state`() = runTest {
        createPresenter(buildMeta = aBuildMeta(productionApplicationName = "Spiral", versionName = "1.2.3", buildType = BuildType.RELEASE)).test {
            val state = awaitItem()
            assertThat(state.applicationName).isEqualTo("Spiral")
            assertThat(state.version).isEqualTo("1.2.3")
            assertThat(state.showDeveloperSettings).isFalse()
            assertThat(state.environmentName).isNull()
            assertThat(state.invite).isNull()
            assertThat(state.phase).isEqualTo(StartPhase.Idle)
            assertThat(state.canStart).isTrue()
            assertThat(state.startingFlow).isNull()
            expectNoEvents()
        }
    }

    @Test
    fun `present - developer settings only in a build that is not a release`() = runTest {
        createPresenter(buildMeta = aBuildMeta(buildType = BuildType.DEBUG)).test {
            assertThat(awaitItem().showDeveloperSettings).isTrue()
        }
    }

    // age-signal-check.md § 2: the age check, before the page

    @Test
    fun `the page opens only after the store answered, for both buttons`() = startTest {
        for ((tap, situation) in listOf(
            SpiralStartEvent.CreateAccount to SpiralAgeSituation.CreateAccount,
            SpiralStartEvent.SignIn to SpiralAgeSituation.SignIn,
        )) {
            val answer = CompletableDeferred<SpiralAgeDecision>()
            ageDecision = { answer.await() }
            authentication.prompts.clear()
            eventSink(tap)
            advanceTimeBy(5.seconds)
            assertThat(state.phase).isEqualTo(StartPhase.Starting)
            assertThat(authentication.prompts).isEmpty()
            assertThat(ageCheck.checks.last()).isEqualTo(situation)
            answer.complete(SpiralAgeDecision.AllowForNow)
            awaitUrl()
            assertThat(authentication.prompts).hasSize(1)
            awaitState { it.loginModeState.loginMode is AsyncData.Uninitialized }
            request.end()
            eventSink(SpiralStartEvent.WebOpened)
            eventSink(SpiralStartEvent.Left)
        }
    }

    @Test
    fun `create account without an answer says so, and Try again asks again`() = startTest {
        ageDecision = { SpiralAgeDecision.AskToTryAgain }
        eventSink(SpiralStartEvent.CreateAccount)
        awaitState { it.isAgeUnknown }
        assertThat(state.phase).isEqualTo(StartPhase.Idle)
        assertThat(state.isOver).isFalse()
        assertNoPageComes()
        ageDecision = { SpiralAgeDecision.Allow }
        eventSink(SpiralStartEvent.TryAgeCheckAgain)
        assertThat(awaitUrl()).contains("spiral_flow=register")
        assertThat(state.isAgeUnknown).isFalse()
        assertThat(ageCheck.checks).containsExactly(SpiralAgeSituation.CreateAccount, SpiralAgeSituation.CreateAccount)
    }

    @Test
    fun `the dialog's other button leaves the start screen as it was`() = startTest {
        ageDecision = { SpiralAgeDecision.AskToTryAgain }
        eventSink(SpiralStartEvent.CreateAccount)
        awaitState { it.isAgeUnknown }
        eventSink(SpiralStartEvent.ClearError)
        assertThat(state.isAgeUnknown).isFalse()
        assertThat(state.canStart).isTrue()
    }

    @Test
    fun `an answer that closes the app opens no page`() = startTest {
        for (decision in listOf(SpiralAgeDecision.Refuse, SpiralAgeDecision.AskToShare, SpiralAgeDecision.AskToVerify)) {
            ageDecision = { decision }
            for (tap in listOf(SpiralStartEvent.CreateAccount, SpiralStartEvent.SignIn)) {
                eventSink(tap)
                assertThat(state.phase).isEqualTo(StartPhase.Idle)
                // The root shows the closed app in this screen's place
                assertThat(state.isOver).isFalse()
                assertNoPageComes()
            }
        }
    }

    @Test
    fun `in a closed app a sign-in goes on without a check`() = startTest {
        appClosed.close()
        eventSink(SpiralStartEvent.SignIn)
        assertThat(awaitUrl()).isEqualTo(A_SDK_URL)
        assertThat(ageCheck.checks).isEmpty()
    }

    @Test
    fun `in a closed app create account asks, and goes back to the closed screen`() = startTest {
        appClosed.close()
        ageDecision = { SpiralAgeDecision.Refuse }
        eventSink(SpiralStartEvent.CreateAccount)
        awaitState { it.isOver }
        assertNoPageComes()
        assertThat(ageCheck.checks).containsExactly(SpiralAgeSituation.CreateAccount)
    }

    @Test
    fun `present - create account asks for the same prompt and says what is wanted`() = startTest {
        eventSink(SpiralStartEvent.CreateAccount)
        val url = awaitUrl()
        assertThat(url).isEqualTo("$A_SDK_URL&spiral_flow=register")
        assertThat(authentication.prompts).containsExactly(OAuthPrompt.Login)
        assertThat(authentication.homeservers).containsExactly("http://localhost:8008")
        assertThat(authentication.loginHints).containsExactly(null)
    }

    @Test
    fun `present - create account with an invitation`() = startTest {
        invites.value = PendingInvite("token", inviterDisplayName = "Alice")
        eventSink(SpiralStartEvent.CreateAccount)
        assertThat(Uri.parse(awaitUrl()).getQueryParameter("spiral_invite")).isEqualTo("token")
    }

    @Test
    fun `present - sign in asks for the same prompt and leaves the url as it is`() = startTest {
        invites.value = PendingInvite("token", inviterDisplayName = "Alice")
        eventSink(SpiralStartEvent.SignIn)
        assertThat(awaitUrl()).isEqualTo(A_SDK_URL)
        assertThat(authentication.prompts).containsExactly(OAuthPrompt.Login)
    }

    @Test
    fun `present - the button that was tapped is at work, and a second tap does nothing`() = startTest {
        eventSink(SpiralStartEvent.SignIn)
        eventSink(SpiralStartEvent.SignIn)
        eventSink(SpiralStartEvent.CreateAccount)
        val starting = awaitState { it.phase == StartPhase.Starting }
        assertThat(starting.startingFlow).isEqualTo(StartFlow.SignIn)
        assertThat(starting.canStart).isFalse()
        awaitUrl()
        assertThat(authentication.prompts).hasSize(1)
    }

    @Test
    fun `present - a tap does nothing while the page is in front`() = startTest {
        openPage()
        eventSink(SpiralStartEvent.SignIn)
        assertThat(state.phase).isEqualTo(StartPhase.WebOpen)
        assertThat(authentication.prompts).hasSize(1)
    }

    @Test
    fun `present - the server cannot be reached`() = startTest {
        authentication.homeserverResult = { Result.failure(AN_EXCEPTION) }
        eventSink(SpiralStartEvent.SignIn)
        val failed = awaitState { it.loginModeState.loginMode is AsyncData.Failure && it.phase == StartPhase.Idle }
        assertThat(failed.startingFlow).isNull()
        failed.eventSink(SpiralStartEvent.ClearError)
        assertThat(awaitState { it.loginModeState.loginMode.isUninitialized() }.canStart).isTrue()
    }

    @Test
    fun `present - Try again after no answer goes the way that was tapped, and says so again while there is none`() {
        listOf(SpiralStartEvent.SignIn to StartFlow.SignIn, SpiralStartEvent.CreateAccount to StartFlow.Register).forEach { (tap, flow) ->
            startTest {
                authentication.homeserverResult = { Result.failure(AuthenticationException.ServerUnreachable("no answer")) }
                val before = authentication.homeservers.size
                val checksBefore = ageCheck.checks.size
                eventSink(tap)
                val failed = awaitState { it.hasNoAnswer && it.canStart }
                // The second one is a tap before the dialog has gone
                repeat(2) { failed.eventSink(SpiralStartEvent.TryAgain) }
                assertThat(state.startingFlow).isEqualTo(flow)
                assertThat(state.loginModeState.loginMode).isNotInstanceOf(AsyncData.Failure::class.java)
                awaitState { it.hasNoAnswer && it.canStart }
                assertThat(authentication.homeservers).hasSize(before + 2)
                assertThat(ageCheck.checks).hasSize(checksBefore + 2)

                authentication.homeserverResult = { Result.success(aMatrixHomeServerDetails(supportsOAuthLogin = true)) }
                eventSink(SpiralStartEvent.TryAgain)
                assertThat(awaitUrl().contains("spiral_flow=register")).isEqualTo(flow == StartFlow.Register)
                request.end()
            }
        }
    }

    @Test
    fun `present - a retry that fails before the next frame leaves the buttons usable`() = runTest {
        authentication.homeserverResult = { Result.failure(AuthenticationException.ServerUnreachable("no answer")) }
        val clock = BroadcastFrameClock()
        val scope = StartTestScope(this)
        val presenter = createPresenter()
        moleculeFlow(RecompositionMode.ContextClock) { presenter.present() }
            .onEach { scope.seen.add(it) }
            .launchIn(backgroundScope + UnconfinedTestDispatcher(testScheduler) + clock)
        fun drawFrames() = repeat(5) {
            advanceTimeBy(20.milliseconds)
            clock.sendFrame(testScheduler.currentTime * 1_000_000)
            runCurrent()
        }
        drawFrames()
        scope.eventSink(SpiralStartEvent.SignIn)
        drawFrames()
        assertThat(scope.state.hasNoAnswer).isTrue()
        assertThat(scope.state.canStart).isTrue()
        scope.eventSink(SpiralStartEvent.TryAgain)
        advanceTimeBy(20.milliseconds)
        assertThat(authentication.homeservers).hasSize(2)
        drawFrames()
        assertThat(scope.state.hasNoAnswer).isTrue()
        assertThat(scope.state.canStart).isTrue()
    }

    @Test
    fun `present - a server without OAuth is an error, not a password screen`() = startTest {
        authentication.homeserverResult = { Result.success(aMatrixHomeServerDetails(supportsPasswordLogin = true)) }
        eventSink(SpiralStartEvent.CreateAccount)
        awaitState { it.loginModeState.loginMode is AsyncData.Failure && it.phase == StartPhase.Idle }
    }

    @Test
    fun `present - no server to sign in to is an error`() = startTest {
        providers = emptyList()
        eventSink(SpiralStartEvent.SignIn)
        val failed = awaitState { it.loginModeState.loginMode is AsyncData.Failure && it.phase == StartPhase.Idle }
        failed.eventSink(SpiralStartEvent.ClearError)
        assertThat(awaitState { it.loginModeState.loginMode.isUninitialized() }.canStart).isTrue()
    }

    @Test
    fun `present - a page that went keeps its request, however long it takes`() = startTest {
        openPage()
        val cancelsBefore = authentication.cancels
        eventSink(SpiralStartEvent.Resumed)
        assertThat(awaitState { it.phase == StartPhase.Returned }.canStart).isTrue()
        advanceTimeBy(30.minutes)
        assertThat(state.phase).isEqualTo(StartPhase.Returned)
        assertThat(state.loginModeState.loginMode.isUninitialized()).isTrue()
        assertThat(authentication.cancels).isEqualTo(cancelsBefore)
        actions.post(OAuthAction.Success(A_CALLBACK))
        awaitState { it.phase == StartPhase.Exchanging }
        advanceTimeBy(5.milliseconds)
        assertThat(authentication.callbacks).containsExactly(A_CALLBACK)
    }

    @Test
    fun `present - the callback of the page before, while the next one is being opened, is nothing`() = startTest {
        openPage()
        eventSink(SpiralStartEvent.Resumed)
        eventSink(SpiralStartEvent.SignIn)
        assertThat(state.phase).isEqualTo(StartPhase.Starting)
        actions.post(OAuthAction.Success(A_CALLBACK))
        awaitUrl()
        assertThat(state.phase).isEqualTo(StartPhase.Starting)
        assertThat(seen.none { it.loginModeState.loginMode is AsyncData.Failure }).isTrue()
        assertThat(authentication.callbacks).isEmpty()
        // Not kept for later either
        assertThat(request.strayCallback.value).isFalse()
    }

    @Test
    fun `present - a tap after the tab was closed cancels and starts over at once`() = startTest {
        openPage()
        eventSink(SpiralStartEvent.Resumed)
        awaitState { it.phase == StartPhase.Returned }
        val cancelsBefore = authentication.cancels
        eventSink(SpiralStartEvent.CreateAccount)
        assertThat(awaitUrl()).endsWith("&spiral_flow=register")
        assertThat(authentication.cancels).isEqualTo(cancelsBefore + 1)
        eventSink(SpiralStartEvent.WebOpened)
        advanceTimeBy(60.seconds)
        assertThat(state.phase).isEqualTo(StartPhase.WebOpen)
        assertThat(authentication.cancels).isEqualTo(cancelsBefore + 1)
    }

    @Test
    fun `present - the callback of the page is exchanged under the logo, from either wait`() {
        invites.value = PendingInvite("token")
        listOf(false, true).forEach { isResumed ->
            authentication.callbacks.clear()
            startTest {
                openPage()
                if (isResumed) {
                    eventSink(SpiralStartEvent.Resumed)
                    awaitState { it.phase == StartPhase.Returned }
                }
                actions.post(OAuthAction.Success(A_CALLBACK))
                assertThat(awaitState { it.phase == StartPhase.Exchanging }.canStart).isFalse()
                advanceTimeBy(60.seconds)
                assertThat(state.phase).isEqualTo(StartPhase.Exchanging)
                assertThat(authentication.callbacks).containsExactly(A_CALLBACK)
                // What comes after, like the sign-out, starts from nothing
                assertThat(request.isWaiting).isFalse()
                assertThat(request.inviteToken).isNull()
            }
        }
    }

    @Test
    fun `present - the exchange is refused`() = startTest {
        authentication.loginResult = { Result.failure(AN_EXCEPTION) }
        openPage()
        actions.post(OAuthAction.Success(A_CALLBACK))
        awaitState { it.phase == StartPhase.Exchanging }
        val failed = awaitState { it.loginModeState.loginMode is AsyncData.Failure && it.phase == StartPhase.Returned }
        failed.eventSink(SpiralStartEvent.ClearError)
        assertThat(awaitState { it.loginModeState.loginMode.isUninitialized() }.canStart).isTrue()
    }

    @Test
    fun `present - a forged callback does not end the request, whose own is exchanged later`() {
        val forged = listOf("md.spiral.dev:/?code=x&state=y", "md.spiral.dev:/?error=server_error&state=y")
        listOf(false, true).forEach { isResumed ->
            forged.forEach { url ->
                request.end()
                authentication.callbacks.clear()
                invites.value = PendingInvite("token")
                startTest {
                    authentication.loginResult = { Result.failure(AN_EXCEPTION) }
                    openPage(SpiralStartEvent.CreateAccount)
                    if (isResumed) eventSink(SpiralStartEvent.Resumed)
                    actions.post(OAuthAction.Success(url))
                    val failed = awaitState { it.loginModeState.loginMode is AsyncData.Failure && it.phase == StartPhase.Returned }
                    // Nor is the page taken for one without the invitation
                    assertThat(request.inviteToken).isEqualTo("token")
                    failed.eventSink(SpiralStartEvent.ClearError)
                    authentication.loginResult = { Result.success(A_SESSION_ID) }
                    actions.post(OAuthAction.Success(A_CALLBACK))
                    awaitState { it.phase == StartPhase.Exchanging }
                    advanceTimeBy(5.milliseconds)
                    assertThat(authentication.callbacks).containsExactly(url, A_CALLBACK).inOrder()
                    assertThat(request.isWaiting).isFalse()
                }
            }
        }
    }

    @Test
    fun `present - a callback with an error shows no logo, only the error`() = startTest {
        authentication.loginResult = { Result.failure(AN_EXCEPTION) }
        openPage()
        actions.post(OAuthAction.Success(AN_ERROR_CALLBACK))
        awaitState { it.loginModeState.loginMode is AsyncData.Failure }
        assertThat(seen.map { it.phase }).doesNotContain(StartPhase.Exchanging)
        assertThat(state.phase).isEqualTo(StartPhase.Returned)
    }

    @Test
    fun `present - a refusal of the person goes back without a word`() = startTest {
        openPage()
        val cancelsBefore = authentication.cancels
        actions.post(OAuthAction.GoBack())
        awaitState { it.phase == StartPhase.Idle && it.loginModeState.loginMode.isUninitialized() }
        assertThat(seen.map { it.phase }).doesNotContain(StartPhase.Exchanging)
        assertThat(seen.none { it.loginModeState.loginMode is AsyncData.Failure }).isTrue()
        assertThat(authentication.cancels).isEqualTo(cancelsBefore + 1)
    }

    @Test
    fun `present - a callback in a new process, or without any sign-in, is one error and nothing for the SDK`() {
        actions.post(OAuthAction.Success(A_CALLBACK))
        startTest {
            val failed = awaitState { it.loginModeState.loginMode is AsyncData.Failure }
            assertThat(seen.map { it.phase }.toSet()).containsExactly(StartPhase.Idle)
            assertThat(seen.none { it.loginModeState.loginMode is AsyncData.Loading }).isTrue()
            failed.eventSink(SpiralStartEvent.ClearError)
            assertThat(awaitState { it.loginModeState.loginMode.isUninitialized() }.canStart).isTrue()
        }
        startTest {
            advanceTimeBy(5.milliseconds)
            assertThat(state.loginModeState.loginMode.isUninitialized()).isTrue()
        }
        assertThat(authentication.callbacks).isEmpty()
        assertThat(authentication.cancels).isEqualTo(0)
    }

    @Test
    fun `present - a callback that came while somebody was signed in is nothing after the sign-out`() = runTest {
        sessionStore.addSession(aSessionData())
        actions.post(OAuthAction.Success(A_CALLBACK))
        sessionStore.removeSession(aSessionData().userId)
        runStart {
            advanceTimeBy(5.milliseconds)
            assertThat(seen.all { it.loginModeState.loginMode.isUninitialized() }).isTrue()
        }
        assertThat(authentication.callbacks).isEmpty()
    }

    @Test
    fun `present - a screen that is made anew behind the page waits on`() {
        startTest { openPage() }
        startTest {
            assertThat(seen.first().phase).isEqualTo(StartPhase.WebOpen)
            actions.post(OAuthAction.Success(A_CALLBACK))
            awaitState { it.phase == StartPhase.Exchanging }
        }
    }

    @Test
    fun `present - a screen that is made anew after the page went has its buttons, and the request`() {
        listOf(SpiralStartEvent.Resumed, SpiralStartEvent.Left).forEach { event ->
            startTest {
                openPage()
                eventSink(event)
            }
            startTest {
                assertThat(state.phase).isEqualTo(StartPhase.Returned)
                assertThat(seen.map { it.phase }).doesNotContain(StartPhase.WebOpen)
                assertThat(state.canStart).isTrue()
                actions.post(OAuthAction.Success(A_CALLBACK))
                awaitState { it.phase == StartPhase.Exchanging }
                advanceTimeBy(5.milliseconds)
            }
        }
    }

    @Test
    fun `present - leaving changes nothing while no page is in front`() = startTest {
        eventSink(SpiralStartEvent.Left)
        assertThat(state.phase).isEqualTo(StartPhase.Idle)
        eventSink(SpiralStartEvent.SignIn)
        eventSink(SpiralStartEvent.Left)
        assertThat(state.phase).isEqualTo(StartPhase.Starting)
    }

    @Test
    fun `present - the invitation that is stored does not cancel a page that has it, in a screen that is made anew`() {
        invites.value = PendingInvite("token")
        startTest { openPage(SpiralStartEvent.CreateAccount) }
        startTest {
            assertThat(state.phase).isEqualTo(StartPhase.WebOpen)
        }
    }

    @Test
    fun `present - who invites is shown, and nothing of the token`() = startTest {
        invites.value = PendingInvite("token")
        awaitState { it.invite == StartInvite.Campaign }
        invites.value = PendingInvite("token", inviterDisplayName = "Alice", inviterUserId = "@alice:localhost")
        val invited = awaitState { it.invite == StartInvite.Person(id = "@alice:localhost", name = "Alice") }
        assertThat(invited.invite.toString()).doesNotContain("token")
        invites.value = PendingInvite("token", inviterDisplayName = "Alice")
        awaitState { it.invite == StartInvite.Person(id = "Alice", name = "Alice") }
        invites.value = PendingInvite("token", inviterDisplayName = " ")
        awaitState { it.invite == StartInvite.Campaign }
        invites.value = null
        awaitState { it.invite == null }
    }

    @Test
    fun `present - an invitation that comes after the page went ends its request`() = startTest {
        openPage()
        eventSink(SpiralStartEvent.Resumed)
        invites.value = PendingInvite("token")
        awaitState { it.phase == StartPhase.Idle && it.invite == StartInvite.Campaign }
        assertThat(request.isWaiting).isFalse()
    }

    @Test
    fun `present - the state tells no log of the page's address`() = startTest {
        invites.value = PendingInvite("token")
        eventSink(SpiralStartEvent.CreateAccount)
        val withUrl = awaitState { it.loginModeState.loginMode is AsyncData.Success }
        assertThat(withUrl.toString()).isEqualTo("SpiralStartState(phase=Starting)")
    }

    @Test
    fun `present - an invitation that comes while the page is open cancels it`() = startTest {
        openPage()
        val cancelsBefore = authentication.cancels
        invites.value = PendingInvite("token")
        awaitState { it.phase == StartPhase.Idle && it.invite == StartInvite.Campaign }
        advanceTimeBy(2.milliseconds)
        assertThat(authentication.cancels).isEqualTo(cancelsBefore + 1)
        eventSink(SpiralStartEvent.CreateAccount)
        assertThat(awaitUrl()).contains("spiral_invite=token")
    }

    @Test
    fun `present - a dead invitation's words stand while there is no invitation, and none rides on the sign-up`() = startTest {
        invites.value = PendingInvite("token")
        awaitState { it.invite == StartInvite.Campaign }
        inviteStore.dead.value = InviteLookup.Dead.UsedUp
        advanceTimeBy(2.milliseconds)
        assertThat(state.deadInvite).isNull()
        invites.value = null
        awaitState { it.invite == null && it.deadInvite == InviteLookup.Dead.UsedUp }
        eventSink(SpiralStartEvent.CreateAccount)
        assertThat(awaitUrl()).doesNotContain("spiral_invite")
    }

    // Operator, 2026-11-27: another invitation is offered, and replaces nothing until the person taps

    @Test
    fun `present - an offered invitation leaves a page that is open until it is chosen`() = startTest {
        invites.value = PendingInvite("token")
        openPage(SpiralStartEvent.CreateAccount)
        val cancelsBefore = authentication.cancels
        inviteStore.offered.value = PendingInvite("other", inviterDisplayName = "Bob", inviterUserId = "@bob:spiral.md")
        awaitState { it.offeredInvite == StartInvite.Person(id = "@bob:spiral.md", name = "Bob") }
        advanceTimeBy(2.milliseconds)
        assertThat(state.phase).isEqualTo(StartPhase.WebOpen)
        assertThat(authentication.cancels).isEqualTo(cancelsBefore)
        assertThat(request.inviteToken).isEqualTo("token")
        eventSink(SpiralStartEvent.OpenOfferedInvite)
        awaitState { it.phase == StartPhase.Idle && it.offeredInvite == null && it.invite is StartInvite.Person }
        assertThat(inviteStore.acceptedOffers).isEqualTo(1)
        advanceTimeBy(2.milliseconds)
        assertThat(authentication.cancels).isEqualTo(cancelsBefore + 1)
    }

    @Test
    fun `present - a sign-in is in progress from the tap, before its page opens, until it ends`() = startTest {
        assertThat(request.isInProgress).isFalse()
        eventSink(SpiralStartEvent.CreateAccount)
        awaitState { it.phase == StartPhase.Starting }
        assertThat(request.isInProgress).isTrue()
        assertThat(request.isWaiting).isFalse()
    }

    @Test
    fun `present - an offered invitation refused leaves the page and the invitation`() = startTest {
        invites.value = PendingInvite("token")
        openPage(SpiralStartEvent.CreateAccount)
        val cancelsBefore = authentication.cancels
        inviteStore.offered.value = PendingInvite("other")
        awaitState { it.offeredInvite == StartInvite.Campaign }
        eventSink(SpiralStartEvent.KeepCurrentInvite)
        awaitState { it.offeredInvite == null }
        advanceTimeBy(2.milliseconds)
        assertThat(inviteStore.declinedOffers).isEqualTo(1)
        assertThat(state.phase).isEqualTo(StartPhase.WebOpen)
        assertThat(request.inviteToken).isEqualTo("token")
        assertThat(authentication.cancels).isEqualTo(cancelsBefore)
    }

    @Test
    fun `present - what is learnt of the same invitation cancels nothing, nor does its end`() = startTest {
        invites.value = PendingInvite("token")
        openPage(SpiralStartEvent.CreateAccount)
        val cancelsBefore = authentication.cancels
        invites.value = PendingInvite("token", inviterDisplayName = "Alice")
        awaitState { it.invite is StartInvite.Person }
        invites.value = null
        awaitState { it.invite == null }
        assertThat(state.phase).isEqualTo(StartPhase.WebOpen)
        assertThat(authentication.cancels).isEqualTo(cancelsBefore)
    }

    private fun startTest(block: suspend StartTestScope.() -> Unit) = runTest { runStart(block) }

    private suspend fun TestScope.runStart(block: suspend StartTestScope.() -> Unit) {
        val scope = StartTestScope(this)
        val presenter = createPresenter()
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }
            .onEach { scope.seen.add(it) }
            .launchIn(backgroundScope + UnconfinedTestDispatcher(testScheduler))
        scope.block()
    }

    private fun createPresenter(
        buildMeta: BuildMeta = aBuildMeta(),
    ) = SpiralStartPresenter(
        buildMeta = buildMeta,
        enterpriseService = FakeEnterpriseService(
            accountProviderAllowListResult = { providers },
            canConnectToAnyAccountProviderResult = { false },
        ),
        accountProviderDataSource = anAccountProviderDataSource(),
        loginModePresenter = createLoginModePresenter(
            oAuthActionFlow = actions,
            authenticationService = authentication,
        ),
        authenticationService = authentication,
        oAuthActionFlow = actions,
        pendingInviteStore = inviteStore,
        request = request,
        ageCheck = ageCheck,
        appClosed = appClosed,
    )
}

/** The presenter over virtual time, with every state it had. */
@OptIn(ExperimentalCoroutinesApi::class)
private class StartTestScope(
    private val testScope: TestScope,
) {
    val seen = mutableListOf<SpiralStartState>()

    val state: SpiralStartState
        get() {
            testScope.runCurrent()
            return seen.last()
        }

    fun eventSink(event: SpiralStartEvent) = state.eventSink(event)

    fun advanceTimeBy(duration: Duration) = testScope.advanceTimeBy(duration)

    /** The services of the tests take 1 ms for each thing. */
    fun awaitState(predicate: (SpiralStartState) -> Boolean): SpiralStartState {
        repeat(20) {
            if (predicate(state)) return state
            testScope.advanceTimeBy(1.milliseconds)
        }
        error("Not reached, the last phase is ${state.phase}")
    }

    /** What the view does with the address of the page: opens it, and clears it. */
    fun awaitUrl(): String {
        val withUrl = awaitState { it.loginModeState.loginMode is AsyncData.Success }
        val mode = withUrl.loginModeState.loginMode.dataOrNull() as LoginMode.OAuth
        withUrl.eventSink(SpiralStartEvent.ClearError)
        return mode.oAuthDetails.url
    }

    /** The service takes its time: a page that comes late is one too. */
    fun assertNoPageComes() {
        testScope.advanceTimeBy(1.seconds)
        assertThat(state.loginModeState.loginMode).isEqualTo(AsyncData.Uninitialized)
        assertThat(state.phase).isEqualTo(StartPhase.Idle)
    }

    fun openPage(tap: SpiralStartEvent = SpiralStartEvent.SignIn) {
        eventSink(tap)
        awaitUrl()
        eventSink(SpiralStartEvent.WebOpened)
        assertThat(state.phase).isEqualTo(StartPhase.WebOpen)
    }
}

private class RecordingAuthenticationService : MatrixAuthenticationService by FakeMatrixAuthenticationService() {
    var homeserverResult: () -> Result<MatrixHomeServerDetails> = { Result.success(aMatrixHomeServerDetails(supportsOAuthLogin = true)) }
    var loginResult: () -> Result<SessionId> = { Result.success(A_SESSION_ID) }
    val homeservers = mutableListOf<String>()
    val prompts = mutableListOf<OAuthPrompt>()
    val loginHints = mutableListOf<String?>()
    val callbacks = mutableListOf<String>()
    var cancels = 0
        private set

    override suspend fun setHomeserver(homeserver: String): Result<MatrixHomeServerDetails> = simulateLongTask {
        homeservers.add(homeserver)
        homeserverResult()
    }

    override suspend fun getOAuthUrl(prompt: OAuthPrompt, loginHint: String?): Result<OAuthDetails> = simulateLongTask {
        prompts.add(prompt)
        loginHints.add(loginHint)
        Result.success(OAuthDetails(A_SDK_URL))
    }

    override suspend fun cancelOAuthLogin(): Result<Unit> = simulateLongTask {
        cancels++
        Result.success(Unit)
    }

    override suspend fun loginWithOAuth(callbackUrl: String): Result<SessionId> = simulateLongTask {
        callbacks.add(callbackUrl)
        loginResult()
    }
}
