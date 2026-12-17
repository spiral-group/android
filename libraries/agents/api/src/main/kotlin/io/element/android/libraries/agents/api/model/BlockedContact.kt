/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import kotlin.time.Instant

/** A person one agent blocks; not the owner's own block. */
@Immutable
data class BlockedContact(
    /** Their MXID as the platform has it, which it takes back to unblock them. It may not be one the app's own type accepts. */
    val contactId: String,
    /** `null` when their profile couldn't be read. */
    val displayName: String?,
    val blockedAt: Instant,
)
