/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agentplatform.api.model.JoinedResponse
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Instant

data class JoinedPerson(val userId: UserId, val joinedAt: Instant)

/**
 * Who came by the person's link and still has an account, newest first, as far as it was read.
 *
 * @property people each person once.
 * @property total how many there are in all, the pages not read yet included; `null` from a server that doesn't count them.
 * @property nextCursor where the next page starts; `null` at the end.
 */
@Immutable
data class JoinedPeople(
    val people: ImmutableList<JoinedPerson>,
    val total: Int?,
    val nextCursor: String?,
) {
    /**
     * The number to show: never smaller than the list it stands beside, and the list's own length once all of it is here (who came while the
     * person scrolled isn't in it yet) or when the server gives none.
     */
    val shownTotal: Int get() = if (nextCursor == null) people.size else maxOf(total ?: 0, people.size)

    /** The next [page] under this list: whoever is in both, as when somebody left between the two reads, stays where they are. */
    fun followedBy(page: JoinedPeople): JoinedPeople = JoinedPeople(
        people = (people + page.people).distinctBy { it.userId }.toImmutableList(),
        total = page.total,
        // A page that points at itself would be read forever
        nextCursor = page.nextCursor?.takeIf { it != nextCursor },
    )

    /** This first page read again over the list [shown]: nobody shown goes, and the next page is the one after this. */
    fun above(shown: JoinedPeople): JoinedPeople = copy(people = (people + shown.people).distinctBy { it.userId }.toImmutableList())
}

internal fun JoinedResponse.toJoinedPeople() = JoinedPeople(
    people = joined
        .filter { MatrixPatterns.isUserId(it.userId) }
        .map { JoinedPerson(UserId(it.userId), it.joinedAt) }
        .distinctBy { it.userId }
        .toImmutableList(),
    total = total?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt(),
    nextCursor = nextCursor,
)
