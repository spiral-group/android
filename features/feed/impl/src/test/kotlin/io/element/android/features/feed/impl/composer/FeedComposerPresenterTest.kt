/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.composer

import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.latest.Settling
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedDraftStore
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.PendingPost
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedFailureCode
import io.element.android.libraries.feed.api.model.FeedDraft
import io.element.android.libraries.feed.api.model.FeedStanding
import io.element.android.libraries.feed.api.rules.FeedRules
import io.element.android.libraries.feed.test.FakeFeedDraftStore
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.FakeFeedStore
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.feed.test.aFeedStanding
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiralrules.feed.FeedTextKind
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class FeedComposerPresenterTest {
    private val drafts = FakeFeedDraftStore()
    private val published = mutableListOf<Pair<String, String>>()
    private val retried = mutableListOf<String>()
    private val store = FakeFeedStore(
        publishResult = { text, key ->
            published += text to key
            FeedResult.Success(aFeedPost())
        },
        // k1 was sent: an edit of its text goes under k2, as the SDK's rules say
        revisePendingPostResult = { key, text -> if (key == "k1" && text == "Too fast, edited") "k2" else key },
        retryPostResult = { key ->
            retried += key
            FeedResult.Success(aFeedPost())
        },
    )
    private var closes = 0

    @Test
    fun `a new post starts blank, and one tap on Post sends it once, with the draft kept until the server has it`() = runTest {
        compose {
            val state = settled()
            assertThat(state.text).isEmpty()
            assertThat(state.canPost).isFalse()
            state.eventSink(FeedComposerEvent.TextChanged("Hello"))
            val typed = settled()
            assertThat(typed.canPost).isTrue()
            assertThat(typed.isClosing).isFalse()
            typed.eventSink(FeedComposerEvent.Post)
            typed.eventSink(FeedComposerEvent.Post)
            val after = settled()
            assertThat(after.canPost).isFalse()
            // The page is going: the keyboard goes with it
            assertThat(after.isClosing).isTrue()
            assertThat(published).hasSize(1)
            assertThat(published.single().first).isEqualTo("Hello")
            assertThat(drafts.draft).isEqualTo(FeedDraft("Hello", published.single().second))
            assertThat(closes).isEqualTo(1)
        }
    }

    @Test
    fun `a draft survives leaving and comes back with its key, so its post is the same one`() = runTest {
        compose {
            val state = settled()
            state.eventSink(FeedComposerEvent.TextChanged("Half a thought"))
            // The page goes before the pause's save: kept at once, on the file thread.
            state.eventSink(FeedComposerEvent.Stopped)
            testScheduler.runCurrent()
            assertThat(drafts.draft?.text).isEqualTo("Half a thought")
            settled()
        }
        val kept = drafts.draft
        assertThat(kept?.text).isEqualTo("Half a thought")
        // A new composer, as after the process died: the same text and key.
        compose {
            val state = settled()
            assertThat(state.text).isEqualTo("Half a thought")
            state.eventSink(FeedComposerEvent.Post)
            settled()
            assertThat(published).containsExactly("Half a thought" to kept!!.idempotencyKey)
        }
    }

    @Test
    fun `the draft is saved a second after typing pauses, and a blank text deletes it`() = runTest {
        compose {
            settled().eventSink(FeedComposerEvent.TextChanged("Hel"))
            testScheduler.advanceTimeBy(500.milliseconds)
            assertThat(drafts.draft).isNull()
            settled()
            assertThat(drafts.draft?.text).isEqualTo("Hel")
            settled().eventSink(FeedComposerEvent.TextChanged("  "))
            settled()
            assertThat(drafts.draft).isNull()
        }
    }

    @Test
    fun `a draft whose post is on its way opens a new post and leaves that draft alone`() = runTest {
        drafts.draft = FeedDraft("Sending now", "k1")
        store.pendingPosts.value = persistentListOf(PendingPost("k1", "Sending now", FeedDelivery.Sending, null))
        compose {
            val state = settled()
            assertThat(state.text).isEmpty()
            state.eventSink(FeedComposerEvent.TextChanged("Another"))
            settled().eventSink(FeedComposerEvent.Post)
            settled()
            assertThat(published.single().second).isNotEqualTo("k1")
        }
    }

    @Test
    fun `a refused post opens to edit, and Post sends it through the store, which keeps its key when unchanged`() = runTest {
        givenRefused()
        compose {
            val state = settled()
            assertThat(state.text).isEqualTo("Too fast")
            state.eventSink(FeedComposerEvent.Post)
            settled()
            assertThat(published).containsExactly("Too fast" to "k1")
            assertThat(retried).isEmpty()
        }
    }

    @Test
    fun `an edited refused post is sent under the key the SDK's rules give it, and its row is never discarded`() = runTest {
        givenRefused()
        compose {
            settled().eventSink(FeedComposerEvent.TextChanged("Too fast, edited"))
            settled().eventSink(FeedComposerEvent.Post)
            settled()
            assertThat(store.calls).contains("revisePendingPost k1 Too fast, edited -> k2")
            assertThat(store.calls).doesNotContain("discardPost k1")
            assertThat(published).containsExactly("Too fast, edited" to "k2")
        }
    }

    @Test
    fun `a kept edit of a refused post goes to its row, so the row's Retry sends what the person sees`() = runTest {
        givenRefused()
        compose {
            settled().eventSink(FeedComposerEvent.TextChanged("Too fast, edited"))
            settled()
            // After the pause: the row takes the text, the draft follows its key
            assertThat(store.calls).contains("revisePendingPost k1 Too fast, edited -> k2")
            assertThat(drafts.draft).isEqualTo(FeedDraft("Too fast, edited", "k2"))
            settled().eventSink(FeedComposerEvent.SaveDraftAndClose)
            settled()
            assertThat(drafts.draft).isEqualTo(FeedDraft("Too fast, edited", "k2"))
            assertThat(published).isEmpty()
        }
    }

    @Test
    fun `text too long to post is kept as typed and the row stays as it was`() = runTest {
        givenRefused()
        compose {
            val tooLong = "x".repeat(FeedTextKind.Post.maximum + 1)
            settled().eventSink(FeedComposerEvent.TextChanged(tooLong))
            settled()
            assertThat(store.calls.filter { it.startsWith("revisePendingPost") }).isEmpty()
            assertThat(drafts.draft).isEqualTo(FeedDraft(tooLong, "k1"))
        }
    }

    @Test
    fun `discarding an edit puts the refused post back with its draft`() = runTest {
        givenRefused()
        compose {
            settled().eventSink(FeedComposerEvent.TextChanged("Too fast, edited"))
            settled().eventSink(FeedComposerEvent.DiscardAndClose)
            settled()
            assertThat(store.calls).contains("restorePendingPost k1 Too fast from k2 -> true")
            assertThat(drafts.draft).isEqualTo(FeedDraft("Too fast", "k1"))
            assertThat(closes).isEqualTo(1)
        }
    }

    @Test
    fun `clearing the text of an edit puts the refused post back too`() = runTest {
        givenRefused()
        compose {
            settled().eventSink(FeedComposerEvent.TextChanged("Too fast, edited"))
            settled().eventSink(FeedComposerEvent.TextChanged(""))
            settled()
            assertThat(store.calls.last()).isEqualTo("restorePendingPost k1 Too fast from k2 -> true")
            assertThat(drafts.draft).isEqualTo(FeedDraft("Too fast", "k1"))
        }
    }

    @Test
    fun `the row's Retry while the composer is open moves the composer's text to a fresh key`() = runTest {
        givenRefused()
        compose {
            settled()
            // Retry on Latest: the row is on its way under its key
            store.pendingPosts.value = persistentListOf(PendingPost("k1", "Too fast", FeedDelivery.Sending, null))
            settled().eventSink(FeedComposerEvent.TextChanged("Too fast, edited"))
            settled()
            // While it is on its way, its key and its draft are the post's: left alone
            assertThat(drafts.draft).isEqualTo(FeedDraft("Too fast", "k1"))
            settled().eventSink(FeedComposerEvent.SaveDraftAndClose)
            settled()
            val kept = drafts.draft!!
            assertThat(kept.text).isEqualTo("Too fast, edited")
            assertThat(kept.idempotencyKey).isNotEqualTo("k1")
            assertThat(store.calls.filter { it.startsWith("revisePendingPost k1") }).isEmpty()
        }
    }

    private fun givenRefused() {
        drafts.draft = FeedDraft("Too fast", "k1")
        store.pendingPosts.value = persistentListOf(
            PendingPost("k1", "Too fast", FeedDelivery.Failed(FeedFailureCode("rate_limited")), FeedError.RateLimited(null))
        )
    }

    @Test
    fun `rules not accepted show the sheet first, and agreeing sends`() = runTest {
        val accepted = mutableListOf<String>()
        val service = FakeFeedService(
            standingResult = { FeedResult.Success(aFeedStanding(rulesAccepted = false)) },
            acceptRulesResult = {
                accepted += it
                FeedResult.Success(aFeedStanding(rulesAccepted = true))
            },
        )
        compose(service) {
            settled().eventSink(FeedComposerEvent.TextChanged("Hello"))
            settled().eventSink(FeedComposerEvent.Post)
            val sheet = settled()
            assertThat(sheet.rules).isNotNull()
            assertThat(published).isEmpty()
            sheet.eventSink(FeedComposerEvent.AgreeToRules)
            val after = settled()
            assertThat(after.rules).isNull()
            assertThat(accepted).containsExactly(FeedRules.VERSION)
            assertThat(published).hasSize(1)
        }
    }

    // «Not now» (and a swipe) closes the sheet, sends nothing and keeps the text; while the agreement is on its way it does nothing
    @Test
    fun `declining the rules closes the sheet and keeps the text, but not while the agreement is on its way`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedStanding>>()
        val accepted = mutableListOf<String>()
        val service = FakeFeedService(
            standingResult = { FeedResult.Success(aFeedStanding(rulesAccepted = false)) },
            acceptRulesResult = {
                accepted += it
                answer.await()
            },
        )
        compose(service) {
            settled().eventSink(FeedComposerEvent.TextChanged("Hello"))
            settled().eventSink(FeedComposerEvent.Post)
            settled().eventSink(FeedComposerEvent.DeclineRules)
            val declined = settled()
            assertThat(declined.rules).isNull()
            assertThat(declined.text).isEqualTo("Hello")
            assertThat(accepted).isEmpty()
            assertThat(published).isEmpty()
            declined.eventSink(FeedComposerEvent.Post)
            settled().eventSink(FeedComposerEvent.AgreeToRules)
            val accepting = settled()
            assertThat(accepting.rules?.isAccepting).isTrue()
            accepting.eventSink(FeedComposerEvent.DeclineRules)
            assertThat(settled().rules?.isAccepting).isTrue()
            answer.complete(FeedResult.Success(aFeedStanding(rulesAccepted = true)))
            assertThat(settled().rules).isNull()
            assertThat(published).hasSize(1)
        }
    }

    @Test
    fun `a failed agreement stays on the sheet and sends nothing, newer rules ask for an update`() = runTest {
        var answer: FeedResult<FeedStanding> = FeedResult.Failure(FeedError.Transport)
        val service = FakeFeedService(
            standingResult = { FeedResult.Success(aFeedStanding(rulesAccepted = false)) },
            acceptRulesResult = { answer },
        )
        compose(service) {
            settled().eventSink(FeedComposerEvent.TextChanged("Hello"))
            settled().eventSink(FeedComposerEvent.Post)
            settled().eventSink(FeedComposerEvent.AgreeToRules)
            val failed = settled()
            assertThat(failed.rules?.hasFailed).isTrue()
            assertThat(published).isEmpty()
            answer = FeedResult.Failure(FeedError.RulesNotAccepted("2099-01-01"))
            failed.eventSink(FeedComposerEvent.AgreeToRules)
            val update = settled()
            assertThat(update.rules).isNull()
            assertThat(update.dialog).isEqualTo(FeedComposerDialog.UpdateRequired)
            assertThat(published).isEmpty()
        }
    }

    // The server names the oldest rules it takes, 2026-10-27, while this app shows newer ones: one who agreed then isn't asked again,
    // one who didn't is asked and agrees to this app's
    @Test
    fun `the server's older oldest rules ask nobody again who agreed, and the others agree to this app's`() = runTest {
        for (isAccepted in listOf(true, false)) {
            val accepted = mutableListOf<String>()
            val service = FakeFeedService(
                standingResult = { FeedResult.Success(aFeedStanding(rulesAccepted = isAccepted || accepted.isNotEmpty(), rulesVersion = "2026-10-27")) },
                acceptRulesResult = {
                    accepted += it
                    FeedResult.Success(aFeedStanding(rulesAccepted = true, rulesVersion = "2026-10-27"))
                },
            )
            compose(service) {
                settled().eventSink(FeedComposerEvent.TextChanged("Hello"))
                settled().eventSink(FeedComposerEvent.Post)
                val after = settled()
                if (isAccepted) {
                    assertThat(after.rules).isNull()
                    assertThat(after.dialog).isNull()
                    assertThat(published).hasSize(1)
                } else {
                    assertThat(after.rules).isNotNull()
                    after.eventSink(FeedComposerEvent.AgreeToRules)
                    settled()
                    assertThat(accepted).containsExactly(FeedRules.VERSION)
                    assertThat(published).hasSize(1)
                }
            }
            published.clear()
        }
    }

    // A server from before this app's rules refuses them and names its own, older ones, or none: an update wouldn't help
    @Test
    fun `an agreement refused without newer rules says posting is paused, and the text stays`() = runTest {
        listOf("2026-10-27", null).forEach { serverVersion ->
            val service = FakeFeedService(
                standingResult = { FeedResult.Success(aFeedStanding(rulesAccepted = false)) },
                acceptRulesResult = { FeedResult.Failure(FeedError.RulesNotAccepted(serverVersion)) },
            )
            compose(service) {
                settled().eventSink(FeedComposerEvent.TextChanged("Hello"))
                settled().eventSink(FeedComposerEvent.Post)
                settled().eventSink(FeedComposerEvent.AgreeToRules)
                val paused = settled()
                assertThat(paused.rules).isNull()
                assertThat(paused.dialog).isEqualTo(FeedComposerDialog.RulesPaused)
                assertThat(paused.text).isEqualTo("Hello")
                assertThat(published).isEmpty()
            }
        }
    }

    @Test
    fun `back with text asks, saving keeps the draft, discarding deletes it`() = runTest {
        compose {
            settled().eventSink(FeedComposerEvent.TextChanged("Maybe"))
            settled().eventSink(FeedComposerEvent.Cancel)
            val asking = settled()
            assertThat(asking.dialog).isEqualTo(FeedComposerDialog.ConfirmCancel)
            assertThat(asking.isClosing).isFalse()
            asking.eventSink(FeedComposerEvent.SaveDraftAndClose)
            assertThat(settled().isClosing).isTrue()
            assertThat(drafts.draft?.text).isEqualTo("Maybe")
            assertThat(closes).isEqualTo(1)
        }
        compose {
            settled().eventSink(FeedComposerEvent.Cancel)
            settled().eventSink(FeedComposerEvent.DiscardAndClose)
            settled()
            assertThat(drafts.draft).isNull()
            assertThat(published).isEmpty()
        }
    }

    @Test
    fun `the draft is read off the main thread, and Post waits for it`() = runTest {
        drafts.draft = FeedDraft("Kept", "k1")
        val counting = CountingDraftStore(drafts)
        compose(drafts = counting) {
            val first = consumeFirst()
            // Nothing read while composing: the read runs on the file thread
            assertThat(counting.reads).isEqualTo(0)
            assertThat(first.isLoading).isTrue()
            assertThat(first.canPost).isFalse()
            first.eventSink(FeedComposerEvent.Post)
            val loaded = settled()
            assertThat(counting.reads).isEqualTo(1)
            assertThat(loaded.text).isEqualTo("Kept")
            assertThat(loaded.canPost).isTrue()
            assertThat(published).isEmpty()
        }
    }

    @Test
    fun `the draft is written off the main thread`() = runTest {
        val counting = CountingDraftStore(drafts)
        compose(drafts = counting) {
            val state = settled()
            state.eventSink(FeedComposerEvent.TextChanged("Later"))
            state.eventSink(FeedComposerEvent.Stopped)
            assertThat(counting.writes).isEqualTo(0)
            settled()
            assertThat(counting.writes).isAtLeast(1)
            assertThat(drafts.draft?.text).isEqualTo("Later")
        }
    }

    @Test
    fun `a post refused for the rules asks for them before it is sent again, whatever the standing says`() = runTest {
        val accepted = mutableListOf<String>()
        val refused = PendingPost("k1", "Hello", FeedDelivery.Failed(FeedFailureCode("rules")), FeedError.RulesNotAccepted(FeedRules.VERSION))
        drafts.draft = FeedDraft("Hello", "k1")
        store.pendingPosts.value = persistentListOf(refused)
        val service = FakeFeedService(
            // The standing says they are accepted: the server's answer to the post is what counts
            standingResult = { FeedResult.Success(aFeedStanding(rulesAccepted = true)) },
            acceptRulesResult = {
                accepted += it
                FeedResult.Success(aFeedStanding(rulesAccepted = true))
            },
        )
        compose(service) {
            settled().eventSink(FeedComposerEvent.Post)
            val sheet = settled()
            assertThat(sheet.rules).isNotNull()
            assertThat(published).isEmpty()
            sheet.eventSink(FeedComposerEvent.AgreeToRules)
            settled()
            assertThat(accepted).containsExactly(FeedRules.VERSION)
            assertThat(published).containsExactly("Hello" to "k1")
        }
    }

    private suspend fun TestScope.compose(
        service: FeedService = FakeFeedService(standingResult = { FeedResult.Success(aFeedStanding()) }),
        drafts: FeedDraftStore = this@FeedComposerPresenterTest.drafts,
        block: suspend Settling<FeedComposerState>.() -> Unit,
    ) {
        val sender = FeedPostSender(store, drafts, backgroundScope, testCoroutineDispatchers(), SnackbarDispatcher(), FakeHomeRoutes(), FeedOnScreen())
        FeedComposerPresenter(
            onClose = { closes++ },
            store = store,
            service = service,
            sender = sender,
            matrixClient = FakeMatrixClient(),
        ).test { Settling(this, this@compose).block() }
    }
}

/** Counts what reaches the file. */
private class CountingDraftStore(private val delegate: FeedDraftStore) : FeedDraftStore by delegate {
    var reads = 0
    var writes = 0

    override fun read(): FeedDraft? = delegate.read().also { reads++ }

    override fun write(draft: FeedDraft) {
        writes++
        delegate.write(draft)
    }
}
