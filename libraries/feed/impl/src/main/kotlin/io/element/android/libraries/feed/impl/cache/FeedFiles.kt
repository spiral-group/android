/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.cache

import io.element.android.libraries.feed.api.FeedDraftStore
import io.element.android.libraries.feed.api.model.FeedDraft
import io.element.android.libraries.feed.api.model.FeedPage
import io.element.android.libraries.feed.impl.service.FeedMapping
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.File
import io.element.android.libraries.agentplatform.api.model.FeedPage as WirePage

/**
 * The feed's two files, both in the session's cache directory, which sign-out deletes with the session: the last first page of Latest
 * for the offline state, and the composer's draft (W12 § 5, A19-A21 § 7.1). A file that doesn't decode is none. They hold a person's text,
 * so nothing of them is logged but the class of a failure. Call them off the main thread.
 */
private fun File.writeAtomically(text: String) {
    parentFile?.mkdirs()
    val temporary = File(parentFile, "$name.tmp")
    temporary.writeText(text)
    if (!temporary.renameTo(this)) {
        temporary.delete()
        error("Could not replace $name")
    }
}

private inline fun <T> File.readOrNull(read: (String) -> T?): T? = try {
    if (exists()) read(readText()) else null
} catch (e: Exception) {
    // Written by another build, or half: none.
    Timber.tag("Feed").w("A feed file could not be read: ${e.javaClass.simpleName}")
    null
}

/** The first page of Latest as last read, kept as the server wrote it. */
class FeedPageCache(
    private val directory: () -> File,
    private val json: Json,
) {
    private val file get() = File(directory(), "spiral-feed-latest.json")

    fun read(): FeedPage? = file.readOrNull { FeedMapping.page(json.decodeFromString<WirePage>(it)) }

    /** Whether a first page was kept: a look at the folder, no read. */
    fun exists(): Boolean = file.exists()

    fun write(page: WirePage) {
        try {
            file.writeAtomically(json.encodeToString(WirePage.serializer(), page))
        } catch (e: Exception) {
            Timber.tag("Feed").w("The first page could not be kept: ${e.javaClass.simpleName}")
        }
    }
}

class DefaultFeedDraftStore(
    private val directory: () -> File,
    private val json: Json,
) : FeedDraftStore {
    private val lock = Any()
    private val file get() = File(directory(), "spiral-feed-draft.json")

    override fun read(): FeedDraft? = synchronized(lock) {
        file.readOrNull { text ->
            val draft = json.parseToJsonElement(text) as? JsonObject
            val words = (draft?.get(TEXT) as? JsonPrimitive)?.content
            val key = (draft?.get(KEY) as? JsonPrimitive)?.content
            if (words.isNullOrBlank() || key.isNullOrEmpty()) null else FeedDraft(words, key)
        }
    }

    override fun write(draft: FeedDraft) = synchronized(lock) {
        if (draft.text.isBlank()) {
            file.delete()
            return@synchronized
        }
        try {
            file.writeAtomically(
                buildJsonObject {
                    put(TEXT, draft.text)
                    put(KEY, draft.idempotencyKey)
                }.toString()
            )
        } catch (e: Exception) {
            Timber.tag("Feed").w("The draft could not be kept: ${e.javaClass.simpleName}")
        }
    }

    override fun delete(key: String) = synchronized(lock) {
        if (read()?.idempotencyKey == key) file.delete()
    }

    override fun rekey(from: String, to: String) = synchronized(lock) {
        val draft = read()?.takeIf { it.idempotencyKey == from } ?: return@synchronized
        write(draft.copy(idempotencyKey = to))
    }

    private companion object {
        const val TEXT = "text"
        const val KEY = "idempotency_key"
    }
}
