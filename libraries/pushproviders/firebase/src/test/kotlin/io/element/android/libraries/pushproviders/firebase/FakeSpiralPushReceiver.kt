/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.pushproviders.firebase

import io.element.android.libraries.spiralpush.api.SpiralPushReceiver

class FakeSpiralPushReceiver(
    private val claimsResult: (Map<String, String?>) -> Boolean = { "spiral_kind" in it },
    private val receiveResult: (Map<String, String?>, String) -> Unit = { _, _ -> },
    private val onDeletedMessagesResult: () -> Unit = {},
) : SpiralPushReceiver {
    val sentAts = mutableListOf<Long?>()

    override fun claims(data: Map<String, String?>): Boolean = claimsResult(data)

    override suspend fun receive(data: Map<String, String?>, providerInfo: String, sentAtMillis: Long?) {
        sentAts += sentAtMillis
        receiveResult(data, providerInfo)
    }

    override suspend fun onDeletedMessages() = onDeletedMessagesResult()
}
