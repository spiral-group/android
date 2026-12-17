/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.impl.room.roomInfoUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import org.matrix.rustcomponents.sdk.Room
import timber.log.Timber

/**
 * Has the room's members read again ([refresh]) each time its member hint `io.element.functional_members` (MSC4171) names other
 * members, in [scope]. A member carries whether the hint names it as it was read (`RoomMember.isServiceMember`), and «People» leaves
 * those out; the hint may arrive just after an agent's join, which alone reads the members again (staging day 2026-12-10).
 *
 * A refresh that fails is logged and the next change is followed still. A room info subscription that fails is logged by
 * `mxCallbackFlow`, which then stays open and silent: no hint change is heard for the room's life, the room's other member reads go
 * on, and the count stays as of the last read until the room is opened again. Its `catch` only logs a failure of the flow itself.
 */
internal fun Room.refreshMembersOnServiceMemberChange(
    dispatchers: CoroutineDispatchers,
    scope: CoroutineScope,
    refresh: suspend () -> Unit,
): Job = roomInfoUpdates(dispatchers)
    .map { it.serviceMembers.toSet() }
    .distinctUntilChanged()
    // The hint as the room opened: its members are read anyway
    .drop(1)
    .onEach { runCatchingExceptions { refresh() }.onFailure { Timber.w("A room's members couldn't be read again: ${it.javaClass.simpleName}") } }
    .catch { Timber.w("A room's member hint is no longer followed: ${it.javaClass.simpleName}") }
    .launchIn(scope)
