/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.timeline.model.virtual

/**
 * What the items factory caches for an event that has no row, so that it isn't built again on every update: an empty cache entry
 * means "build it" (W3 P9). Never emitted.
 */
data object TimelineItemHiddenModel : TimelineItemVirtualModel {
    override val type: String = "TimelineItemHiddenModel"
}
