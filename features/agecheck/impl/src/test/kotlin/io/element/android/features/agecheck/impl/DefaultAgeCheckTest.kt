/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import android.app.Activity
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.api.AgeStore
import io.element.android.features.agecheck.api.AgeStoreOverride
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeOutcome
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeSituation
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** When the store is asked and what it is asked (age-signal-check.md §§ 2, 10). What an answer means is the SDK's rule's. */
@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAgeCheckTest : RobolectricTest() {
    private val closed = SpiralAgeRecord.Closed(SpiralAgeClosedReason.Refused)

    @Test
    fun `the first call says the age was never asked, the second has the answer, and both the same law`() = runTest {
        val answer = SpiralAgeAnswer.Shared(16, 17)
        val rule = aRuleThatAsks { SpiralAgeOutcome(SpiralAgeDecision.Refuse, closed, requestAge = false) }
        val records = InMemoryAgeRecordStore()
        val store = FakeAgeStore(ageResult = { answer })
        val decision = anAgeCheck(rule, records, store).check(SpiralAgeSituation.CreateAccount)
        assertThat(decision).isEqualTo(SpiralAgeDecision.Refuse)
        assertThat(rule.checks.map { it.answer }).containsExactly(SpiralAgeAnswer.NotAsked, answer).inOrder()
        assertThat(rule.checks.map { it.law }).containsExactly(SpiralAgeLaw.Applies, SpiralAgeLaw.Applies)
        assertThat(rule.checks.map { it.situation }.distinct()).containsExactly(SpiralAgeSituation.CreateAccount)
        assertThat(rule.checks.map { it.revision }.distinct()).containsExactly(AGE_CHECK_REVISION)
        assertThat(rule.checks.map { it.nowMillis }.distinct()).containsExactly(NOW)
        assertThat(records.record.value).isSameInstanceAs(closed)
        assertThat(store.lawCalls).isEqualTo(1)
    }

    @Test
    fun `where the rule doesn't want the age, the store is never asked for it`() = runTest {
        val store = FakeAgeStore(lawResult = { SpiralAgeLaw.DoesNotApply })
        val rule = FakeSpiralAgeRule { SpiralAgeOutcome(SpiralAgeDecision.Allow, null, requestAge = false) }
        assertThat(anAgeCheck(rule, store = store).check(SpiralAgeSituation.SignIn)).isEqualTo(SpiralAgeDecision.Allow)
        assertThat(store.ageCalls).isEqualTo(0)
    }

    @Test
    fun `a build without a store is an unknown law, and nothing is asked`() = runTest {
        val rule = FakeSpiralAgeRule { SpiralAgeOutcome(SpiralAgeDecision.Allow, null, requestAge = false) }
        assertThat(anAgeCheck(rule, store = null).check(SpiralAgeSituation.CreateAccount)).isEqualTo(SpiralAgeDecision.Allow)
        assertThat(rule.checks.single().law).isEqualTo(SpiralAgeLaw.Unknown)
        assertThat(rule.checks.single().answer).isEqualTo(SpiralAgeAnswer.NotAsked)
    }

    @Test
    fun `a store that never answers ends in an unknown law and an error, in a bounded time`() = runTest {
        val silentLaw = FakeAgeStore(lawResult = { awaitCancellation() })
        val rule = FakeSpiralAgeRule { SpiralAgeOutcome(SpiralAgeDecision.Allow, null, requestAge = false) }
        anAgeCheck(rule, store = silentLaw).check(SpiralAgeSituation.SignIn)
        assertThat(rule.checks.single().law).isEqualTo(SpiralAgeLaw.Unknown)
        assertThat(currentTime).isEqualTo(DefaultAgeCheck.LAW_TIMEOUT.inWholeMilliseconds)

        val asking = aRuleThatAsks { SpiralAgeOutcome(SpiralAgeDecision.AskToTryAgain, null, requestAge = false) }
        anAgeCheck(asking, store = FakeAgeStore(ageResult = { awaitCancellation() })).check(SpiralAgeSituation.CreateAccount)
        assertThat(asking.checks.last().answer).isEqualTo(SpiralAgeAnswer.Error)
    }

    @Test
    fun `a store that throws is an unknown law and an error`() = runTest {
        val rule = aRuleThatAsks { SpiralAgeOutcome(SpiralAgeDecision.AskToTryAgain, null, requestAge = false) }
        anAgeCheck(rule, store = FakeAgeStore(ageResult = { error("gone") })).check(SpiralAgeSituation.CreateAccount)
        assertThat(rule.checks.last().answer).isEqualTo(SpiralAgeAnswer.Error)
        anAgeCheck(rule, store = FakeAgeStore(lawResult = { error("gone") })).check(SpiralAgeSituation.CreateAccount)
        assertThat(rule.checks.last().law).isEqualTo(SpiralAgeLaw.Unknown)
    }

    @Test
    fun `with no screen to show the store's page over, the age is an error`() = runTest {
        val rule = aRuleThatAsks { SpiralAgeOutcome(SpiralAgeDecision.AllowForNow, null, requestAge = false) }
        val store = FakeAgeStore()
        anAgeCheck(rule, store = store, activity = null).check(SpiralAgeSituation.SignIn)
        assertThat(store.ageCalls).isEqualTo(0)
        assertThat(rule.checks.last().answer).isEqualTo(SpiralAgeAnswer.Error)
    }

    @Test
    fun `Check again reaches the rule as such`() = runTest {
        val rule = FakeSpiralAgeRule { SpiralAgeOutcome(SpiralAgeDecision.Refuse, closed, requestAge = false) }
        assertThat(anAgeCheck(rule, InMemoryAgeRecordStore(closed)).checkAgain()).isTrue()
        assertThat(rule.checks.single().isCheckAgain).isTrue()
        assertThat(rule.checks.single().situation).isEqualTo(SpiralAgeSituation.SignedIn)
        assertThat(rule.checks.single().record).isSameInstanceAs(closed)
    }

    @Test
    fun `Check again tells a store that gave no answer, or a range that says nothing, from one that did`() = runTest {
        suspend fun answered(store: AgeStore?, rule: FakeSpiralAgeRule) = anAgeCheck(rule, InMemoryAgeRecordStore(closed), store).checkAgain()
        // As the SDK's rule: what says nothing leaves the record as it was
        val asking = aRuleThatAsks { check ->
            val answer = check.answer
            val saysNothing = answer == SpiralAgeAnswer.Error || answer is SpiralAgeAnswer.Shared && answer.lowerBound == null && answer.upperBound == null
            SpiralAgeOutcome(SpiralAgeDecision.Refuse, if (saysNothing) check.record else closed, requestAge = false)
        }
        assertThat(answered(FakeAgeStore(ageResult = { SpiralAgeAnswer.Error }), asking)).isFalse()
        assertThat(answered(FakeAgeStore(ageResult = { SpiralAgeAnswer.Shared(null, null) }), asking)).isFalse()
        assertThat(answered(FakeAgeStore(ageResult = { SpiralAgeAnswer.Shared(16, 17) }), asking)).isTrue()
        assertThat(answered(FakeAgeStore(ageResult = { SpiralAgeAnswer.NotShared }), asking)).isTrue()
        val notAsking = FakeSpiralAgeRule { SpiralAgeOutcome(SpiralAgeDecision.Refuse, closed, requestAge = false) }
        assertThat(answered(FakeAgeStore(lawResult = { SpiralAgeLaw.Unknown }), notAsking)).isFalse()
        assertThat(answered(FakeAgeStore(lawResult = { SpiralAgeLaw.DoesNotApply }), notAsking)).isTrue()
    }

    @Test
    fun `the launch asks for a phone with an account or a closed one, and for no other`() = runTest {
        val rule = FakeSpiralAgeRule { SpiralAgeOutcome(SpiralAgeDecision.Allow, it.record, requestAge = false) }
        anAgeCheck(rule).checkAtLaunch()
        assertThat(rule.checks).isEmpty()
        anAgeCheck(rule, hasAccount = true).checkAtLaunch()
        assertThat(rule.checks).hasSize(1)
        assertThat(rule.checks.last().situation).isEqualTo(SpiralAgeSituation.SignedIn)
        anAgeCheck(rule, InMemoryAgeRecordStore(closed)).checkAtLaunch()
        assertThat(rule.checks).hasSize(2)
        assertThat(rule.checks.last().isCheckAgain).isFalse()
    }

    @Test
    fun `a return to the app, the store's own page over it included, asks nothing again`() = runTest {
        val rule = aRuleThatAsks { SpiralAgeOutcome(SpiralAgeDecision.AllowForNow, null, requestAge = false) }
        val store = FakeAgeStore()
        val check = anAgeCheck(rule, store = store, hasAccount = true)
        check.checkAtLaunch()
        check.checkAtLaunch()
        assertThat(store.lawCalls).isEqualTo(1)
        assertThat(store.ageCalls).isEqualTo(1)
    }

    @Test
    fun `a made-up store stands in for the real one, and only while it is chosen`() = runTest {
        val rule = FakeSpiralAgeRule { SpiralAgeOutcome(SpiralAgeDecision.Allow, null, requestAge = false) }
        val real = FakeAgeStore()
        var chosen: AgeStore? = FakeAgeStore(lawResult = { SpiralAgeLaw.DoesNotApply })
        val check = anAgeCheck(rule, store = real, override = { chosen })
        check.check(SpiralAgeSituation.SignIn)
        assertThat(rule.checks.last().law).isEqualTo(SpiralAgeLaw.DoesNotApply)
        assertThat(real.lawCalls).isEqualTo(0)
        chosen = null
        check.check(SpiralAgeSituation.SignIn)
        assertThat(real.lawCalls).isEqualTo(1)
    }

    private fun anAgeCheck(
        rule: FakeSpiralAgeRule,
        records: AgeRecordStore = InMemoryAgeRecordStore(),
        store: AgeStore? = FakeAgeStore(),
        activity: Activity? = Activity(),
        hasAccount: Boolean = false,
        override: AgeStoreOverride? = null,
    ) = DefaultAgeCheck(
        rule = rule,
        recordStore = records,
        stores = setOfNotNull(store),
        overrides = setOfNotNull(override),
        sessionStore = InMemorySessionStore(initialList = if (hasAccount) listOf(aSessionData()) else emptyList()),
        systemClock = FakeSystemClock(NOW),
    ).also { check ->
        heldActivity = activity
        activity?.let(check::setActivity)
    }

    // The check itself holds it weakly
    private var heldActivity: Activity? = null

    private companion object {
        const val NOW = 1_797_292_800_000L
    }
}
