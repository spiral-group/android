/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.approval

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agents.api.model.ApprovalId
import java.util.concurrent.ConcurrentHashMap

/** The cards a decision is on its way for, of the whole process: a session's screens and a notification have their own client each. */
@Inject
@SingleIn(AppScope::class)
class ApprovalsInFlight {
    private val ids: MutableSet<ApprovalId> = ConcurrentHashMap.newKeySet()

    /** `false` when one is already. */
    fun add(id: ApprovalId): Boolean = ids.add(id)

    fun contains(id: ApprovalId): Boolean = id in ids

    fun remove(id: ApprovalId) {
        ids.remove(id)
    }
}
