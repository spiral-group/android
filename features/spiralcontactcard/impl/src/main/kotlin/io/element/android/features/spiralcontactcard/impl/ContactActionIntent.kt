/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.ContentResolver
import android.content.Intent
import android.provider.ContactsContract

/** A tap on one of Spiral's rows: the row's id in the provider and the kind the intent's type names. */
data class ContactTap(val dataId: Long, val kind: CardKind)

/**
 * What [ContactActionActivity] takes from its intent, and nothing else: the id of a row of the contacts provider and its type. Its
 * extras, flags and any other part are never read, and whether the row is one of Spiral's, of Spiral's account and of that kind, is
 * asked of the provider itself ([ContactCardProvider.tappedRow]); an app that names the activity directly gets no further than the
 * contacts app does.
 *
 * The call rows come in through [CALL_ALIAS], which only a holder of `CALL_PHONE` may start, as the platform asks of a call placed
 * without a confirmation; the activity itself, guarded by `READ_CONTACTS`, takes only the message row. A call row's intent sent to the
 * activity's own name, around the alias, is refused.
 */
object ContactActionIntent {
    private const val DATA_PATH = "data"

    /** The manifest's `activity-alias` for the call and video rows. */
    const val CALL_ALIAS = "io.element.android.features.spiralcontactcard.impl.ContactCallAction"

    /** The tap when [intent] is a view of `content://com.android.contacts/data/<id>` of a type its entry takes; else `null`. */
    fun tapOf(intent: Intent?): ContactTap? {
        intent ?: return null
        if (intent.action != Intent.ACTION_VIEW) return null
        val kind = CardKind.ofMimeType(intent.type) ?: return null
        if (kind !in kindsOf(intent.component?.className)) return null
        val uri = intent.data ?: return null
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != ContactsContract.AUTHORITY) return null
        if (uri.encodedQuery != null || uri.encodedFragment != null) return null
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != DATA_PATH) return null
        val dataId = segments[1].takeIf { id -> id.isNotEmpty() && id.all(Char::isDigit) }?.toLongOrNull() ?: return null
        return ContactTap(dataId, kind)
    }

    private fun kindsOf(entry: String?): Set<CardKind> = when (entry) {
        CALL_ALIAS -> setOf(CardKind.CALL, CardKind.VIDEO)
        ContactActionActivity::class.java.name -> setOf(CardKind.MESSAGE)
        else -> emptySet()
    }
}
