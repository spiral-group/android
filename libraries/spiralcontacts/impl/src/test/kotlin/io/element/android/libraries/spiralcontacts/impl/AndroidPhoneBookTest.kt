/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralcontacts.api.PhoneBookNumber
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** What a round takes for the whole phone book: whoever isn't in it loses their match. */
@RunWith(RobolectricTestRunner::class)
class AndroidPhoneBookTest {
    /** The system's contacts, which answer [cursor]. */
    class Contacts : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?) = cursor

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private fun TestScope.book(answer: Cursor?): AndroidPhoneBook {
        cursor = answer
        Robolectric.buildContentProvider(Contacts::class.java).create(ContactsContract.AUTHORITY)
        return AndroidPhoneBook(ApplicationProvider.getApplicationContext<Context>(), testCoroutineDispatchers())
    }

    private fun rows(diesAfter: Int = Int.MAX_VALUE): MatrixCursor {
        val rows = object : MatrixCursor(arrayOf(Phone.LOOKUP_KEY, Phone.NUMBER)) {
            // As the system's own cursor does when the provider's process is gone: the end, and no error
            override fun onMove(oldPosition: Int, newPosition: Int) = newPosition < diesAfter
        }
        rows.addRow(arrayOf("a", "+380 50 123 45 67"))
        rows.addRow(arrayOf("b", " "))
        rows.addRow(arrayOf("c", "067 123 45 67"))
        return rows
    }

    @Test
    fun `every number is read, and an entry without one is none`() = runTest {
        assertThat(book(rows()).numbers().getOrThrow())
            .containsExactly(PhoneBookNumber("a", "+380 50 123 45 67"), PhoneBookNumber("c", "067 123 45 67"))
            .inOrder()
        assertThat(book(MatrixCursor(arrayOf(Phone.LOOKUP_KEY, Phone.NUMBER))).numbers().getOrThrow()).isEmpty()
    }

    @Test
    fun `contacts cut short are a failure, never a smaller phone book, and so are none at all`() = runTest {
        assertThat(book(rows(diesAfter = 1)).numbers().isFailure).isTrue()
        assertThat(book(rows(diesAfter = 0)).numbers().isFailure).isTrue()
        assertThat(book(null).numbers().isFailure).isTrue()
    }

    private companion object {
        var cursor: Cursor? = null
    }
}
