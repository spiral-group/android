/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

private const val MATRIX_TO_PREFIX = "https://matrix.to/#/"
private const val MATRIX_SCHEME_PREFIX = "matrix:"

/**
 * Whether [uri], met in a message, is Matrix's own wire form of a link (ADR-0072 D2): `matrix.to`, as mentions are written, or `matrix:`.
 * It is read, never shared and never claimed as an intent. An Element Web URL isn't one: upstream takes `/#/user/…` on any host, so
 * `https://evil.example/#/user/@a:spiral.md` would open a profile.
 */
fun isMatrixWireLink(uri: String): Boolean = uri.startsWith(MATRIX_TO_PREFIX) || uri.startsWith(MATRIX_SCHEME_PREFIX, ignoreCase = true)
