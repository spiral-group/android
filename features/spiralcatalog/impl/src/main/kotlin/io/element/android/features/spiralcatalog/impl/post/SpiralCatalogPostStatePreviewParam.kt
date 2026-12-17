/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.spiralcatalog.impl.catalogue.aCatalogItem
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogFact
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/** A page in every action row and send state (I7 § 1.4): previews show stills, as no post runs there. */
open class SpiralCatalogPostStatePreviewParam : PreviewParameterProvider<SpiralCatalogPostState> {
    override val values = sequenceOf(
        aPreviewPostState(),
        aPreviewPostState(choice = CatalogChoice.Publish(canChange = false)),
        aPreviewPostState(send = CatalogSend.TooLarge),
        aPreviewPostState(send = CatalogSend.Missing),
        aPreviewPostState(isStarting = true),
        aPreviewPostState(choice = CatalogChoice.FillIn(ask = "Who's coming, and when?")),
        aPreviewPostState(choice = CatalogChoice.CreateAgent),
        aPreviewPostState(choice = CatalogChoice.AgentSettingUp),
        aPreviewPostState(choice = CatalogChoice.AgentUnknown(isReading = false)),
        aPreviewPostState(isSending = true),
    )
}

internal fun aPreviewPostState(
    choice: CatalogChoice = CatalogChoice.Publish(canChange = true),
    send: CatalogSend = CatalogSend.Ready,
    isSending: Boolean = false,
    isStarting: Boolean = false,
    agentPicker: ImmutableList<AgentCard>? = null,
): SpiralCatalogPostState {
    val items = listOf(
        aCatalogItem("wheel", "Wheel of fortune").copy(
            facts = listOf(SpiralCatalogFact.PlayersGroup, SpiralCatalogFact.Names, SpiralCatalogFact.SameForAll),
        ),
        aCatalogItem("poll", "Poll"),
    )
    return SpiralCatalogPostState(
        sectionTitle = "For a group",
        pages = items.map { CatalogPostPage(item = it, aspect = 1.0, choice = choice, send = send, live = null) }.toImmutableList(),
        page = 0,
        roomName = "Friends",
        isSending = isSending,
        isStarting = isStarting,
        agentPicker = agentPicker,
        eventSink = {},
    )
}
