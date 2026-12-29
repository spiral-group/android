/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.encryption

/** How [EncryptionService.recover] or [EncryptionService.checkRecoveryKey] failed, for the person who gave the key: the key, or anything else. */
sealed class RecoveryKeyException(cause: Throwable?) : Exception(cause) {
    /** The account's secret storage refused the key: only this may be said of the key. */
    class KeyRefused(cause: Throwable? = null) : RecoveryKeyException(cause)

    /** It wasn't done, without a network for one: nothing is known of the key, and the same one may be tried again. */
    class NotDone(cause: Throwable? = null) : RecoveryKeyException(cause)
}
