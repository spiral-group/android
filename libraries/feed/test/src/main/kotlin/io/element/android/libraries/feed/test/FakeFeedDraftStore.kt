/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

import io.element.android.libraries.feed.api.FeedDraftStore
import io.element.android.libraries.feed.api.model.FeedDraft

/** The draft in memory, with the rules of the real one. */
class FakeFeedDraftStore(var draft: FeedDraft? = null) : FeedDraftStore {
    override fun read(): FeedDraft? = draft

    override fun write(draft: FeedDraft) {
        this.draft = draft.takeUnless { it.text.isBlank() }
    }

    override fun delete(key: String) {
        if (draft?.idempotencyKey == key) draft = null
    }

    override fun rekey(from: String, to: String) {
        draft = draft?.let { if (it.idempotencyKey == from) it.copy(idempotencyKey = to) else it }
    }
}
