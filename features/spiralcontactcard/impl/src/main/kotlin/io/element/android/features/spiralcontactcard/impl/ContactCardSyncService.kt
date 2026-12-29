/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.accounts.Account
import android.app.Service
import android.content.AbstractThreadedSyncAdapter
import android.content.ContentProviderClient
import android.content.Context
import android.content.Intent
import android.content.SyncResult
import android.os.Bundle
import android.os.IBinder
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.bindings
import kotlinx.coroutines.runBlocking

@ContributesTo(AppScope::class)
interface ContactCardSyncServiceBindings {
    fun inject(service: ContactCardSyncService)
}

/**
 * The account's sync adapter: there because the contacts app reads the rows' structure through it (core-telecom-and-contacts.md
 * § 4). It never fetches and never runs on a schedule; when the system asks it to sync (the account just added, «Sync now»), it
 * mirrors the match store once, as the app does at its start.
 */
class ContactCardSyncService : Service() {
    @Inject lateinit var mirror: ContactCardMirror

    private lateinit var adapter: Adapter

    override fun onCreate() {
        super.onCreate()
        bindings<ContactCardSyncServiceBindings>().inject(this)
        adapter = Adapter(this, mirror)
    }

    override fun onBind(intent: Intent?): IBinder? = adapter.syncAdapterBinder

    private class Adapter(context: Context, private val mirror: ContactCardMirror) : AbstractThreadedSyncAdapter(context, true) {
        override fun onPerformSync(account: Account?, extras: Bundle?, authority: String?, provider: ContentProviderClient?, syncResult: SyncResult?) {
            // The sync adapter's own thread, which waits for the answer
            runBlocking { mirror.mirrorNow() }
        }
    }
}
