/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralcontacts.api.E164
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The `SOURCE_ID` of a raw contact: a hash of the account, the person and the number under a random secret of this install, so no
 * other app that reads the phone's contacts learns the MXID from it, nor can test a guess of one.
 *
 * Not the match store's `localId`: the provider builds a contact's lookup key from its raw contacts' source ids, so joining ours
 * changes the book entry's key; phone lookup's next refresh then sees a new entry and makes a new `localId`. This id stays the same
 * across that, so the second refresh finds the card as it is.
 */
@SingleIn(AppScope::class)
@Inject
class ContactCardIds(private val secret: ContactCardSecret) {
    fun of(sessionId: SessionId, userId: UserId, number: E164): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(secret.bytes())
        listOf(sessionId.value, userId.value, number.value).forEach {
            digest.update(0)
            digest.update(it.encodeToByteArray())
        }
        return digest.digest().take(ID_BYTES).joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val ID_BYTES = 16
    }
}

/** The secret of [ContactCardIds]. */
fun interface ContactCardSecret {
    fun bytes(): ByteArray
}

/**
 * Made once, kept in `noBackupFilesDir`. If it is lost (the app's data cleared), the next mirror finds no row it knows, removes them
 * all and writes them again.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidContactCardSecret(@ApplicationContext private val context: Context) : ContactCardSecret {
    private val value by lazy {
        val file = File(context.noBackupFilesDir, FILE)
        file.takeIf { it.exists() }?.readBytes()?.takeIf { it.size == SIZE } ?: ByteArray(SIZE).also {
            SecureRandom().nextBytes(it)
            file.writeBytes(it)
        }
    }

    override fun bytes(): ByteArray = value

    private companion object {
        const val FILE = "spiral_contact_card_secret"
        const val SIZE = 32
    }
}
