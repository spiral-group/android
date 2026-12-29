/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.posts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.impl.feed.DefaultSpiralPostFeed
import io.element.android.features.spiralpost.test.FakeSpiralPostPlayability
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventWithRelations
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSnapshot
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadEvent
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPostReader
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralAppPosts
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppPostSnapshot
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppPostSummary
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** W9 § 9: what a post's card shows of its actions. */
@RunWith(AndroidJUnit4::class)
class SpiralPostPresenterTest {
    private val alice = UserId("@alice:server.org")
    private val bob = UserId("@bob:server.org")
    private var language: String? = null

    /** [isRuntimeSupported] is the SDK's answer for the event's runtime, as the timeline's factory maps it. */
    private fun content(eventId: EventId? = EventId("\$post"), isRuntimeSupported: Boolean = true, cameInClear: Boolean = false) = SpiralPostContent(
        title = "Lunch",
        appId = "tpl-poll",
        displayAspect = 4.0 / 3,
        runtime = "1.2",
        isRuntimeSupported = isRuntimeSupported,
        plainBody = "Lunch",
        eventId = eventId,
        senderId = alice,
        cameInClear = cameInClear,
    )

    // Rust's answer, faked as the rule reads (rings-and-clear-posts-1.0.5 § B3): what came in the clear opens only while the room isn't encrypted
    private var sdkFails = false
    private val rules = FakeSpiralPostArtifacts(
        openingResult = { cameInClear, isEncrypted ->
            if (sdkFails) error("panicked")
            when {
                !cameInClear -> SpiralPostOpening.Opens
                isEncrypted == null -> SpiralPostOpening.RoomNotKnown
                isEncrypted -> SpiralPostOpening.SentInClear
                else -> SpiralPostOpening.Opens
            }
        },
    )

    private val playability = FakeSpiralPostPlayability()

    // The room of the presenter made last, so a test can change what it knows of its encryption
    private lateinit var roomShown: FakeBaseRoom

    private val folds = mutableListOf<FakeSpiralAppPostReader>()
    private var feed: DefaultSpiralPostFeed? = null

    private fun TestScope.createSpiralPostPresenter(
        snapshot: SpiralAppPostSnapshot,
        read: () -> Result<SpiralEventWithRelations> = { Result.success(SpiralEventWithRelations("post", emptyList())) },
        content: SpiralPostContent = content(),
        schedule: ((Double, SpiralReadEvent) -> Result<SpiralReadAction>)? = null,
        isEncrypted: Boolean? = false,
    ): SpiralPostPresenter {
        val room = FakeBaseRoom(
            roomCoroutineScope = backgroundScope,
            initialRoomInfo = aRoomInfo().copy(isEncrypted = isEncrypted),
            spiral = FakeSpiralRoom(
                events = FakeSpiralRoomEvents(loadOrFetchEventWithRelationsResult = { _, _ -> read() }, observeResult = { emptyFlow() }),
            ),
            userDisplayNameResult = { Result.success(if (it == bob) "Bob" else null) },
        )
        val posts = FakeSpiralAppPosts(
            newPostReaderResult = { _, own ->
                assertThat(own).isEqualTo(room.sessionId)
                FakeSpiralAppPostReader(
                    snapshotResult = {
                        language = it
                        Result.success(snapshot)
                    },
                    nextReadResult = schedule,
                ).also { folds += it }
            },
        )
        val feed = DefaultSpiralPostFeed(room, posts, testCoroutineDispatchers(useUnconfinedTestDispatcher = true), testTimeSource).also { feed = it }
        roomShown = room
        return SpiralPostPresenter(content, feed, room, playability, rules, ApplicationProvider.getApplicationContext<Context>())
    }

    @Test
    @Config(qualifiers = "uk")
    fun `the card shows the newest summary's line and countdown, in the app's language`() = runTest {
        val snapshot = aSpiralAppPostSnapshot(knownCount = 2, summary = aSpiralAppPostSummary(line = "Піца 3", countdownToMs = 42, writer = alice.value))
        createSpiralPostPresenter(snapshot).test {
            assertThat(awaitItem()).isEqualTo(SpiralPostCardState.NotRead)
            assertThat(awaitUntil { it.verdict != SpiralPostCardState.Verdict.NotRead }).isEqualTo(
                SpiralPostCardState(
                    line = "Піца 3",
                    countdownToMs = 42,
                    writerName = null,
                    verdict = SpiralPostCardState.Verdict.Ready,
                    fallback = null,
                    waitsForRoom = false
                )
            )
            assertThat(language).isEqualTo("uk")
        }
    }

