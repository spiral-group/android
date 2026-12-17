/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.approval

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agents.api.ApprovalsDeciding
import io.element.android.libraries.agents.api.model.ApprovalId

@ContributesBinding(AppScope::class)
class DefaultApprovalsDeciding(
    private val inFlight: ApprovalsInFlight,
) : ApprovalsDeciding {
    override fun isDeciding(id: ApprovalId): Boolean = inFlight.contains(id)
}
