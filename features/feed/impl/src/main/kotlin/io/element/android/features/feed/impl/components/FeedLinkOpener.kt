/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.plugins
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.permalink.PermalinkParser

/**
 * Where a link tapped in a post, a comment or a card goes (W12 § 9). The parser of chat links is asked first, as `MessagesNode` asks it:
 * a person, room or message link opens in the app, as a link from outside would, since the feed has no room of its own (W2 § 5.1).
 * Everything else goes through the app's handler: one of Spiral's own links back to the app, anybody else's page to its browser.
 * A post is someone else's text: only the http(s) URL as written comes here (`FeedLinks`), never a scheme the text names.
 */
internal fun feedLinkOpener(parser: PermalinkParser, uriHandler: UriHandler, openInApp: (PermalinkData) -> Unit): (String) -> Unit = { url ->
    when (val permalink = parser.parse(url)) {
        is PermalinkData.UserLink, is PermalinkData.RoomLink -> openInApp(permalink)
        is PermalinkData.FallbackLink, is PermalinkData.RoomEmailInviteLink -> uriHandler.openUri(url)
    }
}

/** What a page's node gives its view: the parser, and where a link that opens in the app goes. */
class FeedLinkRouting internal constructor(internal val parser: PermalinkParser, internal val openInApp: (PermalinkData) -> Unit)

/** How a screen opens a link: through the feed's [routing] when its node gave one, else (previews, a test of the view) the app's handler. */
@Composable
internal fun rememberFeedLinkOpener(routing: FeedLinkRouting?): (String) -> Unit {
    val uriHandler = LocalUriHandler.current
    return remember(routing, uriHandler) {
        if (routing == null) {
            { url: String -> uriHandler.openUri(url) }
        } else {
            feedLinkOpener(routing.parser, uriHandler, routing.openInApp)
        }
    }
}

/** A page's routing: a link that opens in the app goes to the session's flow through the page's callback. */
internal fun Node.feedLinkRouting(parser: PermalinkParser) = FeedLinkRouting(parser) { permalink ->
    plugins<FeedEntryPoint.Callback>().forEach { it.openLink(permalink) }
}
