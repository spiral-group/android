/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.api.AgeCheck
import io.element.android.features.agecheck.test.FakeAgeCheck
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.features.agecheck.test.aClosedApp
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.awaitLastSequentialItem
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class AgeClosedPresenterTest {
    @get:Rule val warmUpRule = WarmUpRule()

    @Test
    fun `each account of the phone is offered, by its name or its address`() = runTest {
        aPresenter(sessions = listOf(aSessionData("@olena:s.md", userDisplayName = "Olena"), aSessionData("@second:s.md"))).test {
            val state = awaitLastSequentialItem()
            assertThat(state.reason).isEqualTo(SpiralAgeClosedReason.Refused)
            assertThat(state.accounts).containsExactly(
                ClosedAccount(SessionId("@olena:s.md"), "Olena"),
                ClosedAccount(SessionId("@second:s.md"), "@second:s.md"),
            ).inOrder()
        }
    }

    @Test
    fun `no account is not said before the accounts are read`() = runTest {
        aPresenter(sessions = emptyList()).test {
            assertThat(awaitItem().accounts).isNull()
            assertThat(awaitItem().accounts).isEmpty()
        }
    }

    @Test
    fun `Check again asks the store once, shows that it does, and follows the flag`() = runTest {
        val answer = CompletableDeferred<Boolean>()
        var asked = 0
        val appClosed = aClosedApp()
        val ageCheck = FakeAgeCheck(
            checkAgainResult = {
                asked++
                answer.await()
            },
        )
        aPresenter(appClosed = appClosed, ageCheck = ageCheck).test {
            awaitLastSequentialItem().eventSink(AgeClosedEvent.CheckAgain)
            val checking = awaitItem()
            assertThat(checking.isChecking).isTrue()
            checking.eventSink(AgeClosedEvent.CheckAgain)
            appClosed.close(SpiralAgeClosedReason.VerificationNeeded)
            answer.complete(true)
            val state = awaitLastSequentialItem()
            assertThat(state.isChecking).isFalse()
            assertThat(state.reason).isEqualTo(SpiralAgeClosedReason.VerificationNeeded)
            assertThat(state.isAgeUnknown).isFalse()
            assertThat(asked).isEqualTo(1)
        }
    }

    @Test
    fun `Check again without an answer says so, and Try again asks once more`() = runTest {
        val answers = mutableListOf(false, true)
        aPresenter(ageCheck = FakeAgeCheck(checkAgainResult = { answers.removeAt(0) })).test {
            awaitLastSequentialItem().eventSink(AgeClosedEvent.CheckAgain)
            val failed = awaitLastSequentialItem()
            assertThat(failed.isAgeUnknown).isTrue()
            assertThat(failed.isChecking).isFalse()
            assertThat(failed.reason).isEqualTo(SpiralAgeClosedReason.Refused)
            failed.eventSink(AgeClosedEvent.CheckAgain)
            assertThat(awaitLastSequentialItem().isAgeUnknown).isFalse()
            assertThat(answers).isEmpty()
        }
        aPresenter(ageCheck = FakeAgeCheck(checkAgainResult = { false })).test {
            awaitLastSequentialItem().eventSink(AgeClosedEvent.CheckAgain)
            awaitLastSequentialItem().eventSink(AgeClosedEvent.ClearError)
            assertThat(awaitLastSequentialItem().isAgeUnknown).isFalse()
        }
    }

    @Test
    fun `where it comes from and the accounts open and close`() = runTest {
        aPresenter().test {
            val state = awaitLastSequentialItem()
            state.eventSink(AgeClosedEvent.ShowSource)
            assertThat(awaitItem().isSourceShown).isTrue()
            state.eventSink(AgeClosedEvent.HideSource)
            assertThat(awaitItem().isSourceShown).isFalse()
            state.eventSink(AgeClosedEvent.ShowAccounts)
            assertThat(awaitItem().areAccountsShown).isTrue()
            state.eventSink(AgeClosedEvent.HideAccounts)
            assertThat(awaitItem().areAccountsShown).isFalse()
        }
    }

    @Test
    fun `the way to the developer options isn't in a store build`() = runTest {
        aPresenter(buildType = BuildType.RELEASE).test { assertThat(awaitLastSequentialItem().showDeveloperSettings).isFalse() }
        aPresenter(buildType = BuildType.DEBUG).test { assertThat(awaitLastSequentialItem().showDeveloperSettings).isTrue() }
    }

    @Test
    fun `the state says nothing of the age to whoever prints it`() {
        assertThat(anAgeClosedState().toString()).isEqualTo("AgeClosedState")
    }

    private fun aPresenter(
        appClosed: FakeAppClosed = aClosedApp(),
        ageCheck: AgeCheck = FakeAgeCheck(),
        sessions: List<SessionData> = listOf(aSessionData()),
        buildType: BuildType = BuildType.RELEASE,
    ) = AgeClosedPresenter(
        appClosed = appClosed,
        ageCheck = ageCheck,
        sessionStore = InMemorySessionStore(initialList = sessions),
        buildMeta = aBuildMeta(buildType),
    )
}
