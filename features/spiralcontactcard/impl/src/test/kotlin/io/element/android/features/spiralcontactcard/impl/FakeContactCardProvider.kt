/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

/**
 * The phone's contacts in memory, as the provider behaves: a written row is joined to its book contact, removing the account takes
 * every row.
 */
class FakeContactCardProvider(
    /** The book: lookup key → its contact. */
    val book: MutableMap<String, BookContact> = mutableMapOf(),
    var canWrite: Boolean = true,
    var failBook: Boolean = false,
    var failRows: Boolean = false,
    /** The book's names, by contact id. */
    val names: MutableMap<Long, String> = mutableMapOf(),
    var failNames: Boolean = false,
) : ContactCardProvider {
    var hasAccount = false
    val rows = mutableListOf<CardRow>()
    val tapped = mutableMapOf<Long, TappedRow>()

    /** The book raw contacts each written row was kept together with, by its source id. */
    val keptTogether = mutableMapOf<String, List<Long>>()
    var applied = 0

    /** Told after each write of Spiral's own, as the contacts provider notifies its observers of it. */
    var onWrite: () -> Unit = {}
    private var nextId = 100L

    override fun canWrite(): Boolean = canWrite

    override fun hasAccount(): Boolean = hasAccount

    override suspend fun bookContact(lookupKey: String): Result<BookContact?> =
        if (failBook) Result.failure(IllegalStateException("book")) else Result.success(book[lookupKey])

    override suspend fun displayName(contactId: Long): Result<String?> =
        if (failNames) Result.failure(IllegalStateException("names")) else Result.success(names[contactId])

    override suspend fun rows(): Result<List<CardRow>> = if (failRows) Result.failure(IllegalStateException("rows")) else Result.success(rows.toList())

    override suspend fun apply(plan: CardPlan, labels: CardLabels): Result<Unit> {
        check(canWrite) { "WRITE_CONTACTS" }
        applied++
        hasAccount = true
        rows.removeAll { it.rawContactId in plan.remove }
        plan.add.forEach {
            rows += CardRow(nextId++, it.sourceId, it.contactId, labels.fingerprint)
            keptTogether[it.sourceId] = it.bookRawContactIds
        }
        onWrite()
        return Result.success(Unit)
    }

    override suspend fun removeAccount(): Result<Unit> {
        hasAccount = false
        rows.clear()
        onWrite()
        return Result.success(Unit)
    }

    /** The person removes Spiral's account in the phone's settings: the provider takes its rows with it. */
    fun removedInSettings() {
        hasAccount = false
        rows.clear()
    }

    override suspend fun tappedRow(dataId: Long): Result<TappedRow?> = Result.success(tapped[dataId])
}
