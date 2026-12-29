/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl.everyone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.spiralinvite.impl.InviteStore
import io.element.android.libraries.architecture.Presenter
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/**
 * Everyone you invited: who was read before is there from the first frame, and the first page is read each time the page is opened, as Invite
 * to Spiral's own reads end when it is left; the next ones come as the end nears. A person's profile is looked up when their row is in
 * sight, so a list of hundreds asks for no more than was looked at.
 */
@Inject
class EveryonePresenter(
    private val store: InviteStore,
    private val joinedDays: JoinedDays,
) : Presenter<EveryoneState> {
    @Composable
    override fun present(): EveryoneState {
        val scope = rememberCoroutineScope()
        val joined = store.joined
        var read by remember { mutableStateOf(Read.Opening) }

        suspend fun readNext() {
            read = if (store.readNext()) Read.Done else Read.Failed
        }

        LaunchedEffect(Unit) {
            store.startAnew()
            readNext()
        }

        // One read at a time
        fun ask() {
            if (read == Read.Opening || read == Read.Asked) return
            if (read == Read.Done && store.joined?.nextCursor == null) return
            val isRetry = read == Read.Failed
            read = Read.Asked
            scope.launch {
                readNext()
                // What failed the page failed the names in sight with it, and a row still on screen doesn't ask again
                if (isRetry && read == Read.Done) store.readFailedProfiles()
            }
        }

        fun handle(event: EveryoneEvent) {
            when (event) {
                EveryoneEvent.Retry, EveryoneEvent.LoadMore -> ask()
                is EveryoneEvent.PersonShown -> scope.launch { store.readProfile(event.userId) }
            }
        }

        // The words of a day are made once a list, not once a profile
        val days = remember(joined) { joined?.people.orEmpty().associate { it.userId to joinedDays.of(it.joinedAt.toEpochMilliseconds()) } }
        val content = when {
            joined != null -> EveryoneContent.People(
                people = joined.people
                    .map { EveryonePerson(userId = it.userId, user = store.userOf(it.userId), day = days.getValue(it.userId)) }
                    .toImmutableList(),
                more = when {
                    read == Read.Failed -> MorePeople.Failed
                    read == Read.Asked -> MorePeople.Loading
                    joined.nextCursor == null -> MorePeople.None
                    read == Read.Opening -> MorePeople.Loading
                    else -> MorePeople.Ready
                },
            )
            read == Read.Failed -> EveryoneContent.Failed
            else -> EveryoneContent.Loading
        }
        return EveryoneState(content = content, eventSink = ::handle)
    }

    private enum class Read {
        /** The first page, by itself. */
        Opening,

        /** The next page as the end nears, or what failed, again. */
        Asked,
        Failed,
        Done,
    }
}
