/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.api

import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The one flag of a closed app: the root, the sync and the push registrations read it, and only the age rule's answer changes it. It is
 * kept on the phone, so a process that starts closed knows it before it shows anything.
 */
interface AppClosed {
    /** `null` until the phone's record is read, once per process. */
    val state: StateFlow<AppClosedState?>

    /**
     * The closed screen has an account's page over it, and so a sync: the sign-out asks whether the messages have another copy, which is
     * known only while one runs. Without it nobody could sign out of their only device.
     */
    val isAccountOpen: MutableStateFlow<Boolean>
}

sealed interface AppClosedState {
    data object Open : AppClosedState

    class Closed(val reason: SpiralAgeClosedReason) : AppClosedState
}

suspend fun AppClosed.isClosed(): Boolean = state.filterNotNull().first() is AppClosedState.Closed

/** [block], cancelled as soon as the app closes; nothing at all while it is closed. What is dropped so isn't kept for later. */
suspend fun AppClosed.whileOpen(block: suspend () -> Unit) = coroutineScope {
    if (isClosed()) return@coroutineScope
    val work = launch(start = CoroutineStart.UNDISPATCHED) { block() }
    // Unconfined, as it only waits: its end then adds no turn of the dispatcher to the block's
    val closing = launch(Dispatchers.Unconfined) {
        state.first { it is AppClosedState.Closed }
        work.cancel()
    }
    work.invokeOnCompletion { closing.cancel() }
}
