/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.AggregationExceptions
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import androidx.core.content.ContextCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.withContext

/**
 * Spiral's account and raw contacts through `ContactsContract`, written as the account's sync adapter (`CALLER_IS_SYNCADAPTER`), so
 * a removal is final and nothing is marked dirty. Each raw contact carries no name and no number of its own, only Spiral's three rows:
 * it is joined to the book's contact with `KEEP_TOGETHER` (T0 record, point 6), in the same batch that writes it, so the book's own
 * name and photo show and a later rename in the book needs nothing from here.
 */
@ContributesBinding(AppScope::class)
class AndroidContactCardProvider(
    @ApplicationContext private val context: Context,
    private val dispatchers: CoroutineDispatchers,
) : ContactCardProvider {
    private val resolver get() = context.contentResolver
    private val accountManager get() = AccountManager.get(context)
    private val accountType get() = context.getString(R.string.spiral_contact_card_account_type)
    private val account get() = Account(context.getString(R.string.spiral_contact_card_account_name), accountType)

    override fun canWrite(): Boolean = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS).all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun hasAccount(): Boolean = accountManager.getAccountsByType(accountType).isNotEmpty()

    override suspend fun bookContact(lookupKey: String): Result<BookContact?> = io {
        // As Contacts.lookupContact, which answers null for a failed query too: a book that couldn't be read is not a contact gone
        val contactId = resolver.query(Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, lookupKey), arrayOf(Contacts._ID), null, null, null)
            .orFail()
            .use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
            ?: return@io null
        val rawContactIds = resolver.query(
            RawContacts.CONTENT_URI,
            arrayOf(RawContacts._ID),
            "${RawContacts.CONTACT_ID} = ? AND ${RawContacts.DELETED} = 0 AND (${RawContacts.ACCOUNT_TYPE} IS NULL OR ${RawContacts.ACCOUNT_TYPE} != ?)",
            arrayOf(contactId.toString(), accountType),
            null,
        ).orFail().use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) } }
        rawContactIds.takeIf { it.isNotEmpty() }?.let { BookContact(contactId, it) }
    }

    /** The contact's own `DISPLAY_NAME`: Spiral's raw contact has no name, so it is the book's. */
    override suspend fun displayName(contactId: Long): Result<String?> = io {
        resolver.query(
            ContentUris.withAppendedId(Contacts.CONTENT_URI, contactId),
            arrayOf(Contacts.DISPLAY_NAME),
            null,
            null,
            null,
        ).orFail().use { cursor -> if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null }
    }

    /**
     * Tombstones too: a raw contact the contacts app deleted (the person deleted the contact) stays, marked deleted, until its sync
     * adapter removes it. Listed with no source id, it is in no plan's keep, so the next write purges it.
     */
    override suspend fun rows(): Result<List<CardRow>> = io {
        resolver.query(
            RawContacts.CONTENT_URI,
            arrayOf(RawContacts._ID, RawContacts.SOURCE_ID, RawContacts.CONTACT_ID, RawContacts.SYNC1, RawContacts.DELETED),
            "${RawContacts.ACCOUNT_TYPE} = ?",
            arrayOf(accountType),
            null,
        ).orFail().use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val deleted = cursor.getInt(4) != 0
                    add(
                        CardRow(
                            rawContactId = cursor.getLong(0),
                            sourceId = if (deleted) null else cursor.getString(1),
                            contactId = if (deleted || cursor.isNull(2)) null else cursor.getLong(2),
                            labels = cursor.getString(3),
                        )
                    )
                }
            }
        }
    }

    override suspend fun apply(plan: CardPlan, labels: CardLabels): Result<Unit> = io {
        val account = account
        if (accountManager.getAccountsByType(accountType).none { it == account }) accountManager.addAccountExplicitly(account, null, null)
        val batches = mutableListOf(ArrayList<ContentProviderOperation>())
        plan.remove.forEach { rawContactId ->
            if (batches.last().size + 1 > MAX_BATCH) batches.add(ArrayList())
            batches.last() += ContentProviderOperation.newDelete(ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawContactId).asSyncAdapter()).build()
        }
        plan.add.forEach { entry ->
            // One person's operations stay in one batch: its back references point inside it
            if (batches.last().size + OPERATIONS_PER_ENTRY + entry.bookRawContactIds.size > MAX_BATCH) batches.add(ArrayList())
            batches.last().addEntry(account, entry, labels)
        }
        batches.filter { it.isNotEmpty() }.forEach { resolver.applyBatch(ContactsContract.AUTHORITY, it) }
    }

    private fun ArrayList<ContentProviderOperation>.addEntry(account: Account, entry: CardEntry, labels: CardLabels) {
        val rawContact = size
        this += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI.asSyncAdapter())
            .withValue(RawContacts.ACCOUNT_TYPE, account.type)
            .withValue(RawContacts.ACCOUNT_NAME, account.name)
            .withValue(RawContacts.SOURCE_ID, entry.sourceId)
            .withValue(RawContacts.SYNC1, labels.fingerprint)
            .build()
        CardKind.entries.forEach { kind ->
            this += ContentProviderOperation.newInsert(Data.CONTENT_URI.asSyncAdapter())
                .withValueBackReference(Data.RAW_CONTACT_ID, rawContact)
                .withValue(Data.MIMETYPE, kind.mimeType)
                .withValue(Data.DATA2, labels.of(kind))
                .withValue(Data.DATA3, labels.of(kind))
                .build()
        }
        entry.bookRawContactIds.forEach { bookRawContactId ->
            this += ContentProviderOperation.newUpdate(AggregationExceptions.CONTENT_URI)
                .withValue(AggregationExceptions.TYPE, AggregationExceptions.TYPE_KEEP_TOGETHER)
                .withValue(AggregationExceptions.RAW_CONTACT_ID1, bookRawContactId)
                .withValueBackReference(AggregationExceptions.RAW_CONTACT_ID2, rawContact)
                .build()
        }
    }

    override suspend fun removeAccount(): Result<Unit> = io {
        if (canWrite()) {
            // At once, not when the provider next hears of the accounts
            resolver.delete(RawContacts.CONTENT_URI.asSyncAdapter(), "${RawContacts.ACCOUNT_TYPE} = ?", arrayOf(accountType))
        }
        accountManager.getAccountsByType(accountType).forEach { check(accountManager.removeAccountExplicitly(it)) { "removeAccount" } }
    }

    override suspend fun tappedRow(dataId: Long): Result<TappedRow?> = io {
        val (kind, rawContactId) = resolver.query(
            ContentUris.withAppendedId(Data.CONTENT_URI, dataId),
            arrayOf(Data.MIMETYPE, Data.RAW_CONTACT_ID),
            null,
            null,
            null,
        ).orFail().use { cursor ->
            if (!cursor.moveToFirst()) return@io null
            (CardKind.ofMimeType(cursor.getString(0)) ?: return@io null) to cursor.getLong(1)
        }
        val sourceId = resolver.query(
            ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawContactId),
            arrayOf(RawContacts.SOURCE_ID),
            "${RawContacts.ACCOUNT_TYPE} = ? AND ${RawContacts.DELETED} = 0",
            arrayOf(accountType),
            null,
        ).orFail().use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        sourceId?.let { TappedRow(kind, it) }
    }

    private suspend fun <T> io(block: suspend () -> T): Result<T> = withContext(dispatchers.io) { runCatchingExceptions { block() } }

    private fun <T> T?.orFail(): T = this ?: error("The contacts provider answered no cursor")

    private fun Uri.asSyncAdapter(): Uri = buildUpon()
        .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(RawContacts.ACCOUNT_NAME, account.name)
        .appendQueryParameter(RawContacts.ACCOUNT_TYPE, accountType)
        .build()

    private companion object {
        /** The raw contact and its three rows. */
        val OPERATIONS_PER_ENTRY = 1 + CardKind.entries.size

        /** Below the provider's limit of 500 operations per batch. */
        const val MAX_BATCH = 400
    }
}
