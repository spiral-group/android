/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import io.element.android.libraries.agents.api.model.ApprovalId

/** Whether a decision of a card is on its way in this process, whoever sent it: its answer may still change the card. */
fun interface ApprovalsDeciding {
    fun isDeciding(id: ApprovalId): Boolean
}