    @Test
    fun `a post that came in the clear, in an encrypted room, is its card saying it wasn't opened, and nothing is read`() = runTest {
        createSpiralPostPresenter(
            aSpiralAppPostSnapshot(),
            read = { error("No read for a post not opened") },
            content = content(cameInClear = true),
            isEncrypted = true
        )
            .test {
                assertThat(awaitItem()).isEqualTo(SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.SentInClear))
                assertThat(folds).isEmpty()
            }
    }

    @Test
    fun `a post that came in the clear, in a room not yet known, looks as loading until the room is known`() = runTest {
        val snapshot = aSpiralAppPostSnapshot(knownCount = 2, summary = aSpiralAppPostSummary(line = "Pizza 3"))
        createSpiralPostPresenter(snapshot, content = content(cameInClear = true), isEncrypted = null).test {
            assertThat(awaitItem()).isEqualTo(SpiralPostCardState.NotRead.copy(waitsForRoom = true))
            assertThat(folds).isEmpty()
            roomShown.givenRoomInfo(roomShown.roomInfoFlow.value.copy(isEncrypted = false))
            assertThat(awaitUntil { it.verdict != SpiralPostCardState.Verdict.NotRead }.line).isEqualTo("Pizza 3")
        }
    }

    @Test
    fun `a post that came in the clear stops reading the moment its room is encrypted`() = runTest {
        val snapshot = aSpiralAppPostSnapshot(knownCount = 2, summary = aSpiralAppPostSummary(line = "Pizza 3"))
        createSpiralPostPresenter(snapshot, content = content(cameInClear = true), isEncrypted = false).test {
            assertThat(awaitUntil { it.verdict != SpiralPostCardState.Verdict.NotRead }.line).isEqualTo("Pizza 3")
            roomShown.givenRoomInfo(roomShown.roomInfoFlow.value.copy(isEncrypted = true))
            assertThat(awaitUntil { it.fallback != null }).isEqualTo(SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.SentInClear))
        }
    }

    @Test
    fun `a failure of the SDK's answer is no «opens», the card looks as loading and nothing is read`() = runTest {
        sdkFails = true
        createSpiralPostPresenter(aSpiralAppPostSnapshot(), read = { error("No read for a post the SDK didn't answer") }).test {
            assertThat(awaitItem()).isEqualTo(SpiralPostCardState.NotRead.copy(waitsForRoom = true))
            assertThat(folds).isEmpty()
        }
    }

    @Test
    fun `an encrypted post opens in a room whose encryption isn't known yet`() = runTest {
        val snapshot = aSpiralAppPostSnapshot(knownCount = 2, summary = aSpiralAppPostSummary(line = "Pizza 3"))
        createSpiralPostPresenter(snapshot, isEncrypted = null).test {
            assertThat(awaitUntil { it.verdict != SpiralPostCardState.Verdict.NotRead }.line).isEqualTo("Pizza 3")
        }
    }

    @Test
    fun `a line somebody else wrote names them`() = runTest {
        val snapshot = aSpiralAppPostSnapshot(knownCount = 2, summary = aSpiralAppPostSummary(line = "Bob voted", writer = bob.value))
        createSpiralPostPresenter(snapshot).test {
            assertThat(awaitUntil { it.writerName != null }.writerName).isEqualTo("Bob")
        }
    }

    @Test
    fun `a partial post is vouched and shown`() = runTest {
        val snapshot = aSpiralAppPostSnapshot(knownCount = 2, isReady = false, summary = aSpiralAppPostSummary(line = "Half"))
        createSpiralPostPresenter(snapshot).test {
            val state = awaitUntil { it.verdict != SpiralPostCardState.Verdict.NotRead }
            assertThat(state.line).isEqualTo("Half")
            assertThat(state.verdict).isEqualTo(SpiralPostCardState.Verdict.Partial)
        }
    }

    @Test
    fun `a failed read shows the card as before any action`() = runTest {
        createSpiralPostPresenter(aSpiralAppPostSnapshot(), read = { Result.failure(IllegalStateException("offline")) }).test {
            assertThat(awaitUntil { it.verdict != SpiralPostCardState.Verdict.NotRead })
                .isEqualTo(SpiralPostCardState.NotRead.copy(verdict = SpiralPostCardState.Verdict.Failed))
        }
    }

    @Test
    fun `a card that stays shown recovers from a failed read on its own`() = runTest {
        var failures = 2
        val read = { if (failures-- > 0) Result.failure(IllegalStateException("offline")) else Result.success(SpiralEventWithRelations("post", emptyList())) }
        val snapshot = aSpiralAppPostSnapshot(knownCount = 1, summary = aSpiralAppPostSummary(line = "Back"))
        // The SDK's schedule: read when shown, and after a failure wake 2 s later and read again
        val schedule: (Double, SpiralReadEvent) -> Result<SpiralReadAction> = { now, event ->
            Result.success(
                when (event) {
                    SpiralReadEvent.Shown, SpiralReadEvent.Due -> SpiralReadAction.ReadNow
                    SpiralReadEvent.ReadFailed -> SpiralReadAction.WakeAt(now + 2)
                    else -> SpiralReadAction.Idle
                }
            )
        }
        createSpiralPostPresenter(snapshot, read = read, schedule = schedule).test {
            assertThat(awaitUntil { it.verdict == SpiralPostCardState.Verdict.Failed }.line).isNull()
            // The schedule's wakes, with no recomposition
            assertThat(awaitUntil { it.verdict == SpiralPostCardState.Verdict.Ready }.line).isEqualTo("Back")
        }
    }

    @Test
    fun `a card that leaves lets go of its reader`() = runTest {
        createSpiralPostPresenter(aSpiralAppPostSnapshot(knownCount = 1)).test {
            awaitUntil { it.verdict == SpiralPostCardState.Verdict.Ready }
        }
        runCurrent()
        // Put away when the card left: closed once the newer ones push it out
        val feed = feed!!
        (0..DefaultSpiralPostFeed.MAX_IDLE_READERS).map { EventId("\$other$it") }.forEach {
            feed.acquire(it, "en")
            feed.release(it)
        }
        runCurrent()
        assertThat(folds.first().isClosed).isTrue()
    }

    @Test
    fun `a local echo reads nothing`() = runTest {
        createSpiralPostPresenter(aSpiralAppPostSnapshot(), read = { error("No read for an echo") }, content = content(eventId = null)).test {
            assertThat(awaitItem()).isEqualTo(SpiralPostCardState.NotRead)
        }
    }

    @Test
    fun `on a phone that can't play posts the card says why, and still reads its line`() = runTest {
        playability.phone.value = SpiralPostFallback.PhoneCannotPlay
        val snapshot = aSpiralAppPostSnapshot(knownCount = 1, summary = aSpiralAppPostSummary(line = "Pizza 3"))
        createSpiralPostPresenter(snapshot).test {
            assertThat(awaitItem().fallback).isEqualTo(SpiralPostFallback.PhoneCannotPlay)
            assertThat(awaitUntil { it.verdict == SpiralPostCardState.Verdict.Ready }).isEqualTo(
                SpiralPostCardState(
                    "Pizza 3",
                    null,
                    null,
                    SpiralPostCardState.Verdict.Ready,
                    fallback = SpiralPostFallback.PhoneCannotPlay,
                    waitsForRoom = false
                )
            )
        }
    }

    @Test
    fun `the phone's verdict follows posts' own word while the card is shown`() = runTest {
        createSpiralPostPresenter(aSpiralAppPostSnapshot(knownCount = 1)).test {
            assertThat(awaitUntil { it.verdict == SpiralPostCardState.Verdict.Ready }.fallback).isNull()
            playability.phone.value = SpiralPostFallback.NeedsWebViewUpdate("com.google.android.webview")
            assertThat(awaitItem().fallback).isEqualTo(SpiralPostFallback.NeedsWebViewUpdate("com.google.android.webview"))
        }
    }

    @Test
    fun `a post the SDK says this build doesn't play asks for the app's update, unless the phone can't play anyway`() = runTest {
        createSpiralPostPresenter(aSpiralAppPostSnapshot(), content = content(eventId = null, isRuntimeSupported = false)).test {
            assertThat(awaitItem().fallback).isEqualTo(SpiralPostFallback.NeedsNewerApp)
            playability.phone.value = SpiralPostFallback.PhoneCannotPlay
            assertThat(awaitItem().fallback).isEqualTo(SpiralPostFallback.PhoneCannotPlay)
        }
    }

    private suspend fun TurbineTestContext<SpiralPostCardState>.awaitUntil(isDone: (SpiralPostCardState) -> Boolean): SpiralPostCardState {
        var item = awaitItem()
        while (!isDone(item)) item = awaitItem()
        return item
    }
}
