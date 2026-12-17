/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * What the catalogue hands on rather than doing itself (I7 § 1.4, § 6): a thread with the agent, which is I6's; the room, once a template
 * was sent into it; the Agents tab. The room is the catalogue's own: a thread started from here publishes into it.
 */
interface SpiralCatalogHandOffs {
    /**
     * A generation thread with [agent] for a post into the catalogue's room, opening with [openers]: the template as a seed for «Change with
     * the agent» and «Fill in with the agent», the person's words for «Describe a new one» (iOS `changeTemplate`, `startNew`).
     */
    fun startThread(agent: UserId, openers: SpiralThreadOpeners)

    /**
     * A template was sent into the room named [roomName] as [postId]: the catalogue closes, the room says where it went and goes to the
     * post at its end, as to a message sent there (I7 § 2.4; iOS `scrollToBottom`).
     */
    fun published(roomName: String, postId: EventId)

    /** «Create an agent»: the Agents tab, where the server sets the person's agent up (iOS `showAgents`). */
    fun showAgents()
}
