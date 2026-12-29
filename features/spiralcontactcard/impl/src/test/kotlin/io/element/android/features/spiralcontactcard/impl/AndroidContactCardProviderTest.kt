/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AndroidContactCardProviderTest {
    @Test
    fun `a book that answered no cursor is a failed read, not a contact gone`() = runTest {
        // No contacts provider at all: every query answers null
        val provider = AndroidContactCardProvider(ApplicationProvider.getApplicationContext(), testCoroutineDispatchers())
        assertThat(provider.bookContact("key-olena").isFailure).isTrue()
    }

    @Test
    fun `a lookup key the book no longer has is a contact gone`() = runTest {
        Robolectric.buildContentProvider(EmptyContacts::class.java).create(ContactsContract.AUTHORITY)
        val provider = AndroidContactCardProvider(ApplicationProvider.getApplicationContext(), testCoroutineDispatchers())
        assertThat(provider.bookContact("key-olena").getOrThrow()).isNull()
    }

    /** A contacts provider whose book is empty: every query answers an empty cursor. */
    class EmptyContacts : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(projection ?: arrayOf(ContactsContract.Contacts._ID))

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
