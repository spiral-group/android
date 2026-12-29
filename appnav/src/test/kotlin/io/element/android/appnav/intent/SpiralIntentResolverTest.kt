/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.intent

import android.content.Intent
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.links.api.IdentityPageReturns
import io.element.android.features.share.api.ShareIntentData
import io.element.android.features.share.test.FakeShareIntentHandler
import io.element.android.libraries.androidutils.browser.OwnLinkKinds
import io.element.android.libraries.deeplink.api.DeeplinkData
import io.element.android.libraries.deeplink.impl.DefaultDeeplinkParser
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.auth.FakeOAuthRedirectUrlProvider
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.impl.DefaultOAuthIntentResolver
import io.element.android.libraries.oauth.impl.DefaultOAuthUrlParser
import io.element.android.libraries.oauth.test.FakeOAuthIntentResolver
import io.element.android.libraries.spirallinks.PhoneLinkReturn
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.spirallinks.SpiralRoute
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** W2 § 13, IntentResolver: what an intent from outside may open. */
class SpiralIntentResolverTest : RobolectricTest() {
    private val parsed = mutableListOf<String>()
    private val aUserLink = PermalinkData.UserLink(UserId("@alice:spiral.md"))

    private fun resolver(
        deeplink: DeeplinkData? = null,
        oAuth: OAuthAction? = null,
        permalink: (String) -> PermalinkData = { aUserLink },
        share: ShareIntentData? = null,
        identityPageReturns: IdentityPageReturns = IdentityPageReturns { false },
    ) = IntentResolver(
        deeplinkParser = { deeplink },
        oAuthIntentResolver = FakeOAuthIntentResolver { oAuth },
        permalinkParser = FakePermalinkParser { url ->
            parsed += url
            permalink(url)
        },
        shareIntentHandler = FakeShareIntentHandler { share },
        spiralLinks = SpiralLinks("spiral.md"),
        identityPageReturns = identityPageReturns,
    )

    private fun view(url: String) = Intent(Intent.ACTION_VIEW, url.toUri())

    @Test
    fun `a person, a room, an alias and a message go through the parser of the timeline`() {
        val urls = listOf(
            "https://spiral.md/@alice",
            "spiral:///@alice",
            "HTTPS://SPIRAL.md//@alice",
            "https://spiral.md/c/general",
            "https://spiral.md/!PGBmctdJNFwoAOHtvM",
            "spiral:///!PGBmctdJNFwoAOHtvM/\$WUzJ-abZT4jooldYohZlI8ueLnHGrng5De38aiOg31M",
        )
        for (url in urls) {
            assertThat(resolver().resolve(view(url))).isEqualTo(ResolvedIntent.Permalink(aUserLink))
        }
        assertThat(parsed).isEqualTo(urls)
    }

    // AGENT-PLATFORM: A16-5
    @Test
    fun `the identity page's return goes to the open flow and opens nothing, and one no flow takes is ignored as any spiral link`() {
        val offered = mutableListOf<String>()
        val taken = resolver(identityPageReturns = {
            offered += it
            true
        })
        val notTaken = resolver(identityPageReturns = {
            offered += it
            false
        })
        val url = "spiral://phrase-changed?result=changed&nonce=$NONCE"

        assertThat(taken.resolve(view(url))).isNull()
        assertThat(notTaken.resolve(view(url))).isNull()
        // An https page is never a return
        assertThat(taken.resolve(view("https://spiral.md/@alice"))).isEqualTo(ResolvedIntent.Permalink(aUserLink))
        assertThat(offered).containsExactly(url, url)
    }

    // ADR-0100 § 1: the way back of the page that confirms a phone number

    @Test
    fun `the phone page's way back is that whatever it says, and no page for the browser`() {
        val confirmed = resolver().resolve(view("https://spiral.md/phone/linked#code=$NONCE&nonce=$NONCE"))
        assertThat(confirmed).isEqualTo(ResolvedIntent.SpiralPhoneLink(PhoneLinkReturn.Confirmed(code = NONCE, nonce = NONCE)))
        assertThat(confirmed.toString()).doesNotContain(NONCE)
        val cancelled = resolver().resolve(view("https://spiral.md/phone/linked#result=cancelled&nonce=$NONCE"))
        assertThat(cancelled).isEqualTo(ResolvedIntent.SpiralPhoneLink(PhoneLinkReturn.Nothing(nonce = NONCE)))
        assertThat(cancelled.toString()).doesNotContain(NONCE)
        assertThat(resolver().resolve(view("https://spiral.md/phone/linked"))).isEqualTo(ResolvedIntent.SpiralPhoneLink(PhoneLinkReturn.Nothing(nonce = null)))
        // Another app may claim the scheme, so nothing comes back through it
        assertThat(resolver().resolve(view("spiral:///phone/linked#code=$NONCE&nonce=$NONCE"))).isNull()
        assertThat(parsed).isEmpty()
    }

