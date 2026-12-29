/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

/**
 * Who an account is to this session, as Rust answers it (`spiral_account_kind`, [SpiralClient.accountKind]). The app adds no rule of its
 * own: search, suggestions and the pickers of people show only a [PERSON]; presence is asked for anyone but a [BRIDGE].
 */
enum class SpiralAccountKind {
    /** A person; also anyone of another server, and a string that isn't a user ID. */
    PERSON,

    /** A personal assistant. */
    ASSISTANT,

    /** A company's agent or the platform's own sender. */
    AGENT,

    /** A bridge's bot, or the puppet of a person behind it. */
    BRIDGE,

    /** A service account, Spiral's official feed account among them. */
    SERVICE,
}
