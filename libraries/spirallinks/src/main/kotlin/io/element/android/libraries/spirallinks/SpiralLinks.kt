/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

/**
 * The one reader and writer of Spiral's links (ADR-0072): `https://<host>/…` and `spiral:…`, two forms with one meaning.
 *
 * @param host the build's own server, which is also the Matrix server of everything a link names: `spiral.md` or `staging.spiral.md`.
 * @param appClipBundleId the iPhone App Clip that opens this server's invitations, in a build whose server has it on the App Store (prod).
 */
class SpiralLinks(host: String, private val appClipBundleId: String? = null) {
    private val host = host.lowercase()

    /** What [uri] points at; null when it isn't a link of this build's server or has a shape outside the grammar. */
    fun parse(uri: String): SpiralRoute? {
        val parts = UriParts.parse(uri)
        val path = parts?.path ?: return null
        return when (ownUri(parts)) {
            OwnUri.None -> null
            OwnUri.Web -> routeForPath(path)
            OwnUri.Scheme -> when {
                // `spiral:@alice`: nothing writes it.
                path.isNotEmpty() && !path.startsWith('/') -> null
                parts.authority.isNullOrEmpty() -> routeForPath(path)
                // `spiral://join/T`, the form the invitation page writes.
                parts.authority == JOIN -> inviteRoute(listOf(JOIN) + path.segments())
                else -> null
            }
        }
    }

    /** Whether only this app should answer [uri]. Its scheme and host decide, whatever is wrong with the rest. */
    fun ownUri(uri: String): OwnUri = UriParts.parse(uri)?.let(::ownUri) ?: OwnUri.None

    /** What the page that confirms a phone number answers in [uri]; null when it isn't that page's way back. Only a web link is one. */
    fun phoneLinkReturn(uri: String): PhoneLinkReturn? {
        val parts = UriParts.parse(uri) ?: return null
        if (ownUri(parts) != OwnUri.Web || parts.path != PHONE_LINKED_PATH) return null
        val nonce = fragmentParameter(uri, "nonce")?.takeIf(LinkGrammar::isPhoneCode)
        val code = fragmentParameter(uri, "code")?.takeIf(LinkGrammar::isPhoneCode) ?: return PhoneLinkReturn.Nothing(nonce)
        return PhoneLinkReturn.Confirmed(code = code, nonce = nonce)
    }

    private fun ownUri(parts: UriParts): OwnUri = when {
        parts.scheme == SPIRAL -> OwnUri.Scheme
        parts.scheme == HTTPS && parts.host == host -> OwnUri.Web
        else -> OwnUri.None
    }

    /** The person's link; null for another server's person or an ID no link can carry. */
    fun userRoute(userId: String): SpiralRoute.User? = SpiralRoute.User(userId).takeIf { pathOf(it) != null }

    /** The room's link: by its canonical alias when our server has it, else by its ID; null when neither is ours. */
    fun roomRoute(roomId: String, canonicalAlias: String?): SpiralRoute? = listOfNotNull(
        canonicalAlias?.let { SpiralRoute.RoomAlias(it) },
        SpiralRoute.Room(roomId),
    ).firstOrNull { pathOf(it) != null }

    /** The message's link, always by the room's ID: an alias can be given to another room. */
    fun eventRoute(roomId: String, eventId: String): SpiralRoute.Event? = SpiralRoute.Event(roomId, eventId).takeIf { pathOf(it) != null }

    /** The invitation's link; null for a malformed token. */
    fun inviteRoute(token: String): SpiralRoute.Invite? = SpiralRoute.Invite(token).takeIf { pathOf(it) != null }

    /**
     * Apple's default App Clip link carrying the invitation, `https://appclip.apple.com/id?p=<clip>&invite=<token>` (iOS
     * `ClipInviteLink.defaultLinkURL`): on an iPhone it opens the Clip's card where the web link can't, in Telegram's own browser. Null in a
     * build whose server has no Clip, or for a malformed token.
     */
    fun appClipUrl(route: SpiralRoute.Invite): String? {
        val clip = appClipBundleId ?: return null
        return pathOf(route)?.let { "$HTTPS://$APP_CLIP_HOST/id?p=$clip&invite=${route.token}" }
    }

    /** What the app hands a person to share or copy; null when [route] isn't a thing of this server. */
    fun webUrl(route: SpiralRoute): String? = pathOf(route)?.let { "$HTTPS://$host/$it" }

    /** The same in the app's own scheme, which carries no host. */
    fun schemeUrl(route: SpiralRoute): String? = pathOf(route)?.let {
        if (route is SpiralRoute.Invite) "$SPIRAL://$it" else "$SPIRAL:///$it"
    }

