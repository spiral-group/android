/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import android.Manifest
import android.os.Build
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.aiconsent.api.AiConsentRequirement
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.features.ftue.api.state.FtueService
import io.element.android.features.ftue.api.state.FtueState
import io.element.android.features.ftue.api.state.SpiralFirstRun
import io.element.android.features.ftue.impl.state.DefaultFtueService
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.libraries.core.coroutine.mapState
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.verification.SessionVerificationService
import io.element.android.libraries.matrix.api.verification.SessionVerifiedStatus
import io.element.android.libraries.permissions.api.PermissionStateProvider
import io.element.android.services.toolbox.api.sdk.BuildVersionSdkIntProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Spiral's first run (A12-A14 § 6.2): identity, the AI consent, notifications, the lock screen, decided by [nextStep] from one
 * collector, so that no two decisions race. Element's analytics question is gone.
 *
 * Upstream's service asks for a confirmation on the first «not verified», which every new account reports for about a second; here
 * the identity page waits for a reason to show (an identity that isn't verified, a failed lookup, or 5 s).
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class, binding = binding<FtueService>(), replaces = [DefaultFtueService::class])
@ContributesBinding(SessionScope::class, binding = binding<SpiralFirstRun>())
class SpiralFtueService(
    private val client: MatrixClient,
    private val sessionVerificationService: SessionVerificationService,
    private val aiConsentService: AiConsentService,
    private val permissionStateProvider: PermissionStateProvider,
    private val lockScreenService: LockScreenService,
    private val sdkVersionProvider: BuildVersionSdkIntProvider,
    private val signIn: SpiralSignInMoment,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) : FtueService, SpiralFirstRun {
    private val identity = MutableStateFlow(IdentityGate.Undecided)
    private val hasOwnConfirmationOpen = MutableStateFlow(false)

    /** Moves after an answer the person gave outside this service: notifications, the lock screen. */
    private val answers = MutableStateFlow(0)

    /** The hold for the consent read: [HoldForConsent.Off] until a first run goes on, then on for [consentHoldLimit]. */
    private val hold = MutableStateFlow(HoldForConsent.Off)

    private val mutableStep = MutableStateFlow<StepState>(StepState.Unknown)
    private val mutableLateConsent = MutableStateFlow(false)
    private val mutableIsSettled = MutableStateFlow(false)

    /** The page to show, for [SpiralFtueFlowNode]; `null` when the first run is over. */
    internal val step: StateFlow<StepState> = mutableStep.asStateFlow()

    override val state: StateFlow<FtueState> = step.mapState {
        when (it) {
            StepState.Unknown -> FtueState.Unknown
            is StepState.Page -> FtueState.Incomplete
            StepState.Done -> FtueState.Complete
        }
    }

    override val lateConsent: StateFlow<Boolean> = mutableLateConsent.asStateFlow()
    override val isSettled: StateFlow<Boolean> = mutableIsSettled.asStateFlow()

    init {
        sessionCoroutineScope.launch { watchIdentity() }
        sessionCoroutineScope.launch {
            if (signIn.isInThisProcess(client.sessionId)) startHold()
        }
        sessionCoroutineScope.launch { decide() }
    }

    private suspend fun decide() {
        var isDoneOnce = false
        combine(
            combine(sessionVerificationService.sessionVerifiedStatus, identity, hasOwnConfirmationOpen, ::Triple),
            aiConsentService.requirement,
            hold,
            answers.mapLatest { asksNotifications() },
            lockScreenService.isSetupRequired(),
        ) { (verification, identity, isOpen), consent, hold, asksNotifications, asksLockScreen ->
            SpiralFtueInputs(
                holdsForConsent = hold == HoldForConsent.On,
                verification = verification,
                identity = identity,
                hasOwnConfirmationOpen = isOpen,
                consent = consent,
                asksNotifications = asksNotifications,
                asksLockScreen = asksLockScreen,
            )
        }
            .distinctUntilChanged()
            .collect { inputs ->
                val shownBefore = (mutableStep.value as? StepState.Page)?.step
                val unheld = inputs.copy(holdsForConsent = false).nextStep()
                // Over is over: the hold is for a first run going on
                val computed = if (isDoneOnce) unheld else inputs.nextStep()
                // The hold waits for the read between two pages, never in place of the page on screen
                val keepsPage = computed == SpiralFtueStep.Waiting && shownBefore != null && shownBefore != SpiralFtueStep.Waiting && shownBefore == unheld
                val next = if (keepsPage) shownBefore else computed
                if (computed == SpiralFtueStep.Waiting && unheld != SpiralFtueStep.Waiting) {
                    // The hold has its bound from the moment the consent read is what is waited for, not the verification
                    startHoldClock()
                }
                // Once over in this run, it stays over for the consent: a late question covers the app instead (W10 § 3.3)
                val isLateConsent = isDoneOnce && next == SpiralFtueStep.AiConsent
                val shown = if (isLateConsent) null else next
                if (shown == null) isDoneOnce = true
                mutableLateConsent.value = isLateConsent
                mutableStep.value = if (shown == null) StepState.Done else StepState.Page(shown)
                mutableIsSettled.value = shown == null && !isLateConsent && inputs.consent != AiConsentRequirement.Unknown
                if (shown != null && shown != SpiralFtueStep.Waiting) startHold()
            }
    }

    /** The gate of § 6.2: a verified status trusts at once; «not verified» looks for a reason to ask, and asks after 5 s anyway. */
    private suspend fun watchIdentity() {
        sessionVerificationService.sessionVerifiedStatus.collectLatest { status ->
            when (status) {
                SessionVerifiedStatus.Verified -> identity.value = IdentityGate.Trusted
                SessionVerifiedStatus.Unknown -> identity.value = IdentityGate.Undecided
                SessionVerifiedStatus.NotVerified -> coroutineScope {
                    identity.value = IdentityGate.Undecided
                    val timer = launch {
                        delay(identityLookupLimit)
                        identity.value = IdentityGate.Confirmable
                    }
                    val answer = client.encryptionService.getUserIdentity(client.sessionId, fallbackToServer = true)
                    // A failed lookup asks: better a page too many than an unconfirmed device that is never asked.
                    // No identity yet, or a verified one, waits: a new account becomes verified within a second
                    val isConfirmable = answer.fold(onSuccess = { it != null && it != IdentityState.Verified }, onFailure = { true })
                    if (isConfirmable) {
                        timer.cancel()
                        identity.value = IdentityGate.Confirmable
                    }
                }
            }
        }
    }

    private suspend fun asksNotifications(): Boolean {
        // Upstream's condition (DefaultFtueService.shouldAskNotificationPermissions)
        return if (sdkVersionProvider.isAtLeast(Build.VERSION_CODES.TIRAMISU)) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            val isPermissionDenied = permissionStateProvider.isPermissionDenied(permission).first()
            val isPermissionGranted = permissionStateProvider.isPermissionGranted(permission)
            !isPermissionGranted && !isPermissionDenied
        } else {
            false
        }
    }

    private fun startHold() {
        hold.compareAndSet(HoldForConsent.Off, HoldForConsent.On)
    }

    private var holdClockStarted = false

    private fun startHoldClock() {
        if (holdClockStarted) return
        holdClockStarted = true
        sessionCoroutineScope.launch {
            delay(consentHoldLimit)
            hold.value = HoldForConsent.Over
        }
    }

    /** The person is inside a way to confirm their identity, which shows its own «confirmed» page at the end. */
    internal fun onConfirmationOpen(isOpen: Boolean) {
        hasOwnConfirmationOpen.value = isOpen
    }

    /** The person answered a page whose answer isn't a flow of its own: notifications, the lock screen. */
    internal fun onAnswered() {
        answers.value++
    }

    internal sealed interface StepState {
        data object Unknown : StepState
        data class Page(val step: SpiralFtueStep) : StepState
        data object Done : StepState
    }

    private enum class HoldForConsent { Off, On, Over }

    internal companion object {
        val identityLookupLimit: Duration = 5.seconds

        /** Our number: how long a first run waits for the consent read before it goes on without it. */
        val consentHoldLimit: Duration = 10.seconds
    }
}
