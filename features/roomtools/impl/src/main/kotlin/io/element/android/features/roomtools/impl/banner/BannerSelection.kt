/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import io.element.android.libraries.agents.api.tools.ToolsBannerItem

/** Which of the banner's tools it says (W6 § 6, A10: the app's, not the SDK's). */
data class BannerSelection(
    val items: List<ToolsBannerItem> = emptyList(),
    val selectedId: String? = null,
) {
    /** The tool selected stays while it is there, else the first is. */
    fun withItems(items: List<ToolsBannerItem>): BannerSelection = BannerSelection(
        items = items,
        selectedId = (items.find { it.id == selectedId } ?: items.firstOrNull())?.id,
    )

    /** After a tap: the next one, from the last back to the first. */
    fun rotated(): BannerSelection {
        if (items.isEmpty()) return this
        val next = (items.indexOfFirst { it.id == selectedId } + 1) % items.size
        return copy(selectedId = items[next].id)
    }
}
