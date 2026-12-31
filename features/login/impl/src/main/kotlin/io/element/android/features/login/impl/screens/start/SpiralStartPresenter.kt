/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.features.agecheck.api.AgeCheck
import io.element.android.features.agecheck.api.AppClosed
import io.element.android.features.agecheck.api.isClosed
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.features.links.api.PendingInviteStore
import io.element.android.features.login.impl.accountprovider.AccountProviderDataSource
import io.element.android.features.login.impl.login.LoginMode
import io.element.android.features.login.impl.login.LoginModeEvent
import io.element.android.features.login.impl.login.LoginModeState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.matrix.api.auth.MatrixAuthenticationService
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeSituation
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.api.OAuthActionFlow
import io.element.android.libraries.oauth.api.OAuthCallback
import io.element.android.libraries.spirallinks.PendingInvite
import kotlinx.coroutines.launch

/**
 * The start of a sign-in and the wait for its answer. The sign-in itself stays upstream's, in `LoginModePresenter`; this knows which
 * button was tapped, whether the page is in front, and whether a callback answers anything.
 */
@Inject
class SpiralStartPresenter(
    private val buildMeta: BuildMeta,
    private val enterpriseService: EnterpriseService,
    private val accountProviderDataSource: AccountProviderDataSource,
    private val loginModePresenter: Presenter<LoginModeState>,
    private val authenticationService: MatrixAuthenticationService,
    private val oAuthActionFlow: OAuthActionFlow,
    private val pendingInviteStore: PendingInviteStore,
    private val request: SpiralSignInRequest,
    private val ageCheck: AgeCheck,
    private val appClosed: AppClosed,
) : Presenter<SpiralStartState> {
    @Composable
    override fun present(): SpiralStartState {
        val coroutineScope = rememberCoroutineScope()
        val loginModeState = loginModePresenter.present()
        val latestLoginModeState by rememberUpdatedState(loginModeState)
        var phase by remember { mutableStateOf(request.phase) }
        var flow by remember { mutableStateOf<StartFlow?>(null) }
        var pendingInvite by remember { mutableStateOf<PendingInvite?>(null) }
        val offeredInvite by pendingInviteStore.offered.collectAsState()
        val deadInvite by pendingInviteStore.dead.collectAsState()
        var exchangedInviteToken by remember { mutableStateOf<String?>(null) }
        // Beside upstream's errors
        var error by remember { mutableStateOf<Throwable?>(null) }
        var isAgeUnknown by remember { mutableStateOf(false) }
        var isOver by remember { mutableStateOf(false) }
        // Two attempts can end in the same error with no frame between them
        var attempts by remember { mutableIntStateOf(0) }

        fun setPhase(newPhase: StartPhase) {
            phase = newPhase
            when (newPhase) {
                StartPhase.WebOpen -> request.open(pendingInvite?.token)
                StartPhase.Returned -> request.onReturned()
                StartPhase.Idle -> request.end()
                StartPhase.Starting,
                StartPhase.Exchanging -> request.busy()
            }
        }

        fun cancel() {
            setPhase(StartPhase.Idle)
            coroutineScope.launch { authenticationService.cancelOAuthLogin() }
        }

        /** Before the page opens, so that nobody has typed anything by then (age-signal-check.md § 2). Every other answer closes the app. */
        suspend fun passesAgeCheck(newFlow: StartFlow): Boolean {
            val isInClosedApp = appClosed.isClosed()
            // The way in of a closed app, to export or delete: it stays closed, whatever the store would say
            if (isInClosedApp && newFlow == StartFlow.SignIn) return true
            val situation = when (newFlow) {
                StartFlow.Register -> SpiralAgeSituation.CreateAccount
                StartFlow.SignIn -> SpiralAgeSituation.SignIn
            }
            when (ageCheck.check(situation)) {
                // A closed app that opens by it starts anew, and this screen goes with it
                SpiralAgeDecision.Allow,
                SpiralAgeDecision.AllowForNow -> if (!isInClosedApp) return true
                SpiralAgeDecision.AskToTryAgain -> isAgeUnknown = true
                SpiralAgeDecision.AskToShare,
                SpiralAgeDecision.AskToVerify,
                SpiralAgeDecision.Refuse -> Unit
            }
            isOver = isInClosedApp && !isAgeUnknown
            setPhase(StartPhase.Idle)
            return false
        }

        fun start(newFlow: StartFlow) {
            if (!phase.canStart || latestLoginModeState.loginMode is AsyncData.Loading) return
            setPhase(StartPhase.Starting)
            attempts++
            flow = newFlow
            coroutineScope.launch {
                if (!passesAgeCheck(newFlow)) return@launch
                val accountProvider = enterpriseService.accountProviderAllowList().singleOrNull()
                if (accountProvider == null) {
                    error = IllegalStateException("There is not one server to sign in to")
                    return@launch
                }
                accountProviderDataSource.setAccountProvider(accountProvider)
                // The page that was left without an answer, if there is one
                authenticationService.cancelOAuthLogin()
                latestLoginModeState.eventSink(
                    LoginModeEvent.Submit(
                        // The prompt is the same for both, see withStartParameters
                        isAccountCreation = false,
                        homeserverUrl = accountProvider.serverNameOrBaseUrl(),
                        resolvedHomeserverUrl = null,
                        loginHint = null,
                    )
                )
            }
        }

        // Upstream's presenter collects the same flow, and makes the session or cancels the request
        LaunchedEffect(Unit) {
            oAuthActionFlow.collect { action ->
                if (!phase.awaitsCallback) return@collect
                when (action) {
                    is OAuthAction.Success -> if (OAuthCallback.of(action.url).isAuthorization) {
                        exchangedInviteToken = request.inviteToken
                        setPhase(StartPhase.Exchanging)
                    } else {
                        setPhase(StartPhase.Returned)
                    }
                    is OAuthAction.GoBack -> setPhase(StartPhase.Idle)
                    null -> Unit
                }
            }
        }

        LaunchedEffect(Unit) {
            pendingInviteStore.pending.collect { invite ->
                // A link was opened while the page was: that page has the former invitation, or none
                if (invite != null && invite.token != request.inviteToken && phase.awaitsCallback) cancel()
                pendingInvite = invite
            }
        }

        LaunchedEffect(Unit) {
            request.strayCallback.collect { isStray ->
                if (isStray) {
                    request.clearStrayCallback()
                    // Not of the former page while another is being opened, and not over a session that is being made
                    if (phase == StartPhase.Idle) error = IllegalStateException("No sign-in waits for a callback")
                }
            }
        }

        val loginMode = remember(loginModeState.loginMode, flow, pendingInvite, error) {
            error?.let { AsyncData.Failure(it) } ?: loginModeState.loginMode.forStart(flow, pendingInvite?.token)
        }
        LaunchedEffect(loginMode, attempts) {
            if (loginMode is AsyncData.Failure) {
                when (phase) {
                    StartPhase.Starting -> setPhase(StartPhase.Idle)
                    // The SDK keeps a request whose state the callback did not have, so a forged one ends nothing
                    StartPhase.Exchanging -> {
                        request.keep(exchangedInviteToken)
                        phase = StartPhase.Returned
                    }
                    StartPhase.Idle,
                    StartPhase.WebOpen,
                    StartPhase.Returned -> Unit
                }
            }
        }

        fun handleEvent(event: SpiralStartEvent) {
            when (event) {
                SpiralStartEvent.CreateAccount -> start(StartFlow.Register)
                SpiralStartEvent.SignIn -> start(StartFlow.SignIn)
                SpiralStartEvent.WebOpened -> setPhase(StartPhase.WebOpen)
                SpiralStartEvent.Resumed,
                SpiralStartEvent.Left -> if (phase == StartPhase.WebOpen) setPhase(StartPhase.Returned)
                SpiralStartEvent.OpenOfferedInvite -> coroutineScope.launch { pendingInviteStore.acceptOffer() }
                SpiralStartEvent.KeepCurrentInvite -> coroutineScope.launch { pendingInviteStore.declineOffer() }
                SpiralStartEvent.TryAgain -> {
                    val tapped = flow
                    // Not a second tap, which would clear what the first one started
                    if (tapped != null && phase.canStart) {
                        loginModeState.eventSink(LoginModeEvent.ClearError)
                        start(tapped)
                    }
                }
                SpiralStartEvent.TryAgeCheckAgain -> {
                    isAgeUnknown = false
                    start(StartFlow.Register)
                }
                SpiralStartEvent.ClearError -> {
                    isAgeUnknown = false
                    error = null
                    loginModeState.eventSink(LoginModeEvent.ClearError)
                }
            }
        }

        return SpiralStartState(
            applicationName = buildMeta.productionApplicationName,
            environmentName = SpiralEnvironment.server.screenMark,
            version = buildMeta.versionName,
            showDeveloperSettings = buildMeta.buildType != BuildType.RELEASE,
            invite = pendingInvite?.toStartInvite(),
            deadInvite = deadInvite.takeIf { pendingInvite == null },
            offeredInvite = offeredInvite?.toStartInvite(),
            phase = phase,
            flow = flow,
            loginModeState = loginModeState.copy(loginMode = loginMode),
            isAgeUnknown = isAgeUnknown,
            isOver = isOver,
            eventSink = ::handleEvent,
        )
    }
}

