/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.factories

import io.element.android.features.messages.impl.spiral.rows.TimelineRowsKind

/**
 * Some data used to configure the creation of timeline items.
 * @param computeReadReceipts when false, read receipts will be empty.
 * @param computeReactions when false, reactions will be empty.
 * @param rowsKind which of Spiral's passes the rows go through.
 * @param isDm whether the room is a DM when the timeline opens, so that its first build hides what a DM hides.
 */
data class TimelineItemsFactoryConfig(
    val computeReadReceipts: Boolean,
    val computeReactions: Boolean,
    val rowsKind: TimelineRowsKind = TimelineRowsKind.Messages, // AGENT-PLATFORM
    val isDm: Boolean = false, // AGENT-PLATFORM
)
