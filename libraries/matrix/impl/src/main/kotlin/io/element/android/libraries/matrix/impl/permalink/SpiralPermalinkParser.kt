/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.permalink

import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomAlias
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.spirallinks.SpiralRoute

/**
 * Spiral's links first, then upstream's matrix.to and `matrix:` (W2, § 9.1). The one parser of a tap, a pill, plain text and a
 * notification, so that they all agree (ADR-0072 D2a).
 */
@ContributesBinding(AppScope::class, replaces = [DefaultPermalinkParser::class])
class SpiralPermalinkParser(
    private val spiralLinks: SpiralLinks,
    matrixToConverter: SpiralMatrixToConverter,
) : PermalinkParser {
    private val matrixLinks = DefaultPermalinkParser(matrixToConverter)

    override fun parse(uriString: String): PermalinkData {
        val route = spiralLinks.parse(uriString) ?: return matrixLinks.parse(uriString)
        return route.toPermalinkData() ?: PermalinkData.FallbackLink(uriString.toUri())
    }
}

/**
 * What a Spiral link is to the timeline. Null when it is no room and no person: an invitation, a template and a post open elsewhere, and
 * an id the grammar takes but the Matrix rules don't (a localpart of 255 characters makes an id that is too long).
 */
internal fun SpiralRoute.toPermalinkData(): PermalinkData? = when (this) {
    is SpiralRoute.User -> userId.takeIf(MatrixPatterns::isUserId)?.let { PermalinkData.UserLink(UserId(it)) }
    is SpiralRoute.RoomAlias -> alias.takeIf(MatrixPatterns::isRoomAlias)?.let { PermalinkData.RoomLink(RoomAlias(it).toRoomIdOrAlias()) }
    is SpiralRoute.Room -> roomId.takeIf(MatrixPatterns::isRoomId)?.let { PermalinkData.RoomLink(RoomId(it).toRoomIdOrAlias()) }
    is SpiralRoute.Event -> if (MatrixPatterns.isRoomId(roomId) && MatrixPatterns.isEventId(eventId)) {
        PermalinkData.RoomLink(RoomId(roomId).toRoomIdOrAlias(), eventId = EventId(eventId))
    } else {
        null
    }
    is SpiralRoute.Invite,
    is SpiralRoute.CatalogTemplate,
    is SpiralRoute.FeedPost -> null
}
