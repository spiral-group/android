/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

import kotlinx.coroutines.flow.Flow

/**
 * The phone's contacts changed: a book contact added, renamed or deleted, Spiral's own rows written, or Spiral's account removed in the
 * phone's settings. Only that something changed, never what: whoever follows it reads what it needs again.
 */
fun interface PhoneBookChanges {
    /**
     * A notice per change while collected, only with the contacts permission; nothing is registered with the system before, nor after the
     * collection ends.
     */
    fun changes(): Flow<Unit>
}
