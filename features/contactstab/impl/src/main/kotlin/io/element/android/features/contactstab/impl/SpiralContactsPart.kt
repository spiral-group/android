/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.call.api.CallData
import io.element.android.features.call.api.ElementCallEntryPoint
import io.element.android.features.callstab.api.CallsContacts
import io.element.android.features.callstab.api.CallsContactsPart
import io.element.android.features.callstab.api.ContactsAnswer
import io.element.android.features.contactstab.impl.call.ContactCallEnd
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.withContext

/** «Contacts» of the Calls tab (concept A): the phone book's people found on Spiral, who one chats with, and one's assistants. */
@SingleIn(SessionScope::class)
@ContributesIntoSet(SessionScope::class)
class SpiralContactsPart(
    private val client: MatrixClient,
    private val presenter: ContactsPresenter,
    private val callEntryPoint: ElementCallEntryPoint,
    private val dispatchers: CoroutineDispatchers,
) : CallsContactsPart {
    @Composable
    override fun present(): CallsContacts {
        val state = presenter.present()
        return remember(state) { Contacts(state) }
    }

    private inner class Contacts(private val state: ContactsState) : CallsContacts {
        @Composable
        override fun Content(scope: HomeTabScope, contentPadding: PaddingValues, modifier: Modifier) =
            ContactsView(state = state, scope = scope, contentPadding = contentPadding, modifier = modifier)

        @Composable
        override fun rememberAnswer(query: String): ContactsAnswer? {
            val people = state.content as? ContactsContent.People
            val found by produceState<FoundPeople?>(initialValue = null, people, query) {
                // A phone book may be long
                value = if (people == null || query.isEmpty()) {
                    null
                } else {
                    withContext(dispatchers.computation) { people.answering(query, client.spiral::nameAnswers) }
                }
            }
            val latestEventSink by rememberUpdatedState(state.eventSink)
            return remember(found) { found?.let { PeopleAnswer(it) { event -> latestEventSink(event) } } }
        }

        @Composable
        override fun Overlay(scope: HomeTabScope) = ContactsOverlay(state = state, onCallEnd = { end -> follow(end, scope) })
    }

    /** The call as from the chat's own button. */
    private fun follow(end: ContactCallEnd, scope: HomeTabScope) = when (end) {
        is ContactCallEnd.Call -> callEntryPoint.startCall(CallData(client.sessionId, end.roomId, isAudioCall = end.isAudio))
        is ContactCallEnd.OpenChat -> scope.open(HomeRoute.Chat(end.roomId))
    }
}
