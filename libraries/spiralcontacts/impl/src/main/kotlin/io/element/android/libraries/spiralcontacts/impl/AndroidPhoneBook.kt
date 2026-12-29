/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.core.content.ContextCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spiralcontacts.api.PhoneBook
import io.element.android.libraries.spiralcontacts.api.PhoneBookNumber
import kotlinx.coroutines.withContext

/** The book through `ContactsContract`: each phone row's number and its entry's lookup key. Names stay in the book. */
@ContributesBinding(AppScope::class)
class AndroidPhoneBook(
    @ApplicationContext private val context: Context,
    private val dispatchers: CoroutineDispatchers,
) : PhoneBook {
    override fun canRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    override suspend fun numbers(): Result<List<PhoneBookNumber>> = withContext(dispatchers.io) {
        runCatchingExceptions {
            val cursor = context.contentResolver.query(Phone.CONTENT_URI, PROJECTION, null, null, null)
                ?: error("The contacts provider answered no cursor")
            cursor.use {
                val key = it.getColumnIndexOrThrow(Phone.LOOKUP_KEY)
                val number = it.getColumnIndexOrThrow(Phone.NUMBER)
                var read = 0
                val numbers = buildList {
                    while (it.moveToNext()) {
                        read++
                        val lookupKey = it.getString(key)
                        val raw = it.getString(number)
                        if (!lookupKey.isNullOrEmpty() && !raw.isNullOrBlank()) add(PhoneBookNumber(lookupKey, raw))
                    }
                }
                // A cursor whose provider died half way ends without a word: that is no smaller phone book
                check(read == it.count) { "The contacts were cut short" }
                numbers
            }
        }
    }

    private companion object {
        val PROJECTION = arrayOf(Phone.LOOKUP_KEY, Phone.NUMBER)
    }
}
