/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

// Kotlin source and TOML as the scanners' input: their quotes, dollars and line breaks are the point, and read best escaped
@file:Suppress("StringShouldBeRawString")

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test
import java.io.File

/**
 * Posts are hostile code, played only in `:posts` (W9 § 8, I1b). The dead proxy and the filter hold for every WebView of that process,
 * so no other part of the app may have one, nor load WebView into its own process by another door (the cookie, storage, database,
 * geolocation and service-worker singletons, the default user agent, androidx.webkit); the main process's side of the host never loads
 * `:posts`' code; and no page ever gets a Java object.
 */
class KonsistSpiralPostsHostTest {
    private val processPackage = "io.element.android.features.spiralpost.host.process"

    @Test
    fun `only the posts process's package uses a WebView`() {
        val files = Konsist.scopeFromProduction().files
        assertWithMessage("no files read").that(files).isNotEmpty()
        val outside = files
            .map { file -> file.path to webViewLoaders(file.packagee?.name, file.path, file.imports.map { it.name }, file.text) }
            .filter { (_, loaders) -> loaders.isNotEmpty() }
            .map { (path, loaders) -> "$path: $loaders" }
        assertWithMessage("WebView loaded outside $processPackage").that(outside).isEmpty()
    }

    /**
     * What in a file would load WebView into the process that runs it (W9 § 8), empty in `:posts`' own package. Each of these classes
     * loads the WebView provider on first use, a WebView or not: imported, named in full, or behind `import android.webkit.*`.
     * The rest of android.webkit (MimeTypeMap, URLUtil, ConsoleMessage) loads nothing and stays allowed, and so do comments.
     */
    private fun webViewLoaders(packageName: String?, path: String, imports: List<String>, text: String): List<String> {
        if (packageName == processPackage) return emptyList()
        val code = withoutComments(text)
        val found = mutableSetOf<String>()
        imports.forEach { name ->
            when {
                name in webViewLoaderClasses -> found += name
                name == "android.webkit.*" -> found += name
                name.startsWith("androidx.webkit.") -> found += name
            }
        }
        webViewLoaderClasses.filter { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(code) }.forEach { found += it }
        Regex("""\bandroidx\.webkit\b(\.\w+)?""").findAll(code).forEach { found += it.value }
        if (code.contains("WebView(")) found += "WebView("
        if (found == setOf("android.webkit.WebView") && isTheWebViewPackageReader(path, text)) return emptyList()
        return found.sorted()
    }

    private val webViewLoaderClasses = listOf(
        "WebView",
        "CookieManager",
        "WebViewDatabase",
        "WebSettings",
        "WebStorage",
        "GeolocationPermissions",
        "ServiceWorkerController",
        "TracingController",
        "CookieSyncManager",
        "PacProcessor",
        "WebIconDatabase",
    ).map { "android.webkit.$it" }

