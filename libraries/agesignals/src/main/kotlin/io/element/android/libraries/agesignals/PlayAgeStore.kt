/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agesignals

import android.app.Activity
import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.play.agesignals.AgeSignalsAccessRequest
import com.google.android.play.agesignals.AgeSignalsManager
import com.google.android.play.agesignals.AgeSignalsManagerFactory
import com.google.android.play.agesignals.AgeSignalsRequest
import com.google.android.play.agesignals.ApplicableAgeFeaturesRequest
import com.google.android.play.agesignals.model.AgeSignalsStatus
import com.google.android.play.agesignals.model.ApplicableAgeFeature
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import io.element.android.features.agecheck.api.AgeStore
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google Play's answer, as it gives it. Only the two bounds are read: where the range comes from, the install's id and the rest of Play's
 * result are left unread. Nothing is logged, neither an answer nor an error: an error's code is an answer too.
 */
@ContributesIntoSet(AppScope::class)
class PlayAgeStore internal constructor(
    private val newManager: () -> AgeSignalsManager,
) : AgeStore {
    @Inject
    constructor(@ApplicationContext context: Context) : this(newManager = { AgeSignalsManagerFactory.create(context) })

    /** An app that Play didn't install, or a Play that can't answer, is an error, and so unknown. */
    override suspend fun law(): SpiralAgeLaw = runCatchingExceptions {
        val features = newManager().getApplicableAgeFeatures(ApplicableAgeFeaturesRequest.builder().build()).answer().features()
        if (ApplicableAgeFeature.MANDATORY_SHARING in features) SpiralAgeLaw.Applies else SpiralAgeLaw.DoesNotApply
    }.getOrDefault(SpiralAgeLaw.Unknown)

    override suspend fun age(activity: Activity): SpiralAgeAnswer = runCatchingExceptions {
        val manager = newManager()
        val access = manager.requestAgeSignalsAccess(AgeSignalsAccessRequest.builder().setActivity(activity).build()).answer()
        when (access.ageSignalsStatus()) {
            AgeSignalsStatus.SHARED -> {
                val range = manager.checkAgeSignals(AgeSignalsRequest.builder().build()).answer()
                SpiralAgeAnswer.Shared(lowerBound = range.ageLower(), upperBound = range.ageUpper())
            }
            AgeSignalsStatus.NOT_SHARED -> SpiralAgeAnswer.NotShared
            AgeSignalsStatus.VERIFICATION_REQUIRED -> SpiralAgeAnswer.VerificationNeeded
            // Unspecified, none, or one that a later Play adds
            else -> SpiralAgeAnswer.Error
        }
    }.getOrDefault(SpiralAgeAnswer.Error)
}

private suspend fun <T> Task<T>.answer(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
    addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}
