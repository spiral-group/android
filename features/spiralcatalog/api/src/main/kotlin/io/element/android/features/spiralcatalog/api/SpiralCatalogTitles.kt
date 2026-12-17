/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.api

/**
 * The catalogue's titles, kept on the phone (I7 § 2.5): a post published from the catalogue (`tpl-<id>`) shows its template's title in
 * the reader's language, not the sender's. What is kept is P4's `titles_json()`, from each catalogue read; the lookup is P4's
 * `spiral_catalog_template_title`.
 */
interface SpiralCatalogTitles {
    /** Keep [titlesJson], the last catalogue read's `titles_json()`, in place of what was kept. */
    suspend fun keep(titlesJson: String)

    /** The title a post with [appId] shows, in the app's languages; none for any post the kept titles don't name. */
    suspend fun title(appId: String): String?
}
