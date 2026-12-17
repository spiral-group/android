/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.pushproviders.firebase

class FakeSpiralFirebaseRegistration(
    private val installationIdResult: () -> String? = { null },
    private val forgetIfLastResult: () -> Unit = {},
) : SpiralFirebaseRegistration {
    override suspend fun installationId(): String? = installationIdResult()

    override fun forgetIfLast() = forgetIfLastResult()
}
