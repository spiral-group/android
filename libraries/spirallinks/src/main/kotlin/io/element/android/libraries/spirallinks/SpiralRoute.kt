/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

/**
 * What a Spiral link points at. Identifiers are plain Matrix identifiers, rebuilt with the host of the build's own server.
 *
 * Not `Parcelable`, as the module has no Android in it: to keep a route in saved state, keep [SpiralLinks.schemeUrl] and parse it back.
 */
sealed interface SpiralRoute {
    data class User(val userId: String) : SpiralRoute
    data class RoomAlias(val alias: String) : SpiralRoute
    data class Room(val roomId: String) : SpiralRoute
    data class Event(val roomId: String, val eventId: String) : SpiralRoute

    data class Invite(val token: String) : SpiralRoute {
        // The token takes a seat: never in a log line or a crash report.
        override fun toString() = "Invite(<redacted>)"
    }

    data class CatalogTemplate(val id: String) : SpiralRoute
    data class FeedPost(val id: String) : SpiralRoute
}
