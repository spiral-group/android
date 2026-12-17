/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.api

/**
 * What a catalogue link's template id is to this build (I7 § 5 step 2, iOS `SpiralAppCatalog.resolve`): the catalogue is loaded and P4's
 * `resolve(id)` answers. Nothing about the id is decided here.
 */
fun interface SpiralCatalogLinks {
    suspend fun resolve(templateId: String): SpiralCatalogLinkTarget
}

sealed interface SpiralCatalogLinkTarget {
    /** The catalogue has it and this build runs it: the room picker, then its page. */
    data class Template(val templateId: String) : SpiralCatalogLinkTarget

    /** The template, or the catalogue's index, needs a newer build: `screen_room_interactive_post_link_needs_update`. */
    data object NeedsUpdate : SpiralCatalogLinkTarget

    /** The catalogue doesn't list it: `screen_room_interactive_post_link_not_in_catalogue`. */
    data object NotInCatalogue : SpiralCatalogLinkTarget

    /** The catalogue couldn't be fetched or read: the error toast. */
    data object Failed : SpiralCatalogLinkTarget
}
