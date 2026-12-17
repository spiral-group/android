/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.reconcile

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.test.FeedVectors
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import org.junit.Test

/** The vectors' ids are also their times: larger is newer. */
class FeedReconcileTest {
    @Test
    fun `Latest read again under what is shown`() {
        val cases = ((FeedVectors.block("reconcileLatest") as JsonObject).getValue("cases") as JsonArray).map { it as JsonObject }
        assertThat(cases).hasSize(7)
        cases.forEach { case ->
            val result = FeedReconcile.latest(
                shown = case.ints("shown"),
                page = case.ints("page"),
                pageHasNext = (case.getValue("next") as JsonPrimitive).boolean,
                id = Int::toString,
                time = { it },
            )
            assertThat(result.list).isEqualTo(case.ints("list"))
            assertThat(result.newer).isEqualTo(case.ints("pill"))
        }
    }

    @Test
    fun `an author's page read again`() {
        val cases = (FeedVectors.block("reconcileAuthor") as JsonArray).map { it as JsonObject }
        assertThat(cases).hasSize(3)
        cases.forEach { case ->
            val result = FeedReconcile.author(
                shown = case.ints("shown"),
                page = case.ints("page"),
                pageCursor = case.getValue("next").text,
                shownCursor = case.getValue("cursor").text,
                id = Int::toString,
                time = { it },
            )
            assertThat(result.list).isEqualTo(case.ints("list"))
            assertThat(result.nextCursor).isEqualTo(case.getValue("cursorAfter").text)
        }
    }

    @Test
    fun `a newer post goes to the pill only over a shown list, and its values come from the page`() {
        data class Post(val id: Int, val likes: Int)
        val result = FeedReconcile.latest(
            shown = listOf(Post(5, likes = 0)),
            page = listOf(Post(6, 0), Post(5, likes = 3)),
            pageHasNext = true,
            id = { it.id.toString() },
            time = { it.id },
        )
        assertThat(result.list).containsExactly(Post(5, 3))
        assertThat(result.newer).containsExactly(Post(6, 0))
    }

    @Test
    fun `comments are read again until the last shown one`() = runTest {
        val pages = mapOf(
            null to FeedReconcile.Page(listOf("a", "b"), "c1"),
            "c1" to FeedReconcile.Page(listOf("c", "d"), "c2"),
            "c2" to FeedReconcile.Page(listOf("e"), null),
        )
        val read = mutableListOf<String?>()
        val result = FeedReconcile.rereadUntil(lastShownId = "c", read = {
            read += it
            FeedResult.Success(pages.getValue(it))
        }, id = { it })
        assertThat(read).containsExactly(null, "c1").inOrder()
        assertThat(result).isEqualTo(FeedResult.Success(FeedReconcile.Page(listOf("a", "b", "c", "d"), "c2")))
    }

    @Test
    fun `comments read again stop after ten pages, and a failure is the answer`() = runTest {
        var reads = 0
        val empty = FeedReconcile.rereadUntil(lastShownId = "z", read = {
            reads++
            FeedResult.Success(FeedReconcile.Page(emptyList<String>(), "c"))
        }, id = { it })
        assertThat(reads).isEqualTo(10)
        assertThat((empty as FeedResult.Success).value.nextCursor).isEqualTo("c")

        val failed = FeedReconcile.rereadUntil<String>(lastShownId = "z", read = { FeedResult.Failure(FeedError.Transport) }, id = { it })
        assertThat(failed).isEqualTo(FeedResult.Failure(FeedError.Transport))
    }

    private fun JsonObject.ints(key: String): List<Int> = (getValue(key) as JsonArray).map { (it as JsonPrimitive).int }

    private val JsonElement.text: String? get() = if (this is JsonNull) null else (this as JsonPrimitive).content
}
