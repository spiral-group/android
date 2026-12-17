/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.api.state

import kotlinx.coroutines.flow.StateFlow

/** What Spiral's first run says beside [FtueService.state] (A12-A14 § 6.2). */
interface SpiralFirstRun {
    /**
     * The AI consent became required after the first run was over in this run: the question covers what is on screen, which stays
     * under it, and the answer takes it away.
     */
    val lateConsent: StateFlow<Boolean>

    /** No page of the first run is due, the consent is known, and no late question is up. The invite welcome waits for it. */
    val isSettled: StateFlow<Boolean>
}
