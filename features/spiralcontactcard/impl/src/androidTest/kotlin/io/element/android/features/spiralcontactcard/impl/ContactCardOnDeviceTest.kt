/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.content.ComponentName
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.AggregationExceptions
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [AndroidContactCardProvider] against the phone's real contacts provider and account manager (T4 review): the rows written as the
 * account's sync adapter and kept together with the book's contact, the account-type check of a tapped row, removals past the
 * provider's limit of operations per batch, and tombstones purged.
 *
 * Not run by `gate.sh`: by hand on the emulator, with the app uninstalled or disabled first, since this test APK declares the same account type
 * (`assembleDebugAndroidTest`, `adb install -t`, `am instrument -w -e class …ContactCardOnDeviceTest …/androidx.test.runner.AndroidJUnitRunner`).
 */
@RunWith(AndroidJUnit4::class)
class ContactCardOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val provider = AndroidContactCardProvider(context, CoroutineDispatchers.Default)
    private val accountType = context.getString(R.string.spiral_contact_card_account_type)
    private val labels = CardLabels("Spiral audio call", "Spiral video call", "Message on Spiral")
    private val bookRawContacts = mutableListOf<Long>()
    private val account = Account(context.getString(R.string.spiral_contact_card_account_name), accountType)

    @Before
    fun setUp() {
        listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        // No sync while it runs: this test APK has no app graph for the sync service, which the system starts for an account just added
        enableSyncService(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        runBlocking { provider.removeAccount().getOrThrow() }
        AccountManager.get(context).addAccountExplicitly(account, null, null)
    }

    @After
    fun tearDown() = runBlocking {
        provider.removeAccount().getOrThrow()
        bookRawContacts.forEach { resolver.delete(syncAdapter(ContentUris.withAppendedId(RawContacts.CONTENT_URI, it), null), null, null) }
        enableSyncService(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
    }

    private fun enableSyncService(state: Int) =
        context.packageManager.setComponentEnabledSetting(ComponentName(context, ContactCardSyncService::class.java), state, PackageManager.DONT_KILL_APP)

    @Test
    fun theRowsAreWrittenAsTheSyncAdapterAndKeptTogetherWithTheBookContact() = runBlocking {
        val lookupKey = bookContact("Cardtest Ada", "+380501112233")
        val book = provider.bookContact(lookupKey).getOrThrow()!!
        provider.apply(CardPlan(remove = emptyList(), add = listOf(CardEntry("src-ada", book.contactId, book.rawContactIds))), labels).getOrThrow()

        assertThat(AccountManager.get(context).getAccountsByType(accountType)).hasLength(1)
        val ours = provider.rows().getOrThrow().single()
        assertThat(ours.sourceId).isEqualTo("src-ada")
        // Joined to the book's contact: one contact, not a second one of its own
        assertThat(ours.contactId).isEqualTo(book.contactId)
        assertThat(aggregationType(book.rawContactIds.single(), ours.rawContactId)).isEqualTo(AggregationExceptions.TYPE_KEEP_TOGETHER)
        // Written as the account's sync adapter: nothing left dirty for a sync
        assertThat(long(RawContacts.CONTENT_URI, RawContacts.DIRTY, "${RawContacts._ID} = ${ours.rawContactId}")).isEqualTo(0L)
        val mimeTypes = strings(Data.CONTENT_URI, Data.MIMETYPE, "${Data.RAW_CONTACT_ID} = ${ours.rawContactId}")
        assertThat(mimeTypes).containsExactlyElementsIn(CardKind.entries.map { it.mimeType })

        // A tap on our call row is ours; on the book's own number it is nothing
        val callRow = dataRow(ours.rawContactId, CardKind.CALL.mimeType)
        assertThat(provider.tappedRow(callRow).getOrThrow()).isEqualTo(TappedRow(CardKind.CALL, "src-ada"))
        val phoneRow = dataRow(book.rawContactIds.single(), Phone.CONTENT_ITEM_TYPE)
        assertThat(provider.tappedRow(phoneRow).getOrThrow()).isNull()

        // Removed through the sync adapter: gone at once, no tombstone
        provider.apply(CardPlan(remove = listOf(ours.rawContactId), add = emptyList()), labels).getOrThrow()
        assertThat(long(RawContacts.CONTENT_URI, RawContacts._ID, "${RawContacts._ID} = ${ours.rawContactId}")).isNull()
    }

    @Test
    fun aRowOfOurTypeInAnotherAccountIsNotOurs() = runBlocking {
        // Another app, or the book, may write a row of our MIME type into a raw contact of its own
        val rawContact = insertRawContact(null)
        val forged = ContentUris.parseId(
            resolver.insert(
                Data.CONTENT_URI,
                ContentValues().apply {
                    put(Data.RAW_CONTACT_ID, rawContact)
                    put(Data.MIMETYPE, CardKind.CALL.mimeType)
                    put(Data.DATA2, "Spiral audio call")
                },
            )!!
        )
        assertThat(provider.tappedRow(forged).getOrThrow()).isNull()
    }

    @Test
    fun aTombstoneLeftByTheContactsAppIsPurged() = runBlocking {
        val lookupKey = bookContact("Cardtest Bo", "+380501112244")
        val book = provider.bookContact(lookupKey).getOrThrow()!!
        provider.apply(CardPlan(remove = emptyList(), add = listOf(CardEntry("src-bo", book.contactId, book.rawContactIds))), labels).getOrThrow()
        val ours = provider.rows().getOrThrow().single()
        // As the contacts app deletes it: not as the sync adapter, so the provider keeps a tombstone for one
        resolver.delete(ContentUris.withAppendedId(RawContacts.CONTENT_URI, ours.rawContactId), null, null)
        assertThat(long(RawContacts.CONTENT_URI, RawContacts.DELETED, "${RawContacts._ID} = ${ours.rawContactId}")).isEqualTo(1L)

        val listed = provider.rows().getOrThrow()
        assertThat(listed.map { it.rawContactId }).containsExactly(ours.rawContactId)
        assertThat(listed.single().sourceId).isNull()
        provider.apply(planCard(emptyList(), listed, labels), labels).getOrThrow()
        assertThat(long(RawContacts.CONTENT_URI, RawContacts._ID, "${RawContacts._ID} = ${ours.rawContactId}")).isNull()
    }

    @Test
    fun removalsPastTheProvidersLimitPerBatchAllGo() = runBlocking {
        (0 until 510).chunked(300).forEach { chunk ->
            val operations = chunk.map { n ->
                ContentProviderOperation.newInsert(syncAdapter(RawContacts.CONTENT_URI, account))
                    .withValue(RawContacts.ACCOUNT_TYPE, account.type)
                    .withValue(RawContacts.ACCOUNT_NAME, account.name)
                    .withValue(RawContacts.SOURCE_ID, "bulk-$n")
                    .build()
            }
            resolver.applyBatch(ContactsContract.AUTHORITY, ArrayList(operations))
        }
        val rows = provider.rows().getOrThrow()
        assertThat(rows).hasSize(510)
        provider.apply(CardPlan(remove = rows.map { it.rawContactId }, add = emptyList()), labels).getOrThrow()
        assertThat(provider.rows().getOrThrow()).isEmpty()
    }

    /** A book contact of the phone itself (no account), as a person adds one; its lookup key. */
    private fun bookContact(name: String, number: String): String {
        val rawContact = insertRawContact(null)
        listOf(
            ContentValues().apply {
                put(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                put(StructuredName.DISPLAY_NAME, name)
            },
            ContentValues().apply {
                put(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                put(Phone.NUMBER, number)
                put(Phone.TYPE, Phone.TYPE_MOBILE)
            },
        ).forEach { resolver.insert(Data.CONTENT_URI, it.apply { put(Data.RAW_CONTACT_ID, rawContact) }) }
        val contactId = long(RawContacts.CONTENT_URI, RawContacts.CONTACT_ID, "${RawContacts._ID} = $rawContact")!!
        return strings(Contacts.CONTENT_URI, Contacts.LOOKUP_KEY, "${Contacts._ID} = $contactId").single()
    }

    private fun insertRawContact(account: Account?): Long {
        val rawContact = ContentUris.parseId(
            resolver.insert(
                RawContacts.CONTENT_URI,
                ContentValues().apply {
                    put(RawContacts.ACCOUNT_TYPE, account?.type)
                    put(RawContacts.ACCOUNT_NAME, account?.name)
                },
            )!!
        )
        if (account == null) bookRawContacts += rawContact
        return rawContact
    }

    private fun aggregationType(first: Long, second: Long): Int? = resolver.query(
        AggregationExceptions.CONTENT_URI,
        arrayOf(AggregationExceptions.TYPE),
        "(${AggregationExceptions.RAW_CONTACT_ID1} = $first AND ${AggregationExceptions.RAW_CONTACT_ID2} = $second) OR " +
            "(${AggregationExceptions.RAW_CONTACT_ID1} = $second AND ${AggregationExceptions.RAW_CONTACT_ID2} = $first)",
        null,
        null,
    )!!.use { if (it.moveToFirst()) it.getInt(0) else null }

    private fun dataRow(rawContact: Long, mimeType: String): Long =
        long(Data.CONTENT_URI, Data._ID, "${Data.RAW_CONTACT_ID} = $rawContact AND ${Data.MIMETYPE} = '$mimeType'")!!

    private fun long(uri: Uri, column: String, selection: String): Long? =
        resolver.query(uri, arrayOf(column), selection, null, null)!!.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    private fun strings(uri: Uri, column: String, selection: String): List<String> =
        resolver.query(uri, arrayOf(column), selection, null, null)!!.use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    private fun syncAdapter(uri: Uri, account: Account?): Uri = uri.buildUpon()
        .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true")
        .apply {
            if (account != null) {
                appendQueryParameter(RawContacts.ACCOUNT_NAME, account.name)
                appendQueryParameter(RawContacts.ACCOUNT_TYPE, account.type)
            }
        }
        .build()
}