    /** Kotlin without its comments; strings and char literals stay as they are, so a MIME wildcard or a URL in one opens no comment. */
    private fun withoutComments(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val end = when {
                text.startsWith("//", i) -> text.indexOf('\n', i).let { if (it < 0) text.length else it }.also { out.append(' ') }
                text.startsWith("/*", i) -> blockCommentEnd(text, i).also { out.append(' ') }
                else -> literalEnd(text, i).also { out.append(text, i, it) }
            }
            i = end
        }
        return out.toString()
    }

    /** Where a block comment that starts at [start] ends; Kotlin's nest. */
    private fun blockCommentEnd(text: String, start: Int): Int {
        var depth = 0
        var i = start
        while (i < text.length) {
            when {
                text.startsWith("/*", i) -> {
                    depth++
                    i += 2
                }
                text.startsWith("*/", i) -> {
                    depth--
                    i += 2
                }
                else -> i++
            }
            if (depth == 0) return i
        }
        return text.length
    }

    /** Where the code token at [start] ends: a whole string, char literal or `name in backticks`, else the one character. */
    private fun literalEnd(text: String, start: Int): Int {
        // A multi-dollar string (`$$"…"`): its templates open with as many dollars as its prefix, so there `${` is text
        var open = start
        while (open < text.length && text[open] == '$') open++
        val dollars = open - start
        if (dollars > 0 && !text.startsWith("\"", open)) return start + 1
        val quote = when {
            text.startsWith("\"\"\"", open) -> "\"\"\""
            text[open] == '"' -> "\""
            text[open] == '\'' -> "'"
            text[open] == '`' -> "`"
            else -> return start + 1
        }
        val raw = quote == "\"\"\""
        val templateOpener = if (quote.startsWith('"')) "$".repeat(maxOf(1, dollars)) + "{" else null
        var i = open + quote.length
        while (i < text.length) {
            when {
                // A raw string ends at the last quote of its closing run: `"""say "hi""""` holds `say "hi"`.
                raw && text.startsWith(quote, i) -> {
                    while (i + quote.length < text.length && text[i + quote.length] == '"') i++
                    return i + quote.length
                }
                raw -> Unit
                // Anything else ends on its line, closed or not, so a broken one can't hide the lines after it.
                text[i] == '\n' -> return i
                text.startsWith(quote, i) -> return i + quote.length
                text[i] == '\\' && i + 1 < text.length && text[i + 1] != '\n' -> {
                    i += 2
                    continue
                }
            }
            // A template is code, as Kotlin reads it: its strings, char literals, comments and braces nest, and it may cross a line.
            i = if (templateOpener != null && text.startsWith(templateOpener, i)) templateEnd(text, i + templateOpener.length) else i + 1
        }
        return text.length
    }

    /** Where the template whose code starts at [start], after its `${`, ends: past its own closing brace. */
    private fun templateEnd(text: String, start: Int): Int {
        var depth = 1
        var i = start
        while (i < text.length) {
            when {
                text[i] == '{' -> depth++
                text[i] == '}' -> if (--depth == 0) return i + 1
            }
            i = when {
                text.startsWith("//", i) -> text.indexOf('\n', i).let { if (it < 0) text.length else it }
                text.startsWith("/*", i) -> blockCommentEnd(text, i)
                else -> literalEnd(text, i)
            }
        }
        return text.length
    }

    @Test
    fun `every door into WebView is refused outside the posts process, and allowed in it`() {
        val feature = "io.element.android.features.foo.impl"
        val hostClient = "io.element.android.features.spiralpost.host.client"
        val path = "/repo/features/foo/impl/src/main/kotlin/Foo.kt"
        val doors = mapOf(
            "android.webkit.CookieManager" to "CookieManager.getInstance().removeAllCookies(null)",
            "android.webkit.WebViewDatabase" to "WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()",
            "android.webkit.WebSettings" to "val ua = WebSettings.getDefaultUserAgent(context)",
            "android.webkit.WebStorage" to "WebStorage.getInstance().deleteAllData()",
            "android.webkit.GeolocationPermissions" to "GeolocationPermissions.getInstance().clearAll()",
            "android.webkit.ServiceWorkerController" to "ServiceWorkerController.getInstance()",
            "android.webkit.TracingController" to "TracingController.getInstance().start(config)",
            "android.webkit.CookieSyncManager" to "CookieSyncManager.createInstance(context)",
            "android.webkit.PacProcessor" to "PacProcessor.getInstance().findProxyForUrl(url)",
            "android.webkit.WebIconDatabase" to "WebIconDatabase.getInstance().removeAllIcons()",
            "androidx.webkit.WebViewCompat" to "WebViewCompat.getCurrentWebViewPackage(context)",
            "androidx.webkit.ProxyController" to "ProxyController.getInstance()",
            "android.webkit.WebView" to "val w = WebView(context)",
        )
        doors.forEach { (name, call) ->
            val text = "package x\nimport $name\nfun f() { $call }"
            assertWithMessage("$name in a feature").that(webViewLoaders(feature, path, listOf(name), text)).contains(name)
            assertWithMessage("$name in the host's main-process side").that(webViewLoaders(hostClient, path, listOf(name), text)).isNotEmpty()
            assertWithMessage("$name in :posts").that(webViewLoaders(processPackage, path, listOf(name), text)).isEmpty()
            // Named in full, without an import
            val full = "fun f() { ${call.replace(name.substringAfterLast('.'), name)} }"
            assertWithMessage("$name in full").that(webViewLoaders(feature, path, emptyList(), full)).contains(name)
        }
        // A star import hides which class it brings
        assertThat(webViewLoaders(feature, path, listOf("android.webkit.*"), "val x = 1")).containsExactly("android.webkit.*")
        // What loads nothing stays allowed, and so do comments that name WebView's classes
        assertThat(webViewLoaders(feature, path, listOf("android.webkit.MimeTypeMap"), "val t = MimeTypeMap.getSingleton()")).isEmpty()
        assertThat(webViewLoaders(feature, path, listOf("android.webkit.ConsoleMessage"), "fun log(m: ConsoleMessage) = Unit")).isEmpty()
        val commented = "/** Shown in a [android.webkit.WebView]. */\nval u = \"https://x\" // android.webkit.CookieManager is not ours"
        assertThat(webViewLoaders(feature, path, emptyList(), commented)).isEmpty()
        // A comment's opener inside a string, or a char literal, hides nothing after it
        val mime = "val t = \"image/*\"\nval c = android.webkit.CookieManager.getInstance() /* */"
        assertThat(webViewLoaders(feature, path, emptyList(), mime)).contains("android.webkit.CookieManager")
        val raw = "val t = \"\"\"a/*b\"\"\"\nval q = '\"'\nval s = \"x\\\"/*\"\nandroid.webkit.WebStorage.getInstance()"
        assertThat(webViewLoaders(feature, path, emptyList(), raw)).contains("android.webkit.WebStorage")
        assertThat(webViewLoaders(feature, path, emptyList(), "fun `the posts' host`() = \"//\"\nandroid.webkit.WebStorage.getInstance()"))
            .contains("android.webkit.WebStorage")
        // A raw string ends at the last quote of its closing run, and an ordinary string or char literal never crosses a line
        val quoted = "val s = \"\"\"say \"hi\"\"\"\"\nval t = \"/*\"\nandroid.webkit.WebStorage.getInstance()"
        assertThat(webViewLoaders(feature, path, emptyList(), quoted)).contains("android.webkit.WebStorage")
        val longRun = "val s = \"\"\"a\"\"\"\"\"\nval t = \"/*\"\nandroid.webkit.WebStorage.getInstance()"
        assertThat(webViewLoaders(feature, path, emptyList(), longRun)).contains("android.webkit.WebStorage")
        val open = "val a = \"no end\nval t = \"/*\"\nandroid.webkit.WebStorage.getInstance()"
        assertThat(webViewLoaders(feature, path, emptyList(), open)).contains("android.webkit.WebStorage")
        val openEscape = "val a = 'x\\\n'/*'\nandroid.webkit.WebStorage.getInstance()"
        assertThat(webViewLoaders(feature, path, emptyList(), openEscape)).contains("android.webkit.WebStorage")
        // A raw string still spans lines and keeps a comment's opener inside it
        val multiline = "val s = \"\"\"a\n/* b\n\"\"\"\nandroid.webkit.WebStorage.getInstance()"
        assertThat(webViewLoaders(feature, path, emptyList(), multiline)).contains("android.webkit.WebStorage")
        // Nested block comments end where Kotlin ends them
        assertThat(webViewLoaders(feature, path, emptyList(), "/* a /* android.webkit.WebStorage */ b */ val x = 1")).isEmpty()
        // The card's package reader keeps WebView.getCurrentWebViewPackage, and nothing more
        val reader = "/repo/$webViewPackageReader"
        val readerText = "import android.webkit.WebView\nval p = WebView.getCurrentWebViewPackage()"
        val impl = "io.element.android.features.spiralpost.impl.play"
        assertThat(webViewLoaders(impl, reader, listOf("android.webkit.WebView"), readerText)).isEmpty()
        val withCookies = "import android.webkit.CookieManager\n$readerText\nCookieManager.getInstance()"
        assertThat(webViewLoaders(impl, reader, listOf("android.webkit.WebView", "android.webkit.CookieManager"), withCookies))
            .contains("android.webkit.CookieManager")
        val withSettings = "$readerText\nval ua = android.webkit.WebSettings.getDefaultUserAgent(context)"
        assertThat(webViewLoaders(impl, reader, listOf("android.webkit.WebView"), withSettings)).contains("android.webkit.WebSettings")
    }

    @Test
    fun `a string's template is code, read as Kotlin reads it`() {
        val feature = "io.element.android.features.foo.impl"
        val path = "/repo/features/foo/impl/src/main/kotlin/Foo.kt"
        val storage = "android.webkit.WebStorage"
        val after = "\n$storage.getInstance()"
        fun loaders(code: String) = webViewLoaders(feature, path, emptyList(), code)
        // A string nested in a template holds a comment's opener, and the outer string goes on after it
        assertThat(loaders("val s = \"\${a ?: \"/*\"} b\"$after")).contains(storage)
        // The same in a raw string, around a raw string
        assertThat(loaders("val s = \"\"\"\${a ?: \"\"\"/*\"\"\"} b\"\"\"$after")).contains(storage)
        // Braces nest in a template: the string goes on to the template's own closing brace
        assertThat(loaders("val s = \"\${run { 1 }.let { \"/*\" } }\"$after")).contains(storage)
        // A quote in a template's comment opens no string
        assertThat(loaders("val s = \"\${a /* \" */} /*\"$after")).contains(storage)
        // A template's code may cross a line, even in an ordinary string
        assertThat(loaders("val s = \"\${a +\nb} /*\"$after")).contains(storage)
        assertThat(loaders("val s = \"\"\"\${listOf(\n\"/*\")}\"\"\"$after")).contains(storage)
        // A char literal in a template is one too
        assertThat(loaders("val s = \"\${'\"'} /*\"$after")).contains(storage)
        // An escaped dollar opens no template: the string ends at its quote, and the comment after it stays a comment
        assertThat(loaders("val s = \"\\\${\" /* $storage */")).isEmpty()
        // In a multi-dollar string a template needs as many dollars as the prefix: there `${` is text
        assertThat(loaders("val s = \$\$\"\${\" /* $storage */")).isEmpty()
        assertThat(loaders("val s = \$\$\"\$\${a ?: \"/*\"} b\"$after")).contains(storage)
        assertThat(loaders("val s = \$\$\"\"\"\${\"\"\" /* $storage */")).isEmpty()
    }

    /**
     * The card's verdict (W9 § 9) reads which WebView package the phone has, which the system answers without loading WebView or making
     * one. One file, by its path, may name `android.webkit.WebView`, and only as `WebView.getCurrentWebViewPackage`: every other use of
     * the name (a call, `::`, `as`, a type, a constructor) takes the exemption away.
     */
    private val webViewPackageReader =
        "features/spiralpost/impl/src/main/kotlin/io/element/android/features/spiralpost/impl/play/DefaultWebViewPackageSource.kt"

    private fun isTheWebViewPackageReader(path: String, text: String): Boolean {
        if (!path.endsWith("/$webViewPackageReader")) return false
        val code = text.lines().filterNot { it.trimStart().startsWith("import ") }.joinToString("\n")
        val uses = Regex("""\bWebView\b(\s*(\.|::)\s*\w+)?""").findAll(code).map { it.value.filterNot(Char::isWhitespace) }.toList()
        return uses.isNotEmpty() && uses.all { it == "WebView.getCurrentWebViewPackage" } && !text.contains("androidx.webkit")
    }

    @Test
    fun `the card's verdict reads the WebView package and nothing else of WebView`() {
        val path = "/repo/$webViewPackageReader"
        fun reads(code: String) = isTheWebViewPackageReader(path, "import android.webkit.WebView\n$code")
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()")).isTrue()
        // Anything else of WebView, however it is spelled
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()\nval w = WebView(context)")).isFalse()
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()\nWebView.setDataDirectorySuffix(\"x\")")).isFalse()
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()\nval f = WebView::setDataDirectorySuffix")).isFalse()
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()\nval c = WebView::class")).isFalse()
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()\nval w = view as WebView")).isFalse()
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()\nval w = view as? WebView")).isFalse()
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()\nval x: WebView? = null")).isFalse()
        assertThat(reads("val p = WebView.getCurrentWebViewPackage()\nimport androidx.webkit.WebViewCompat")).isFalse()
        // Only that one file: the same text anywhere else is not exempt
        val text = "import android.webkit.WebView\nval p = WebView.getCurrentWebViewPackage()"
        assertThat(isTheWebViewPackageReader(path.replace("DefaultWebViewPackageSource.kt", "Other.kt"), text)).isFalse()
        assertThat(isTheWebViewPackageReader(path.replace("features/spiralpost/impl", "features/other"), text)).isFalse()
    }

    /** androidx.webkit loads WebView into whatever process calls it, so only the posts host's module may even have it to call. */
    @Test
    fun `only the posts host module depends on androidx webkit`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val builds = root.walkTopDown()
            .onEnter { it.name != "build" && !it.name.startsWith(".") }
            .filter { it.name == "build.gradle.kts" }
            .toList()
        assertWithMessage("no build files read").that(builds).isNotEmpty()
        val outside = builds
            .filter { it.relativeTo(root).path != "features/spiralpost/host/build.gradle.kts" }
            .filter { dependsOnWebkit(it.readText()) }
            .map { it.relativeTo(root).path }
        assertWithMessage("androidx.webkit outside features/spiralpost/host").that(outside).isEmpty()
        val catalog = File(root, "gradle/libs.versions.toml")
        assertWithMessage("androidx.webkit under another name in the catalog").that(catalogWebkitEntries(catalog.readText())).isEmpty()
    }

    /** The catalog's other ways to reach androidx.webkit: a second entry naming it, or a bundle that carries `androidx_webkit`. */
    private fun catalogWebkitEntries(toml: String): List<String> {
        var section = ""
        var bundle = ""
        val found = mutableListOf<String>()
        toml.lines().map { line -> line.substringBefore(" #").takeUnless { it.trimStart().startsWith("#") }.orEmpty() }.forEach { line ->
            Regex("""^\s*\[(\w+)]""").find(line)?.let { section = it.groupValues[1] }
            val key = Regex("""^\s*([\w.-]+)\s*=""").find(line)?.groupValues?.get(1)
            if (section == "bundles" && key != null) bundle = key
            val namesWebkit = line.contains("androidx.webkit:") || Regex(""""androidx\.webkit"""").containsMatchIn(line)
            when {
                section == "bundles" && (namesWebkit || Regex("""androidx[-_.]webkit\b""").containsMatchIn(line)) -> found += "bundles.$bundle"
                namesWebkit && key?.replace(Regex("[-.]"), "_") != "androidx_webkit" -> found += "$section.${key ?: line.trim()}"
            }
        }
        return found
    }

    @Test
    fun `the catalog names androidx webkit once, and no bundle carries it`() {
        val catalog = """
            [versions]
            webkit = "1.18.0"

            [libraries]
            androidx_webkit = "androidx.webkit:webkit:1.18.0"
            androidx_browser = "androidx.browser:browser:1.9.0"
        """.trimIndent()
        assertThat(catalogWebkitEntries(catalog)).isEmpty()
        assertThat(catalogWebkitEntries("$catalog\nwebkit_again = \"androidx.webkit:webkit:1.18.0\"")).containsExactly("libraries.webkit_again")
        assertThat(catalogWebkitEntries("$catalog\nwk = { group = \"androidx.webkit\", name = \"webkit\", version.ref = \"webkit\" }"))
            .containsExactly("libraries.wk")
        assertThat(catalogWebkitEntries("$catalog\nwk = { module = \"androidx.webkit:webkit\", version.ref = \"webkit\" }"))
            .containsExactly("libraries.wk")
        assertThat(catalogWebkitEntries("$catalog\n\n[bundles]\nweb = [\"androidx_browser\", \"androidx_webkit\"]")).containsExactly("bundles.web")
        assertThat(catalogWebkitEntries("$catalog\n\n[bundles]\nweb = [\n    \"androidx_browser\",\n    \"androidx-webkit\",\n]"))
            .containsExactly("bundles.web")
        assertThat(catalogWebkitEntries("$catalog\n# androidx.webkit:webkit stays one entry\n\n[bundles]\nweb = [\"androidx_browser\"]")).isEmpty()
    }

    private fun dependsOnWebkit(gradle: String): Boolean {
        val code = withoutComments(gradle)
        return Regex("""\blibs\.androidx\.webkit\b""").containsMatchIn(code) || code.contains("androidx.webkit:") ||
            code.contains("\"androidx.webkit\"")
    }

    @Test
    fun `a dependency on androidx webkit is seen however it is written`() {
        assertThat(dependsOnWebkit("dependencies {\n    implementation(libs.androidx.webkit)\n}")).isTrue()
        assertThat(dependsOnWebkit("dependencies {\n    api(libs.androidx.webkit)\n}")).isTrue()
        assertThat(dependsOnWebkit("dependencies {\n    implementation(\"androidx.webkit:webkit:1.18.0\")\n}")).isTrue()
        assertThat(dependsOnWebkit("    // AGENT-PLATFORM: no androidx.webkit outside `:posts`' host\n    implementation(libs.androidx.browser)")).isFalse()
        assertThat(dependsOnWebkit("    implementation(libs.androidx.webkitx)")).isFalse()
        assertThat(dependsOnWebkit("    implementation(group = \"androidx.webkit\", name = \"webkit\", version = \"1.18.0\")")).isTrue()
    }

    @Test
    fun `no page ever gets a Java object`() {
        val files = Konsist.scopeFromProduction().files.filter { it.text.contains("addJavascriptInterface") }.map { it.path }
        assertWithMessage("addJavascriptInterface").that(files).isEmpty()
    }

    @Test
    fun `the main process's side of the host never names the posts process's code`() {
        val files = Konsist.scopeFromDirectory("features/spiralpost/host/src/main/kotlin/io/element/android/features/spiralpost/host/client").files
        assertWithMessage("no files read").that(files).isNotEmpty()
        val crossing = files.filter { file -> file.imports.any { it.name.startsWith("$processPackage.") } }.map { it.path }
        assertWithMessage("client imports :posts' code").that(crossing).isEmpty()
    }
}
