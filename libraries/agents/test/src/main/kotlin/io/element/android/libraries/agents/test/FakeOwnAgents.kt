/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.OwnAgents
import io.element.android.libraries.agents.api.OwnAgentsOfAccounts
import io.element.android.libraries.matrix.api.MatrixClient

/** One account's own agents, in memory; every client is that account's. */
class FakeOwnAgents(var userIds: List<String>? = null) : OwnAgents, OwnAgentsOfAccounts {
    override fun of(matrixClient: MatrixClient): OwnAgents = this

    override suspend fun known(): List<String>? = userIds

    override suspend fun keep(userIds: List<String>) {
        this.userIds = userIds
    }
}
