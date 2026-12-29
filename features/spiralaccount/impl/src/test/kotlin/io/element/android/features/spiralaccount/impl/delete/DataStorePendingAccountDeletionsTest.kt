/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A16-5: the mark outlives the process, which is its point, and is per account. */
class DataStorePendingAccountDeletionsTest : RobolectricTest() {
    @Test
    fun `a mark is kept across instances, per account, until it is cleared, and only its own is cleared by id`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val firstJob = Job()
        val first = DataStorePendingAccountDeletions(context, CoroutineScope(firstJob))
        val old = first.mark("@alice:server.org")
        first.mark("@bob:server.org")
        first.clear("@bob:server.org")
        // A newer deletion replaces the older mark
        val newer = first.mark("@alice:server.org")
        assertThat(newer).isNotEqualTo(old)
        // The process goes: a new instance over the same file
        firstJob.cancelAndJoin()

        val secondJob = Job()
        val second = DataStorePendingAccountDeletions(context, CoroutineScope(secondJob))
        assertThat(second.pendingMark("@alice:server.org")).isEqualTo(newer)
        assertThat(second.isPending("@bob:server.org")).isFalse()
        second.clearMark("@alice:server.org", old)
        assertThat(second.pendingMark("@alice:server.org")).isEqualTo(newer)
        second.clearMark("@alice:server.org", newer)
        assertThat(second.isPending("@alice:server.org")).isFalse()
        secondJob.cancelAndJoin()
    }

    @Test
    fun `a corrupt file reads as no mark, and marking and clearing work again`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.preferencesDataStoreFile("spiral_pending_account_deletions").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x7f, 0x01, 0x02, 0x03, 0x04, 0x05))
        }
        val job = Job()
        val store = DataStorePendingAccountDeletions(context, CoroutineScope(job))
        assertThat(store.pendingMark("@alice:server.org")).isNull()
        val mark = store.mark("@alice:server.org")
        assertThat(store.pendingMark("@alice:server.org")).isEqualTo(mark)
        store.clear("@alice:server.org")
        assertThat(store.isPending("@alice:server.org")).isFalse()
        job.cancelAndJoin()
    }
}
