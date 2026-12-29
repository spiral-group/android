/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.appnav.intent

import android.content.Intent
import dev.zacsweers.metro.Inject
import io.element.android.features.links.api.IdentityPageReturns // AGENT-PLATFORM
import io.element.android.features.share.api.ShareIntentData
import io.element.android.features.share.api.ShareIntentHandler
import io.element.android.libraries.deeplink.api.DeeplinkData
import io.element.android.libraries.deeplink.api.DeeplinkParser
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.api.OAuthIntentResolver
import io.element.android.libraries.spirallinks.OwnUri // AGENT-PLATFORM
import io.element.android.libraries.spirallinks.PhoneLinkReturn // AGENT-PLATFORM
import io.element.android.libraries.spirallinks.SpiralLinks // AGENT-PLATFORM
import io.element.android.libraries.spirallinks.SpiralRoute // AGENT-PLATFORM
import timber.log.Timber

sealed interface ResolvedIntent {
    data class Navigation(val deeplinkData: DeeplinkData) : ResolvedIntent
    data class OAuth(val oAuthAction: OAuthAction) : ResolvedIntent
    data class Permalink(val permalinkData: PermalinkData) : ResolvedIntent

    // AGENT-PLATFORM: no Login: Element's mobile sign-in links are not ours (W2, § 9.2)
    data class IncomingShare(val shareIntentData: ShareIntentData) : ResolvedIntent

    // AGENT-PLATFORM: Spiral's links that are not a room or a person (W2, § 3)
    data class SpiralInvite(val route: SpiralRoute.Invite) : ResolvedIntent

    /** A post of the feed: its page over Latest; signed out it waits for the sign-in. */
    data class SpiralFeedPost(val route: SpiralRoute.FeedPost) : ResolvedIntent

    /** A template of the catalogue: the room picker, then its page over the chosen room; signed out it waits for the sign-in (I7 § 5). */
    data class SpiralCatalogTemplate(val route: SpiralRoute.CatalogTemplate) : ResolvedIntent

    /** The browser's page for a phone number has come back: a confirmed number is its account's to finish, a cancelled one opens nothing (ADR-0100 § 1). */
    data class SpiralPhoneLink(val link: PhoneLinkReturn) : ResolvedIntent

    /** A page of our host the app has no screen for: a named browser shows it, see OwnLinkBrowser. */
    data class SpiralWebPage(val url: String) : ResolvedIntent {
        // It may hold what looks like an invitation
        override fun toString() = "SpiralWebPage(<redacted>)"
    }
}

@Inject
class IntentResolver(
    private val deeplinkParser: DeeplinkParser,
    private val oAuthIntentResolver: OAuthIntentResolver,
    private val permalinkParser: PermalinkParser,
    private val shareIntentHandler: ShareIntentHandler,
    private val spiralLinks: SpiralLinks, // AGENT-PLATFORM
    private val identityPageReturns: IdentityPageReturns, // AGENT-PLATFORM: A16-5
) {
    fun resolve(intent: Intent): ResolvedIntent? {
        if (intent.canBeIgnored()) return null

        // Coming from a notification?
        val deepLinkData = deeplinkParser.getFromIntent(intent)
        if (deepLinkData != null) return ResolvedIntent.Navigation(deepLinkData)

        // Coming during login using OAuth?
        val oAuthAction = oAuthIntentResolver.resolve(intent)
        if (oAuthAction != null) return ResolvedIntent.OAuth(oAuthAction)

        val actionViewData = intent
            .takeIf { it.action == Intent.ACTION_VIEW }
            ?.dataString

        // AGENT-PLATFORM: from outside, only Spiral's links open, never matrix.to, matrix: or Element's web (W2, § 7). MainActivity is
        // exported, so any app can send any URL: the parser's answer counts, never the intent filters.
        if (actionViewData != null) {
            // The identity page's return, taken only by the flow that waits for it, opens nothing (W10 § 8.2)
            if (spiralLinks.ownUri(actionViewData) == OwnUri.Scheme && identityPageReturns.offer(actionViewData)) return null
            // The phone page's way back, whatever it says: never a page for the browser (ADR-0100)
            spiralLinks.phoneLinkReturn(actionViewData)?.let { return ResolvedIntent.SpiralPhoneLink(it) }
            when (spiralLinks.ownUri(actionViewData)) {
                OwnUri.Web,
                OwnUri.Scheme -> return resolveSpiralLink(actionViewData)
                OwnUri.None -> Unit
            }
        }

        // AGENT-PLATFORM: no mobile configuration link (mobile.element.io): an intent never starts a sign-in (W2, § 9.2)

        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val data = shareIntentHandler.handleIncomingShareIntent(intent) ?: return null
            return ResolvedIntent.IncomingShare(data)
        }

        // Unknown intent
        Timber.w("Unknown intent")
        return null
    }

    // AGENT-PLATFORM: W2, §§ 3 and 5. One arm per kind, so that a new kind doesn't compile without its own; SpiralIntentResolverTest holds
    // the arms to OwnLinkKinds, the list the guards of a tap inside the app read.
    private fun resolveSpiralLink(url: String): ResolvedIntent? {
        val isScheme = spiralLinks.ownUri(url) == OwnUri.Scheme
        return when (val route = spiralLinks.parse(url)) {
            null -> spiralWebPage(url, isScheme)
            // A person, a room, a message: the same parser as a tap in a message
            is SpiralRoute.User,
            is SpiralRoute.Room,
            is SpiralRoute.RoomAlias,
            is SpiralRoute.Event -> permalinkParser.parse(url)
                .takeIf { it !is PermalinkData.FallbackLink }
                ?.let { ResolvedIntent.Permalink(it) }
                ?: spiralWebPage(url, isScheme)
            is SpiralRoute.Invite -> ResolvedIntent.SpiralInvite(route)
            is SpiralRoute.FeedPost -> ResolvedIntent.SpiralFeedPost(route)
            // The catalogue's room picker, then the template's page (I7 § 5); what the id is to this build, the catalogue says there
            is SpiralRoute.CatalogTemplate -> ResolvedIntent.SpiralCatalogTemplate(route)
        }
    }

    /** An https page of our host goes to the browser; a `spiral:` URL the app can't read is nothing. */
    private fun spiralWebPage(url: String, isScheme: Boolean): ResolvedIntent? = if (isScheme) {
        Timber.i("A spiral: link this build can't open was ignored")
        null
    } else {
        ResolvedIntent.SpiralWebPage(url)
    }
}

private fun Intent.canBeIgnored(): Boolean {
    if (flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return true
    return action == Intent.ACTION_MAIN &&
        categories?.contains(Intent.CATEGORY_LAUNCHER) == true
}
