/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.aRealFeedEngagement
import io.element.android.features.feed.impl.aRealFeedStore
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.FeedPostRefusal
import io.element.android.features.feed.impl.components.FeedWords
import io.element.android.features.feed.impl.components.feedCommentRefusal
import io.element.android.features.feed.impl.latest.Settling
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentPage
import io.element.android.libraries.feed.api.model.FeedCommentReply
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticePage
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.model.FeedStanding
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.api.rules.FeedNoticeContent
import io.element.android.libraries.feed.api.rules.FeedRules
import io.element.android.libraries.feed.impl.store.DefaultFeedStore
import io.element.android.libraries.feed.test.A_POST_ID
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.aFeedComment
import io.element.android.libraries.feed.test.aFeedNotice
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.feed.test.aFeedStanding
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class FeedPostPagePresenterTest {
    private val snackbars = SnackbarDispatcher()
    private var closed = 0

    // The post

    @Test
    fun `from a list the post shows at once and is read again`() = runTest {
        val service = aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(likes = 5)) })
        val store = aRealFeedStore(backgroundScope, service)
        store.upsertPosts(listOf(aFeedPost(likes = 1)))
        test(service, store) {
            val first = consumeFirst()
            assertThat((first.content as FeedPostContent.Shown).post.counts.likes).isEqualTo(1)
            assertThat((settled().content as FeedPostContent.Shown).post.counts.likes).isEqualTo(5)
        }
    }

    @Test
    fun `from a link it reads first, the placeholder meanwhile`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedPost>>()
        val service = aService(postResult = { _, _ -> answer.await() })
        test(service) {
            assertThat(settled().content).isEqualTo(FeedPostContent.Loading)
            answer.complete(FeedResult.Success(aFeedPost()))
            assertThat(settled().content).isInstanceOf(FeedPostContent.Shown::class.java)
        }
    }

    @Test
    fun `a failed read is its error with Retry, never not available, and Retry is a read the person asked for`() = runTest {
        val asked = mutableListOf<Boolean>()
        var result: FeedResult<FeedPost> = FeedResult.Failure(FeedError.Transport)
        val service = aService(postResult = { _, isAsked ->
            asked += isAsked
            result
        })
        test(service) {
            val failed = settled()
            assertThat(failed.content).isEqualTo(FeedPostContent.Failed)
            result = FeedResult.Success(aFeedPost())
            failed.eventSink(FeedPostEvent.Retry)
            assertThat(settled().content).isInstanceOf(FeedPostContent.Shown::class.java)
            assertThat(asked).containsExactly(false, true).inOrder()
        }
    }

    @Test
    fun `the feed's 404 is not available, also over a post that showed`() = runTest {
        val service = aService(postResult = { _, _ -> FeedResult.Failure(FeedError.NotFound) })
        val store = aRealFeedStore(backgroundScope, service)
        store.upsertPosts(listOf(aFeedPost()))
        test(service, store) {
            assertThat(settled().content).isEqualTo(FeedPostContent.NotAvailable)
        }
    }

    @Test
    fun `a failed re-read over a shown post keeps it and says so`() = runTest {
        val service = aService(postResult = { _, _ -> FeedResult.Failure(FeedError.Server(502)) })
        val store = aRealFeedStore(backgroundScope, service)
        store.upsertPosts(listOf(aFeedPost()))
        test(service, store) {
            assertThat(settled().content).isInstanceOf(FeedPostContent.Shown::class.java)
            assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_refresh_failed)
        }
    }

    @Test
    fun `a blocked author's post is not available`() = runTest {
        val service = aService()
        val client = FakeMatrixClient(ignoredUsersFlow = MutableStateFlow(persistentListOf(UserId(aFeedPost().author.userId))))
        test(service, matrixClient = client) {
            assertThat(settled().content).isEqualTo(FeedPostContent.NotAvailable)
        }
    }

    // Comments

    @Test
    fun `a failed first page of comments is an error with Retry, never no comments`() = runTest {
        var comments: FeedResult<FeedCommentPage> = FeedResult.Failure(FeedError.Transport)
        val service = aService(commentsResult = { _, _, _ -> comments })
        test(service) {
            val failed = settled()
            assertThat(failed.comments).isEqualTo(FeedCommentsContent.Failed)
            comments = FeedResult.Success(FeedCommentPage(persistentListOf(), nextCursor = null))
            failed.eventSink(FeedPostEvent.RetryComments)
            assertThat(settled().comments).isEqualTo(FeedCommentsContent.Shown(isOffForAuthor = false, isEmpty = true))
        }
    }

    @Test
    fun `comments turned off aren't read for others, and are for the author`() = runTest {
        var reads = 0
        val service = aService(
            postResult = { _, _ -> FeedResult.Success(aFeedPost().copy(commentsEnabled = false)) },
            commentsResult = { _, _, _ ->
                reads++
                FeedResult.Success(FeedCommentPage(persistentListOf(), null))
            },
        )
        test(service) {
            val state = settled()
            assertThat(state.comments).isEqualTo(FeedCommentsContent.Off)
            assertThat(state.field).isNull()
            assertThat(reads).isEqualTo(0)
        }
        val own = aService(
            postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true).copy(commentsEnabled = false)) },
            commentsResult = { _, _, _ -> FeedResult.Success(FeedCommentPage(persistentListOf(aFeedComment()), null)) },
        )
        test(own) {
            val state = settled()
            assertThat(state.comments).isEqualTo(FeedCommentsContent.Shown(isOffForAuthor = true, isEmpty = false))
            assertThat(state.field).isNull()
        }
    }

    @Test
    fun `the next page of comments waits for the person's tap`() = runTest {
        val cursors = mutableListOf<Pair<String?, Boolean>>()
        val service = aService(commentsResult = { _, cursor, asked ->
            cursors += cursor to asked
            FeedResult.Success(
                if (cursor == null) {
                    FeedCommentPage(persistentListOf(aFeedComment(id = "c1")), "next")
                } else {
                    FeedCommentPage(persistentListOf(aFeedComment(id = "c2")), null)
                }
            )
        })
        test(service) {
            val first = settled()
            assertThat(first.more).isEqualTo(FeedMoreRow.Idle)
            assertThat(cursors).containsExactly(null to false)
            first.eventSink(FeedPostEvent.LoadMoreComments)
            val after = settled()
            assertThat(after.commentItems.map { it.key }).containsExactly("c1", "c2").inOrder()
            assertThat(cursors.last()).isEqualTo("next" to true)
        }
    }

    @Test
    fun `a comment is sent once by its key, two taps are one request, and the field clears at once`() = runTest {
        val keys = mutableListOf<String>()
        val answer = CompletableDeferred<Unit>()
        val service = aService(createCommentResult = { _, text, _, key ->
            keys += key
            answer.await()
            FeedResult.Success(aFeedComment(id = "c9", text = text))
        })
        test(service) {
            val state = settled()
            state.eventSink(FeedPostEvent.TextChanged("Nice"))
            val typed = settled()
            typed.eventSink(FeedPostEvent.Send)
            typed.eventSink(FeedPostEvent.Send)
            val sending = settled()
            assertThat(sending.field?.text).isEmpty()
            assertThat(sending.commentItems.filterIsInstance<FeedCommentItem.Pending>().single().comment.delivery).isEqualTo(FeedDelivery.Sending)
            answer.complete(Unit)
            val sent = settled()
            assertThat(keys).hasSize(1)
            assertThat(sent.commentItems.map { it.key }).containsExactly("c9")
        }
    }

    @Test
    fun `a comment being written stands there when the post is opened again, with what it answers`() = runTest {
        val service = aService(commentsResult = { _, _, _ ->
            FeedResult.Success(FeedCommentPage(persistentListOf(aFeedComment(id = "c1")), nextCursor = null))
        })
        val store = aRealFeedStore(backgroundScope, service)
        test(service, store) {
            settled().eventSink(FeedPostEvent.TextChanged("Half a thought"))
            settled().eventSink(FeedPostEvent.ReplyTo("c1"))
            settled()
        }
        test(service, store) {
            val field = settled().field
            assertThat(field?.text).isEqualTo("Half a thought")
            assertThat(field?.replyTo?.id).isEqualTo("c1")
        }
        assertThat(drafts["another"]).isEqualTo(FeedCommentDraft())
    }

    @Test
    fun `a comment that was sent doesn't stand there when the post is opened again, nor on a page under it after the process died`() = runTest {
        val service = aService(createCommentResult = { _, text, _, _ -> FeedResult.Success(aFeedComment(id = "c9", text = text)) })
        val store = aRealFeedStore(backgroundScope, service)
        val under = aModel(service, store)
        test(service, store, model = under) {
            settled().eventSink(FeedPostEvent.TextChanged("Nice"))
            settled()
        }
        test(service, store) {
            assertThat(settled().field?.text).isEqualTo("Nice")
            settled().eventSink(FeedPostEvent.Send)
            assertThat(settled().field?.text).isEmpty()
        }
        val saved = under.rebuiltState()
        drafts = FeedCommentDrafts()
        test(service, store, model = aModel(service, store, restored = saved)) {
            assertThat(settled().field?.text).isEmpty()
        }
    }

    @Test
    fun `a refused comment says the server's words, and Retry sends the same key`() = runTest {
        val keys = mutableListOf<String>()
        var result: FeedResult<FeedComment> = FeedResult.Failure(FeedError.LinkRefused)
        val service = aService(createCommentResult = { _, _, _, key ->
            keys += key
            result
        })
        test(service) {
            settled().eventSink(FeedPostEvent.TextChanged("See https://x.example"))
            settled().eventSink(FeedPostEvent.Send)
            val refused = settled()
            assertThat(refused.dialog).isEqualTo(
                FeedPostDialog.CommentRefused(
                    FeedPostRefusal(
                        SpiralStrings.screen_feed_composer_error_link_refused_title,
                        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_link_refused_message)
                    )
                )
            )
            val pending = refused.commentItems.filterIsInstance<FeedCommentItem.Pending>().single()
            assertThat(pending.comment.delivery).isInstanceOf(FeedDelivery.Failed::class.java)
            refused.eventSink(FeedPostEvent.DismissDialog)
            result = FeedResult.Success(aFeedComment(id = "c9"))
            settled().eventSink(FeedPostEvent.RetryComment(pending.key))
            settled()
            assertThat(keys).containsExactly(pending.key, pending.key)
        }
    }

    @Test
    fun `a comment nothing answered has no dialog, only its row's Retry`() = runTest {
        val service = aService(createCommentResult = { _, _, _, _ -> FeedResult.Failure(FeedError.Transport) })
        test(service) {
            settled().eventSink(FeedPostEvent.TextChanged("Hi"))
            settled().eventSink(FeedPostEvent.Send)
            val state = settled()
            assertThat(state.dialog).isNull()
            assertThat(state.commentItems.filterIsInstance<FeedCommentItem.Pending>()).hasSize(1)
        }
    }

    @Test
    fun `a comment refused for the rules opens the sheet, and agreeing sends that comment again with its key`() = runTest {
        val keys = mutableListOf<String>()
        val service = aService(
            createCommentResult = { _, _, _, key ->
                keys += key
                if (keys.size == 1) FeedResult.Failure(FeedError.RulesNotAccepted(FeedRules.VERSION)) else FeedResult.Success(aFeedComment(id = "c9"))
            },
            acceptRulesResult = { FeedResult.Success(aFeedStanding()) },
        )
        test(service) {
            settled().eventSink(FeedPostEvent.TextChanged("Hi"))
            settled().eventSink(FeedPostEvent.Send)
            val sheet = settled()
            assertThat(sheet.rules).isNotNull()
            sheet.eventSink(FeedPostEvent.AgreeToRules)
            val after = settled()
            assertThat(after.rules).isNull()
            assertThat(keys).hasSize(2)
            assertThat(keys.distinct()).hasSize(1)
            assertThat(after.commentItems.map { it.key }).containsExactly("c9")
        }
    }

    @Test
    fun `an agreement refused without newer rules says posting is paused, and the comment stays to retry`() = runTest {
        val older = "2026-10-27"
        val service = aService(
            createCommentResult = { _, _, _, _ -> FeedResult.Failure(FeedError.RulesNotAccepted(older)) },
            acceptRulesResult = { FeedResult.Failure(FeedError.RulesNotAccepted(older)) },
        )
        test(service) {
            settled().eventSink(FeedPostEvent.TextChanged("Hi"))
            settled().eventSink(FeedPostEvent.Send)
            settled().eventSink(FeedPostEvent.AgreeToRules)
            val paused = settled()
            assertThat(paused.rules).isNull()
            assertThat(paused.dialog).isEqualTo(FeedPostDialog.CommentRefused(RULES_PAUSED))
            assertThat(paused.commentItems.filterIsInstance<FeedCommentItem.Pending>()).hasSize(1)
        }
    }

    // The author's banner

    @Test
    fun `a held post's banner reads its statement, and a change to removed reads again and drops the late answer`() = runTest {
        val heldAnswer = CompletableDeferred<FeedResult<FeedNoticePage>>()
        val kinds = mutableListOf<FeedNoticeKind>()
        val service = aService(
            postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true, state = FeedPostState.Held)) },
            noticesResult = { _, limit, _ ->
                assertThat(limit).isEqualTo(50)
                if (kinds.isEmpty()) {
                    kinds += FeedNoticeKind.Held
                    heldAnswer.await()
                } else {
                    FeedResult.Success(FeedNoticePage(persistentListOf(aFeedNotice(id = "r", kind = FeedNoticeKind.Removed)), null, 0))
                }
            },
        )
        val store = aRealFeedStore(backgroundScope, service)
        test(service, store) {
            val held = settled()
            assertThat(held.banner).isEqualTo(FeedPostBanner(FeedPostBanner.Kind.Held, FeedStatement.Loading))
            store.upsertPosts(listOf(aFeedPost(isAuthor = true, state = FeedPostState.Removed)))
            val removed = settled()
            assertThat(removed.banner?.kind).isEqualTo(FeedPostBanner.Kind.Removed)
            assertThat((removed.banner?.statement as FeedStatement.Found).content?.postId).isEqualTo(A_POST_ID)
            // The held statement answers late: it is dropped.
            heldAnswer.complete(FeedResult.Success(FeedNoticePage(persistentListOf(aFeedNotice(id = "h")), null, 0)))
            val after = settled()
            assertThat(after.banner?.kind).isEqualTo(FeedPostBanner.Kind.Removed)
            assertThat((after.banner?.statement as FeedStatement.Found).content?.title).isEqualTo(FeedNoticeContent.Title.RemovedPost)
            assertThat(removed.field).isNull()
            assertThat(removed.comments).isNull()
        }
    }

    @Test
    fun `a statement that couldn't be read says so with Retry`() = runTest {
        var notices: FeedResult<FeedNoticePage> = FeedResult.Failure(FeedError.Transport)
        val service = aService(
            postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true, state = FeedPostState.Held)) },
            noticesResult = { _, _, _ -> notices },
        )
        test(service) {
            val failed = settled()
            assertThat(failed.banner?.statement).isEqualTo(FeedStatement.Failed)
            notices = FeedResult.Success(FeedNoticePage(persistentListOf(), null, 0))
            failed.eventSink(FeedPostEvent.RetryStatement)
            assertThat(settled().banner?.statement).isEqualTo(FeedStatement.Found(null))
        }
    }

    // Delete

    @Test
    fun `a deleted post closes its page with a snackbar, also when it was gone already`() = runTest {
        for (answer in listOf<FeedResult<Unit>>(FeedResult.Success(Unit), FeedResult.Failure(FeedError.NotFound))) {
            closed = 0
            val service = aService(
                postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) },
                deletePostResult = { answer },
            )
            test(service) {
                val state = settled()
                assertThat(state.menu).contains(FeedPostMenuItem.Delete)
                state.eventSink(FeedPostEvent.Menu(FeedPostMenuItem.Delete))
                settled().eventSink(FeedPostEvent.ConfirmDeletePost)
                settled()
                assertThat(closed).isEqualTo(1)
            }
        }
    }

    @Test
    fun `a delete the server refused is a dialog with its words, and the page stays`() = runTest {
        val service = aService(
            postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) },
            deletePostResult = { FeedResult.Failure(FeedError.Forbidden) },
        )
        test(service) {
            settled().eventSink(FeedPostEvent.ConfirmDeletePost)
            assertThat(settled().dialog).isEqualTo(
                FeedPostDialog.ActionFailed(
                    SpiralStrings.screen_feed_post_delete_failed,
                    SpiralStrings.screen_feed_post_delete_failed_account_restricted_message
                )
            )
            assertThat(closed).isEqualTo(0)
        }
    }

    @Test
    fun `the menu offers only what this post allows, and Report only where its page is built`() = runTest {
        test(aService()) {
            assertThat(settled().menu).containsExactly(FeedPostMenuItem.Hide, FeedPostMenuItem.Report).inOrder()
        }
        test(aService(), pages = FeedPages.BUILT.copy(report = false)) {
            assertThat(settled().menu).containsExactly(FeedPostMenuItem.Hide)
        }
        test(aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true, state = FeedPostState.Held)) }, noticesResult = { _, _, _ ->
            FeedResult.Success(FeedNoticePage(persistentListOf(), null, 0))
        })) {
            assertThat(settled().menu).containsExactly(FeedPostMenuItem.Delete)
        }
    }

    // Rule 1: a page's actions outlive its composition, and an answer closes only the page that asked

    @Test
    fun `a delete outlives the page's composition, the post leaves the store and this page closes`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        val service = aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) }, deletePostResult = { answer.await() })
        val store = aRealFeedStore(backgroundScope, service)
        // The node's own scope, which ends with the page
        val nodeScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val model = aModel(service, store, nodeScope)
        test(service, store, model = model) {
            settled().eventSink(FeedPostEvent.ConfirmDeletePost)
            assertThat(settled().progress).isEqualTo(FeedPostProgress.Deleting)
        }
        // The page's composition is gone, and its node too; the server answers now
        nodeScope.cancel()
        answer.complete(FeedResult.Success(Unit))
        // The session's work is background work of the test: run what is due now
        testScheduler.runCurrent()
        assertThat(store.post(A_POST_ID).first()).isNotInstanceOf(FeedPostEntry.Held::class.java)
        assertThat(closed).isEqualTo(1)
        assertThat(model.progress.value).isNull()
    }

    // The activity is recreated while a delete is on its way: the page that asked goes with its node, the rebuilt one takes the answer

    @Test
    fun `a page rebuilt while its post is deleted closes on the answer, and the snackbar shows once`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        val service = aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) }, deletePostResult = { answer.await() })
        val store = aRealFeedStore(backgroundScope, service)
        val oldScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val old = aModel(service, store, oldScope, onClose = {})
        old.deletePost()
        testScheduler.runCurrent()
        val saved = old.rebuiltState()
        oldScope.cancel()
        val rebuilt = aModel(service, store, CoroutineScope(backgroundScope.coroutineContext + Job()), restored = saved).apply { settleRestoredDelete() }
        assertThat(rebuilt.progress.value).isEqualTo(FeedPostProgress.Deleting)
        answer.complete(FeedResult.Success(Unit))
        testScheduler.runCurrent()
        assertThat(closed).isEqualTo(1)
        assertThat(rebuilt.progress.value).isNull()
        assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_post_deleted)
        snackbars.clear()
        assertThat(snackbars.snackbarMessage.first()).isNull()
    }

    @Test
    fun `a page rebuilt after its post's delete was answered closes at once`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        val service = aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) }, deletePostResult = { answer.await() })
        val store = aRealFeedStore(backgroundScope, service)
        val oldScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val old = aModel(service, store, oldScope, onClose = {})
        old.deletePost()
        testScheduler.runCurrent()
        val saved = old.rebuiltState()
        oldScope.cancel()
        // Between the old node going and the new one coming
        answer.complete(FeedResult.Success(Unit))
        testScheduler.runCurrent()
        aModel(service, store, CoroutineScope(backgroundScope.coroutineContext + Job()), restored = saved).apply { settleRestoredDelete() }
        testScheduler.runCurrent()
        assertThat(closed).isEqualTo(1)
    }

    @Test
    fun `a page rebuilt while a refused delete ran says why in its dialog, and stays`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        val service = aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) }, deletePostResult = { answer.await() })
        val store = aRealFeedStore(backgroundScope, service)
        val oldScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val old = aModel(service, store, oldScope, onClose = {})
        old.deletePost()
        testScheduler.runCurrent()
        val saved = old.rebuiltState()
        oldScope.cancel()
        val rebuilt = aModel(service, store, CoroutineScope(backgroundScope.coroutineContext + Job()), restored = saved).apply { settleRestoredDelete() }
        answer.complete(FeedResult.Failure(FeedError.Forbidden))
        testScheduler.runCurrent()
        assertThat(closed).isEqualTo(0)
        assertThat(rebuilt.dialog.value).isEqualTo(
            FeedPostDialog.ActionFailed(SpiralStrings.screen_feed_post_delete_failed, SpiralStrings.screen_feed_post_delete_failed_account_restricted_message)
        )
    }

    // The old page took the answer and closed after its state was saved, and the process died before it was saved again

    @Test
    fun `a page rebuilt deleting with no answer to take reads the post again, and when it is gone says so once and closes`() = runTest {
        var reads = 0
        val service = aService(postResult = { _, _ ->
            reads++
            FeedResult.Failure(FeedError.NotFound)
        })
        val store = aRealFeedStore(backgroundScope, service)
        val rebuilt = aModel(service, store, restored = FeedPostSavedState.NEW.copy(isDeleting = true))
        rebuilt.settleRestoredDelete()
        testScheduler.runCurrent()
        // Settled once: a second start settles nothing
        rebuilt.settleRestoredDelete()
        testScheduler.runCurrent()
        assertThat(reads).isEqualTo(1)
        assertThat(closed).isEqualTo(1)
        assertThat(rebuilt.progress.value).isNull()
        // The old page's snackbar went with the process: the person hears of the delete they asked for, once
        assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_post_deleted)
        snackbars.clear()
        assertThat(snackbars.snackbarMessage.first()).isNull()
    }

    // Home during «Deleting», the answer in the background, then a configuration change rebuilds the page from the state saved at stop

    @Test
    fun `a page rebuilt after the old page took the answer and closed closes without a second snackbar`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        var reads = 0
        val service = aService(
            postResult = { _, _ ->
                reads++
                FeedResult.Failure(FeedError.NotFound)
            },
            deletePostResult = { answer.await() },
        )
        val store = aRealFeedStore(backgroundScope, service)
        val oldScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        var oldClosed = 0
        val old = aModel(service, store, oldScope, onClose = { oldClosed++ })
        old.deletePost()
        testScheduler.runCurrent()
        val saved = old.rebuiltState()
        // The old page is alive: it takes the answer, says so and closes
        answer.complete(FeedResult.Success(Unit))
        testScheduler.runCurrent()
        assertThat(oldClosed).isEqualTo(1)
        assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_post_deleted)
        snackbars.clear()
        oldScope.cancel()
        aModel(service, store, CoroutineScope(backgroundScope.coroutineContext + Job()), restored = saved).settleRestoredDelete()
        testScheduler.runCurrent()
        assertThat(closed).isEqualTo(1)
        assertThat(reads).isEqualTo(0)
        assertThat(snackbars.snackbarMessage.first()).isNull()
    }

    @Test
    fun `a page rebuilt after the old page took a refused delete shows that refusal again, and reads nothing`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        var reads = 0
        val service = aService(
            postResult = { _, _ ->
                reads++
                FeedResult.Success(aFeedPost(isAuthor = true))
            },
            deletePostResult = { answer.await() },
        )
        val store = aRealFeedStore(backgroundScope, service)
        val oldScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val old = aModel(service, store, oldScope, onClose = {})
        old.deletePost()
        testScheduler.runCurrent()
        val saved = old.rebuiltState()
        // The old page is alive in the background: it takes the refusal and shows its dialog
        answer.complete(FeedResult.Failure(FeedError.Forbidden))
        testScheduler.runCurrent()
        val refused = FeedPostDialog.ActionFailed(
            SpiralStrings.screen_feed_post_delete_failed,
            SpiralStrings.screen_feed_post_delete_failed_account_restricted_message,
        )
        assertThat(old.dialog.value).isEqualTo(refused)
        oldScope.cancel()
        val rebuilt = aModel(service, store, CoroutineScope(backgroundScope.coroutineContext + Job()), restored = saved)
        rebuilt.settleRestoredDelete()
        testScheduler.runCurrent()
        assertThat(rebuilt.dialog.value).isEqualTo(refused)
        assertThat(rebuilt.progress.value).isNull()
        assertThat(reads).isEqualTo(0)
        assertThat(closed).isEqualTo(0)
    }

    @Test
    fun `a page rebuilt deleting whose re-read fails stays, its progress gone and the store as it was`() = runTest {
        val service = aService(postResult = { _, _ -> FeedResult.Failure(FeedError.Transport) })
        val store = aRealFeedStore(backgroundScope, service)
        val rebuilt = aModel(service, store, restored = FeedPostSavedState.NEW.copy(isDeleting = true))
        rebuilt.settleRestoredDelete()
        testScheduler.runCurrent()
        assertThat(closed).isEqualTo(0)
        assertThat(rebuilt.progress.value).isNull()
        assertThat(store.post(A_POST_ID).first()).isEqualTo(FeedPostEntry.NotHeld)
        assertThat(snackbars.snackbarMessage.first()).isNull()
    }

    @Test
    fun `a page rebuilt deleting and saved again before it settled is still deleting`() = runTest {
        val service = aService()
        val rebuilt = aModel(service, aRealFeedStore(backgroundScope, service), restored = FeedPostSavedState.NEW.copy(isDeleting = true))
        assertThat(rebuilt.savedState().isDeleting).isTrue()
    }

    @Test
    fun `a page rebuilt deleting with no answer to take shows its post when it is still there`() = runTest {
        val service = aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) })
        val store = aRealFeedStore(backgroundScope, service)
        val rebuilt = aModel(service, store, restored = FeedPostSavedState.NEW.copy(isDeleting = true))
        rebuilt.settleRestoredDelete()
        assertThat(rebuilt.progress.value).isEqualTo(FeedPostProgress.Deleting)
        testScheduler.runCurrent()
        assertThat(closed).isEqualTo(0)
        assertThat(rebuilt.progress.value).isNull()
        assertThat(rebuilt.read.value).isEqualTo(FeedPostRead.Read)
        assertThat(store.post(A_POST_ID).first()).isInstanceOf(FeedPostEntry.Held::class.java)
    }

    @Test
    fun `a page opened later on a post deleted from a page that went doesn't close by itself`() = runTest {
        val service = aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) }, deletePostResult = { FeedResult.Success(Unit) })
        val store = aRealFeedStore(backgroundScope, service)
        val oldScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        aModel(service, store, oldScope, onClose = {}).deletePost()
        oldScope.cancel()
        testScheduler.runCurrent()
        // A link to it, not a rebuilt page: "not available" is the page's to say
        aModel(service, store, CoroutineScope(backgroundScope.coroutineContext + Job()))
        testScheduler.runCurrent()
        assertThat(closed).isEqualTo(0)
    }

    @Test
    fun `a hide waits for the server with blocking progress, and its answer comes after the composition is gone`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        val service = aService(setHiddenResult = { _, _ -> answer.await() })
        val store = aRealFeedStore(backgroundScope, service)
        val model = aModel(service, store)
        test(service, store, model = model) {
            settled().eventSink(FeedPostEvent.Menu(FeedPostMenuItem.Hide))
            assertThat(settled().progress).isEqualTo(FeedPostProgress.Working)
        }
        answer.complete(FeedResult.Success(Unit))
        // The session's work is background work of the test: run what is due now
        testScheduler.runCurrent()
        assertThat((store.post(A_POST_ID).first() as FeedPostEntry.Held).post.isHidden).isTrue()
        assertThat(model.progress.value).isNull()
    }

    @Test
    fun `the comment switch and Unhide that the server refused say so in their dialogs`() = runTest {
        val service = aService(
            postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true)) },
            setCommentsEnabledResult = { _, _ -> FeedResult.Failure(FeedError.Unavailable) },
        )
        test(service) {
            settled().eventSink(FeedPostEvent.Menu(FeedPostMenuItem.TurnCommentsOff))
            assertThat(settled().dialog).isEqualTo(
                FeedPostDialog.ActionFailed(SpiralStrings.screen_feed_comments_toggle_failed, SpiralStrings.screen_feed_action_failed_unavailable_message)
            )
        }
        val hidden = aService(
            postResult = { _, _ -> FeedResult.Success(aFeedPost(isHidden = true)) },
            setHiddenResult = { _, _ -> FeedResult.Failure(FeedError.NotFound) },
        )
        test(hidden) {
            settled().eventSink(FeedPostEvent.Unhide)
            assertThat(settled().dialog).isEqualTo(
                FeedPostDialog.ActionFailed(SpiralStrings.screen_feed_unhide_failed, SpiralStrings.screen_feed_post_not_available_message)
            )
        }
    }

    @Test
    fun `a like on the post page shows at once and takes the server's count`() = runTest {
        val sent = mutableListOf<Boolean>()
        val service = aService(setLikedResult = { _, isLiked ->
            sent += isLiked
            FeedResult.Success(FeedPostLikes(likes = 7, isLiked = true))
        })
        test(service) {
            settled().eventSink(FeedPostEvent.Card(io.element.android.features.feed.impl.components.FeedCardAction.Like))
            val post = (settled().content as FeedPostContent.Shown).post
            assertThat(sent).containsExactly(true)
            assertThat(post.isLiked).isTrue()
            assertThat(post.counts.likes).isEqualTo(7)
        }
    }

    @Test
    fun `a deleted comment leaves with its count, and its reply no longer says whom it answers`() = runTest {
        // Oldest first by id: the reply isn't right under what it answers, so it says whom
        val first = aFeedComment(id = "c1").copy(canDelete = true)
        val other = aFeedComment(id = "c2")
        val reply = aFeedComment(id = "c3", replyTo = FeedCommentReply("c1", first.author))
        val service = aService(
            postResult = { _, _ -> FeedResult.Success(aFeedPost(comments = 3)) },
            commentsResult = { _, _, _ -> FeedResult.Success(FeedCommentPage(persistentListOf(first, other, reply), null)) },
            deleteCommentResult = { FeedResult.Success(Unit) },
        )
        test(service) {
            val before = settled()
            assertThat((before.commentItems.last() as FeedCommentItem.Comment).replyingTo).isNotNull()
            before.eventSink(FeedPostEvent.ConfirmDeleteComment("c1"))
            val after = settled()
            assertThat(after.commentItems.map { it.key }).containsExactly("c2", "c3").inOrder()
            assertThat((after.commentItems.last() as FeedCommentItem.Comment).replyingTo).isNull()
            assertThat((after.content as FeedPostContent.Shown).post.counts.comments).isEqualTo(2)
        }
    }

    @Test
    fun `a comment refused as not found reads the post again, and one over the day's cap reads the standing again`() = runTest {
        var postReads = 0
        var standingReads = 0
        var refusal: FeedError = FeedError.NotFound
        val service = aService(
            postResult = { _, _ ->
                postReads++
                FeedResult.Success(aFeedPost())
            },
            createCommentResult = { _, _, _, _ -> FeedResult.Failure(refusal) },
            standingResult = {
                standingReads++
                FeedResult.Success(aFeedStanding())
            },
        )
        test(service) {
            settled().eventSink(FeedPostEvent.TextChanged("Hi"))
            settled().eventSink(FeedPostEvent.Send)
            val notFound = settled()
            assertThat(postReads).isEqualTo(2)
            assertThat((notFound.dialog as FeedPostDialog.CommentRefused).refusal.title).isEqualTo(SpiralStrings.screen_feed_comments_not_available)
            notFound.eventSink(FeedPostEvent.DismissDialog)
            refusal = FeedError.RateLimited(retryAfter = kotlin.time.Duration.parse("2h"))
            settled().eventSink(FeedPostEvent.TextChanged("Again"))
            settled().eventSink(FeedPostEvent.Send)
            settled()
            assertThat(standingReads).isEqualTo(2)
        }
    }

    @Test
    fun `a comment refused for rules newer than this build asks for the update`() = runTest {
        val service = aService(createCommentResult = { _, _, _, _ -> FeedResult.Failure(FeedError.RulesNotAccepted("2099-01-01")) })
        test(service) {
            settled().eventSink(FeedPostEvent.TextChanged("Hi"))
            settled().eventSink(FeedPostEvent.Send)
            val state = settled()
            assertThat(state.rules).isNull()
            assertThat(state.dialog).isEqualTo(FeedPostDialog.CommentRefused(UPDATE_REQUIRED))
        }
    }

    @Test
    fun `the author's sensitive post has its banner, and the field stays`() = runTest {
        val service = aService(postResult = { _, _ -> FeedResult.Success(aFeedPost(isAuthor = true, isSensitive = true)) })
        test(service) {
            val state = settled()
            assertThat(state.banner).isEqualTo(FeedPostBanner(FeedPostBanner.Kind.Sensitive, FeedStatement.Found(null)))
            assertThat(state.field).isNotNull()
        }
    }

    // Rule 2: a list's bottom row follows the pager

    @Test
    fun `comments the store holds show while the first page is read, with no bottom row, and a failed first page is Retry`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedCommentPage>>()
        val service = aService(commentsResult = { _, _, _ -> answer.await() })
        val store = aRealFeedStore(backgroundScope, service)
        store.setComments(A_POST_ID, listOf(aFeedComment(id = "c1")), nextCursor = "next")
        test(service, store) {
            val reading = settled()
            assertThat(reading.comments).isEqualTo(FeedCommentsContent.Shown(isOffForAuthor = false, isEmpty = false))
            assertThat(reading.more).isEqualTo(FeedMoreRow.Exhausted)
            answer.complete(FeedResult.Failure(FeedError.Transport))
            val failed = settled()
            assertThat(failed.comments).isEqualTo(FeedCommentsContent.Failed)
            assertThat(failed.more).isEqualTo(FeedMoreRow.Exhausted)
        }
    }

    // Rule 5: the field is only where a comment can be posted

    @Test
    fun `no field over a post that is loading, failed, not available or with the feed off`() = runTest {
        val never = CompletableDeferred<FeedResult<FeedPost>>()
        for (answer in listOf<suspend () -> FeedResult<FeedPost>>(
            { never.await() },
            { FeedResult.Failure(FeedError.Transport) },
            { FeedResult.Failure(FeedError.NotFound) },
            { FeedResult.Failure(FeedError.Unavailable) },
        )) {
            test(aService(postResult = { _, _ -> answer() })) {
                val state = settled()
                assertThat(state.content).isNotInstanceOf(FeedPostContent.Shown::class.java)
                assertThat(state.field).isNull()
            }
        }
    }

    // The rules agreed to survive the page

    @Test
    fun `rules agreed to on the page are kept through a process death, and a later refusal for them is the pause, not the sheet`() = runTest {
        var isAccepted = false
        // The server keeps refusing for the rules after they were agreed to: paused on its side
        val service = aService(createCommentResult = { _, _, _, _ -> FeedResult.Failure(FeedError.RulesNotAccepted(FeedRules.VERSION)) }, acceptRulesResult = {
            isAccepted = true
            FeedResult.Success(aFeedStanding())
        })
        val store = aRealFeedStore(backgroundScope, service)
        val first = aModel(service, store)
        test(service, store, model = first) {
            settled().eventSink(FeedPostEvent.TextChanged("One"))
            settled().eventSink(FeedPostEvent.Send)
            settled().eventSink(FeedPostEvent.AgreeToRules)
            settled()
        }
        assertThat(isAccepted).isTrue()
        // The process dies; the page comes back from its saved state, over a new store
        val restoredStore = aRealFeedStore(backgroundScope, service)
        test(service, restoredStore, model = aModel(service, restoredStore, restored = first.rebuiltState())) {
            settled().eventSink(FeedPostEvent.TextChanged("Two"))
            settled().eventSink(FeedPostEvent.Send)
            val state = settled()
            assertThat(state.rules).isNull()
            assertThat(state.dialog).isEqualTo(FeedPostDialog.CommentRefused(feedCommentRefusal(FeedError.ReadOnly, dailyCap = null)))
        }
    }

    // Rule 6: the rules sheet sends again every comment refused for them

    @Test
    fun `agreeing to the rules sends again every comment refused for them, each with its own key`() = runTest {
        val keys = mutableListOf<String>()
        var isAccepted = false
        val service = aService(createCommentResult = { _, text, _, key ->
            keys += key
            if (isAccepted) FeedResult.Success(aFeedComment(id = "c-$text", text = text)) else FeedResult.Failure(FeedError.RulesNotAccepted(FeedRules.VERSION))
        }, acceptRulesResult = {
            isAccepted = true
            FeedResult.Success(aFeedStanding())
        })
        test(service) {
            settled().eventSink(FeedPostEvent.TextChanged("One"))
            settled().eventSink(FeedPostEvent.Send)
            settled().eventSink(FeedPostEvent.TextChanged("Two"))
            settled().eventSink(FeedPostEvent.Send)
            val sheet = settled()
            assertThat(sheet.rules).isNotNull()
            val firstKeys = keys.toList()
            sheet.eventSink(FeedPostEvent.AgreeToRules)
            val after = settled()
            assertThat(firstKeys.distinct()).hasSize(2)
            assertThat(keys.drop(2)).containsExactlyElementsIn(firstKeys)
            assertThat(after.commentItems.map { it.key }).containsExactly("c-One", "c-Two")
        }
    }

    // W12 § 6.7: a post opened at the comment an activity row is about

    @Test
    fun `the comment on the first page stays focused until it was scrolled to, then never again`() = runTest {
        val service = aService(commentsResult = { _, _, _ -> FeedResult.Success(FeedCommentPage(persistentListOf(aFeedComment(id = "c1")), null)) })
        test(service, focusedCommentId = "c1") {
            val shown = settled()
            assertThat(shown.focusedCommentId).isEqualTo("c1")
            shown.eventSink(FeedPostEvent.FocusedCommentShown)
            assertThat(settled().focusedCommentId).isNull()
        }
    }

    @Test
    fun `a comment that isn't on the first page is let go, and a next page bringing it moves nothing`() = runTest {
        val service = aService(commentsResult = { _, cursor, _ ->
            FeedResult.Success(
                if (cursor == null) {
                    FeedCommentPage(persistentListOf(aFeedComment(id = "c1")), nextCursor = "next")
                } else {
                    FeedCommentPage(persistentListOf(aFeedComment(id = "c2")), nextCursor = null)
                }
            )
        })
        test(service, focusedCommentId = "c2") {
            val first = settled()
            assertThat(first.focusedCommentId).isNull()
            first.eventSink(FeedPostEvent.LoadMoreComments)
            val more = settled()
            assertThat(more.commentItems.map { it.key }).contains("c2")
            assertThat(more.focusedCommentId).isNull()
        }
    }

    private fun aService(
        postResult: suspend (String, Boolean) -> FeedResult<FeedPost> = { _, _ -> FeedResult.Success(aFeedPost()) },
        commentsResult: suspend (String, String?, Boolean) -> FeedResult<FeedCommentPage> = { _, _, _ ->
            FeedResult.Success(FeedCommentPage(persistentListOf(), nextCursor = null))
        },
        createCommentResult: suspend (String, String, String?, String) -> FeedResult<FeedComment> = { _, _, _, _ ->
            FeedResult.Success(aFeedComment(id = "c9"))
        },
        noticesResult: suspend (String?, Int, Boolean) -> FeedResult<FeedNoticePage> = { _, _, _ ->
            FeedResult.Success(
            FeedNoticePage(persistentListOf(), null, 0)
        )
        },
        deletePostResult: suspend (String) -> FeedResult<Unit> = { FeedResult.Success(Unit) },
        acceptRulesResult: suspend (String) -> FeedResult<FeedStanding> = { FeedResult.Success(aFeedStanding()) },
        standingResult: suspend () -> FeedResult<FeedStanding> = { FeedResult.Success(aFeedStanding()) },
        setCommentsEnabledResult: suspend (String, Boolean) -> FeedResult<FeedPost> = { _, _ -> lambdaError() },
        setHiddenResult: suspend (String, Boolean) -> FeedResult<Unit> = { _, _ -> lambdaError() },
        setLikedResult: suspend (String, Boolean) -> FeedResult<FeedPostLikes> = { _, _ -> lambdaError() },
        deleteCommentResult: suspend (String) -> FeedResult<Unit> = { lambdaError() },
    ) = FakeFeedService(
        postResult = postResult,
        commentsResult = commentsResult,
        createCommentResult = createCommentResult,
        noticesResult = noticesResult,
        deletePostResult = deletePostResult,
        standingResult = standingResult,
        acceptRulesResult = acceptRulesResult,
        setCommentsEnabledResult = setCommentsEnabledResult,
        setHiddenResult = setHiddenResult,
        setLikedResult = setLikedResult,
        deleteCommentResult = deleteCommentResult,
    )

    private suspend fun TestScope.test(
        service: FeedService,
        store: DefaultFeedStore = aRealFeedStore(backgroundScope, service),
        matrixClient: FakeMatrixClient = FakeMatrixClient(),
        model: FeedPostModel = aModel(service, store),
        pages: FeedPages = FeedPages.BUILT,
        focusedCommentId: String? = null,
        block: suspend Settling<FeedPostPageState>.() -> Unit,
    ) {
        FeedPostPagePresenter(
            model = model,
            store = store,
            service = service,
            matrixClient = matrixClient,
            snackbarDispatcher = snackbars,
            pages = pages,
            focusedCommentId = focusedCommentId,
        ).testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) { Settling(this, this@test).block() }
    }

    /** The node's model: its scope and the session's are the test's, which outlive the presenter's composition. */
    private fun TestScope.aModel(
        service: FeedService,
        store: DefaultFeedStore,
        nodeScope: CoroutineScope = backgroundScope,
        restored: FeedPostSavedState = FeedPostSavedState.NEW,
        onClose: () -> Unit = { closed++ },
    ) = FeedPostModel(
        postId = A_POST_ID,
        scope = nodeScope,
        sessionScope = backgroundScope,
        service = service,
        store = store,
        engagement = aRealFeedEngagement(store, service, backgroundScope),
        snackbarDispatcher = snackbars,
        deletes = deletes,
        drafts = drafts,
        restored = restored,
        onClose = onClose,
    )

    /** The client's: a page opened again finds them. */
    private var drafts = FeedCommentDrafts()

    /** The session's, which outlives a page's node. */
    private val deletes = FeedPostDeletes()

    /** The node's saved state as it comes back to the page rebuilt after a recreation or a process death. */
    private fun FeedPostModel.rebuiltState(): FeedPostSavedState {
        val map = mutableMapOf<String, Any?>()
        savedState().save(map)
        return FeedPostSavedState.restore(map)
    }
}
