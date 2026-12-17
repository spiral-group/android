/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem

/**
 * A template's files beyond its still, fetched under the catalogue's base as the store fetches the rest (I7 § 2.2, § 2.3; iOS
 * `SpiralAppCatalog.files(of:)`, `.source(of:)`). What is packed from them, and whether it may be sent, is the posts crate's.
 */
interface SpiralCatalogTemplateFiles {
    /** [item]'s manifest and module, as its post packs them, or why they can't be had. */
    suspend fun files(item: SpiralCatalogItem): SpiralCatalogTemplateFetch

    /** [item]'s source, which a thread with the agent starts from; none when it couldn't be fetched. */
    suspend fun source(item: SpiralCatalogItem): String?
}

/**
 * @property manifestJson the manifest's text, packed as given, never re-serialised.
 * @property module the module the manifest's `entry` names.
 */
data class SpiralCatalogTemplate(val manifestJson: String, val module: String) {
    override fun toString(): String = "SpiralCatalogTemplate(${module.length} chars)"
}

/** A template's files, or why the page can't have them: another try helps only [Unavailable]. */
sealed interface SpiralCatalogTemplateFetch {
    data class Fetched(val template: SpiralCatalogTemplate) : SpiralCatalogTemplateFetch

    /** A file didn't come: no answer, or a status that isn't 2xx. The page says so and tries again. */
    data object Unavailable : SpiralCatalogTemplateFetch

    /** A file is past a post's bound (the posts crate's `max_file_bytes`): no reader would open it. */
    data object TooLarge : SpiralCatalogTemplateFetch

    /** The index gives the module no digest, or the module isn't the one it describes (§ 2.2 step 5): never used. */
    data object Unusable : SpiralCatalogTemplateFetch
}
