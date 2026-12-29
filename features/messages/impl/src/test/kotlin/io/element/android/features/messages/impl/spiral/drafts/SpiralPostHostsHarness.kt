/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.messages.impl.spiral.drafts

import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.features.spiralpost.api.SpiralDraftOutcome
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.features.spiralpost.impl.session.DefaultSpiralPostMovesPaused
import io.element.android.features.spiralpost.impl.start.DefaultSpiralOpenedThreads
import io.element.android.features.spiralpost.test.FakeSpiralDraftPublishing
import io.element.android.features.spiralpost.test.FakeSpiralDraftVerdicts
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.features.spiralpost.test.FakeSpiralPostThreadStarter
import io.element.android.features.spiralpost.test.aSpiralDraft
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/**
 * One room's [SpiralPostHosts] with a draft whose send waits on [outcome], over the room [group]; a thread's start answers [started]. The
 * room's scope is [roomScope], ended by [closeRoom] as the room's screen going away ends it.
 */
internal class SpiralPostHostsHarness {
    val group = RoomId("!group:server.org")
    val draft = aSpiralDraft()
    val post = EventId("\$post")
    val openedThreads = DefaultSpiralOpenedThreads()
    val scope = TestScope(UnconfinedTestDispatcher())
    val outcome = CompletableDeferred<SpiralDraftOutcome>()
    val started = CompletableDeferred<SpiralThreadStart>()
    private val roomScope = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext.job))

    fun closeRoom() = roomScope.cancel()

    /** The devices whose trust «send anyway» set aside, in order. */
    val ignoredDevices = mutableListOf<Map<UserId, List<DeviceId>>>()

    val room = FakeBaseRoom(
        roomId = group,
        roomCoroutineScope = roomScope,
        userDisplayNameResult = { Result.success(it.value.removePrefix("@").substringBefore(":").replaceFirstChar(Char::uppercase)) },
        spiral = FakeSpiralRoom(
            events = FakeSpiralRoomEvents(
                observeResult = { emptyFlow() },
                ignoreDeviceTrustResult = {
                    ignoredDevices += it
                    Result.success(Unit)
                },
            ),
        ),
    )

    /** The room's refused moves, as the room's graph has them. */
    val movesPaused = DefaultSpiralPostMovesPaused(room)

    /** A live post's move into [room] refused for Bob's new device. */
    val bobsDevices = SpiralRawSendException.InsecureDevices(mapOf(UserId("@bob:server.org") to listOf(DeviceId("NEW"))))

    val sendable = SpiralDraftVerdict.Sendable(
        SpiralPackedPost(byteArrayOf(1), SpiralPostContent("Poll", "Poll", "gen-1", "1", "1:1", "matrix", "aa")),
        SpiralAppArtifact("aa", aSpiralAppManifest(), byteArrayOf(1), isCompiled = false),
    )

    /** The prompts' clock: an answer right after the sheet names someone else is not taken. */
    val clock = FakeSpiralElapsedClock(1_000)
    val prompts = SpiralRefusalPrompts(clock)
    val routes = FakeHomeRoutes()
    val snackbar = SnackbarDispatcher()
    val verification = SpiralSessionVerificationAsks()
    val movesLine = SpiralPostMovesLine(room, movesPaused, prompts, verification)

    val drafts = SpiralDraftActions(
        room = room,
        verdicts = FakeSpiralDraftVerdicts(verdictResult = { sendable }),
        publishing = FakeSpiralDraftPublishing(
            livePostResult = { Result.success(null) },
            destinationResult = { _, _, _ -> Result.success(SpiralPublishDestination(null, group.value)) },
            publishResult = { _, _, _, _ -> outcome.await() },
        ),
        openedThreads = openedThreads,
        prompts = prompts,
        snackbarDispatcher = snackbar,
        postRules = FakeSpiralPostArtifacts(),
    )

    /** What a publish of [draft] into [group] says it did. */
    val published get() = SpiralDraftOutcome.Published(group, "Group", post, SpiralLivePostMarker(group.value, post.value, "Group"))

    /** «Send» on [draft], once its thread's live post was read as none. */
    fun sendDraft() {
        drafts.look(draft)
        drafts.send(draft, asNew = false)
    }

    /** The device's rooms, for a start that waits for its agent's DM to be accepted. */
    val client = FakeMatrixClient()

    /** The held starts running in a DM now that it was accepted, which the DM's screen shows. */
    val afterAccept = SpiralStartsAfterAccept()

    val hosts = SpiralPostHosts(
        starts = SpiralPostStarts(
            room = room,
            starter = FakeSpiralPostThreadStarter(startResult = { _, _ -> started.await() }),
            agentsStore = FakeAgentsStore(),
            openedThreads = openedThreads,
            homeRoutes = routes,
            prompts = prompts,
            snackbarDispatcher = snackbar,
            catalogueOpens = SpiralCatalogueOpens(),
            client = client,
            afterAccept = afterAccept,
        ),
        drafts = drafts,
        prompts = prompts,
        movesLine = movesLine,
        openedThreads = openedThreads,
        homeRoutes = routes,
        room = room,
        afterAccept = afterAccept,
    )
}
