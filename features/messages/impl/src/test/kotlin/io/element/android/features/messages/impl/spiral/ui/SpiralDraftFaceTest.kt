/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** A draft's face: its line, its spoken label and its Retry, decided together (iOS `face(of:opening:previewOffersRetry:)`, 1.0.5). */
class SpiralDraftFaceTest {
    private val words = SpiralDraftFace.Words(
        needsNewerApp = "Update the app to open it",
        failedToStart = "Couldn't start this post",
        tryLater = "Couldn't open this post right now. Try again",
        label = { "Interactive, $it" },
    )

    private fun face(
        opens: Boolean = true,
        needsNewerApp: Boolean = false,
        startsRanOut: Boolean = false,
        isStarting: Boolean = false,
        fileUnavailable: Boolean = false,
        version: String? = "Version 3",
    ) = SpiralDraftFace.of("Team lunch poll", version, opens, needsNewerApp, startsRanOut, isStarting, fileUnavailable, words)

    @Test
    fun `golden faces`() {
        data class Case(val name: String, val face: SpiralDraftFace, val expected: SpiralDraftFace)
        listOf(
            Case(
                "a draft that opens, nothing failed",
                face(),
                SpiralDraftFace(note = null, label = "Interactive, Team lunch poll, Version 3", offersRetry = false),
            ),
            Case(
                "its starts ran out and none runs: the line and Retry",
                face(startsRanOut = true),
                SpiralDraftFace(
                    note = "Couldn't start this post",
                    label = "Interactive, Team lunch poll, Version 3, Couldn't start this post",
                    offersRetry = true,
                ),
            ),
            Case(
                "Retry's start runs: nothing of the failures before it",
                face(startsRanOut = true, isStarting = true),
                SpiralDraftFace(note = null, label = "Interactive, Team lunch poll, Version 3", offersRetry = false),
            ),
            Case(
                "a starting draft whose starts never ran out",
                face(isStarting = true),
                SpiralDraftFace(note = null, label = "Interactive, Team lunch poll, Version 3", offersRetry = false),
            ),
            Case(
                "its file couldn't be read now: it says so, and Retry reads it again",
                face(opens = false, fileUnavailable = true),
                SpiralDraftFace(
                    note = "Couldn't open this post right now. Try again",
                    label = "Interactive, Team lunch poll, Version 3, Couldn't open this post right now. Try again",
                    offersRetry = true,
                ),
            ),
            Case(
                "its file is read again: nothing of the failure before it",
                face(opens = false, fileUnavailable = true, isStarting = true),
                SpiralDraftFace(note = null, label = "Interactive, Team lunch poll, Version 3", offersRetry = false),
            ),
            Case(
                "a draft that won't be opened (refused, unknown, sent in the clear): neither",
                face(opens = false, startsRanOut = true),
                SpiralDraftFace(note = null, label = "Interactive, Team lunch poll, Version 3", offersRetry = false),
            ),
            Case(
                "a draft for a newer app says so, never Retry",
                face(needsNewerApp = true, startsRanOut = true),
                SpiralDraftFace(
                    note = "Update the app to open it",
                    label = "Interactive, Team lunch poll, Version 3, Update the app to open it",
                    offersRetry = false,
                ),
            ),
            Case(
                "no version: the title and the line",
                face(startsRanOut = true, version = null),
                SpiralDraftFace(note = "Couldn't start this post", label = "Interactive, Team lunch poll, Couldn't start this post", offersRetry = true),
            ),
        ).forEach { assertWithMessage(it.name).that(it.face).isEqualTo(it.expected) }
    }

    @Test
    fun `Retry only when it opens, its starts ran out, and none runs, whatever else`() {
        listOf(true, false).forEach { opens ->
            listOf(true, false).forEach { needsNewerApp ->
                listOf(true, false).forEach { startsRanOut ->
                    listOf(true, false).forEach { isStarting ->
                        val face = face(opens, needsNewerApp, startsRanOut, isStarting)
                        val expected = opens && !needsNewerApp && startsRanOut && !isStarting
                        assertThat(face.offersRetry).isEqualTo(expected)
                        // The line and the label say it exactly when Retry is offered
                        assertThat(face.note == words.failedToStart).isEqualTo(expected)
                        assertThat(face.label.endsWith(words.failedToStart)).isEqualTo(expected)
                    }
                }
            }
        }
    }
}
