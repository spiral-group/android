/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

/**
 * Whether this session's account has a platform at all, known without asking it: the account's server decides. A screen whose rows exist
 * only with the platform (Your data, Delete account) draws them, or not, from the first frame.
 */
fun interface AgentPlatformAvailability {
    fun isAvailable(): Boolean
}
