/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl.everyone

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.collections.immutable.ImmutableList

/** Everyone who came by the person's link. */
data class EveryoneState(
    val content: EveryoneContent,
    val eventSink: (EveryoneEvent) -> Unit,
)

@Immutable
sealed interface EveryoneContent {
    data object Loading : EveryoneContent

    /** The first page couldn't be read, and nothing was read before. */
    data object Failed : EveryoneContent

    data class People(val people: ImmutableList<EveryonePerson>, val more: MorePeople) : EveryoneContent
}

/** `user`: `null` until the profile is read. `day`: the day they joined, in the reader's words. */
@Immutable
data class EveryonePerson(val userId: UserId, val user: MatrixUser?, val day: String)

/** Under the last person. */
enum class MorePeople {
    /** That was everyone. */
    None,

    /** The next page is read when the end comes near. */
    Ready,
    Loading,

    /** The next page, or the first one when the list was opened again: the people shown are from before. */
    Failed,
}

sealed interface EveryoneEvent {
    /** The first page, again. */
    data object Retry : EveryoneEvent

    /** The end is near, or Retry under the list. */
    data object LoadMore : EveryoneEvent

    data class PersonShown(val userId: UserId) : EveryoneEvent
}
