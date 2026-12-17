/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.agecheck.api.AgeStore
import io.element.android.features.agecheck.api.AgeStoreOverride
import io.element.android.libraries.designsystem.components.preferences.DropdownOption
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The debug app only, whose source set no other build has: a made-up answer of the store, for a walk of every row of
 * age-signal-check.md § 1. It comes in where Play's would, and everything after it is the real thing. Kept, so that a walk can end the
 * process in between. From [Adult] on a law applies.
 */
enum class DebugAgeAnswer(
    private val words: String,
    val law: SpiralAgeLaw = SpiralAgeLaw.Applies,
    val answer: SpiralAgeAnswer = SpiralAgeAnswer.Error,
) : DropdownOption {
    RealStore("The real store"),
    LawUnknown("Law unknown", law = SpiralAgeLaw.Unknown),
    NoLaw("No law applies", law = SpiralAgeLaw.DoesNotApply),
    Adult("Adult", answer = SpiralAgeAnswer.Shared(lowerBound = 18, upperBound = null)),
    Minor("Minor", answer = SpiralAgeAnswer.Shared(lowerBound = 16, upperBound = 17)),
    NotShared("Not shared", answer = SpiralAgeAnswer.NotShared),
    Verification("Verification", answer = SpiralAgeAnswer.VerificationNeeded),
    Failed("Store fails", answer = SpiralAgeAnswer.Error);

    @Composable
    override fun getText(): String = words
}

@Inject
@SingleIn(AppScope::class)
class DebugAgeStoreSettings(preferenceDataStoreFactory: PreferenceDataStoreFactory) {
    private val store = preferenceDataStoreFactory.create("spiral_debug_age_store")
    private val answerKey = stringPreferencesKey("answer")

    val answer: Flow<DebugAgeAnswer> = store.data.map { preferences ->
        DebugAgeAnswer.entries.find { it.name == preferences[answerKey] } ?: DebugAgeAnswer.RealStore
    }

    suspend fun choose(answer: DebugAgeAnswer) {
        store.edit { it[answerKey] = answer.name }
    }
}

@ContributesIntoSet(AppScope::class)
class DebugAgeStore(private val settings: DebugAgeStoreSettings) : AgeStoreOverride {
    override suspend fun store(): AgeStore? {
        val chosen = settings.answer.first()
        if (chosen == DebugAgeAnswer.RealStore) return null
        return object : AgeStore {
            override suspend fun law() = chosen.law

            override suspend fun age(activity: Activity) = chosen.answer
        }
    }
}
