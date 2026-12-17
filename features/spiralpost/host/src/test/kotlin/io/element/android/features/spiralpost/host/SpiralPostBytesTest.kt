/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.features.spiralpost.host.process.SpiralPostBytes
import io.element.android.features.spiralpost.host.process.SpiralPostBytes.Answer
import org.junit.Test

/** W9 § 8.5: the deny handler's whole map. */
class SpiralPostBytesTest {
    private val digest = "0123456789abcdef".repeat(4)
    private val files = listOf("shell.html", "shell.js", "runtime-v1-ui.css") +
        listOf("bootstrap", "react", "sdk", "ui", "play", "compile").map { "runtime-v1-$it.js" }
    private val sut = SpiralPostBytes({ path -> path.takeIf { it.removePrefix("spiral-shell/") in files }?.encodeToByteArray() }, SHELL_POLICY)
    private val shell = SpiralPostOrigins.SHELL_ORIGIN
    private val artifact = "https://a${digest.take(32)}.b${digest.drop(32)}.spiral-post.invalid"

    private fun answer(url: String, main: Boolean = false, method: String = "GET") = sut.answer(url, method, main)

    private fun Answer.served(): Answer.Serve = this as Answer.Serve

    private fun SpiralPostBytes.register(generation: Long, digest: String, source: String) =
        register(generation, digest, source, "<doc of $source>", "artifact policy of $digest")

    @Test
    fun `the shell's document loads only in the main frame, with the shell's policy`() {
        for (path in listOf("/", "/index.html", "")) {
            val served = answer("$shell$path", main = true).served()
            assertThat(served.mime).isEqualTo("text/html")
            assertThat(served.headers["Content-Security-Policy"]).isEqualTo(SHELL_POLICY)
            assertThat(served.headers["Cache-Control"]).isEqualTo("no-store")
            assertThat(served.headers["Content-Length"]).isEqualTo(served.body.size.toString())
        }
        // A post asking for the shell in its own frame (iOS corpus `spiral-nav-shell`)
        assertThat(answer("$shell/index.html", main = false)).isEqualTo(Answer.Refuse)
        assertThat(answer("$shell/shell.js").served().mime).isEqualTo("text/javascript")
        assertThat(answer("$shell/shell.js").served().headers["Content-Security-Policy"]).isEqualTo(SHELL_POLICY)
        assertThat(answer("$shell/shell.js.map")).isEqualTo(Answer.Refuse)
    }

    @Test
    fun `the registered artifact's document and policy are served as given, in a frame only, on every file of its origin`() {
        val url = sut.register(1, digest, "export default 1", "<html>the SDK's document</html>", "the SDK's artifact policy")
        assertThat(url).isEqualTo("$artifact/index.html")
        assertThat(SpiralPostOrigins.artifactOrigin(digest)).isEqualTo(artifact)
        assertThat(answer(url, main = true)).isEqualTo(Answer.Refuse)
        val served = answer(url).served()
        assertThat(served.mime).isEqualTo("text/html")
        assertThat(served.body.decodeToString()).isEqualTo("<html>the SDK's document</html>")
        assertThat(served.headers["Content-Security-Policy"]).isEqualTo("the SDK's artifact policy")
        assertThat(served.headers["X-DNS-Prefetch-Control"]).isEqualTo("off")
        assertThat(served.headers["Access-Control-Allow-Origin"]).isEqualTo("*")
        val source = answer("$artifact/app.jsx").served()
        assertThat(source.mime).isEqualTo("text/plain")
        assertThat(source.body.decodeToString()).isEqualTo("export default 1")
        // Nothing of a post loads as the main frame
        for (path in listOf("/app.jsx", "/runtime/v1/bootstrap.js", "/runtime/v1/ui.css")) {
            assertThat(answer("$artifact$path", main = true)).isEqualTo(Answer.Refuse)
        }
        assertThat(answer("$artifact/runtime/v1/bootstrap.js").served().mime).isEqualTo("text/javascript")
        assertThat(answer("$artifact/runtime/v1/ui.css").served().mime).isEqualTo("text/css")
        for (path in listOf("/app.jsx", "/runtime/v1/bootstrap.js", "/runtime/v1/ui.css")) {
            assertThat(answer("$artifact$path").served().headers["Content-Security-Policy"]).isEqualTo("the SDK's artifact policy")
        }
    }

    @Test
    fun `everything else is an empty 403, never null`() {
        sut.register(1, digest, "x")
        val refused = listOf(
            "https://example.com/",
            "http://${SpiralPostOrigins.SHELL_HOST}/index.html",
            "$shell:8443/index.html",
            "$shell/index.html?x=1",
            "https://user@${SpiralPostOrigins.SHELL_HOST}/index.html",
            "$artifact/runtime/v2/bootstrap.js",
            "$artifact/../shell.js",
            "https://a${"f".repeat(32)}.b${"f".repeat(32)}.spiral-post.invalid/index.html",
            "blob:https://x/1",
            "file:///sdcard/a",
            "content://x/y",
            "intent://x#Intent;end",
            "chrome://crash",
            "ws://10.0.2.2/",
            "not a url at all",
        )
        for (url in refused) assertThat(answer(url)).isEqualTo(Answer.Refuse)
        assertThat(answer("$shell/index.html", main = true, method = "POST")).isEqualTo(Answer.Refuse)
    }

    @Test
    fun `a data URL passes for a frame's picture and never as a document`() {
        assertThat(answer("data:image/jpeg;base64,AAAA")).isEqualTo(Answer.LetThrough)
        assertThat(answer("data:text/html,<b>x</b>", main = true)).isEqualTo(Answer.Refuse)
    }

    @Test
    fun `a late unmount of an older mount leaves the newer mount's bytes`() {
        sut.register(1, digest, "old")
        val url = sut.register(2, digest, "new")
        sut.unregister(1)
        assertThat(answer(url)).isInstanceOf(Answer.Serve::class.java)
        sut.unregister(2)
        assertThat(answer(url)).isEqualTo(Answer.Refuse)
    }

    @Test
    fun `an artifact unregistered, or another slot's, is refused`() {
        val url = sut.register(1, digest, "x")
        sut.unregister(1)
        assertThat(answer(url)).isEqualTo(Answer.Refuse)
        val other = SpiralPostBytes({ null }, SHELL_POLICY)
        other.register(1, "f".repeat(64), "y")
        sut.register(1, digest, "x")
        assertThat(other.answer(url, "GET", false)).isEqualTo(Answer.Refuse)
    }

    private companion object {
        const val SHELL_POLICY = "the SDK's shell policy"
    }
}
