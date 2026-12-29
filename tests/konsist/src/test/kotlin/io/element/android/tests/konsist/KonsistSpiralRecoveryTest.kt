/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/**
 * A recovery key goes to the SDK only through `spiralRecoverAndFixBackup` and `spiralRecover`. The SDK's own two call a request that failed a
 * refused key, and its `recoverAndFixBackup` deletes the account's backup when a request for the backup's key is lost.
 */
class KonsistSpiralRecoveryTest {
    @Test
    fun `nothing calls the SDK's own recovery`() {
        val own = Regex("""\brecoverAndFixBackup\b|\bservice(\.|::)recover\b""")
        assertThat(Konsist.scopeFromProduction().files.filter { own.containsMatchIn(it.text) }.map { it.name }).isEmpty()
    }
}
