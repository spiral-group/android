/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

/**
 * An invite of this server's agent that failed before it was sent, because the room couldn't be made to let the agent keep its own
 * state. Unlike a failed invite, it says the agent must not join: it would come in without that right.
 */
class SpiralAgentGrantException(cause: Throwable) : Exception("The agent couldn't be granted its own state", cause)
