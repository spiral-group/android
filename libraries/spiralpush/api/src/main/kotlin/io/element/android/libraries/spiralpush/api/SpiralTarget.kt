/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

/**
 * What one of the platform's direct notifications is about, for a tap, for a screen that shows it and for clearing (A13 § 2.2); and the
 * pages of one of the person's agents, which no notification is about: the call's screen opens them, a task of its own.
 */
sealed interface SpiralTarget {
    data class Approval(val id: String) : SpiralTarget

    /** A post of the feed; its id lowercased, as iOS routes it. */
    data class Post(val id: String) : SpiralTarget

    /** The feed's notices list. */
    data object Notices : SpiralTarget

    /** The feed's activity: it only clears what it lists. */
    data object Activity : SpiralTarget

    /** One of the person's agents: its page. */
    data class Agent(val id: String) : SpiralTarget

    /** The AI limit of one of them. */
    data class AgentLimit(val id: String) : SpiralTarget
}
