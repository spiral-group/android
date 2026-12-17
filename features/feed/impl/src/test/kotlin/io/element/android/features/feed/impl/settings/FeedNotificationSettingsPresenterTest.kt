/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.settings

import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.latest.Settling
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.model.FeedNotificationSettings
import io.element.android.libraries.feed.api.model.FeedPushAudience
import io.element.android.libraries.feed.test.FakeFeedAnswerStore
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class FeedNotificationSettingsPresenterTest {
    private val everyone = FeedNotificationSettings(FeedPushAudience.Everyone, FeedPushAudience.Everyone, FeedPushAudience.Everyone)

    @Test
    fun `one change at a time, and the row moves on the server's answer, not before`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedNotificationSettings>>()
        val puts = mutableListOf<FeedNotificationSettings>()
        val service = FakeFeedService(
            notificationSettingsResult = { FeedResult.Success(everyone) },
            setNotificationSettingsResult = {
                puts += it
                answer.await()
            },
        )
        settings(service) {
            val loaded = settled()
            loaded.eventSink(FeedNotificationSettingsEvent.Set(FeedPushKind.Likes, FeedPushAudience.Off))
            loaded.eventSink(FeedNotificationSettingsEvent.Set(FeedPushKind.Replies, FeedPushAudience.Off))
            val saving = settled()
            assertThat(saving.saving).isEqualTo(FeedPushKind.Likes)
            assertThat((saving.content as FeedNotificationSettingsContent.Loaded).settings.likes).isEqualTo(FeedPushAudience.Everyone)
            answer.complete(FeedResult.Success(everyone.copy(likes = FeedPushAudience.Off)))
            val saved = settled()
            assertThat(saved.saving).isNull()
            assertThat((saved.content as FeedNotificationSettingsContent.Loaded).settings.likes).isEqualTo(FeedPushAudience.Off)
            assertThat(puts).containsExactly(everyone.copy(likes = FeedPushAudience.Off))
        }
    }

    @Test
    fun `a failed save says so and the row stays as the server has it`() = runTest {
        val service = FakeFeedService(
            notificationSettingsResult = { FeedResult.Success(everyone) },
            setNotificationSettingsResult = { FeedResult.Failure(FeedError.Transport) },
        )
        settings(service) {
            settled().eventSink(FeedNotificationSettingsEvent.Set(FeedPushKind.Comments, FeedPushAudience.Off))
            val failed = settled()
            assertThat(failed.isSaveFailed).isTrue()
            assertThat((failed.content as FeedNotificationSettingsContent.Loaded).settings).isEqualTo(everyone)
            failed.eventSink(FeedNotificationSettingsEvent.DismissSaveFailed)
            assertThat(settled().isSaveFailed).isFalse()
        }
    }

    @Test
    fun `a value newer than the build offers no choice and goes back as it came`() = runTest {
        val newer = everyone.copy(likes = FeedPushAudience.Other("following"))
        val puts = mutableListOf<FeedNotificationSettings>()
        val service = FakeFeedService(
            notificationSettingsResult = { FeedResult.Success(newer) },
            setNotificationSettingsResult = {
                puts += it
                FeedResult.Success(it)
            },
        )
        settings(service) {
            settled().eventSink(FeedNotificationSettingsEvent.Set(FeedPushKind.Likes, FeedPushAudience.Off))
            settled().eventSink(FeedNotificationSettingsEvent.Set(FeedPushKind.Replies, FeedPushAudience.Off))
            settled()
            assertThat(puts).containsExactly(newer.copy(replies = FeedPushAudience.Off))
        }
    }

    // No stale truth: a failed read is its error with Retry; the feed being off hides the section

    @Test
    fun `a failed read is its error with Retry, and the feed being off is no section`() = runTest {
        var result: FeedResult<FeedNotificationSettings> = FeedResult.Failure(FeedError.Server(500))
        settings(FakeFeedService(notificationSettingsResult = { result })) {
            val failed = settled()
            assertThat(failed.content).isEqualTo(FeedNotificationSettingsContent.Failed)
            result = FeedResult.Success(everyone)
            failed.eventSink(FeedNotificationSettingsEvent.Retry)
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loaded(everyone))
        }
        settings(FakeFeedService(notificationSettingsResult = { FeedResult.Failure(FeedError.Unavailable) })) {
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Unavailable)
        }
    }

    // W12 § 2.2: opening the settings is a read nobody asked for, so it waits out the read window once; Retry doesn't wait

    @Test
    fun `the first read over the read window waits once and reads again, Retry doesn't wait`() = runTest {
        val reads = mutableListOf<Long>()
        var answers =
            ArrayDeque(listOf<FeedResult<FeedNotificationSettings>>(FeedResult.Failure(FeedError.RateLimited(3.seconds)), FeedResult.Success(everyone)))
        val service = FakeFeedService(notificationSettingsResult = {
            reads += testScheduler.currentTime
            answers.removeFirst()
        })
        settings(service) {
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loaded(everyone))
            assertThat(reads).containsExactly(0L, 3_000L).inOrder()
            answers = ArrayDeque(listOf(FeedResult.Failure(FeedError.RateLimited(3.seconds))))
            settled().eventSink(FeedNotificationSettingsEvent.Retry)
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Failed)
            assertThat(reads).hasSize(3)
        }
    }

    // The section is decided on the first frame by the feed's last answer (iOS a510d778d): nothing under it moves

    @Test
    fun `the feed known on shows its section waiting from the first frame, and its answer is kept`() = runTest {
        val answers = FakeFeedAnswerStore(answer = true)
        settings(FakeFeedService(notificationSettingsResult = { FeedResult.Success(everyone) }), answers) {
            assertThat(consumeFirst().content).isEqualTo(FeedNotificationSettingsContent.Loading)
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loaded(everyone))
            assertThat(answers.kept).containsExactly(true)
        }
    }

    @Test
    fun `the feed known off, or nothing known, has no section from the first frame`() = runTest {
        for (kept in listOf(false, null)) {
            val answers = FakeFeedAnswerStore(answer = kept)
            settings(FakeFeedService(notificationSettingsResult = { FeedResult.Failure(FeedError.Unavailable) }), answers) {
                // Never a frame of waiting rows: the section never shows
                val states = listOf(consumeFirst()) + consumeAll()
                assertThat(states.map { it.content }.toSet()).containsExactly(FeedNotificationSettingsContent.Unavailable)
                assertThat(answers.kept).containsExactly(false)
            }
        }
    }

    @Test
    fun `a different answer flips the section, both ways, and is kept`() = runTest {
        val off = FakeFeedAnswerStore(answer = false)
        settings(FakeFeedService(notificationSettingsResult = { FeedResult.Success(everyone) }), off) {
            assertThat(consumeFirst().content).isEqualTo(FeedNotificationSettingsContent.Unavailable)
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loaded(everyone))
            assertThat(off.kept).containsExactly(true)
        }
        val on = FakeFeedAnswerStore(answer = true)
        settings(FakeFeedService(notificationSettingsResult = { FeedResult.Failure(FeedError.Unavailable) }), on) {
            assertThat(consumeFirst().content).isEqualTo(FeedNotificationSettingsContent.Loading)
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Unavailable)
            assertThat(on.kept).containsExactly(false)
        }
    }

    @Test
    fun `the account's file read after the first frame decides the section, unless the read answered first`() = runTest {
        val late = FakeFeedAnswerStore(answer = true, isLoaded = false)
        val read = CompletableDeferred<FeedResult<FeedNotificationSettings>>()
        settings(FakeFeedService(notificationSettingsResult = { read.await() }), late) {
            assertThat(consumeFirst().content).isEqualTo(FeedNotificationSettingsContent.Unavailable)
            late.isLoaded.value = true
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loading)
            read.complete(FeedResult.Success(everyone))
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loaded(everyone))
        }
        val beaten = FakeFeedAnswerStore(answer = false, isLoaded = false)
        settings(FakeFeedService(notificationSettingsResult = { FeedResult.Success(everyone) }), beaten) {
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loaded(everyone))
            beaten.isLoaded.value = true
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loaded(everyone))
        }
    }

    @Test
    fun `a read that failed while the file was still being read leaves a section shown later with Retry, never waiting`() = runTest {
        val late = FakeFeedAnswerStore(answer = true, isLoaded = false)
        var result: FeedResult<FeedNotificationSettings> = FeedResult.Failure(FeedError.Transport)
        settings(FakeFeedService(notificationSettingsResult = { result }), late) {
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Unavailable)
            late.isLoaded.value = true
            val shown = settled()
            assertThat(shown.content).isEqualTo(FeedNotificationSettingsContent.Failed)
            result = FeedResult.Success(everyone)
            shown.eventSink(FeedNotificationSettingsEvent.Retry)
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Loaded(everyone))
        }
    }

    @Test
    fun `a failed read leaves a hidden section hidden and keeps nothing`() = runTest {
        val answers = FakeFeedAnswerStore(answer = false)
        settings(FakeFeedService(notificationSettingsResult = { FeedResult.Failure(FeedError.Server(500)) }), answers) {
            assertThat(consumeFirst().content).isEqualTo(FeedNotificationSettingsContent.Unavailable)
            assertThat(settled().content).isEqualTo(FeedNotificationSettingsContent.Unavailable)
            assertThat(answers.kept).isEmpty()
        }
    }

    private suspend fun TestScope.settings(
        service: FakeFeedService,
        answers: FakeFeedAnswerStore = FakeFeedAnswerStore(answer = true),
        block: suspend Settling<FeedNotificationSettingsState>.() -> Unit,
    ) {
        FeedNotificationSettingsPresenter(service, answers, backgroundScope).test { Settling(this, this@settings).block() }
    }
}
