/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.api.spiral

/**
 * The platform dropped or made the rows the owner's blocks live in: an erase of what the assistants know about a person, a new company
 * agent, a new personal assistant (decision 136). The latest ignore list is sent to the agents again.
 */
fun interface OwnerBlocksResync {
    fun resync()
}
