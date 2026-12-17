/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.timeline.model

import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState

/** My own reaction with [key] that the server refused, and why. */
data class SpiralFailedReaction(val key: String, val state: LocalEventSendState.Failed)
