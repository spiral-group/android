/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import io.element.android.libraries.spiral.timeline.AlbumSplit.MediaKind
import io.element.android.libraries.spiral.timeline.AlbumSplit.Send
import org.junit.Rule
import org.junit.Test

class AlbumSplitTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `photos and videos together are one album, and the rest goes one by one`() {
        val cases = mapOf(
            "" to "",
            "p" to "1",
            "v" to "1",
            "f" to "1",
            "pp" to "album",
            "pv" to "album",
            "vv" to "album",
            "p".repeat(10) to "album",
            "p".repeat(11) to "11",
            "pf" to "2",
            "fp" to "2",
            "ff" to "2",
            "ppppppppfp" to "10",
        )
        for ((picked, expected) in cases) {
            val items = picked.map { mapOf('p' to MediaKind.Photo, 'v' to MediaKind.Video, 'f' to MediaKind.Other).getValue(it) }
            val sends = when (expected) {
                "album" -> listOf(Send.Album(items.indices))
                else -> List(expected.ifEmpty { "0" }.toInt()) { Send.Single(it, isFirst = it == 0) }
            }
            expect.withMessage(picked).that(AlbumSplit.plan(items)).isEqualTo(sends)
        }
        expect.that(cases).hasSize(13)
    }
}
