/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract.Contacts
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spiralcontacts.api.PhoneBookNames
import kotlinx.coroutines.withContext

/** One read of the whole book, then one for each key it doesn't have as it is: entries the phone joined or split since have another. */
@ContributesBinding(AppScope::class)
class AndroidPhoneBookNames(
    @ApplicationContext private val context: Context,
    private val dispatchers: CoroutineDispatchers,
) : PhoneBookNames {
    override suspend fun of(lookupKeys: Set<String>): Result<Map<String, String>> = withContext(dispatchers.io) {
        runCatchingExceptions {
            if (lookupKeys.isEmpty()) return@runCatchingExceptions emptyMap()
            val resolver = context.contentResolver
            val names = HashMap<String, String>()
            val found = HashSet<String>()
            resolver.read(Contacts.CONTENT_URI) { key, name ->
                if (key in lookupKeys) {
                    found += key
                    if (!name.isNullOrBlank()) names[key] = name
                }
            }
            for (key in lookupKeys - found) {
                resolver.read(Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, Uri.encode(key))) { _, name ->
                    if (!name.isNullOrBlank()) names[key] = name
                }
            }
            names
        }
    }

    private fun ContentResolver.read(uri: Uri, onEntry: (lookupKey: String, name: String?) -> Unit) {
        val cursor = query(uri, PROJECTION, null, null, null) ?: error("The contacts provider answered no cursor")
        cursor.use {
            while (it.moveToNext()) it.getString(0)?.let { key -> onEntry(key, it.getString(1)) }
        }
    }

    private companion object {
        val PROJECTION = arrayOf(Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY)
    }
}
