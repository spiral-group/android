/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.features.spiralpost.api.SpiralDraftOutcome
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralUpdateRefusal
import io.element.android.features.spiralpost.impl.start.DefaultSpiralOpenedThreads
import io.element.android.features.spiralpost.test.FakeSpiralDraftPublishing
import io.element.android.features.spiralpost.test.FakeSpiralDraftVerdicts
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.features.spiralpost.test.aSpiralDraft
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.api.spiral.posts.SpiralThreadReadException
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftCode
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralDraftActionsTest {
    private val group = RoomId("!group:server.org")
    private val draft = aSpiralDraft()
    private val sendable = SpiralDraftVerdict.Sendable(
        SpiralPackedPost(byteArrayOf(1), SpiralPostContent(
            body = "Poll",
            title = "Poll",
            appId = "gen-1",
            runtime = "1",
            aspect = "1:1",
            stateChannel = "matrix",
            sha256 = "aa",
        )),
        SpiralAppArtifact("aa", aSpiralAppManifest(), byteArrayOf(1), isCompiled = false),
    )
    private val openedThreads = DefaultSpiralOpenedThreads()
    private val snackbar = SnackbarDispatcher()
    private val publishes = mutableListOf<Pair<SpiralPublishDestination, Boolean>>()
    private val live = SpiralLivePostMarker(group.value, "\$live", "Group")

    // Each read of a thread's live post, by the draft it was read for; answered in turn unless a test holds it
    private val reads = mutableListOf<EventId>()

    // The publish room each destination was asked with
    private val publishRoomIds = mutableListOf<String?>()

    private fun TestScope.actions(
        verdict: SpiralDraftVerdict = sendable,
        read: suspend (Int) -> Result<SpiralLivePostMarker?> = { Result.success(null) },
        outcome: suspend (SpiralPublishDestination) -> SpiralDraftOutcome = { SpiralDraftOutcome.Published(group, "Group", EventId("\$post"), postMarker) },
        postRules: FakeSpiralPostArtifacts = this@SpiralDraftActionsTest.postRules,
        code: suspend (SpiralDraft) -> String? = { (it.code as? InteractiveDraftCode.Inline)?.source },
    ) = SpiralDraftActions(
        room = FakeBaseRoom(roomCoroutineScope = backgroundScope),
        verdicts = FakeSpiralDraftVerdicts(verdictResult = { verdict }, codeResult = code),
        publishing = FakeSpiralDraftPublishing(
            livePostResult = { draft ->
                reads += draft.eventId
                read(reads.size)
            },
            destinationResult = { asked, livePost, publishRoomId ->
                // The catalogue's room for a thread opened from it, none otherwise (I7 § 6)
                assertThat(publishRoomId).isEqualTo(openedThreads.publishRoom(asked.threadRoot)?.value)
                publishRoomIds += publishRoomId
                Result.success(SpiralPublishDestination(livePost, publishRoomId ?: group.value))
            },
            publishResult = { _, to, asNew, sheet ->
                assertThat(sheet).isNotNull()
                publishes += to to asNew
                outcome(to)
            },
        ),
        openedThreads = openedThreads,
        prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock()),
        snackbarDispatcher = snackbar,
        postRules = postRules,
    )

    private val postMarker = SpiralLivePostMarker(group.value, "\$post", "Group")

    // Rust's answer for a draft with the room's encryption, as a test sets it (rings-and-clear-posts-1.0.5 § B2)
    private var opening = SpiralPostOpening.Opens
    private val postRules = FakeSpiralPostArtifacts(openingResult = { _, _ -> opening })

    /** The first card of [draft]'s thread looked, and its read answered. */
    private fun TestScope.looked(actions: SpiralDraftActions, draft: SpiralDraft = this@SpiralDraftActionsTest.draft) {
        actions.look(draft)
        runCurrent()
    }

    private suspend fun toast() = snackbar.snackbarMessage.first()?.spiralText

    @Test
    fun `send reads the thread's live post at the tap, then publishes a new post where the crate says and says so`() = runTest {
        val actions = actions()
        looked(actions)

        actions.send(draft, asNew = false)
        runCurrent()

        // Once when the card looked, once at the tap: the server is asked again before a new post goes
        assertThat(reads).containsExactly(draft.eventId, draft.eventId)
        assertThat(publishes).containsExactly(SpiralPublishDestination(null, group.value) to false)
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_published))
        assertThat(actions.sending.value).isEmpty()
    }

    @Test
    fun `a draft that came in the clear, in an encrypted room, publishes nothing, as new neither, and says nothing more than its card`() =
        runTest {
            opening = SpiralPostOpening.SentInClear
            val actions = actions()
            looked(actions)

            actions.send(draft, asNew = false)
            actions.send(draft, asNew = true)
            runCurrent()

            assertThat(publishes).isEmpty()
            assertThat(reads).containsExactly(draft.eventId)
            assertThat(snackbar.snackbarMessage.first()).isNull()
        }

    @Test
    fun `a failure of the SDK's answer publishes nothing`() = runTest {
        val actions = actions(postRules = FakeSpiralPostArtifacts(openingResult = { _, _ -> error("panicked") }))
        looked(actions)

        actions.send(draft, asNew = false)
        actions.send(draft, asNew = true)
        runCurrent()

        assertThat(publishes).isEmpty()
    }

    @Test
    fun `a draft in a room whose encryption isn't known yet publishes nothing and says nothing`() = runTest {
        opening = SpiralPostOpening.RoomNotKnown
        val actions = actions()
        looked(actions)

        actions.send(draft, asNew = false)
        actions.send(draft, asNew = true)
        runCurrent()

        assertThat(publishes).isEmpty()
        assertThat(snackbar.snackbarMessage.first()).isNull()
    }

    @Test
    fun `a thread opened from the catalogue publishes into the catalogue's room, whatever room the draft names`() = runTest {
        val catalogueRoom = RoomId("!friends:server.org")
        openedThreads.opened(draft.threadRoot, overRoomId = catalogueRoom, publishRoomId = catalogueRoom)
        val actions = actions()
        looked(actions)
        // The draft's preview plays among the people of the room it will go to
        assertThat(actions.landing(draft).getOrNull()).isEqualTo(catalogueRoom)

        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(publishRoomIds.toSet()).containsExactly(catalogueRoom.value)
        assertThat(publishes).containsExactly(SpiralPublishDestination(null, catalogueRoom.value) to false)
    }

    @Test
    fun `the thread's live post is read once when its first card looks, whatever the cards`() = runTest {
        val actions = actions()
        val v3 = aSpiralDraft(eventId = EventId("\$v3"))

        actions.look(draft)
        actions.look(v3)
        actions.look(draft)
        runCurrent()
        actions.look(v3)
        runCurrent()

        assertThat(reads).containsExactly(draft.eventId)
        assertThat(actions.livePosts.value).containsExactly(draft.threadRoot, SpiralLivePostRead.None)
    }

    @Test
    fun `the thread says it checks while the read runs, and what the read answered after`() = runTest {
        val held = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        val actions = actions(read = { held.await() })

        actions.look(draft)
        runCurrent()
        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Checking(previous = null))
        held.complete(Result.success(live))
        runCurrent()

        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Live(live))
    }

    @Test
    fun `every kind of failed read is couldn't check, never no live post`() = runTest {
        val kinds = listOf(
            SpiralThreadReadException.Unavailable(),
            SpiralThreadReadException.Undecryptable(),
            SpiralThreadReadException.Incomplete(),
            SpiralThreadReadException.TooLong(),
            IllegalStateException("the SDK failed otherwise"),
        )
        kinds.forEach { failure ->
            val actions = actions(read = { Result.failure(failure) })
            looked(actions)
            assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.CouldNotCheck)
        }
    }

    @Test
    fun `update edits the live post the thread read, without reading again`() = runTest {
        val actions = actions(read = { Result.success(live) }, outcome = { SpiralDraftOutcome.Updated(group, "Group", live) })
        looked(actions)

        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(reads).hasSize(1)
        assertThat(publishes).containsExactly(SpiralPublishDestination(live, group.value) to false)
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_updated))
    }

    @Test
    fun `a live post found at send's tap is offered for update, and no second post goes`() = runTest {
        val actions = actions(read = { if (it == 1) Result.success(null) else Result.success(live) })
        looked(actions)

        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(publishes).isEmpty()
        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Live(live))
    }

    @Test
    fun `a read that fails at send's tap sends nothing and says it couldn't check`() = runTest {
        val actions = actions(read = { if (it == 1) Result.success(null) else Result.failure(SpiralThreadReadException.Unavailable()) })
        looked(actions)

        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(publishes).isEmpty()
        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.CouldNotCheck)
    }

    @Test
    fun `when the thread couldn't be checked, publish as new publishes a new post, and send does nothing`() = runTest {
        val actions = actions(read = { Result.failure(SpiralThreadReadException.Unavailable()) })
        looked(actions)

        assertThat(actions.send(draft, asNew = false)).isNull()
        actions.send(draft, asNew = true)
        runCurrent()

        assertThat(publishes).containsExactly(SpiralPublishDestination(null, group.value) to true)
        assertThat(reads).hasSize(1)
    }

    @Test
    fun `publish as new and send are refused while a check runs`() = runTest {
        val held = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        val actions = actions(read = { if (it == 1) Result.failure(SpiralThreadReadException.Unavailable()) else held.await() })
        looked(actions)
        actions.check(draft)
        runCurrent()

        assertThat(actions.send(draft, asNew = true)).isNull()
        assertThat(actions.send(draft, asNew = false)).isNull()
        held.complete(Result.success(live))
        runCurrent()

        assertThat(publishes).isEmpty()
    }

    @Test
    fun `nothing is published before the thread was ever read`() = runTest {
        val actions = actions()

        assertThat(actions.send(draft, asNew = true)).isNull()
        assertThat(actions.send(draft, asNew = false)).isNull()
        runCurrent()

        assertThat(publishes).isEmpty()
    }

    @Test
    fun `a read that comes back after the thread's screen was left and opened again sends nothing, and the new screen's send is the one`() = runTest {
        val first = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        val actions = actions(read = { if (it == 2) first.await() else Result.success(null) })
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()
        // Left while it checks, opened again: a new card, nothing read for it yet
        actions.threadGone(draft.threadRoot)
        looked(actions)
        // The first tap's send still runs: another tap does nothing until it ends
        assertThat(actions.send(draft, asNew = false)).isNull()
        first.complete(Result.success(null))
        runCurrent()
        assertThat(publishes).isEmpty()

        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(publishes).hasSize(1)
    }

    @Test
    fun `two drafts of one thread tapped at once publish one post`() = runTest {
        val held = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        val actions = actions(read = { if (it == 1) Result.success(null) else held.await() })
        val v3 = aSpiralDraft(eventId = EventId("\$v3"))
        looked(actions)

        actions.send(draft, asNew = false)
        runCurrent()
        assertThat(actions.send(v3, asNew = false)).isNull()
        held.complete(Result.success(null))
        runCurrent()

        assertThat(publishes).hasSize(1)
    }

    @Test
    fun `two drafts of one thread updating its live post at once update it once`() = runTest {
        val publish = CompletableDeferred<SpiralDraftOutcome>()
        val actions = actions(read = { Result.success(live) }, outcome = { publish.await() })
        val v3 = aSpiralDraft(eventId = EventId("\$v3"))
        looked(actions)

        // Known live post: «Update» reads nothing at the tap, so only the thread's running attempt holds the second back
        actions.send(draft, asNew = false)
        runCurrent()
        assertThat(actions.send(v3, asNew = false)).isNull()
        assertThat(actions.send(v3, asNew = true)).isNull()
        publish.complete(SpiralDraftOutcome.Updated(group, "Group", live))
        runCurrent()

        assertThat(publishes).hasSize(1)
    }

    @Test
    fun `an older read that answers after a newer one never replaces its answer`() = runTest {
        val older = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        val actions = actions(read = { if (it == 1) older.await() else Result.success(live) })

        actions.look(draft)
        runCurrent()
        // Left and opened again within the first read: the new card's read answers first
        actions.threadGone(draft.threadRoot)
        actions.look(draft)
        runCurrent()
        older.complete(Result.success(null))
        runCurrent()

        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Live(live))
    }

    @Test
    fun `a thread left while it checks, and not opened again, keeps nothing of the read that answers after`() = runTest {
        val held = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        val actions = actions(read = { held.await() })
        actions.look(draft)
        runCurrent()

        actions.threadGone(draft.threadRoot)
        held.complete(Result.success(live))
        runCurrent()

        assertThat(actions.livePosts.value).doesNotContainKey(draft.threadRoot)
    }

    @Test
    fun `a read cut short is never couldn't check, and the thread is read again by the next card that looks`() = runTest {
        val actions = actions(read = { if (it == 1) Result.failure(CancellationException("left")) else Result.success(live) })

        actions.look(draft)
        runCurrent()
        assertThat(actions.livePosts.value).doesNotContainKey(draft.threadRoot)
        actions.look(draft)
        runCurrent()

        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Live(live))
    }

    @Test
    fun `a publish that ends after its thread was left keeps nothing for it`() = runTest {
        val publish = CompletableDeferred<SpiralDraftOutcome>()
        val actions = actions(outcome = { publish.await() })
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()

        actions.threadGone(draft.threadRoot)
        publish.complete(SpiralDraftOutcome.Published(group, "Group", EventId("\$post"), postMarker))
        runCurrent()

        assertThat(publishes).hasSize(1)
        assertThat(actions.livePosts.value).doesNotContainKey(draft.threadRoot)
    }

    @Test
    fun `a known answer is never read over - retry reads only a thread that couldn't be checked`() = runTest {
        // The first card's read and Send's own at the tap find nothing; any read after the publish would fail
        val actions = actions(read = { if (it <= 2) Result.success(null) else Result.failure(SpiralThreadReadException.Unavailable()) })
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()

        actions.check(draft)
        runCurrent()

        assertThat(reads).hasSize(2)
        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Live(postMarker))
    }

    @Test
    fun `a retry keeps what the thread had while it reads again`() = runTest {
        val held = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        val actions = actions(read = { if (it == 1) Result.failure(SpiralThreadReadException.TooLong()) else held.await() })
        looked(actions)

        actions.check(draft)
        runCurrent()

        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Checking(SpiralLivePostRead.CouldNotCheck))
        held.complete(Result.success(null))
        runCurrent()
        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.None)
    }

    @Test
    fun `retry reads again, and a retry while one checks does nothing`() = runTest {
        val held = CompletableDeferred<Result<SpiralLivePostMarker?>>()
        val actions = actions(read = { if (it == 1) Result.failure(SpiralThreadReadException.TooLong()) else held.await() })
        looked(actions)

        actions.check(draft)
        actions.check(draft)
        runCurrent()
        held.complete(Result.success(live))
        runCurrent()

        assertThat(reads).hasSize(2)
        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Live(live))
    }

    @Test
    fun `after a publish the thread's drafts update that post at once, as the publish said`() = runTest {
        val actions = actions()
        looked(actions)

        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(actions.livePosts.value[draft.threadRoot]).isEqualTo(SpiralLivePostRead.Live(postMarker))
        assertThat(reads).hasSize(2)
    }

    @Test
    fun `the preview lands where the read says - the live post's room, the publish room, or nowhere it can't say`() = runTest {
        assertThat(actions(read = { Result.success(live) }).landing(draft)).isEqualTo(Result.success(group))
        val other = RoomId("!other:server.org")
        assertThat(actions(read = { Result.success(live.copy(roomId = other.value)) }).landing(draft)).isEqualTo(Result.success(other))
        assertThat(actions(read = { Result.success(null) }).landing(draft)).isEqualTo(Result.success(group))
        assertThat(actions(read = { Result.failure(SpiralThreadReadException.Undecryptable()) }).landing(draft).isFailure).isTrue()
    }

    @Test
    fun `from a thread opened over a room, a send closes it and names the room`() = runTest {
        openedThreads.opened(draft.threadRoot, group)
        val closes = mutableListOf<EventId>()
        backgroundScope.launch { openedThreads.closeRequests.collect { closes += it } }

        val actions = actions()
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(closes).containsExactly(draft.threadRoot)
        // Said by the room once the thread's screen is gone, not by the closing thread
        assertThat(toast()).isNull()
        actions.threadGone(draft.threadRoot)
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_published_into, listOf("Group")))
    }

    @Test
    fun `from a thread opened over a room, an update says the post was updated there, not published`() = runTest {
        openedThreads.opened(draft.threadRoot, group)
        val actions = actions(read = { Result.success(live) }, outcome = { SpiralDraftOutcome.Updated(group, "Group", live) })
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()

        actions.threadGone(draft.threadRoot)
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_updated_into, listOf("Group")))
    }

    @Test
    fun `from a thread opened over a room, publish as new over a live post says it was published there`() = runTest {
        openedThreads.opened(draft.threadRoot, group)
        val actions = actions(read = { Result.success(live) })
        looked(actions)
        actions.send(draft, asNew = true)
        runCurrent()

        actions.threadGone(draft.threadRoot)
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_published_into, listOf("Group")))
    }

    @Test
    fun `a first publish the SDK built no content for says it is too large to publish`() = runTest {
        val actions = actions(outcome = { SpiralDraftOutcome.PublishTooLarge })
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_publish_too_large))
    }

    @Test
    fun `too large says the post is over the limit`() = runTest {
        val actions = actions(outcome = { SpiralDraftOutcome.TooLarge })
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_too_large))
    }

    @Test
    fun `an update the SDK refused says why, a failed read only to try again`() = runTest {
        val said = mapOf(
            SpiralUpdateRefusal.TooLarge to SpiralStrings.screen_room_interactive_post_update_too_large,
            SpiralUpdateRefusal.Gone to SpiralStrings.screen_room_interactive_post_update_deleted,
            SpiralUpdateRefusal.NotUpdatable to SpiralStrings.screen_room_interactive_post_update_not_possible,
            SpiralUpdateRefusal.TryAgain to CommonStrings.common_something_went_wrong_message,
        )
        assertThat(said.keys).containsExactlyElementsIn(SpiralUpdateRefusal.entries)
        said.forEach { (reason, line) ->
            val actions = actions(outcome = { SpiralDraftOutcome.NotUpdated(reason) })
            looked(actions)
            actions.send(draft, asNew = false)
            runCurrent()
            assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(line))
            snackbar.clear()
        }
    }

    @Test
    fun `an update refused for the post's sake reads the thread again, so its cards stop offering it, and any other doesn't`() = runTest {
        for (reason in SpiralUpdateRefusal.entries) {
            reads.clear()
            // Read when the card looked; since then its post was deleted, or its room turned encrypted: the read after says so
            val actions = actions(
                read = { if (it == 1) Result.success(live) else Result.success(null) },
                outcome = { SpiralDraftOutcome.NotUpdated(reason) },
            )
            looked(actions)
            assertThat(actions.updates(draft, actions.livePosts.value[draft.threadRoot])).isTrue()

            actions.send(draft, asNew = false)
            runCurrent()

            val isReadAgain = reason == SpiralUpdateRefusal.Gone || reason == SpiralUpdateRefusal.NotUpdatable
            assertWithMessage("$reason").that(reads).hasSize(if (isReadAgain) 2 else 1)
            assertWithMessage("$reason").that(actions.updates(draft, actions.livePosts.value[draft.threadRoot])).isEqualTo(!isReadAgain)
            snackbar.clear()
        }
    }

    @Test
    fun `an update refused as not possible after its thread was left reads nothing more`() = runTest {
        val refused = CompletableDeferred<Unit>()
        val actions = actions(
            read = { Result.success(live) },
            outcome = {
                refused.await()
                SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.NotUpdatable)
            },
        )
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()
        actions.threadGone(draft.threadRoot)
        refused.complete(Unit)
        runCurrent()

        assertThat(reads).hasSize(1)
        assertThat(actions.livePosts.value).doesNotContainKey(draft.threadRoot)
    }

    @Test
    fun `not now says nothing`() = runTest {
        val actions = actions(outcome = { SpiralDraftOutcome.NotNow })
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()
        assertThat(toast()).isNull()
    }

    @Test
    fun `a failed publish says it failed`() = runTest {
        val actions = actions(outcome = { SpiralDraftOutcome.Failed })
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
    }

    @Test
    fun `a draft that can't go sends nothing and says why`() = runTest {
        val actions = actions(verdict = SpiralDraftVerdict.BadDigest)
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(publishes).isEmpty()
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_bad_digest))
    }

    @Test
    fun `a second tap while a send runs does nothing`() = runTest {
        val held = CompletableDeferred<SpiralDraftOutcome>()
        val actions = actions(outcome = { held.await() })
        looked(actions)

        actions.send(draft, asNew = false)
        runCurrent()
        assertThat(actions.sending.value).containsExactly(draft.eventId)
        assertThat(actions.send(draft, asNew = false)).isNull()
        held.complete(SpiralDraftOutcome.Failed)
        runCurrent()

        assertThat(publishes).hasSize(1)
        assertThat(actions.sending.value).isEmpty()
    }

    @Test
    fun `a post published from a thread opened over its room is the one that room goes to, before the thread closes`() = runTest {
        openedThreads.opened(draft.threadRoot, group)
        val atClose = mutableListOf<Map<RoomId, EventId>>()
        backgroundScope.launch { openedThreads.closeRequests.collect { atClose += openedThreads.publishedPosts.value } }

        val actions = actions()
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(atClose).containsExactly(mapOf(group to EventId("\$post")))
    }

    @Test
    fun `a post published from a thread opened by hand, or into another room, isn't gone to`() = runTest {
        val first = actions()
        looked(first)
        first.send(draft, asNew = false)
        runCurrent()
        openedThreads.opened(draft.threadRoot, RoomId("!elsewhere:server.org"))
        val second = actions()
        looked(second)
        second.send(draft, asNew = false)
        runCurrent()

        assertThat(openedThreads.publishedPosts.value).isEmpty()
    }

    @Test
    fun `the code shown is the verdict holder's`() = runTest {
        val actions = actions(code = { "the file's code" })

        actions.showCode(draft)
        runCurrent()
        assertThat(actions.code.value?.title).isEqualTo(draft.title)
        assertThat(actions.code.value?.code).isEqualTo("the file's code")
        actions.hideCode()
        assertThat(actions.code.value).isNull()
    }

    @Test
    fun `code that can't be read shows nothing and says so`() = runTest {
        val actions = actions(code = { null })

        actions.showCode(draft)
        runCurrent()

        assertThat(actions.code.value).isNull()
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
    }

    @Test
    fun `a draft whose file is gone sends nothing and says it can't be opened`() = runTest {
        val actions = actions(verdict = SpiralDraftVerdict.FileGone)
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(publishes).isEmpty()
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_file_gone))
    }

    @Test
    fun `a draft whose file couldn't be read now sends nothing and says so`() = runTest {
        val actions = actions(verdict = SpiralDraftVerdict.Unavailable)
        looked(actions)
        actions.send(draft, asNew = false)
        runCurrent()

        assertThat(publishes).isEmpty()
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
    }
}
