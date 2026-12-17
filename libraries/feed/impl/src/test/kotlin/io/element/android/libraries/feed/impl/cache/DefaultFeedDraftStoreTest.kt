/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.cache

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.model.FeedDraft
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DefaultFeedDraftStoreTest {
    @get:Rule
    val directory = TemporaryFolder()

    private fun createStore() = DefaultFeedDraftStore({ directory.root }, Json { ignoreUnknownKeys = true })

    @Test
    fun `a draft comes back after the app was closed, and a blank one is none`() {
        createStore().write(FeedDraft("Line one\nline «two»", "k1"))
        assertThat(createStore().read()).isEqualTo(FeedDraft("Line one\nline «two»", "k1"))
        createStore().write(FeedDraft("   \n", "k1"))
        assertThat(createStore().read()).isNull()
    }

    @Test
    fun `a draft is deleted only by its own key, and moves to a new key`() {
        val store = createStore()
        store.write(FeedDraft("Hello", "k1"))
        store.delete("k0")
        assertThat(store.read()).isEqualTo(FeedDraft("Hello", "k1"))
        store.rekey(from = "k0", to = "k9")
        assertThat(store.read()?.idempotencyKey).isEqualTo("k1")
        store.rekey(from = "k1", to = "k2")
        assertThat(store.read()).isEqualTo(FeedDraft("Hello", "k2"))
        store.delete("k2")
        assertThat(store.read()).isNull()
    }

    @Test
    fun `a file that doesn't decode is no draft`() {
        File(directory.root, "spiral-feed-draft.json").writeText("not JSON")
        assertThat(createStore().read()).isNull()
    }
}