    @Test
    fun `a link from outside opens a screen exactly for the kinds the guards of a tap send to the app`() {
        val links = SpiralLinks("spiral.md")
        // Every kind the sealed interface permits: a new kind fails here until it has a sample
        val samples = SpiralRoute::class.java.permittedSubclasses.map { kind ->
            sampleRoutes.firstOrNull { kind.isInstance(it) } ?: error("no sample of ${kind.simpleName}")
        }
        assertThat(samples).isNotEmpty()
        for (route in samples) {
            val url = links.webUrl(route)!!
            val opensAScreen = when (resolver().resolve(view(url))) {
                is ResolvedIntent.Permalink, is ResolvedIntent.SpiralInvite, is ResolvedIntent.SpiralFeedPost, is ResolvedIntent.SpiralCatalogTemplate -> true
                else -> false
            }
            assertWithMessage(url).that(opensAScreen).isEqualTo(OwnLinkKinds.hasScreen(route))
        }
    }

    // I7 row 23: the catalogue's link has its screen

    @Test
    fun `a catalogue link opens the catalogue's route in both forms, through no permalink`() {
        for (url in listOf("https://spiral.md/catalog/poll", "spiral:///catalog/poll", "https://spiral.md/catalog/poll/", "HTTPS://SPIRAL.md/catalog/poll")) {
            assertWithMessage(url).that(resolver().resolve(view(url)))
                .isEqualTo(ResolvedIntent.SpiralCatalogTemplate(SpiralRoute.CatalogTemplate("poll")))
        }
        assertThat(parsed).isEmpty()
    }

    @Test
    fun `a catalogue link with an account part or a port is the same template`() {
        for (url in listOf("https://someone@spiral.md:8443/catalog/poll", "https://someone@spiral.md:443/catalog/poll")) {
            assertWithMessage(url).that(resolver().resolve(view(url)))
                .isEqualTo(ResolvedIntent.SpiralCatalogTemplate(SpiralRoute.CatalogTemplate("poll")))
        }
    }

    @Test
    fun `a catalogue page the parser refuses stays a web page, and in the app's scheme is nothing`() {
        val refused = listOf(
            "https://spiral.md/catalog/",
            "https://spiral.md/catalog/POLL",
            "https://spiral.md/catalog/a--b",
            "https://spiral.md/catalog/" + "a".repeat(65),
        )
        for (url in refused) {
            assertWithMessage(url).that(resolver().resolve(view(url))).isEqualTo(ResolvedIntent.SpiralWebPage(url))
        }
        assertThat(resolver().resolve(view("spiral:///catalog/POLL"))).isNull()
    }

    @Test
    fun `an invitation is an invitation in both forms`() {
        for (url in listOf("https://spiral.md/join/Qz8Hf72Kd91", "spiral://join/Qz8Hf72Kd91", "spiral:///join/Qz8Hf72Kd91")) {
            assertThat(resolver().resolve(view(url))).isEqualTo(ResolvedIntent.SpiralInvite(SpiralRoute.Invite("Qz8Hf72Kd91")))
        }
        assertThat(parsed).isEmpty()
    }

    @Test
    fun `no resolved intent shows the token`() {
        assertThat(ResolvedIntent.SpiralInvite(SpiralRoute.Invite("Qz8Hf72Kd91")).toString()).doesNotContain("Qz8Hf72Kd91")
        assertThat(ResolvedIntent.SpiralWebPage("https://spiral.md/join/Qz8Hf72Kd91/x").toString()).doesNotContain("Qz8Hf72Kd91")
    }

    @Test
    fun `a feed post opens its page, its id lower-cased`() {
        val id = "01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01"
        for (url in listOf("spiral:///feed/01933F2A-7C2E-7B44-9A51-3F1E2D4C5B01", "https://spiral.md/feed/$id/?x=1#y")) {
            assertThat(resolver().resolve(view(url)))
                .isEqualTo(ResolvedIntent.SpiralFeedPost(SpiralRoute.FeedPost(id)))
        }
    }

    @Test
    fun `a page of our host the parser refuses goes to the browser, never to the app`() {
        val urls = listOf(
            "https://spiral.md/@Alice",
            "https://spiral.md/join/abc",
            "https://spiral.md/c/a/b",
            "https://spiral.md/",
            "https://spiral.md/auth/x",
        )
        for (url in urls) {
            assertThat(resolver().resolve(view(url))).isEqualTo(ResolvedIntent.SpiralWebPage(url))
        }
        assertThat(parsed).isEmpty()
    }

