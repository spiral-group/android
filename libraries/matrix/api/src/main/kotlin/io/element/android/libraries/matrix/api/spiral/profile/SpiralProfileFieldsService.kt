/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.profile

/**
 * The user's own custom profile fields (MSC4133) with a text value, such as the bio. Not for the display name or the avatar.
 */
interface SpiralProfileFieldsService {
    /** Whether the server lets this user set [field]. */
    suspend fun canSet(field: String): Result<Boolean>

    /** `null` only when the field is not set. A read that failed or a value that is no text is a failure, never `null`. */
    suspend fun get(field: String): Result<String?>

    suspend fun set(field: String, value: String): Result<Unit>

    suspend fun delete(field: String): Result<Unit>
}
