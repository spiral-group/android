/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.logout.impl.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import io.element.android.features.logout.api.BeforeSessionSignOut
import io.element.android.features.logout.api.BeforeSignOut
import io.element.android.features.logout.api.BeforeSignOutSteps
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Ours: offline must not hold a sign-out up for longer than this, all the steps together. */
internal val BEFORE_SIGN_OUT_BOUND: Duration = 3.seconds

@ContributesBinding(SessionScope::class)
class DefaultBeforeSignOutSteps(
    private val steps: Set<BeforeSignOut>,
    private val sessionSteps: Set<BeforeSessionSignOut>,
    private val matrixClient: MatrixClient,
) : BeforeSignOutSteps {
    override suspend fun runAll() {
        runBeforeSignOut(steps.map { step -> suspend { step.run() } } + sessionSteps.map { step -> suspend { step.run(matrixClient) } })
    }

    override fun onSignOutRefused() {
        steps.forEach { step ->
            runCatchingExceptions { step.onSignOutRefused() }.onFailure { Timber.w(it, "A step could not undo itself after a refused sign-out") }
        }
        sessionSteps.forEach { step ->
            runCatchingExceptions { step.onSignOutRefused(matrixClient.sessionId) }
                .onFailure { Timber.w(it, "A step could not undo itself after a refused sign-out") }
        }
    }
}

/** The steps, together, within [BEFORE_SIGN_OUT_BOUND]; one that fails or hangs holds nothing up. */
internal suspend fun runBeforeSignOut(steps: List<suspend () -> Unit>) {
    if (steps.isEmpty()) return
    val finished = withTimeoutOrNull(BEFORE_SIGN_OUT_BOUND) {
        supervisorScope {
            steps.forEach { step ->
                launch {
                    runCatchingExceptions { step() }
                        .onFailure { Timber.w(it, "A step before the sign-out failed, the sign-out goes on") }
                }
            }
        }
        true
    }
    if (finished == null) Timber.w("The steps before the sign-out took longer than $BEFORE_SIGN_OUT_BOUND, the sign-out goes on")
}

@BindingContainer
@ContributesTo(SessionScope::class)
interface BeforeSignOutBindings {
    @Multibinds(allowEmpty = true)
    fun beforeSignOut(): Set<BeforeSignOut>
}

@BindingContainer
@ContributesTo(AppScope::class)
interface BeforeSessionSignOutBindings {
    @Multibinds(allowEmpty = true)
    fun beforeSessionSignOut(): Set<BeforeSessionSignOut>
}
