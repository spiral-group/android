/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.content.Intent
import android.content.IntentFilter
import android.os.PatternMatcher
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The app's view filters, as the system reads them (W2, § 9.3): the framework's own [IntentFilter], filled from the manifest. What the
 * filters claim is only what may reach the app on its own: the activity is exported, so the parser decides what opens.
 */
class SpiralLinkFiltersTest : RobolectricTest() {
    private val host = "spiral.md"
    private val manifest = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(File("src/main/AndroidManifest.xml"))
    private val filters: List<Pair<IntentFilter, Boolean>> = manifest.getElementsByTagName("intent-filter").elements()
        .filter { filter -> filter.children("action").any { it.android("name") == Intent.ACTION_VIEW } }
        .map { it.toIntentFilter() to (it.android("autoVerify") == "true") }

    private fun opens(url: String): Boolean {
        val uri = url.toUri()
        // What a browser asks for when a link is tapped
        val categories = setOf(Intent.CATEGORY_BROWSABLE, Intent.CATEGORY_DEFAULT)
        return filters.any { (filter, _) -> filter.match(Intent.ACTION_VIEW, null, uri.scheme, uri, categories, "test") >= 0 }
    }

    @Test
    fun `the paths of the kinds with a screen open the app`() {
        val claimed = listOf(
            "https://$host/@alice",
            "https://$host/!PGBmctdJNFwoAOHtvM",
            "https://$host/!PGBmctdJNFwoAOHtvM/\$WUzJ-abZT4jooldYohZlI8ueLnHGrng5De38aiOg31M",
            "https://$host/c/general",
            "https://$host/join/Qz8Hf72Kd91",
            "https://$host/feed/0f8fad5b-d9cb-469f-a165-70867728950e",
            // I7c: a template of the catalogue, the site's QR
            "https://$host/catalog/poll",
            "https://$host/catalog/sea-battle",
            // ADR-0100: the way back of the page that confirms a phone number
            "https://$host/phone/linked#code=Zk3&nonce=Q2",
            "spiral:///@alice",
            "spiral://join/Qz8Hf72Kd91",
            "spiral:///catalog/poll",
            "spiral://phrase-changed?result=changed",
            "spiral://google-linked?result=linked",
            "spiral://apple-linked?result=linked&nonce=2xtKImuvMg2MXo6288fS38BAfc7oakLkkhzTCCv2g80",
        )
        claimed.forEach { assertWithMessage(it).that(opens(it)).isTrue() }
    }

    @Test
    fun `the app has one card and one launcher entry, the main activity, which a call's service tells a swipe by`() {
        val launchers = manifest.getElementsByTagName("intent-filter").elements()
            .filter { filter -> filter.children("category").any { it.android("name") == Intent.CATEGORY_LAUNCHER } }
            .map { (it.parentNode as Element).android("name") }
        assertThat(launchers).containsExactly(".MainActivity")
    }

    @Test
    fun `the site's own pages stay in the browser`() {
        val pages = listOf(
            "https://$host/",
            "https://$host",
            "https://$host/catalog/",
            "https://$host/feed/",
            "https://$host/auth/x",
            "https://$host/phone/link?ticket=Hc",
            "https://$host/phone/linked/x",
            "https://$host/oidc/login",
            "https://$host/play/",
            "https://$host/brand/x",
            "https://$host/api/v1/links",
            "https://$host/.well-known/assetlinks.json",
        )
        pages.forEach { assertWithMessage(it).that(opens(it)).isFalse() }
    }

    @Test
    fun `nobody else's links, and only https on our host`() {
        val others = listOf(
            "http://$host/@alice",
            "https://other.$host/@alice",
            "https://evil.example/@alice",
            "https://matrix.to/#/@alice:$host",
            "matrix:u/alice:$host",
            "element://user/@alice:$host",
            "elementx://open",
            "https://app.element.io/#/user/@alice:$host",
            "https://mobile.element.io/?account_provider=$host",
        )
        others.forEach { assertWithMessage(it).that(opens(it)).isFalse() }
    }

    @Test
    fun `the edges of the paths, a port, an account part and the scheme's case`() {
        // Claimed, as the parser takes them: the port and an account part don't change the host
        listOf("https://$host:8443/@alice", "https://someone@$host/@alice")
            .forEach { assertWithMessage(it).that(opens(it)).isTrue() }
        // Not claimed: a path that only begins like ours, a kind's word alone, and a scheme in capitals, which Android matches as written
        listOf("https://$host/joinX/Qz8Hf72Kd91", "https://$host/join", "https://$host/c", "https://$host/cX/general", "HTTPS://$host/@alice")
            .forEach { assertWithMessage(it).that(opens(it)).isFalse() }
    }

    @Test
    fun `the https filter asks to be verified and names one host, the spiral one doesn't`() {
        val (web, webVerified) = filters.single { (filter, _) -> filter.hasDataScheme("https") }
        assertThat(webVerified).isTrue()
        assertThat(web.countDataAuthorities()).isEqualTo(1)
        assertThat(web.getDataAuthority(0).host).isEqualTo(host)
        assertThat(web.countDataSchemes()).isEqualTo(1)
        val (_, schemeVerified) = filters.single { (filter, _) -> filter.hasDataScheme("spiral") }
        assertThat(schemeVerified).isFalse()
    }

    @Test
    fun `no activity of the manifest claims Matrix's or Element's schemes`() {
        val schemes = manifest.getElementsByTagName("data").elements().mapNotNull { it.android("scheme") }
        assertThat(schemes).containsNoneOf("matrix", "element", "elementx", "io.element.call")
        assertThat(manifest.getElementsByTagName("data").elements().mapNotNull { it.android("host") }).containsExactly("\${spiralLinkHost}")
    }

    private fun Element.toIntentFilter() = IntentFilter().also { filter ->
        children("action").forEach { filter.addAction(it.android("name")) }
        children("category").forEach { filter.addCategory(it.android("name")) }
        children("data").forEach { data ->
            data.android("scheme")?.let(filter::addDataScheme)
            data.android("host")?.let { filter.addDataAuthority(it.replace("\${spiralLinkHost}", host), null) }
            data.android("pathPrefix")?.let { filter.addDataPath(it, PatternMatcher.PATTERN_PREFIX) }
            data.android("pathPattern")?.let { filter.addDataPath(it, PatternMatcher.PATTERN_SIMPLE_GLOB) }
            data.android("path")?.let { filter.addDataPath(it, PatternMatcher.PATTERN_LITERAL) }
        }
    }

    private fun Element.android(name: String): String? = getAttributeNS(ANDROID, name).takeIf { it.isNotEmpty() }

    private fun Element.children(tag: String) = getElementsByTagName(tag).elements().filter { it.parentNode == this }

    private fun org.w3c.dom.NodeList.elements() = (0 until length).map { item(it) as Element }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}
