/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.encryption

import io.element.android.libraries.matrix.api.encryption.RecoveryKeyException
import org.matrix.rustcomponents.sdk.SpiralRecoveryException

/**
 * What a failed recovery says to the person who gave the key; `null` when the key was right and only some secret wasn't imported, which the
 * "Key storage out of sync" detection tells them. The device may still be unverified then: a sign-in goes on by the verification state.
 *
 * The rule is Rust's, one for both apps (`spiral_recovery.rs`). Its `NotDone`, and whatever it doesn't name, say nothing of the key. The SDK's English words
 * stay in the cause, for the log.
 */
internal fun Throwable.mapRecoveryKeyException(): RecoveryKeyException? = when (this) {
    is SpiralRecoveryException.KeyRefused -> RecoveryKeyException.KeyRefused(this)
    is SpiralRecoveryException.SecretsNotImported -> null
    else -> RecoveryKeyException.NotDone(this)
}