    private fun routeForPath(path: String): SpiralRoute? = matrixRoute(path.segments())
        ?: inviteRoute(path.segments())
        ?: contentRoute(path)

    private fun matrixRoute(segments: List<String>): SpiralRoute? {
        val first = segments.firstOrNull() ?: return null
        val second = segments.getOrNull(1)
        return when {
            segments.size > 2 -> null
            first == ALIAS -> second?.takeIf(LinkGrammar::isAliasLocalpart)?.let { SpiralRoute.RoomAlias("#$it:$host") }
            first.startsWith('@') && second == null -> first.drop(1).takeIf(LinkGrammar::isUserLocalpart)?.let { SpiralRoute.User("@$it:$host") }
            first.startsWith('!') -> first.drop(1).takeIf(LinkGrammar::isRoomLocalpart)?.let { roomOrEvent(roomIdOf(it), second) }
            else -> null
        }
    }

    private fun roomOrEvent(roomId: String, event: String?): SpiralRoute? = when {
        event == null -> SpiralRoute.Room(roomId)
        event.startsWith('$') && LinkGrammar.isEventLocalpart(event.drop(1)) -> SpiralRoute.Event(roomId, event)
        else -> null
    }

    /**
     * The link doesn't say the room's version, but the ID's shape does: from version 12 on it is the hash of the create event, 43
     * characters and no server. The older ones are ours.
     */
    private fun roomIdOf(localpart: String) = if (localpart.length == HASHED_ROOM_ID_LENGTH) "!$localpart" else "!$localpart:$host"

    private fun inviteRoute(segments: List<String>): SpiralRoute.Invite? = segments
        .takeIf { it.size == 2 && it.first() == JOIN }
        ?.let { inviteRoute(it.last()) }

    /** Exactly `/{word}/{id}`, with at most one trailing slash. */
    private fun contentRoute(path: String): SpiralRoute? {
        val segments = path.removeSuffix("/").split('/')
        if (segments.size != 3 || segments[0].isNotEmpty()) return null
        val id = segments[2]
        return when (segments[1]) {
            CATALOG -> SpiralRoute.CatalogTemplate(id).takeIf { LinkGrammar.isTemplateId(id) }
            FEED -> SpiralRoute.FeedPost(id.lowercase()).takeIf { LinkGrammar.isFeedPostId(id) }
            else -> null
        }
    }

    /** The path without its first slash. `@`, `!` and `$` are never percent-encoded. */
    private fun pathOf(route: SpiralRoute): String? = when (route) {
        is SpiralRoute.User -> localpartOf(route.userId, '@')?.takeIf(LinkGrammar::isUserLocalpart)?.let { "@$it" }
        is SpiralRoute.RoomAlias -> localpartOf(route.alias, '#')?.takeIf(LinkGrammar::isAliasLocalpart)?.let { "$ALIAS/$it" }
        is SpiralRoute.Room -> roomPath(route.roomId)
        is SpiralRoute.Event -> {
            val event = route.eventId.takeIf { it.startsWith('$') && LinkGrammar.isEventLocalpart(it.drop(1)) }
            event?.let { roomPath(route.roomId)?.plus("/$it") }
        }
        is SpiralRoute.Invite -> route.token.takeIf(LinkGrammar::isInviteToken)?.let { "$JOIN/$it" }
        is SpiralRoute.CatalogTemplate -> route.id.takeIf(LinkGrammar::isTemplateId)?.let { "$CATALOG/$it" }
        is SpiralRoute.FeedPost -> route.id.takeIf(LinkGrammar::isFeedPostId)?.let { "$FEED/${it.lowercase()}" }
    }

    private fun roomPath(roomId: String) = localpartOf(roomId, '!', allowsMissingServer = true)
        ?.takeIf(LinkGrammar::isRoomLocalpart)
        ?.let { "!$it" }

    /** The localpart of an identifier of our server. Room IDs may come without a server (room version 12). */
    private fun localpartOf(identifier: String, sigil: Char, allowsMissingServer: Boolean = false): String? {
        if (!identifier.startsWith(sigil)) return null
        val body = identifier.drop(1)
        return when {
            ':' in body -> body.substringBefore(':').takeIf { body.substringAfter(':') == host }
            allowsMissingServer -> body
            else -> null
        }
    }

    private fun String.segments() = split('/').filter { it.isNotEmpty() }

    private companion object {
        const val HTTPS = "https"
        const val APP_CLIP_HOST = "appclip.apple.com"
        const val SPIRAL = "spiral"
        const val JOIN = "join"
        const val ALIAS = "c"
        const val CATALOG = "catalog"
        const val FEED = "feed"
        const val HASHED_ROOM_ID_LENGTH = 43
    }
}
