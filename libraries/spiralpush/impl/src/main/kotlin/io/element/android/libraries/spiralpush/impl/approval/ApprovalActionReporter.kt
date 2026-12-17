/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import timber.log.Timber

/** Starts telling, at each foreground, what came of taps whose answer was lost. */
fun interface ApprovalActionReporter {
    fun start()
}

/**
 * Each time the app comes to the foreground, the taps whose answer was lost (a killed run, a message still on its way) are told once
 * (iOS `reportUnansweredAttempts`). Never in the background, and never a request: only reads of the cards (AD49).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultApprovalActionReporter(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val appForegroundStateService: AppForegroundStateService,
    private val runner: ApprovalActionRunner,
    // Made with it, so that it hears every sign-out of this process and takes the account's taps with it
    @Suppress("unused") private val store: ApprovalActionStore,
) : ApprovalActionReporter {
    private var job: Job? = null

    @Synchronized
    override fun start() {
        if (job != null) return
        job = appCoroutineScope.launch {
            appForegroundStateService.isInForeground.filter { it }.collect {
                runCatchingExceptions { runner.report() }.onFailure { Timber.tag(TAG).e("The approvals' report failed: ${it.javaClass.simpleName}") }
            }
        }
    }
}
