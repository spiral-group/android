/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

/**
 * The backend's two labelled pairs of the return nonce (`2581e0b2`): a page link's `ticket` and the `nonce` its return carries
 * (base64url without padding of SHA-256 over `spiral-return-nonce:v1:` + the ticket; [NONCE_Z] is the pair of `z` × 43). The app compares
 * the return's `nonce` with `return_nonce` and never hashes, so the pairs serve as real-shaped values, and [TICKET_A] as a value that
 * looks like a nonce and isn't the flow's.
 */
internal object ReturnNonceVectors {
    const val TICKET_A = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde"
    const val NONCE_A = "2xtKImuvMg2MXo6288fS38BAfc7oakLkkhzTCCv2g80"
    const val NONCE_Z = "cP97daPCnq0HZEi2ySRolxdZD8zCgAYbphzHcjmPiE0"
}
