/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl

import io.element.android.libraries.spiralrules.tools.TOOL_SKIPPED_EVENT_TYPE
import org.matrix.rustcomponents.sdk.ClientBuilder

/**
 * What every client builder of the app gets, the sign-in ones included, because a sign-in client can become the session's, and push
 * uses the session's client (Konsist checks it): the «Not translated» marker is silent: no push actions, no notification, no unread
 * mention, whatever rule matches it (the SDK's `docs/silent-event-types.md`; docs/DESIGNS/skipped-translation-marker.md, amendment 5a).
 *
 * This server's agents leave room names, heroes and counts through the room's member hint `io.element.functional_members` (MSC4171),
 * which the SDK reads itself; the builder names no one (docs/DESIGNS/assistants-functional-members.md).
 */
internal fun ClientBuilder.spiralClientSettings(): ClientBuilder = silentEventTypes(SPIRAL_SILENT_EVENT_TYPES)

/** The event types Spiral draws without their being news. */
internal val SPIRAL_SILENT_EVENT_TYPES = listOf(TOOL_SKIPPED_EVENT_TYPE)
