/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.presence

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** W10 § 7.5, `UserPresenceTests.swift` § Policy: whose presence means anything. */
class PresencePolicyTest {
    @Test
    fun `bridge contacts have no presence`() {
        listOf(
            "@telegram_123456:spiral.md",
            "@whatsapp_380501234567:spiral.md",
            "@instagram_17841400:spiral.md",
            "@telegrambot:spiral.md",
            "@whatsappbot:spiral.md",
            "@instagrambot:spiral.md",
            "@instagram-login-bot:spiral.md",
            "not-a-user-id",
        ).forEach { assertWithMessage(it).that(PresencePolicy.hasPresence(it)).isFalse() }
    }

    /** An agent has ordinary presence, seen by everyone (357 item 10). */
    @Test
    fun `agents have presence`() {
        listOf("@assistant-me:spiral.md", "@agent-legal-0a1b2c3d:spiral.md")
            .forEach { assertWithMessage(it).that(PresencePolicy.hasPresence(it)).isTrue() }
    }

    @Test
    fun `people have presence even with a bridge-like name`() {
        listOf("@alice:spiral.md", "@telegramfan:spiral.md", "@whatsapp:spiral.md", "@my_telegram_123:spiral.md")
            .forEach { assertWithMessage(it).that(PresencePolicy.hasPresence(it)).isTrue() }
    }
}
