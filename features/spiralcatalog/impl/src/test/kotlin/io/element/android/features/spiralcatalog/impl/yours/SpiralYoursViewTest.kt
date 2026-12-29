/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
class SpiralYoursViewTest : RobolectricTest() {
    // The time starts with a digit, and a «·» beside a Persian one reads as a zero
    @Test
    @Config(qualifiers = "fa")
    fun `a thread's place or last word joins its time with the language's separator`() = runAndroidComposeUiTest<ComponentActivity> {
        val threads = persistentListOf(aThread("1", title = "Draft", lastMessage = null), aThread("2", title = null, lastMessage = "Level 2"))
        setContent {
            SpiralYoursView(
                state = aSpiralYoursState(YoursContent.Threads(threads)),
                roomName = "Family",
                agents = null,
                onPickAgent = {},
                onDismissAgents = {},
                onBack = {},
                now = PREVIEW_NOW,
            )
        }
        onNode(hasText("Draft") and hasText("Club 7\u00BB\u060C ", substring = true)).assertExists()
        onNode(hasText("Level 2\u060C ", substring = true)).assertExists()
        onNode(hasText("\u00B7", substring = true)).assertDoesNotExist()
    }

    private fun aThread(id: String, title: String?, lastMessage: String?) = SpiralYoursThread(
        dmRoomId = RoomId("!dm:spiral.md"),
        threadId = ThreadId("\$thread$id"),
        madeForRoom = "Club 7",
        lastActivity = PREVIEW_NOW - 44 * 60_000,
        title = title,
        lastMessage = lastMessage,
    )
}
