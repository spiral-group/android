/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

/** The phone's contacts as the card needs them: Spiral's account, its raw contacts and the book's contacts they join. */
interface ContactCardProvider {
    /** `READ_CONTACTS` and `WRITE_CONTACTS` are granted: the card can be written and its rows read. */
    fun canWrite(): Boolean

    /** Spiral's account is on the phone. */
    fun hasAccount(): Boolean

    /** The book's contact of [lookupKey] and its own raw contacts; `null` when the book no longer has it. */
    suspend fun bookContact(lookupKey: String): Result<BookContact?>

    /** The name the book shows for [contactId], `null` when it has none or the contact is gone. */
    suspend fun displayName(contactId: Long): Result<String?>

    /** Spiral's raw contacts. */
    suspend fun rows(): Result<List<CardRow>>

    /** Adds the account when it isn't there, then removes and writes what [plan] says, each new row kept together with its book contact. */
    suspend fun apply(plan: CardPlan, labels: CardLabels): Result<Unit>

    /** Removes Spiral's account, and every row with it. Needs no permission. */
    suspend fun removeAccount(): Result<Unit>

    /** The row the contacts app opened, when it is one of Spiral's three, of Spiral's account. */
    suspend fun tappedRow(dataId: Long): Result<TappedRow?>
}

/**
 * @property contactId the book's contact.
 * @property rawContactIds the contact's raw contacts of other accounts than Spiral's: the book's own.
 */
data class BookContact(val contactId: Long, val rawContactIds: List<Long>)

data class TappedRow(val kind: CardKind, val sourceId: String) {
    override fun toString(): String = "TappedRow($kind)"
}
