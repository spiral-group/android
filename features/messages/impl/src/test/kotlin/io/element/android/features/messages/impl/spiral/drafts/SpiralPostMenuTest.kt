/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.api.SpiralChangeStart
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.features.spiralpost.impl.start.DefaultSpiralOpenedThreads
import io.element.android.features.spiralpost.test.FakeSpiralDraftPublishing
import io.element.android.features.spiralpost.test.FakeSpiralDraftVerdicts
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.features.spiralpost.test.FakeSpiralPostThreadStarter
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The message menu's «Change» (rings-and-clear-posts-1.0.5 § B3a): the post's opening is Rust's answer at the tap, not the menu's. */
class SpiralPostMenuTest {
    private val roomId = RoomId("!group:server.org")
    private val changes = mutableListOf<EventId>()
    private var opening = SpiralPostOpening.Opens

    private fun TestScope.menu(): SpiralPostMenu {
        val room = FakeBaseRoom(roomId = roomId, roomCoroutineScope = this)
        val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
        val snackbar = SnackbarDispatcher()
        val starter = FakeSpiralPostThreadStarter(changeResult = { request, _, _ ->
            changes += request.eventId
            SpiralChangeStart.Opened(SpiralThreadStart.Opened(RoomId("!dm:server.org"), EventId("\$root"), notice = null))
        })
        return DefaultSpiralPostMenu(
            drafts = SpiralDraftActions(
                room = room,
                verdicts = FakeSpiralDraftVerdicts(),
                publishing = FakeSpiralDraftPublishing(),
                openedThreads = DefaultSpiralOpenedThreads(),
                prompts = prompts,
                snackbarDispatcher = snackbar,
                postRules = FakeSpiralPostArtifacts(openingResult = { _, _ -> opening }),
            ),
            starts = SpiralPostStarts(
                room = room,
                starter = starter,
                agentsStore = FakeAgentsStore(),
                openedThreads = DefaultSpiralOpenedThreads(),
                homeRoutes = FakeHomeRoutes(),
                prompts = prompts,
                snackbarDispatcher = snackbar,
                catalogueOpens = SpiralCatalogueOpens(),
                client = FakeMatrixClient(),
                afterAccept = SpiralStartsAfterAccept(),
            ),
        )
    }

    @Test
    fun `change on a post that opens starts its thread`() = runTest {
        menu().change(aPost())
        advanceUntilIdle()
        assertThat(changes).containsExactly(EventId("\$post"))
    }

    @Test
    fun `change tapped once the post no longer opens, its room encrypted while the menu showed, starts nothing`() = runTest {
        val menu = menu()
        // The menu offered «Change» while the post opened; the room turned encrypted before the tap
        opening = SpiralPostOpening.SentInClear
        menu.change(aPost(cameInClear = true))
        // Nor while the room isn't known
        opening = SpiralPostOpening.RoomNotKnown
        menu.change(aPost(cameInClear = true))
        advanceUntilIdle()
        assertThat(changes).isEmpty()
    }

    private fun aPost(cameInClear: Boolean = false) = SpiralPostContent(
        title = "Poll",
        appId = "gen-1",
        displayAspect = 1.0,
        runtime = "1",
        isRuntimeSupported = true,
        plainBody = "Poll",
        eventId = EventId("\$post"),
        senderId = A_USER_ID,
        artifactSha256 = "aa",
        artifactSource = MediaSource("mxc://server.org/a"),
        cameInClear = cameInClear,
    )
}
