/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

/**
 * Brings the pushes in line with what can be shown, now, in the background (A13 § 5.5): for the moment notifications were allowed
 * in the app, so registering doesn't wait for the next change of the foreground, which a process frozen after the dialog may not see.
 */
fun interface SpiralPushStateCheck {
    fun checkNow()
}
