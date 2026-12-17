/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.permalink

import io.element.android.appconfig.SpiralEnvironment
import io.element.android.libraries.spirallinks.SpiralLinks

/** The links of this build's own server, for a room, which the graph doesn't make. The graph's is features/links's. */
internal val spiralLinks = SpiralLinks(SpiralEnvironment.SERVER_NAME)

/** A room's link to share: by its alias on our server, else by its id. Throws when it has neither, so that the action fails. */
internal fun SpiralLinks.roomLink(roomId: String, canonicalAlias: String?): String =
    roomRoute(roomId, canonicalAlias)?.let(::webUrl) ?: throw NoSpiralLinkException()

/** A message's link to share, always by the room's id. Throws when either id isn't of our server. */
internal fun SpiralLinks.eventLink(roomId: String, eventId: String): String =
    eventRoute(roomId, eventId)?.let(::webUrl) ?: throw NoSpiralLinkException()

/** A room or a message of another server has no Spiral link, and Spiral shares no other. */
class NoSpiralLinkException : IllegalStateException("No Spiral link for this room or event")
