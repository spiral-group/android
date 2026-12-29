/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.accounts.AccountManager
import android.accounts.OnAccountsUpdateListener
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spiralcontacts.api.PhoneBookChanges
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * A content observer on all of `ContactsContract` (the contacts provider notifies its authority on every write), and an accounts
 * listener for Spiral's own account type (Android 8+; below, the account's removal reaches the observer as its rows are deleted). Neither
 * needs a permission beyond the contacts permission the card already holds; both are unregistered when the collection ends.
 */
@ContributesBinding(AppScope::class)
class AndroidPhoneBookChanges(@ApplicationContext private val context: Context) : PhoneBookChanges {
    override fun changes(): Flow<Unit> = callbackFlow {
        val handler = Handler(Looper.getMainLooper())
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        context.contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, observer)
        val accountManager = AccountManager.get(context)
        val accounts = OnAccountsUpdateListener { trySend(Unit) }
        val listening = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val types = arrayOf(context.getString(R.string.spiral_contact_card_account_type))
            accountManager.addOnAccountsUpdatedListener(accounts, handler, false, types)
        }
        awaitClose {
            context.contentResolver.unregisterContentObserver(observer)
            if (listening) accountManager.removeOnAccountsUpdatedListener(accounts)
        }
    }.conflate()
}