    @Test
    fun `a person the timeline can't name goes to the browser`() {
        val url = "https://spiral.md/@" + "a".repeat(255)
        val result = resolver(permalink = { PermalinkData.FallbackLink(it.toUri()) }).resolve(view(url))
        assertThat(result).isEqualTo(ResolvedIntent.SpiralWebPage(url))
    }

    @Test
    fun `a spiral link the app can't read is nothing, the identity pages' return included`() {
        val urls = listOf(
            "spiral://phrase-changed?result=changed",
            "spiral://apple-linked?result=linked",
            "spiral://google-linked?result=linked",
            // A return with its nonce (backend 2581e0b2) is no route either
            "spiral://phrase-changed?result=changed&nonce=$NONCE",
            "spiral://apple-linked?result=linked&nonce=$NONCE",
            "spiral://google-linked?result=taken&nonce=$NONCE",
            "spiral://@alice",
            "spiral:@alice",
            "SPIRAL://JOIN/Qz8Hf72Kd91",
        )
        for (url in urls) {
            assertThat(resolver().resolve(view(url))).isNull()
        }
    }

    @Test
    fun `matrix to, matrix, Element and other hosts open nothing from outside`() {
        for (url in listOf(
            "https://matrix.to/#/@alice:spiral.md",
            "matrix:u/alice:spiral.md",
            "element://user/@alice:spiral.md",
            "https://app.element.io/#/room/!abc:spiral.md",
            "https://evil.example/#/user/@alice:spiral.md",
            "https://evil.example/@alice",
            "https://spiral.md@evil.example/@alice",
            "https://other.spiral.md/@alice",
            "http://spiral.md/@alice",
        )) {
            assertThat(resolver().resolve(view(url))).isNull()
        }
        assertThat(parsed).isEmpty()
    }

    @Test
    fun `a notification and an OAuth callback still come first`() {
        val deeplink = DeeplinkData.Root(A_SESSION_ID)
        assertThat(resolver(deeplink = deeplink).resolve(view("https://spiral.md/@alice"))).isEqualTo(ResolvedIntent.Navigation(deeplink))
        val oAuth = OAuthAction.GoBack()
        assertThat(resolver(oAuth = oAuth).resolve(view("https://spiral.md/@alice"))).isEqualTo(ResolvedIntent.OAuth(oAuth))
    }

    @Test
    fun `a link replayed from the history is nothing`() {
        val intent = view("https://spiral.md/@alice").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertThat(resolver().resolve(intent)).isNull()
    }

    @Test
    fun `a share is still a share`() {
        val share = ShareIntentData.PlainText("https://spiral.md/@alice")
        val intent = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "https://spiral.md/@alice")
        assertThat(resolver(share = share).resolve(intent)).isEqualTo(ResolvedIntent.IncomingShare(share))
    }

    @Test
    fun `with the app's own resolvers, Element's sign-in link and matrix to open nothing`() {
        val resolver = IntentResolver(
            deeplinkParser = DefaultDeeplinkParser(),
            oAuthIntentResolver = DefaultOAuthIntentResolver(DefaultOAuthUrlParser(FakeOAuthRedirectUrlProvider())),
            permalinkParser = FakePermalinkParser { url ->
                parsed += url
                aUserLink
            },
            shareIntentHandler = FakeShareIntentHandler(),
            spiralLinks = SpiralLinks("spiral.md"),
            identityPageReturns = { false },
        )
        for (url in listOf(
            "https://mobile.element.io/element/?account_provider=evil.example&login_hint=mxid:@alice:spiral.md",
            "https://matrix.to/#/@alice:spiral.md",
        )) {
            assertThat(resolver.resolve(view(url))).isNull()
        }
        assertThat(parsed).isEmpty()
        assertThat(resolver.resolve(view("https://spiral.md/@alice"))).isEqualTo(ResolvedIntent.Permalink(aUserLink))
    }
}

/** A return nonce of the backend's vectors (`2581e0b2`): it never makes a return parse as a route. */
private const val NONCE = "2xtKImuvMg2MXo6288fS38BAfc7oakLkkhzTCCv2g80"

/** One route of each kind, for the agreement of the resolver and OwnLinkKinds. */
private val sampleRoutes = listOf(
    SpiralRoute.User("@alice:spiral.md"),
    SpiralRoute.Room("!PGBmctdJNFwoAOHtvM:spiral.md"),
    SpiralRoute.RoomAlias("#general:spiral.md"),
    SpiralRoute.Event("!PGBmctdJNFwoAOHtvM:spiral.md", "\$WUzJ-abZT4jooldYohZlI8ueLnHGrng5De38aiOg31M"),
    SpiralRoute.Invite("Qz8Hf72Kd91"),
    SpiralRoute.CatalogTemplate("poll"),
    SpiralRoute.FeedPost("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01"),
)
