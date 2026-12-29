/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralcontacts.api.E164

/** Who a call is with, as the system's call log needs it (T3, `core-telecom-and-contacts.md` § 3). */
enum class CallLogKind {
    /** A DM with a person. */
    DIRECT,

    /** A DM with an assistant. */
    ASSISTANT,
    GROUP,

    /** The room couldn't say whether it is a DM: no number, no group flag. */
    UNKNOWN,
}

/**
 * The call as the call log and its redial know it: [peer] is the DM's other person (a person or an assistant), else null, asked of the
 * book for the row and never kept with the redial. Never logged: [toString] shows no id.
 */
data class CallSubject(val sessionId: SessionId, val roomId: RoomId, val peer: UserId?, val kind: CallLogKind) {
    override fun toString(): String = "CallSubject($kind)"
}

/**
 * The phone-book entry a DM's other person matched by (T2): its number in E.164, its lookup URI and its name, all from this device's own
 * book, never from anything the server sent. [name] is null when the book can't be read now.
 */
data class BookEntry(val number: E164, val lookupUri: String, val name: String?) {
    override fun toString(): String = "BookEntry(…)"
}

/**
 * What the system's call log is told of a call: [address] (`tel:` for a matched person, else [CallLogRule.NO_NUMBER]), the row's name,
 * the book entry it is ([contactUri]) and whether it is a group call. Never logged: [toString] shows nothing of it.
 */
data class TelecomLogEntry(val address: String, val displayName: String, val contactUri: String?, val isGroupCall: Boolean) {
    override fun toString(): String = "TelecomLogEntry(group=$isGroupCall, contact=${contactUri != null})"
}

/** The call log's row for a call (§ 3; the T0 record, rows 2 and 9; operator Q2 (b)). */
object CallLogRule {
    /**
     * The address of a call that has no number: an unmatched person, an assistant, a group. Telecom logs only an address with something
     * after its scheme, and puts every digit of it into the row's number (T0 row 9: `spiral:room1` was logged as «1»), so it holds no digit
     * and no MXID.
     */
    const val NO_NUMBER = "spiral:call"

    /** Android 16.1, `Build.VERSION_CODES_FULL.BAKLAVA_1`: the first that logs a VoIP call (Q1 (a)), as Core-Telecom checks it. */
    const val LOG_SDK_INT_FULL = 3_600_001

    fun isLogSupported(sdkIntFull: Int): Boolean = sdkIntFull >= LOG_SDK_INT_FULL

    /**
     * The row for a call with [subject]. A DM with a person who matched by [book] is logged under their number, their book entry and the
     * book's name; every other call without a number, a group's flagged as one. The log is readable by any app with `READ_CALL_LOG` and
     * goes into Google's backup, so no name the server sent is ever in it: a row is named by this device's own book or as Spiral's call
     * ([spiralName], «Spiral audio call»), even a matched person's whose book can't be read now (the T3 review; Q2 (b)).
     * Null without a subject: the call stays out of the log.
     */
    fun entry(subject: CallSubject?, book: BookEntry?, spiralName: String): TelecomLogEntry? {
        if (subject == null) return null
        return if (subject.kind == CallLogKind.DIRECT && book != null) {
            TelecomLogEntry(
                address = "tel:${book.number.value}",
                displayName = book.name?.takeIf { it.isNotBlank() } ?: spiralName,
                contactUri = book.lookupUri,
                isGroupCall = false,
            )
        } else {
            TelecomLogEntry(NO_NUMBER, spiralName, contactUri = null, isGroupCall = subject.kind == CallLogKind.GROUP)
        }
    }
}
