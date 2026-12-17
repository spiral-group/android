/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.api

import android.os.Parcelable
import androidx.compose.runtime.Composable
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.architecture.FeatureEntryPoint
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.parcelize.Parcelize

/**
 * The catalogue of ready interactive posts (I7 § 1.1), a full-screen flow pushed over the room it publishes into: the room is the scope's.
 * ✕ and Back on its root close it; Back on a page it pushed pops that page.
 */
interface SpiralCatalogEntryPoint : FeatureEntryPoint {
    fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        params: Params,
        callback: Callback,
    ): Node

    /** [templateId]: a catalogue link's template, whose page the catalogue opens on (I7 § 5); none for the catalogue itself. */
    @Parcelize
    data class Params(val templateId: String?) : NodeInputs, Parcelable

    /** What the catalogue hands to the room's flow (I7 § 1.4, § 2.4, § 6): the room's own threads, sends and sheets are the room's. */
    interface Callback : Plugin {
        /** ✕, or Back on the catalogue's root: the room shows again. */
        fun onClose()

        /**
         * A generation thread with [agent], opening with [openers], over the room and publishing into it (iOS `presentInteractivePostThread`):
         * the catalogue stays under it, so Back from the thread comes back to the page it was started from.
         */
        fun onStartThread(agent: UserId, openers: SpiralThreadOpeners)

        /** A template went into the room as [postId]: the catalogue closes, and the room goes to the post (iOS `scrollToBottom`). */
        fun onPublished(postId: EventId)

        /** «Create an agent»: the catalogue and the room give way to the Agents tab (iOS `presentAgentsTab`). */
        fun onShowAgents()

        /** The room's sheets over the catalogue: «Starting chat…» while a thread starts, the resolve sheet for a send's refusal. */
        @Composable
        fun Overlays()
    }
}
