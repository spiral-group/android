/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.eventformatter.api

/**
 * The catalogue's titles, read where a post's line is made (I7 § 2.5): a post published from the catalogue (`tpl-<id>`) is titled in the
 * reader's language, not the sender's, wherever its title shows (its card and row, a quote, the room list, the pinned banner, a push), as
 * iOS's `SpiralAppTemplateTitles`. The answer is P4's `spiral_catalog_template_title` over the titles the last catalogue read kept.
 */
fun interface SpiralTemplateTitles {
    /** The title of a post with [appId] in the reader's languages; none for a post the kept titles don't name, whose own title stands. */
    fun title(appId: String): String?

    /** Waits until the kept titles are read, where a line is made in a coroutine (a push); a row can't wait, and keeps the post's own title until then. */
    suspend fun ready() = Unit

    companion object {
        /** No titles kept: every post keeps its own. */
        val None = SpiralTemplateTitles { null }
    }
}