private val StartPhase.awaitsCallback: Boolean
    get() = this == StartPhase.WebOpen || this == StartPhase.Returned

private fun AsyncData<LoginMode>.forStart(flow: StartFlow?, inviteToken: String?): AsyncData<LoginMode> = when (this) {
    is AsyncData.Success -> when (val mode = data) {
        is LoginMode.OAuth -> AsyncData.Success(LoginMode.OAuth(mode.oAuthDetails.withStartParameters(flow, inviteToken)))
        // Spiral has no password, so this is a server that is not set up
        LoginMode.PasswordLogin -> AsyncData.Failure(IllegalStateException("The server offers no OAuth login"))
    }
    is AsyncData.Failure, is AsyncData.Loading, AsyncData.Uninitialized -> this
}

private fun PendingInvite.toStartInvite(): StartInvite {
    val name = inviterDisplayName?.takeIf { it.isNotBlank() } ?: return StartInvite.Campaign
    return StartInvite.Person(id = inviterUserId ?: name, name = name)
}

/** A word for developers, not for translation, as on iOS. */
internal val SpiralEnvironment.Server.screenMark: String?
    get() = when (this) {
        SpiralEnvironment.Server.PROD,
        SpiralEnvironment.Server.DEV -> null
        SpiralEnvironment.Server.STAGING -> "Staging"
    }
