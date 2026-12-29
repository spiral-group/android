/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

/**
 * What the page that confirms a phone number says when it hands back to the app (ADR-0100 § 1): `https://<host>/phone/linked`, the answer in the
 * fragment, which never leaves the browser and the app.
 */
sealed interface PhoneLinkReturn {
    /** Tells which account asked for the page; it proves nothing. Null when the link has none. */
    val nonce: String?

    /**
     * `#code=…&nonce=…`: the number is confirmed and on no account yet. Whoever sends [code] from the account that asked for the link puts it
     * there.
     *
     * @property code works once, for ten minutes.
     */
    data class Confirmed(val code: String, override val nonce: String?) : PhoneLinkReturn {
        // Never in a log line or a crash report
        override fun toString() = "Confirmed(<redacted>)"
    }

    /** `#result=cancelled`, or what only a newer app knows: there is nothing to finish. */
    data class Nothing(override val nonce: String?) : PhoneLinkReturn {
        override fun toString() = "Nothing(<redacted>)"
    }
}

internal const val PHONE_LINKED_PATH = "/phone/linked"

/** Null in a URI without one. Split before it is decoded, as a query is. */
internal fun fragmentParameter(uri: String, name: String): String? = uri
    .substringAfter('#', missingDelimiterValue = "")
    .split('&')
    .firstOrNull { it.substringBefore('=') == name && '=' in it }
    ?.let { percentDecode(it.substringAfter('=')) }
