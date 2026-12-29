/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer

/**
 * The account's requests of phone lookup to the platform (API.md «Phone number and contact lookup»), their answers handed back as they
 * came: what a status or a body means is Rust's. Every call is made once: nothing here retries, only a refused token is refreshed first.
 * [lookup] counts against the day's quota, so it runs only within a round the person asked for.
 */
interface PhoneLookupClient {
    /**
     * The newest answer to [status], whoever asked, for a round to know of another number without a request; null before one. An answer that
     * says nothing of the account (offline, a server's error) doesn't take its place.
     */
    val lastStatus: PhoneLookupAnswer?

    /** `GET /me/phone`. */
    suspend fun status(): PhoneLookupAnswer

    /** `POST /contacts/lookup` with [hashes] as Rust gave them. */
    suspend fun lookup(hashes: List<String>): PhoneLookupAnswer
}
