/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.blocked

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.agents.api.model.BlockedContact
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Instant

internal class AgentBlockedStatePreviewParam : PreviewParameterProvider<AgentBlockedState> {
    private val bob = BlockedContact("@bob:spiral.md", "Bob", Instant.parse("2026-11-20T10:00:00Z"))
    private val nameless = BlockedContact("@x7f3k9:example.org", null, Instant.parse("2026-11-19T10:00:00Z"))

    override val values = sequenceOf(
        anAgentBlockedState(BlockedListState.Rows(persistentListOf(bob, nameless), LoadMore.None)),
        anAgentBlockedState(BlockedListState.Loading),
        anAgentBlockedState(BlockedListState.Empty),
        anAgentBlockedState(BlockedListState.Failed),
        anAgentBlockedState(BlockedListState.Rows(persistentListOf(bob, nameless), LoadMore.Failed), unblocking = bob.contactId),
        anAgentBlockedState(BlockedListState.Rows(persistentListOf(bob), LoadMore.None), confirming = bob),
    )
}

internal fun anAgentBlockedState(
    list: BlockedListState,
    unblocking: String? = null,
    confirming: BlockedContact? = null,
) = AgentBlockedState(
    agentName = "Olena's assistant",
    list = list,
    unblocking = unblocking,
    confirming = confirming,
    line = null,
    snackbarMessage = null,
    eventSink = {},
)
