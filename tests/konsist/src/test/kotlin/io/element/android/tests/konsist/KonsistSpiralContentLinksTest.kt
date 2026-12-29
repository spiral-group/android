/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * W3 § 13a: a link from someone else's text never reaches the app's own entry points. The rule lives at one choke point,
 * `libraries/androidutils`'s `contentLink`, which `openUrlInExternalApp` and `openUrlInChromeCustomTab` ask before anything else. Every
 * activity's `LocalUriHandler` is ElementThemeApp's `SafeUriHandler`, which is `openUrlInExternalApp`. Every other way a URL is opened
 * is the choke point itself or a named, reviewed exception.
 */
class KonsistSpiralContentLinksTest {
    private val utils = "libraries/androidutils/src/main/kotlin/io/element/android/libraries/androidutils"
    private val designsystem = "libraries/designsystem/src/main/kotlin/io/element/android/libraries/designsystem"

    @Test
    fun `both ways out of the app ask the content rule first`() {
        val ways = mapOf(
            "$utils/system/SystemUtils.kt" to "fun Context.openUrlInExternalApp(",
            "$utils/browser/ChromeCustomTab.kt" to "fun Activity.openUrlInChromeCustomTab(",
        )
        ways.forEach { (path, signature) ->
            assertWithMessage(path).that(firstStatement(File(root, path).readText(), signature)).matches("""val \w+ = contentLink\(this, url\) \?: return""")
        }
    }

    @Test
    fun `every activity's uri handler is the checked way out`() {
        val handler = File(root, "$designsystem/utils/SafeUriHandler.kt").readText()
        assertThat(firstStatement(handler, "override fun openUri(")).isEqualTo("context.openUrlInExternalApp(uri)")
        val theme = File(root, "$designsystem/theme/ElementThemeApp.kt").readText()
        assertThat(theme).contains("LocalUriHandler provides SafeUriHandler(LocalContext.current)")
        // Every screen an activity sets is inside ElementThemeApp
        val unthemed = sources.filter { (_, code) -> "setContent {" in code && "ElementThemeApp(" !in code }.map { it.first }
        assertThat(unthemed).isEmpty()
    }

    @Test
    fun `no code opens a url around the choke point`() {
        val offenders = sources
            .filter { (path, _) -> path !in exceptions }
            .mapNotNull { (path, code) -> aroundTheChokePoint.firstOrNull { it.containsMatchIn(code) }?.let { "$path: ${it.pattern}" } }
        assertThat(offenders).isEmpty()
    }

    @Test
    fun `every exception still exists`() {
        assertThat(exceptions.filterNot { File(root, it).isFile }).isEmpty()
    }

    /** The first line of code in the function that starts with [signature]. */
    private fun firstStatement(text: String, signature: String): String {
        val start = text.indexOf(signature)
        assertWithMessage(signature).that(start).isAtLeast(0)
        val body = text.substring(text.indexOf(") {", start) + 3)
        return body.lineSequence().map { it.trim() }.first { it.isNotEmpty() && !it.startsWith("//") }
    }

    private val aroundTheChokePoint = listOf(
        Regex("""\bACTION_VIEW\b"""),
        Regex(""""android\.intent\.action\.VIEW""""),
        Regex("""\bIntent\.parseUri\b"""),
        Regex("""\bAndroidUriHandler\b"""),
        Regex("""\b(object|class)\b[^\n{]*:\s*[^\n{]*\bUriHandler\b"""),
        Regex("""\bLocalUriHandler\s+provides\b"""),
        Regex("""\bCustomTabsIntent\b"""),
        Regex("""\.launchUrl\("""),
        Regex("""\.loadUrl\("""),
        Regex("""\brouteToSelf\b"""),
        Regex("""\bOwnLinkBrowser\b"""),
    )

    /** What opens a URL the app made itself or one that came in, never one from someone else's text; and the choke point. */
    private val exceptions = setOf(
        // The posts host loads its own shell, a fixed https://….invalid origin answered by its deny handler, in its own process (W9 § 8.5)
        "features/spiralpost/host/src/main/kotlin/io/element/android/features/spiralpost/host/process/SpiralPostWebHost.kt",
        // The choke point and the own-link guards it calls
        "$utils/system/SystemUtils.kt",
        "$utils/browser/ChromeCustomTab.kt",
        "$utils/browser/ContentLinks.kt",
        "$utils/browser/OwnLinkBrowser.kt",
        // The checked handler, and the one place that provides it
        "$designsystem/utils/SafeUriHandler.kt",
        "$designsystem/theme/ElementThemeApp.kt",
        // The resolver's path: a link that came in from outside, read by the parser; a page of our host goes to a named browser
        "appnav/src/main/kotlin/io/element/android/appnav/RootFlowNode.kt",
        // Read the action of an intent that came in; they open nothing
        "appnav/src/main/kotlin/io/element/android/appnav/intent/IntentResolver.kt",
        "libraries/deeplink/impl/src/main/kotlin/io/element/android/libraries/deeplink/impl/DefaultDeeplinkParser.kt",
        // A notification's intent to the app's own activity, by its class, with the app's own deep link
        "app/src/main/kotlin/io/element/android/x/intent/DefaultIntentProvider.kt",
        // A direct notification's intent to the app's own activity, by its class, with the app's own deep link (A13 § 8)
        "app/src/main/kotlin/io/element/android/x/spiral/DefaultSpiralMainIntentProvider.kt",
        // A tap on a contact card's row: reads the action of the contacts app's intent, then opens the app's own launcher activity, by
        // its component, with the app's own deep link (core-telecom-and-contacts.md § 4)
        "features/spiralcontactcard/impl/src/main/kotlin/io/element/android/features/spiralcontactcard/impl/ContactActionIntent.kt",
        "features/spiralcontactcard/impl/src/main/kotlin/io/element/android/features/spiralcontactcard/impl/ContactActionActivity.kt",
        // A downloaded file, by the app's FileProvider
        "libraries/mediaviewer/impl/src/main/kotlin/io/element/android/libraries/mediaviewer/impl/local/AndroidLocalMediaActions.kt",
        // A geo: URI the app builds from coordinates
        "features/location/impl/src/main/kotlin/io/element/android/features/location/impl/common/actions/AndroidLocationActions.kt",
        // A constant learn-more page
        "features/login/impl/src/main/kotlin/io/element/android/features/login/impl/util/Util.kt",
        // The identity page the server names, in a browser named by its package (W10 § 8.2), or in the default one when none has tabs
        "features/spiralaccount/impl/src/main/kotlin/io/element/android/features/spiralaccount/impl/owner/IdentityPageOpener.kt",
    )

    private companion object {
        val root: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }

        /**
         * Main Kotlin sources of the app, its navigation, features and libraries, comments left out, by their path from the root. Read
         * once for the class; a module's own `build/` folder is never entered (a slot has over a million files there).
         */
        val sources: List<Pair<String, String>> by lazy {
            listOf("app", "appnav", "features", "libraries")
                .flatMap { top ->
                    File(root, top).walkTopDown()
                        .onEnter { dir -> !dir.name.startsWith(".") && !(dir.name == "build" && File(dir.parentFile, "build.gradle.kts").isFile) }
                        .filter(::isMainKotlin)
                        .toList()
                }
                .map { it.relativeTo(root).path to withoutComments(it.readText()) }
        }

        fun isMainKotlin(file: File) = file.extension == "kt" && "/src/main/" in file.path && "/build/" !in file.path

        fun withoutComments(code: String) = code
            .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("""(?m)^\s*//[^\n]*"""), "")
            .replace(Regex("""\s//\s[^\n]*"""), "")
    }
}
