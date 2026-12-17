/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.spiralpost.api.SpiralDraftOutcome
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.impl.start.DefaultSpiralOpenedThreads
import io.element.android.features.spiralpost.test.FakeSpiralDraftPublishing
import io.element.android.features.spiralpost.test.FakeSpiralDraftVerdicts
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.features.spiralpost.test.aSpiralDraft
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralThreadReadException
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralDraftPresenterTest {
    private val group = RoomId("!group:server.org")
    private val draft = aSpiralDraft()
    private val sendable = SpiralDraftVerdict.Sendable(
        SpiralPackedPost(
            byteArrayOf(1),
            SpiralPostContent(body = "Poll", title = "Poll", appId = "gen-1", runtime = "1", aspect = "1:1", stateChannel = "matrix", sha256 = "aa"),
        ),
        SpiralAppArtifact("aa", aSpiralAppManifest(), byteArrayOf(1), isCompiled = false),
    )
    private val live = SpiralLivePostMarker(group.value, "\$live", "Group")
    private val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock())
    private val publishes = mutableListOf<Pair<SpiralLivePostMarker?, Boolean>>()

    private lateinit var actions: SpiralDraftActions

    /** The card on its thread's screen, shown unless the test moves [screen]. */
    private suspend fun SpiralDraftPresenter.test(
        screen: FakeLifecycleOwner = FakeLifecycleOwner(Lifecycle.State.RESUMED),
        validate: suspend TurbineTestContext<SpiralDraftCardState>.() -> Unit,
    ) = testWithLifecycleOwner(screen, validate)

    private fun TestScope.createSpiralDraftPresenter(
        verdict: SpiralDraftVerdict = sendable,
        read: suspend () -> Result<SpiralLivePostMarker?> = { Result.success(null) },
        outcome: suspend () -> SpiralDraftOutcome = { SpiralDraftOutcome.Failed },
    ): SpiralDraftPresenter {
        val verdicts = FakeSpiralDraftVerdicts(verdictResult = { verdict })
        actions = SpiralDraftActions(
            room = FakeBaseRoom(roomCoroutineScope = backgroundScope),
            verdicts = verdicts,
            publishing = FakeSpiralDraftPublishing(livePostResult = { read() }, publishResult = { _, to, asNew, _ ->
                publishes += to.update to asNew
                outcome()
            }),
            openedThreads = DefaultSpiralOpenedThreads(),
            prompts = prompts,
            snackbarDispatcher = SnackbarDispatcher(),
        )
        return SpiralDraftPresenter(SpiralDraftContent(title = "Poll", version = 2, plainBody = "", draft = draft), verdicts, actions, prompts)
    }

    @Test
    fun `each verdict of the crate is the card's`() = runTest {
        mapOf(
            sendable to SpiralDraftCardState.Verdict.Sendable,
            SpiralDraftVerdict.TooLarge to SpiralDraftCardState.Verdict.TooLarge,
            SpiralDraftVerdict.BadDigest to SpiralDraftCardState.Verdict.BadDigest,
            SpiralDraftVerdict.Failed to SpiralDraftCardState.Verdict.Failed,
        ).forEach { (verdict, shown) ->
            createSpiralDraftPresenter(verdict = verdict).test {
                assertThat(awaitItem().verdict).isEqualTo(SpiralDraftCardState.Verdict.Checking)
                assertThat(consumeItemsUntilPredicate { it.verdict != SpiralDraftCardState.Verdict.Checking }.last().verdict).isEqualTo(shown)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `a thread with the person's live post offers Update, one without offers Send, and it says it checks meanwhile`() = runTest {
        val held = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        createSpiralDraftPresenter(read = { held.await() }).test {
            assertThat(consumeItemsUntilPredicate { it.verdict == SpiralDraftCardState.Verdict.Sendable }.last().livePost)
                .isEqualTo(SpiralDraftCardState.LivePost.Checking)
            held.complete(Result.success(live))
            val state = consumeItemsUntilPredicate { it.livePost != SpiralDraftCardState.LivePost.Checking }.last()
            assertThat(state.livePost).isEqualTo(SpiralDraftCardState.LivePost.Updatable)
            assertThat(state.canUpdate).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
        createSpiralDraftPresenter().test {
            val state = consumeItemsUntilPredicate { it.livePost != SpiralDraftCardState.LivePost.Checking }.last()
            assertThat(state.livePost).isEqualTo(SpiralDraftCardState.LivePost.None)
            assertThat(state.canUpdate).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `every kind of failed read says couldn't check, never Send, and Retry reads again`() = runTest {
        listOf(
            SpiralThreadReadException.Unavailable(),
            SpiralThreadReadException.Undecryptable(),
            SpiralThreadReadException.Incomplete(),
            SpiralThreadReadException.TooLong(),
        ).forEach { failure ->
            var reads = 0
            createSpiralDraftPresenter(read = { if (++reads == 1) Result.failure(failure) else Result.success(live) }).test {
                val unchecked = consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.Unchecked }.last()
                assertThat(unchecked.canUpdate).isFalse()
                unchecked.eventSink(SpiralDraftCardEvent.RetryCheck)
                val checked = consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.Updatable }.last()
                assertThat(checked.canUpdate).isTrue()
                assertThat(reads).isEqualTo(2)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `a card whose thread's read was dropped under it reads again`() = runTest {
        var reads = 0
        createSpiralDraftPresenter(
            read = {
                reads++
                Result.success(null)
            },
        ).test {
            consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.None }
            // The thread's screen went and came back within its exit: the read it had is dropped, the card stays
            actions.threadGone(draft.threadRoot)

            consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.Checking }
            consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.None }
            assertThat(reads).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a card still drawn after its screen is gone never reads its left thread again`() = runTest {
        var reads = 0
        val screen = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        createSpiralDraftPresenter(
            read = {
                reads++
                Result.success(null)
            },
        ).test(screen) {
            consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.None }
            // The thread's node is destroyed while its card is still composed (its exit), and the screen says the thread is gone
            screen.givenState(Lifecycle.State.DESTROYED)
            actions.threadGone(draft.threadRoot)
            consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.Checking }
            advanceUntilIdle()
            // Nothing is kept for the left thread: opened again, its first card reads it afresh
            assertThat(reads).isEqualTo(1)
            assertThat(actions.livePosts.value).doesNotContainKey(draft.threadRoot)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `retry keeps couldn't check and its buttons, off, while it reads again`() = runTest {
        val held = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        var reads = 0
        createSpiralDraftPresenter(read = { if (++reads == 1) Result.failure(SpiralThreadReadException.Unavailable()) else held.await() }).test {
            consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.Unchecked }.last().eventSink(SpiralDraftCardEvent.RetryCheck)
            advanceUntilIdle()

            val rechecking = expectMostRecentItem()
            assertThat(rechecking.livePost).isEqualTo(SpiralDraftCardState.LivePost.Unchecked)
            assertThat(rechecking.isRechecking).isTrue()
            held.complete(Result.success(live))
            assertThat(consumeItemsUntilPredicate { it.livePost == SpiralDraftCardState.LivePost.Updatable }.last().isRechecking).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `publish as new from couldn't check publishes a new post`() = runTest {
        val held = CompletableDeferred<SpiralDraftOutcome>()
        createSpiralDraftPresenter(read = { Result.failure(SpiralThreadReadException.Unavailable()) }, outcome = { held.await() }).test {
            val unchecked = consumeItemsUntilPredicate {
                it.livePost == SpiralDraftCardState.LivePost.Unchecked && it.verdict == SpiralDraftCardState.Verdict.Sendable
            }.last()
            unchecked.eventSink(SpiralDraftCardEvent.Send)
            unchecked.eventSink(SpiralDraftCardEvent.PublishAsNew)
            assertThat(consumeItemsUntilPredicate { it.isPublishing }.last().isPublishing).isTrue()
            held.complete(SpiralDraftOutcome.Failed)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(publishes).containsExactly(null to true)
    }

    @Test
    fun `publishing shows while the send runs, not while the resolve sheet asks`() = runTest {
        val held = CompletableDeferred<SpiralDraftOutcome>()
        createSpiralDraftPresenter(outcome = { held.await() }).test {
            val ready = consumeItemsUntilPredicate {
                it.verdict == SpiralDraftCardState.Verdict.Sendable && it.livePost == SpiralDraftCardState.LivePost.None
            }.last()
            ready.eventSink(SpiralDraftCardEvent.Send)
            assertThat(consumeItemsUntilPredicate { it.isPublishing }.last().isPublishing).isTrue()
            val asking = backgroundScope.launch { prompts.ask(SpiralRawSendException.IdentityViolations(listOf(UserId("@bob:server.org"))), aRoomNamingBob()) }
            assertThat(consumeItemsUntilPredicate { !it.isPublishing }.last().isPublishing).isFalse()
            prompts.answer(SpiralRefusalAnswer.TryAgain)
            asking.join()
            assertThat(consumeItemsUntilPredicate { it.isPublishing }.last().isPublishing).isTrue()
            held.complete(SpiralDraftOutcome.Failed)
            assertThat(consumeItemsUntilPredicate { !it.isPublishing }.last().isPublishing).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a draft that can go plays its own code, sent by its agent, and Send stays on whatever the phone plays`() = runTest {
        createSpiralDraftPresenter().test {
            val ready = consumeItemsUntilPredicate {
                it.verdict == SpiralDraftCardState.Verdict.Sendable && it.preview != null && it.livePost == SpiralDraftCardState.LivePost.None
            }.last()
            val preview = ready.preview!!
            assertThat(preview.eventId).isEqualTo(draft.eventId)
            assertThat(preview.senderId).isEqualTo(draft.sender)
            assertThat(preview.runtime).isEqualTo("1")
            assertThat((preview.code as SpiralPostCode.Preview).artifact).isSameInstanceAs(sendable.artifact)
            // Below API 34 the timeline shows the preview's face only: Send doesn't depend on it
            ready.eventSink(SpiralDraftCardEvent.Send)
            assertThat(consumeItemsUntilPredicate { it.isPublishing }.last().isPublishing).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a draft that can't go has no preview, only its face`() = runTest {
        listOf(SpiralDraftVerdict.TooLarge, SpiralDraftVerdict.BadDigest, SpiralDraftVerdict.Failed).forEach { verdict ->
            createSpiralDraftPresenter(verdict = verdict).test {
                val shown = consumeItemsUntilPredicate { it.verdict != SpiralDraftCardState.Verdict.Checking }.last()
                assertThat(shown.preview).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `the preview's people are those of the room the post lands in, the live post's before the publish room`() = runTest {
        createSpiralDraftPresenter(read = { Result.success(null) }).test {
            val landing = (consumeItemsUntilPredicate { it.preview != null }.last().preview!!.code as SpiralPostCode.Preview).landing
            assertThat(landing.roomId().getOrNull()).isEqualTo(RoomId(draft.targetRoomId!!))
            cancelAndIgnoreRemainingEvents()
        }
        val other = RoomId("!other:server.org")
        createSpiralDraftPresenter(read = { Result.success(live.copy(roomId = other.value)) }).test {
            val landing = (consumeItemsUntilPredicate { it.preview != null }.last().preview!!.code as SpiralPostCode.Preview).landing
            assertThat(landing.roomId().getOrNull()).isEqualTo(other)
            cancelAndIgnoreRemainingEvents()
        }
        // A thread that can't be read says nothing of the people, never "nobody"
        createSpiralDraftPresenter(read = { Result.failure(SpiralThreadReadException.Incomplete()) }).test {
            val landing = (consumeItemsUntilPredicate { it.preview != null }.last().preview!!.code as SpiralPostCode.Preview).landing
            assertThat(landing.roomId().isFailure).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun aRoomNamingBob() = FakeBaseRoom(userDisplayNameResult = { Result.success("Bob") })
}
