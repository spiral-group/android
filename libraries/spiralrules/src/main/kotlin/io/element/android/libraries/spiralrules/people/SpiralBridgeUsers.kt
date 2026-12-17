/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

/** The bridges' bots and the puppets of the people behind them. A new bridge is added here. */
object SpiralBridgeUsers {
    private val puppetPrefixes = listOf("telegram_", "whatsapp_", "instagram_")
    private val bots = setOf("telegrambot", "whatsappbot", "instagrambot", "instagram-login-bot")

    fun isBridgeUser(userId: String): Boolean {
        val localpart = localpartOrNull(userId) ?: return false
        return localpart in bots || puppetPrefixes.any { localpart.startsWith(it) }
    }
}
