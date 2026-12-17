/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.privatestore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralAppPrivateStore
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** W9 § 3.2 `state.private.*`: one object per post, a file per account, the 200 most recently written kept, as the SDK measured them. */
class DataStoreSpiralAppPrivateStoreTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val file get() = File(directory.root, "session_x_spiral-post-private.preferences_pb")

    /** A store over the file, as one process makes it; [block] runs with it, then the process ends. */
    private fun <T> withStore(block: suspend (SpiralAppPrivateStore) -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            return runBlocking { block(DataStoreSpiralAppPrivateStore(PreferenceDataStoreFactory.create(scope = scope) { file })) }
        } finally {
            scope.cancel()
        }
    }

    private fun post(n: Int) = EventId("\$post$n")

    @Test
    fun `a post that kept nothing reads an empty object, and a kept one survives a restart`() {
        withStore {
            assertThat(it.read(post(1)).getOrThrow()).isEqualTo("{}")
            it.replace(post(1), """{"seal":"a"}""").getOrThrow()
            it.replace(post(1), """{"seal":"b"}""").getOrThrow()
        }
        withStore { assertThat(it.read(post(1)).getOrThrow()).isEqualTo("""{"seal":"b"}""") }
    }

    @Test
    fun `past 200 posts the least recently written go, a rewrite counting as recent`() {
        withStore { store ->
            (1..200).forEach { store.replace(post(it), """{"n":$it}""").getOrThrow() }
            // Post 1 written again: post 2 is now the oldest
            store.replace(post(1), """{"n":"again"}""").getOrThrow()
            store.replace(post(201), """{"n":201}""").getOrThrow()
        }
        withStore { store ->
            assertThat(store.read(post(2)).getOrThrow()).isEqualTo("{}")
            assertThat(store.read(post(1)).getOrThrow()).isEqualTo("""{"n":"again"}""")
            assertThat(store.read(post(3)).getOrThrow()).isEqualTo("""{"n":3}""")
            assertThat(store.read(post(201)).getOrThrow()).isEqualTo("""{"n":201}""")
        }
    }

    @Test
    fun `what the SDK measured is kept whole, the budget being the SDK's alone`() {
        // Past 8 KiB as this phone would count it: the SDK measured the state it returned, and nothing here measures again
        val state = """{"s":"${"x".repeat(8_192)}"}"""
        withStore { it.replace(post(1), state).getOrThrow() }
        withStore { assertThat(it.read(post(1)).getOrThrow()).isEqualTo(state) }
    }

    @Test
    fun `a file that can't be read is a failure, never an empty object`() {
        file.writeBytes(byteArrayOf(0x0a, 0x7f, 0x13, 0x00, 0x22))
        withStore { assertThat(it.read(post(1)).isFailure).isTrue() }
    }
}
