/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import android.Manifest
import android.os.Build
import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsentRequirement
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.features.ftue.api.state.FtueState
import io.element.android.features.ftue.impl.spiral.SpiralFtueService.StepState
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.verification.SessionVerifiedStatus
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.libraries.permissions.test.FakePermissionStateProvider
import io.element.android.services.toolbox.test.sdk.FakeBuildVersionSdkIntProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SpiralFtueServiceTest {
    private val identityPage = StepState.Page(SpiralFtueStep.IdentityConfirmation)
    private val consentPage = StepState.Page(SpiralFtueStep.AiConsent)
    private val notificationsPage = StepState.Page(SpiralFtueStep.Notifications)
    private val waiting = StepState.Page(SpiralFtueStep.Waiting)

    @Test
    fun `a new account, not verified for a second while it has no identity yet, never shows the identity page`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified)
        val f = createService(verification = verification, identity = { Result.success(null) })
        advanceTimeBy(1.seconds)
        verification.emitVerifiedStatus(SessionVerifiedStatus.Verified)
        advanceTimeBy(10.seconds)
        assertThat(f.steps).doesNotContain(identityPage)
        assertThat(f.steps.last()).isEqualTo(StepState.Done)
    }

    @Test
    fun `not verified and no reason found asks after 5 s`() = runTest {
        val f = createService(verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified), identity = { Result.success(null) })
        advanceTimeBy(4.9.seconds)
        assertThat(f.steps.last()).isEqualTo(waiting)
        advanceTimeBy(200.milliseconds)
        assertThat(f.steps.last()).isEqualTo(identityPage)
    }

    @Test
    fun `an identity that isn't verified, or a failed lookup, asks at once`() = runTest {
        for (answer in listOf(Result.success(IdentityState.Pinned), Result.failure<IdentityState?>(IllegalStateException()))) {
            val f = createService(verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified), identity = { answer })
            advanceTimeBy(100.milliseconds)
            assertThat(f.steps.last()).isEqualTo(identityPage)
        }
    }

    @Test
    fun `a verified identity waits for the status, as no identity does`() = runTest {
        val f = createService(
            verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified),
            identity = { Result.success(IdentityState.Verified) },
        )
        advanceTimeBy(4.seconds)
        assertThat(f.steps).doesNotContain(identityPage)
    }

    @Test
    fun `verified from outside while the choose page shows goes on without a confirmed page`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified)
        val f = createService(verification = verification, identity = { Result.success(IdentityState.Pinned) })
        settle()
        assertThat(f.steps.last()).isEqualTo(identityPage)
        verification.emitVerifiedStatus(SessionVerifiedStatus.Verified)
        settle()
        assertThat(f.steps.last()).isEqualTo(StepState.Done)
    }

    @Test
    fun `the person's own confirmation keeps its page until it is done`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified)
        val f = createService(verification = verification, identity = { Result.success(IdentityState.Pinned) })
        settle()
        f.service.onConfirmationOpen(true)
        verification.emitVerifiedStatus(SessionVerifiedStatus.Verified)
        settle()
        assertThat(f.steps.last()).isEqualTo(identityPage)
        f.service.onConfirmationOpen(false)
        settle()
        assertThat(f.steps.last()).isEqualTo(StepState.Done)
    }

    // The staging walk, 2026-12-24: the page closed while the recovery key's last step ran, and the backup was never connected
    @Test
    fun `whatever is read meanwhile, the page the person confirms on is never closed under them`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified)
        val f = createService(verification = verification, identity = { Result.success(IdentityState.Pinned) })
        settle()
        f.service.onConfirmationOpen(true)
        val shown = f.steps.size
        for (status in listOf(SessionVerifiedStatus.Unknown, SessionVerifiedStatus.NotVerified, SessionVerifiedStatus.Verified)) {
            verification.emitVerifiedStatus(status)
            settle()
        }
        assertThat(f.steps.drop(shown)).isEmpty()
        assertThat(f.steps.last()).isEqualTo(identityPage)
    }

    @Test
    fun `a session that becomes unverified asks again`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.Verified)
        val f = createService(verification = verification, identity = { Result.success(IdentityState.Pinned) })
        settle()
        assertThat(f.steps.last()).isEqualTo(StepState.Done)
        verification.emitVerifiedStatus(SessionVerifiedStatus.NotVerified)
        settle()
        assertThat(f.steps.last()).isEqualTo(identityPage)
    }

    @Test
    fun `a cold start never waits for the consent read, with notifications to ask they come first`() = runTest {
        val consent = FakeAiConsentService(AiConsentRequirement.Unknown)
        val permissions = FakePermissionStateProvider(permissionGranted = false)
        val f = createService(consent = consent, permissions = permissions, signedInThisProcess = false)
        settle()
        assertThat(f.steps).containsExactly(notificationsPage).inOrder()
        // The answer; a page was shown, so the run waits for the read now, and asks
        permissions.setPermissionDenied(Manifest.permission.POST_NOTIFICATIONS, true)
        f.service.onAnswered()
        settle()
        assertThat(f.steps.last()).isEqualTo(waiting)
        consent.requirement.value = AiConsentRequirement.Required
        settle()
        assertThat(f.steps.last()).isEqualTo(consentPage)
        consent.requirement.value = AiConsentRequirement.NothingToAsk
        settle()
        assertThat(f.steps.last()).isEqualTo(StepState.Done)
        assertThat(f.service.lateConsent.value).isFalse()
    }

    @Test
    fun `a cold start with nothing to ask is over at once, and a late question covers instead of going back`() = runTest {
        val consent = FakeAiConsentService(AiConsentRequirement.Unknown)
        val f = createService(consent = consent, signedInThisProcess = false)
        settle()
        assertThat(f.steps).containsExactly(StepState.Done)
        assertThat(f.service.state.value).isEqualTo(FtueState.Complete)
        assertThat(f.service.isSettled.value).isFalse()
        consent.requirement.value = AiConsentRequirement.Required
        settle()
        assertThat(f.steps).containsExactly(StepState.Done)
        assertThat(f.service.lateConsent.value).isTrue()
        assertThat(f.service.isSettled.value).isFalse()
        consent.requirement.value = AiConsentRequirement.NothingToAsk
        settle()
        assertThat(f.service.lateConsent.value).isFalse()
        assertThat(f.service.isSettled.value).isTrue()
    }

    @Test
    fun `a sign-in in this process waits for the read, at most 10 s`() = runTest {
        val consent = FakeAiConsentService(AiConsentRequirement.Unknown)
        val f = createService(consent = consent, signedInThisProcess = true)
        settle()
        assertThat(f.steps.last()).isEqualTo(waiting)
        advanceTimeBy(9.9.seconds)
        assertThat(f.steps.last()).isEqualTo(waiting)
        advanceTimeBy(200.milliseconds)
        assertThat(f.steps.last()).isEqualTo(StepState.Done)
        // The read answers after all: the question covers
        consent.requirement.value = AiConsentRequirement.Required
        settle()
        assertThat(f.service.lateConsent.value).isTrue()
    }

    @Test
    fun `the 10 s bound starts when the consent read is what is waited for`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.Unknown)
        val f = createService(verification = verification, consent = FakeAiConsentService(AiConsentRequirement.Unknown), signedInThisProcess = true)
        advanceTimeBy(20.seconds)
        verification.emitVerifiedStatus(SessionVerifiedStatus.Verified)
        settle()
        assertThat(f.steps.last()).isEqualTo(waiting)
        advanceTimeBy(9.seconds)
        assertThat(f.steps.last()).isEqualTo(waiting)
        advanceTimeBy(2.seconds)
        assertThat(f.steps.last()).isEqualTo(StepState.Done)
    }

    @Test
    fun `a sign-in whose read answers in time asks the consent before notifications`() = runTest {
        val consent = FakeAiConsentService(AiConsentRequirement.Unknown)
        val f = createService(consent = consent, permissions = FakePermissionStateProvider(permissionGranted = false), signedInThisProcess = true)
        settle()
        advanceTimeBy(2.seconds)
        consent.requirement.value = AiConsentRequirement.Required
        settle()
        assertThat(f.steps).containsExactly(waiting, consentPage).inOrder()
        consent.requirement.value = AiConsentRequirement.NothingToAsk
        settle()
        assertThat(f.steps.last()).isEqualTo(notificationsPage)
        assertThat(f.service.lateConsent.value).isFalse()
    }

    @Test
    fun `the pages come in their order`() = runTest {
        val verification = FakeSessionVerificationService(SessionVerifiedStatus.NotVerified)
        val consent = FakeAiConsentService(AiConsentRequirement.Required)
        val permissions = FakePermissionStateProvider(permissionGranted = false)
        val lockScreen = FakeLockScreenService()
        val f = createService(verification, { Result.success(IdentityState.Pinned) }, consent, permissions, lockScreen)
        settle()
        verification.emitVerifiedStatus(SessionVerifiedStatus.Verified)
        settle()
        consent.requirement.value = AiConsentRequirement.NothingToAsk
        settle()
        permissions.setPermissionDenied(Manifest.permission.POST_NOTIFICATIONS, true)
        f.service.onAnswered()
        settle()
        lockScreen.setIsPinSetup(true)
        settle()
        assertThat(f.steps).containsExactly(
            // While the identity is looked up
            waiting,
            identityPage,
            consentPage,
            notificationsPage,
            StepState.Page(SpiralFtueStep.LockScreenSetup),
            StepState.Done,
        ).inOrder()
        assertThat(f.service.isSettled.value).isTrue()
    }

    @Test
    fun `below Android 13 notifications aren't asked`() = runTest {
        val f = createService(permissions = FakePermissionStateProvider(permissionGranted = false), sdk = Build.VERSION_CODES.S_V2)
        settle()
        assertThat(f.steps).containsExactly(StepState.Done)
    }

    /** The fakes answer after 1 ms. */
    private fun TestScope.settle() {
        advanceTimeBy(5.milliseconds)
        runCurrent()
    }

    private data class Fixture(val service: SpiralFtueService, val steps: List<StepState>)

    private fun TestScope.createService(
        verification: FakeSessionVerificationService = FakeSessionVerificationService(SessionVerifiedStatus.Verified),
        identity: (UserId) -> Result<IdentityState?> = { Result.success(null) },
        consent: FakeAiConsentService = FakeAiConsentService(AiConsentRequirement.NothingToAsk),
        permissions: FakePermissionStateProvider = FakePermissionStateProvider(permissionGranted = true),
        lockScreen: FakeLockScreenService = FakeLockScreenService().apply { setIsPinSetup(true) },
        sdk: Int = Build.VERSION_CODES.TIRAMISU,
        signedInThisProcess: Boolean = false,
    ): Fixture {
        val service = SpiralFtueService(
            client = FakeMatrixClient(encryptionService = FakeEncryptionService(getUserIdentityResult = identity)),
            sessionVerificationService = verification,
            aiConsentService = consent,
            permissionStateProvider = permissions,
            lockScreenService = lockScreen,
            sdkVersionProvider = FakeBuildVersionSdkIntProvider(sdk),
            signIn = { signedInThisProcess },
            sessionCoroutineScope = backgroundScope,
        )
        val steps = mutableListOf<StepState>()
        backgroundScope.launch {
            service.step.collect { if (it != StepState.Unknown) steps += it }
        }
        return Fixture(service, steps)
    }
}
