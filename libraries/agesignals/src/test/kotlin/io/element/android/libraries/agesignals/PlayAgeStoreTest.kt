/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agesignals

import android.app.Activity
import com.google.android.play.agesignals.AgeSignalsAccessResult
import com.google.android.play.agesignals.AgeSignalsException
import com.google.android.play.agesignals.AgeSignalsResult
import com.google.android.play.agesignals.ApplicableAgeFeaturesResult
import com.google.android.play.agesignals.model.AgeSignalsErrorCode
import com.google.android.play.agesignals.model.AgeSignalsStatus
import com.google.android.play.agesignals.model.ApplicableAgeFeature
import com.google.android.play.agesignals.testing.FakeAgeSignalsManager
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Play's answers through Google's own fake of its manager (age-signal-check.md § 10): what each means, and that bounds go through as given. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayAgeStoreTest : RobolectricTest() {
    private val play = FakeAgeSignalsManager()
    private val store = PlayAgeStore(newManager = { play })

    @Test
    fun `mandatory sharing is the law, an empty list is no law, an error is unknown`() = runTest {
        play.setNextApplicableAgeFeaturesResult(features(ApplicableAgeFeature.MANDATORY_SHARING))
        assertThat(answer { store.law() }).isEqualTo(SpiralAgeLaw.Applies)
        play.setNextApplicableAgeFeaturesResult(features())
        assertThat(answer { store.law() }).isEqualTo(SpiralAgeLaw.DoesNotApply)
        for (code in listOf(AgeSignalsErrorCode.APP_NOT_OWNED, AgeSignalsErrorCode.NETWORK_ERROR, AgeSignalsErrorCode.INTERNAL_ERROR)) {
            play.setNextApplicableAgeFeaturesException(AgeSignalsException(code))
            assertThat(answer { store.law() }).isEqualTo(SpiralAgeLaw.Unknown)
        }
    }

    @Test
    fun `a Play that can't even be reached is unknown too`() = runTest {
        assertThat(PlayAgeStore(newManager = { error("no Play here") }).law()).isEqualTo(SpiralAgeLaw.Unknown)
    }

    @Test
    fun `a shared range goes through with its bounds as Play gives them`() = runTest {
        for ((lower, upper) in listOf(18 to null, 16 to 17, 0 to 12, null to null)) {
            play.setNextAgeSignalsAccessResult(access(AgeSignalsStatus.SHARED))
            play.setNextAgeSignalsResult(AgeSignalsResult.builder().setAgeLower(lower).setAgeUpper(upper).build())
            val shared = answer { store.age(activity()) } as SpiralAgeAnswer.Shared
            assertThat(shared.lowerBound to shared.upperBound).isEqualTo(lower to upper)
        }
    }

    @Test
    fun `not shared and verification are answers, anything else is an error`() = runTest {
        play.setNextAgeSignalsAccessResult(access(AgeSignalsStatus.NOT_SHARED))
        assertThat(answer { store.age(activity()) }).isEqualTo(SpiralAgeAnswer.NotShared)
        play.setNextAgeSignalsAccessResult(access(AgeSignalsStatus.VERIFICATION_REQUIRED))
        assertThat(answer { store.age(activity()) }).isEqualTo(SpiralAgeAnswer.VerificationNeeded)
        play.setNextAgeSignalsAccessResult(access(AgeSignalsStatus.UNSPECIFIED))
        assertThat(answer { store.age(activity()) }).isEqualTo(SpiralAgeAnswer.Error)
        play.setNextRequestAgeSignalsAccessException(AgeSignalsException(AgeSignalsErrorCode.NETWORK_ERROR))
        assertThat(answer { store.age(activity()) }).isEqualTo(SpiralAgeAnswer.Error)
    }

    @Test
    fun `a range that can't be read after it was shared is an error, not a refusal`() = runTest {
        play.setNextAgeSignalsAccessResult(access(AgeSignalsStatus.SHARED))
        play.setNextAgeSignalsException(AgeSignalsException(AgeSignalsErrorCode.INTERNAL_ERROR))
        assertThat(answer { store.age(activity()) }).isEqualTo(SpiralAgeAnswer.Error)
    }

    private fun features(vararg features: Int) = ApplicableAgeFeaturesResult.builder().setFeatures(features.toSet()).build()

    private fun access(status: Int) = AgeSignalsAccessResult.builder().setAgeSignalsStatus(status).build()

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).get()

    /** Play's tasks answer on the main looper. */
    private suspend fun <T> TestScope.answer(ask: suspend () -> T): T {
        val answer = backgroundScope.async { ask() }
        repeat(3) {
            runCurrent()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        runCurrent()
        return answer.await()
    }
}
