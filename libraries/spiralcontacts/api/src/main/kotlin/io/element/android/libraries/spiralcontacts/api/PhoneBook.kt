/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

/** The device's phone book, read only, as phone lookup needs it: numbers and their entries' lookup keys, no names. */
interface PhoneBook {
    /** `READ_CONTACTS` is granted. */
    fun canRead(): Boolean

    /** Every number of every entry, as written there; a failure when not all of them could be read. */
    suspend fun numbers(): Result<List<PhoneBookNumber>>
}

/**
 * @property lookupKey the entry's `LOOKUP_KEY`.
 * @property number as the book holds it, unnormalised.
 */
data class PhoneBookNumber(val lookupKey: String, val number: String) {
    override fun toString(): String = "PhoneBookNumber(…)"
}
