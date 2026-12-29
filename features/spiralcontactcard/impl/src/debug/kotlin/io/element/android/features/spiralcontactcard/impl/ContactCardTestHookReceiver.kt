/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.E164
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID

@ContributesTo(AppScope::class)
interface ContactCardTestHookReceiverBindings {
    fun inject(receiver: ContactCardTestHookReceiver)
}

/**
 * A match as phone lookup would write it, from adb, on a debug build: for the contact card's check on an emulator without the dev
 * stack. Guarded by `android.permission.DUMP`, which the shell has and no app can get. The latest session's store is used (a made-up
 * account's when there is none), and the
 * card is mirrored from it whether or not that session's token is still valid (an emulator's session is often signed out); the rule
 * that only signed-in accounts get rows is the mirror's own and is tested there.
 *
 * ```
 * R=md.spiral.messenger.dev.debug/io.element.android.features.spiralcontactcard.impl.ContactCardTestHookReceiver
 * adb shell am broadcast -n $R -a md.spiral.contactcard.MATCH --es lookup <LOOKUP_KEY> --es number +380501234567 --es user @a:b
 * adb shell am broadcast -n $R -a md.spiral.contactcard.UNMATCH --es user @a:b
 * ```
 */
class ContactCardTestHookReceiver : BroadcastReceiver() {
    @Inject lateinit var sessionStore: SessionStore
    @Inject lateinit var store: ContactMatchStore
    @Inject lateinit var mirror: ContactCardMirror

    @AppCoroutineScope
    @Inject lateinit var appCoroutineScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        context.bindings<ContactCardTestHookReceiverBindings>().inject(this)
        val pending = goAsync()
        appCoroutineScope.launch {
            runCatchingExceptions { handle(intent) }
                .onSuccess { Timber.tag(TAG).i("${intent.action}: done") }
                .onFailure { Timber.tag(TAG).w("${intent.action}: ${it.javaClass.simpleName}") }
            pending.finish()
        }
    }

    private suspend fun handle(intent: Intent) {
        // An emulator with no account at all: a made-up one, which only this hook's mirror reads
        val sessionId = SessionId(sessionStore.getLatestSession()?.userId ?: NO_SESSION)
        val user = UserId(checkNotNull(intent.getStringExtra("user")))
        val written = when (intent.action) {
            ACTION_MATCH -> {
                val match = ContactMatch(
                    localId = UUID.randomUUID().toString(),
                    lookupKey = checkNotNull(intent.getStringExtra("lookup")),
                    number = E164(checkNotNull(intent.getStringExtra("number"))),
                    userId = user,
                )
                store.update(sessionId, store.generation(sessionId)) { it + match }
            }
            ACTION_UNMATCH -> store.update(sessionId, store.generation(sessionId)) { matches -> matches.filterNot { it.userId == user } }
            else -> error("Unknown action")
        }
        check(written) { "Not written" }
        mirror.mirror(Result.success(mapOf(sessionId to store.all(sessionId).getOrThrow())))
    }

    companion object {
        /** The made-up account of an emulator with none; only this hook writes its matches. */
        const val NO_SESSION = "@contactcardtest:localhost"
        private const val TAG = "ContactCardTestHook"
        private const val ACTION_MATCH = "md.spiral.contactcard.MATCH"
        private const val ACTION_UNMATCH = "md.spiral.contactcard.UNMATCH"
    }
}

/**
 * Debug builds only: the People Directory (T5) also lists the matches this hook wrote for its made-up account, so it can be checked on
 * an emulator with no one signed in. Every real account still follows the release rule: listed only while signed in with a valid
 * token. No release build has this class.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultDirectoryAccounts::class])
class SpiralTestHookDirectoryAccounts(private val sessionStore: SessionStore) : DirectoryAccounts {
    override suspend fun signedIn(): List<SessionId> =
        DefaultDirectoryAccounts(sessionStore).signedIn() + SessionId(ContactCardTestHookReceiver.NO_SESSION)
}

/**
 * Debug builds only: the card's startup hook also follows the matches this hook wrote for its made-up account, so that its book
 * observer (a rename or a deletion while the app runs) can be checked on an emulator with no one signed in. No release build has it.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultCardAccounts::class])
class SpiralTestHookCardAccounts(private val sessionStore: SessionStore) : CardAccounts {
    override fun signedIn(): Flow<List<SessionId>> =
        DefaultCardAccounts(sessionStore).signedIn().map { it + SessionId(ContactCardTestHookReceiver.NO_SESSION) }
}
