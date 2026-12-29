/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

/** The names the phone book has for its entries. Read to be shown, never kept and never sent. */
fun interface PhoneBookNames {
    /** The name of each of [lookupKeys] the book still has, by its key; an entry without a name is left out. */
    suspend fun of(lookupKeys: Set<String>): Result<Map<String, String>>
}
