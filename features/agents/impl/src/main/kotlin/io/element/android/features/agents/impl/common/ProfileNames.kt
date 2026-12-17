/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * People's names from their Matrix profiles, for the session (W5 § 3: looked up once per MXID): a screen opened again shows what was
 * read, without the MXID first. A read is never taken back by the screen that asked leaving, and at most [MAX_READS] are out at once.
 * A read that failed leaves the MXID until a screen asks again in a later opening.
 */
@SingleIn(SessionScope::class)
@Inject
class ProfileNames(
    private val matrixClient: MatrixClient,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) {
    private val limit = Semaphore(MAX_READS)
    private val namesState = MutableStateFlow<ImmutableMap<String, ProfileName>>(persistentMapOf())

    val names: StateFlow<ImmutableMap<String, ProfileName>> = namesState.asStateFlow()

    private val lock = Any()
    private val reading = mutableSetOf<String>()
    private val failed = mutableSetOf<String>()

    /**
     * Reads those not asked for yet, and of [retry] those whose read failed: a screen opened again tries them once more, so one opening
     * offline doesn't leave MXIDs for the session. A name shown stays while it is read again.
     */
    fun request(ids: Collection<String>, retry: Collection<String> = emptySet()) {
        for (id in ids) {
            if (!MatrixPatterns.isUserId(id)) {
                namesState.update { if (id in it) it else (it + (id to ProfileName.None)).toImmutableMap() }
            } else if (startsRead(id, isRetry = id in retry)) {
                namesState.update { if (id in it) it else (it + (id to ProfileName.Reading)).toImmutableMap() }
                sessionCoroutineScope.launch { read(id) }
            }
        }
    }

    private fun startsRead(id: String, isRetry: Boolean): Boolean = synchronized(lock) {
        val isNew = id !in namesState.value
        val starts = id !in reading && (isNew || isRetry && id in failed)
        if (starts) {
            reading += id
            failed -= id
        }
        starts
    }

    private suspend fun read(id: String) {
        val result = limit.withPermit { matrixClient.getProfile(UserId(id)) }
        val name = result.getOrNull()?.displayName?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(lock) {
            reading -= id
            if (result.isFailure) failed += id
        }
        namesState.update { (it + (id to if (name == null) ProfileName.None else ProfileName.Name(name))).toImmutableMap() }
    }

    companion object {
        const val MAX_READS = 4
    }
}

/** The names of [ids] as [profileNames] holds them; those it doesn't are asked for. */
@Composable
internal fun rememberProfileNames(profileNames: ProfileNames, ids: ImmutableSet<String>): Map<String, ProfileName> {
    // Each opening tries a failed read once more, not every time the list changes
    val retried = remember { mutableSetOf<String>() }
    LaunchedEffect(ids) {
        val retry = ids - retried
        retried += ids
        profileNames.request(ids, retry)
    }
    val names by profileNames.names.collectAsState()
    return names
}
