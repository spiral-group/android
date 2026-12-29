/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.content.pm.ApplicationInfo
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class SpiralPostConsoleLogTest {
    @Test
    fun `a release build logs a post's console as its length only`() {
        val line = SpiralPostConsoleLog.pageLine("my secret answer", keepsPostText = false)

        assertThat(line).doesNotContain("secret")
        assertThat(line).isEqualTo("post console: a message, 16 characters")
    }

    @Test
    fun `a release build keeps the shell's own lines`() {
        assertThat(SpiralPostConsoleLog.shellLine("warn", "[spiral-shell] booted in 120 ms", keepsPostText = false))
            .isEqualTo("post console warn: [spiral-shell] booted in 120 ms")
    }

    @Test
    fun `a post's words the shell relays keep the shell's tag and lose the rest`() {
        listOf(
            "[spiral-app] " to "what someone typed",
            "[spiral-shell] [render] " to "a post's thrown message",
            "[spiral-shell] [live] " to "Olena's answer",
            "[spiral-shell] [some-stage-added-later] " to "words",
            "[spiral-shell] malformed request: unknown method: " to "nameOfIt",
        ).forEach { (prefix, words) ->
            val line = SpiralPostConsoleLog.shellLine("error", prefix + words, keepsPostText = false)
            assertThat(line).doesNotContain(words)
            assertThat(line).startsWith("post console error: [spiral-")
            assertThat(line).endsWith(" characters")
        }
        assertThat(SpiralPostConsoleLog.shellLine("log", "[spiral-shell] [render] boom", keepsPostText = false))
            .isEqualTo("post console log: [spiral-shell] [render] … 4 characters")
    }

    @Test
    fun `a debug build keeps the text, cut to the wire's limit`() {
        assertThat(SpiralPostConsoleLog.pageLine("hello", keepsPostText = true)).isEqualTo("post console: hello")
        assertThat(SpiralPostConsoleLog.shellLine("log", "[spiral-app] hello", keepsPostText = true)).isEqualTo("post console log: [spiral-app] hello")
    }

    @Test
    fun `only a debuggable build keeps a post's words`() {
        assertThat(SpiralPostConsoleLog.keepsPostText(ApplicationInfo().apply { flags = 0 })).isFalse()
        assertThat(SpiralPostConsoleLog.keepsPostText(ApplicationInfo().apply { flags = ApplicationInfo.FLAG_DEBUGGABLE })).isTrue()
    }

    /**
     * The web host can't be made off a device (its WebView needs the provider), so its wiring is read from its source: the build decides
     * [SpiralPostConsoleLog.keepsPostText], and both places that hear a post's console pass its text through [SpiralPostConsoleLog] with it.
     */
    @Test
    fun `the web host logs a post's console only through the redaction, as the build decides`() {
        val source = File(WEB_HOST).readLines()

        assertThat(source.map { it.trim() }).contains("private val keepsPostText = SpiralPostConsoleLog.keepsPostText(context.applicationInfo)")
        val pageText = source.filter { "message.message()" in it }
        val relayText = source.filter { "body.string(\"text\")" in it }
        assertThat(pageText).hasSize(1)
        assertThat(relayText).hasSize(1)
        assertThat(pageText.single().trim()).isEqualTo("Timber.d(SpiralPostConsoleLog.pageLine(message.message() ?: \"\", keepsPostText))")
        assertThat(relayText.single().trim())
            .isEqualTo("""Timber.d(SpiralPostConsoleLog.shellLine(body.string("level") ?: "log", body.string("text") ?: "", keepsPostText))""")
    }

    private companion object {
        const val WEB_HOST = "src/main/kotlin/io/element/android/features/spiralpost/host/process/SpiralPostWebHost.kt"
    }
}
