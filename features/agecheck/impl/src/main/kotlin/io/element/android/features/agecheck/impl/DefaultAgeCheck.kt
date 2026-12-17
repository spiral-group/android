/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import android.app.Activity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.agecheck.api.AgeCheck
import io.element.android.features.agecheck.api.AgeStore
import io.element.android.features.agecheck.api.AgeStoreOverride
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeCheck
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeOutcome
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRule
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeSituation
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Asks the store the law question, then the age only when the SDK's rule wants it, and keeps what the rule gives back
 * (age-signal-check.md §§ 1, 2, 10). No line of this is logged: not the law, not an answer, not a decision.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<AgeCheck>())
class DefaultAgeCheck(
    private val rule: SpiralAgeRule,
    private val recordStore: AgeRecordStore,
    private val stores: Set<AgeStore>,
    private val overrides: Set<AgeStoreOverride>,
    private val sessionStore: SessionStore,
    private val systemClock: SystemClock,
) : AgeCheck {
    private val mutex = Mutex()

    // The store's page opens over it
    private var activity = WeakReference<Activity>(null)

    fun setActivity(activity: Activity) {
        this.activity = WeakReference(activity)
    }

    private val isLaunchChecked = AtomicBoolean(false)

    override suspend fun check(situation: SpiralAgeSituation): SpiralAgeDecision = mutex.withLock { ask(situation, isCheckAgain = false).decision }

    override suspend fun checkAgain(): Boolean = mutex.withLock {
        val asked = ask(SpiralAgeSituation.SignedIn, isCheckAgain = true)
        if (asked.answer == SpiralAgeAnswer.NotAsked) asked.law != SpiralAgeLaw.Unknown else saysSomething(asked.law, asked.answer)
    }

    /** The app's start, once per process, beside its restore. Nothing for a phone without an account, unless it is closed. */
    suspend fun checkAtLaunch() {
        if (!isLaunchChecked.compareAndSet(false, true)) return
        mutex.withLock {
            val isClosed = recordStore.record.first() is SpiralAgeRecord.Closed
            if (isClosed || sessionStore.getAllSessions().isNotEmpty()) ask(SpiralAgeSituation.SignedIn, isCheckAgain = false)
        }
    }

    private class Asked(val decision: SpiralAgeDecision, val law: SpiralAgeLaw, val answer: SpiralAgeAnswer)

    /** The rule's word: an error, or a range without usable bounds, gives a phone that keeps nothing nothing to keep. */
    private fun saysSomething(law: SpiralAgeLaw, answer: SpiralAgeAnswer): Boolean =
        rule.check(theCheck(law, answer, SpiralAgeSituation.SignedIn, record = null, isCheckAgain = true)).keep != null

    private suspend fun ask(situation: SpiralAgeSituation, isCheckAgain: Boolean): Asked {
        val store = overrides.firstNotNullOfOrNull { it.store() } ?: stores.firstOrNull()
        val law = store?.let { withinTime(LAW_TIMEOUT) { it.law() } } ?: SpiralAgeLaw.Unknown
        val outcome = judge(law, SpiralAgeAnswer.NotAsked, situation, isCheckAgain)
        if (!outcome.requestAge) return Asked(outcome.decision, law, SpiralAgeAnswer.NotAsked)
        val answer = activity.get()?.let { over -> store?.let { withinTime(AGE_TIMEOUT) { it.age(over) } } } ?: SpiralAgeAnswer.Error
        // The same reading of the law that the age was asked for with
        return Asked(judge(law, answer, situation, isCheckAgain).decision, law, answer)
    }

    private suspend fun judge(law: SpiralAgeLaw, answer: SpiralAgeAnswer, situation: SpiralAgeSituation, isCheckAgain: Boolean): SpiralAgeOutcome {
        val outcome = rule.check(theCheck(law, answer, situation, recordStore.record.first(), isCheckAgain))
        // A full disk keeps nothing: the answer stands in this process, and the next one asks again
        runCatchingExceptions { recordStore.keep(outcome.keep) }
        return outcome
    }

    private fun theCheck(law: SpiralAgeLaw, answer: SpiralAgeAnswer, situation: SpiralAgeSituation, record: SpiralAgeRecord?, isCheckAgain: Boolean) =
        SpiralAgeCheck(
            law = law,
            answer = answer,
            situation = situation,
            record = record,
            nowMillis = systemClock.epochMillis(),
            revision = AGE_CHECK_REVISION,
            isCheckAgain = isCheckAgain,
        )

    /** `null` for no answer in time, or a store that failed in a way it doesn't say. */
    private suspend fun <T : Any> withinTime(bound: Duration, ask: suspend () -> T): T? =
        withTimeoutOrNull(bound) { runCatchingExceptions { ask() }.getOrNull() }

    companion object {
        /** The store's two answers without a page of its own. */
        val LAW_TIMEOUT = 10.seconds

        /** Longer: the store may ask the person first, on its own page. */
        val AGE_TIMEOUT = 2.minutes
    }
}

/** The F-Droid build has no store, and no build but the debug one a made-up store. */
@BindingContainer
@ContributesTo(AppScope::class)
interface AgeCheckBindings {
    @Multibinds(allowEmpty = true)
    fun ageStores(): Set<AgeStore>

    @Multibinds(allowEmpty = true)
    fun ageStoreOverrides(): Set<AgeStoreOverride>
}
