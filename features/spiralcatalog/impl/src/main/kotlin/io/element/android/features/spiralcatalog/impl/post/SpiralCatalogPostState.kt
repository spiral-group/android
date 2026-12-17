/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.compose.runtime.Immutable
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import kotlinx.collections.immutable.ImmutableList

/**
 * A template's page (I7 § 1.4): a pager over the shelf the tapped template lives in, opened on it.
 *
 * @property sectionTitle the shelf's title, as P4 names it; empty while the catalogue is read.
 * @property pages the shelf's templates, in P4's order; none while the catalogue is read. Swipes stay among them.
 * @property page the page in front, an index into [pages].
 * @property roomName the room a template is sent into: Send's label names it.
 * @property isSending a Send runs and no question of the resolve sheet is up: «Publishing…» over the page, which nothing else can be done on
 * meanwhile. While the sheet asks, the sheet alone is shown (as a draft's send, `SpiralPostHosts`).
 * @property isStarting a thread with the agent is being started (its source fetched): the agent's button spins, nothing else starts and
 * the pager holds still.
 * @property agentPicker the person's agents to choose from, once a path with the agent was chosen and they have several (RFC `chooseAgent`).
 * @property eventSink the person's actions.
 */
data class SpiralCatalogPostState(
    val sectionTitle: String,
    val pages: ImmutableList<CatalogPostPage>,
    val page: Int,
    val roomName: String,
    val isSending: Boolean,
    val isStarting: Boolean,
    val agentPicker: ImmutableList<AgentCard>?,
    val eventSink: (SpiralCatalogPostEvent) -> Unit,
) {
    /** The pill, «Section · n of N»; none while the catalogue is read. */
    val pill: CatalogPill? get() = pages.takeIf { it.isNotEmpty() }?.let { CatalogPill(sectionTitle, page + 1, it.size) }

    /** The page in front. */
    val current: CatalogPostPage? get() = pages.getOrNull(page)
}

/** «[section] · [number] of [count]». */
data class CatalogPill(val section: String, val number: Int, val count: Int)

/**
 * One template's page.
 *
 * @property item the template, as P4 reads it: its title, description, facts and ask in the reader's language.
 * @property aspect the post's shape, width over height, as the posts crate sizes it (`spiral_post_display_aspect`).
 * @property choice the action row.
 * @property send whether Send goes.
 * @property live the post being tried on this page: only the page in front has one, so one post runs at a time. None until it is packed
 * and opened, and for good when the posts crate refuses it: the page then keeps the catalogue's still.
 */
data class CatalogPostPage(
    val item: SpiralCatalogItem,
    val aspect: Double,
    val choice: CatalogChoice,
    val send: CatalogSend,
    val live: SpiralPostRef?,
)

/** The action row (iOS `InteractivePostCatalogChoiceAction`, `choiceAction(for:)`): the person's agent state with whether the template asks. */
sealed interface CatalogChoice {
    /** A template sent as it is: Send, and «Change with the agent» beside it when [canChange]. */
    data class Publish(val canChange: Boolean) : CatalogChoice

    /** A template the agent fills in: «Fill in with the agent», with «The agent will ask: [ask]» under it. */
    data class FillIn(val ask: String) : CatalogChoice

    /** No agent, and none on its way: «Create an agent». */
    data object CreateAgent : CatalogChoice

    /** The person's agent is being set up: the same button, off, with a spinner. */
    data object AgentSettingUp : CatalogChoice

    /** The person's agents couldn't be read (decision 129): Retry, spinning while [isReading]. Never «no agent». */
    data class AgentUnknown(val isReading: Boolean) : CatalogChoice
}

/** Whether Send goes (iOS `canSend`, `sendRefusal`). */
@Immutable
sealed interface CatalogSend {
    /** The files are on their way or being packed: off, with no line. */
    data object Waiting : CatalogSend

    data object Ready : CatalogSend

    /** Past what every reader opens, as the posts crate refused to pack it: off, with `screen_interactive_post_too_large_to_send` above. */
    data object TooLarge : CatalogSend

    /** The posts crate refused it for another reason: off, with no line (as iOS). */
    data object Refused : CatalogSend

    /**
     * The template's files didn't arrive, or not as the index describes them (§ 2.2 step 5: a mismatch counts as missing): off, with the
     * catalogue's «Check your connection and try again.» and Retry. Never kept: the page tries again whenever it is back in front (iOS
     * `loadArtifactIfMissing`).
     */
    data object Missing : CatalogSend
}

sealed interface SpiralCatalogPostEvent {
    /** The pager settled on [index]. */
    data class ShowPage(val index: Int) : SpiralCatalogPostEvent

    /** Send on the page of [itemId]: only the settled page in front sends. */
    data class Send(val itemId: String) : SpiralCatalogPostEvent

    /** Retry, when the template's files didn't arrive. */
    data object RetryFiles : SpiralCatalogPostEvent

    /** «Change with the agent». */
    data object Change : SpiralCatalogPostEvent

    /** «Fill in with the agent». */
    data object FillIn : SpiralCatalogPostEvent

    /** «Create an agent». */
    data object CreateAgent : SpiralCatalogPostEvent

    /** Retry, when the agents couldn't be read. */
    data object RetryAgents : SpiralCatalogPostEvent

    /** The agent chosen on the picker: the path chosen before it runs with them. */
    data class PickAgent(val agent: UserId) : SpiralCatalogPostEvent

    /** The picker closed with no agent chosen: nothing runs. */
    data object DismissPicker : SpiralCatalogPostEvent
}
