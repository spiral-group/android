/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.content.pm.ApplicationInfo
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire

/**
 * What the log keeps of a post's console (operator 2026-12-19, «Не писати в релізі»; iOS `SpiralAppConsoleRelay.logLine`): the logs
 * leave the phone with «Report a problem», and a post may print anything a person typed into it. A build that isn't debuggable logs
 * only a message's length; the shell's own lines keep their text, but where the shell relays a post's words, the tag stays and the rest
 * is counted. `:posts` plants no log tree in a release build today; this holds if one ever writes there.
 */
internal object SpiralPostConsoleLog {
    /**
     * Main-frame lines whose rest is a post's words, as the shell's console forward joins them (arguments, one space): its relay of a
     * post's console (`[spiral-app] …`), a post's fatal error (`[spiral-shell] [<stage>] …`) and a method it named that doesn't exist.
     * The catch-all `[spiral-shell] [` comes last, so a stage added later is covered too. The same list as iOS's `postTextPrefixes`.
     */
    private val POST_TEXT_PREFIXES = listOf("[spiral-app] ", "[spiral-shell] malformed request: unknown method: ") +
        listOf("load", "compile", "import", "render", "live", "unknown").map { "[spiral-shell] [$it] " } +
        "[spiral-shell] ["

    /** A console message of the page (any frame: WebView doesn't say which), which may be a post's own. */
    fun pageLine(text: String, keepsPostText: Boolean): String =
        if (keepsPostText) "post console: ${SpiralPostWire.cut(text)}" else "post console: a message, ${text.length} characters"

    /** A console message the shell's main frame forwarded, at [level]. */
    fun shellLine(level: String, text: String, keepsPostText: Boolean): String {
        val tag = "post console ${SpiralPostWire.cut(level, MAX_LEVEL)}:"
        if (!keepsPostText) {
            POST_TEXT_PREFIXES.firstOrNull { text.startsWith(it) }?.let { prefix ->
                return "$tag $prefix… ${text.length - prefix.length} characters"
            }
        }
        return "$tag ${SpiralPostWire.cut(text)}"
    }

    private const val MAX_LEVEL = 16

    /** A post's words reach the log only in a debuggable build: a release build logs their length. */
    fun keepsPostText(applicationInfo: ApplicationInfo): Boolean = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
}
