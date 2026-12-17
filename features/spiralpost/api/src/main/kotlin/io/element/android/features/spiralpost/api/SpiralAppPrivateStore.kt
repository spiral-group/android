/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.core.EventId

/**
 * This phone's own corner of a post, for one account (W9 § 3.2 `state.private.*`, iOS `SpiralAppPrivateStore`): one JSON object per post,
 * kept on the phone, sent nowhere. One per signed-in account; its file goes with the account.
 */
interface SpiralAppPrivateStore {
    /** What [postEventId] keeps here, a JSON object, `{}` when it kept nothing. A read that fails is a failure, never `{}`. */
    suspend fun read(postEventId: EventId): Result<String>

    /**
     * Replaces what [postEventId] keeps with [stateJson], the JSON object the SDK measured and returned (P5: its 8 KiB budget is the
     * SDK's, not checked again here). The [MAX_POSTS] most recently written posts are kept.
     */
    suspend fun replace(postEventId: EventId, stateJson: String): Result<Unit>

    companion object {
        const val MAX_POSTS = 200
    }
}
