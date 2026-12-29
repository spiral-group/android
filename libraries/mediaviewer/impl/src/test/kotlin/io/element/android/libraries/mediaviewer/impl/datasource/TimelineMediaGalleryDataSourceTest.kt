/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.datasource

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.filesize.FakeFileSizeFormatter
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.media.ThumbnailInfo
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.TimelineException
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.FormattedBody
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.matrix.api.timeline.item.event.toEventOrTransactionId
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_UNIQUE_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.matrix.ui.components.A_BLUR_HASH
import io.element.android.libraries.matrix.ui.media.contentvalidation.NoopContentValidationState
import io.element.android.libraries.matrix.ui.media.contentvalidation.NoopEventContentValidationCache
import io.element.android.libraries.mediaviewer.api.MediaInfo
import io.element.android.libraries.mediaviewer.impl.model.GroupedMediaItems
import io.element.android.libraries.mediaviewer.impl.model.MediaItem
import io.element.android.libraries.mediaviewer.impl.model.aMediaItemImage
import io.element.android.libraries.mediaviewer.test.util.FileExtensionExtractorWithoutValidation
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy // AGENT-PLATFORM
import kotlinx.coroutines.test.runCurrent // AGENT-PLATFORM
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class TimelineMediaGalleryDataSourceTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `test - not started TimelineMediaGalleryDataSource emits no events`() = runTest {
        val fakeTimeline = FakeTimeline()
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(
                createTimelineResult = { Result.success(fakeTimeline) },
                roomCoroutineScope = backgroundScope,
            )
        )
        sut.groupedMediaItemsFlow().test {
            // Also, loadMore and deleteItem should be no-op
            sut.loadMore(Timeline.PaginationDirection.BACKWARDS)
            sut.deleteItem(AN_EVENT_ID)
            expectNoEvents()
        }
    }

    @Test
    fun `test - getLastData should return the previous emitted data`() {
        val fakeTimeline = FakeTimeline()
        runTest {
            val sut = createTimelineMediaGalleryDataSource(
                room = FakeJoinedRoom(
                    createTimelineResult = { Result.success(fakeTimeline) },
                    roomCoroutineScope = backgroundScope,
                )
            )
            sut.start(backgroundScope)
            assertThat(sut.getLastData()).isEqualTo(AsyncData.Uninitialized)
            sut.groupedMediaItemsFlow().test {
                assertThat(awaitItem().isLoading()).isTrue()
                assertThat(sut.getLastData().isLoading()).isTrue()
                assertThat(awaitItem()).isEqualTo(
                    AsyncData.Success(
                        GroupedMediaItems(
                            imageAndVideoItems = persistentListOf(),
                            fileItems = persistentListOf(),
                        )
                    )
                )
                assertThat(sut.getLastData().isSuccess()).isTrue()
                // Also test that starting again should have no effect
                sut.start(backgroundScope)
            }
        }
        // Ensure that the timeline has been closed on flow completion
        assertThat(fakeTimeline.closeCounter).isEqualTo(1)
    }

    @Test
    fun `test - load more should call the timeline paginate method`() = runTest {
        val paginateLambdaRecorder =
            lambdaRecorder<Timeline.PaginationDirection, Result<Boolean>> { _ ->
                Result.success(true)
            }
        val fakeTimeline = FakeTimeline().apply {
            paginateLambda = paginateLambdaRecorder
        }
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(
                createTimelineResult = { Result.success(fakeTimeline) },
                roomCoroutineScope = backgroundScope,
            )
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            skipItems(2)
            sut.loadMore(Timeline.PaginationDirection.BACKWARDS)
            paginateLambdaRecorder.assertions().isCalledOnce().with(value(Timeline.PaginationDirection.BACKWARDS))
        }
    }

    // AGENT-PLATFORM: the page being loaded already asks for the next one itself; only a page that failed offers Retry (the staging walk, 2026-12-24)
    @Test
    fun `test - more asked for while a page is loading is no failure, a page that failed is`() = runTest {
        var answer: Result<Boolean> = Result.failure(TimelineException.CannotPaginate)
        val fakeTimeline = FakeTimeline().apply { paginateLambda = { answer } }
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(createTimelineResult = { Result.success(fakeTimeline) }, roomCoroutineScope = backgroundScope)
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().first { it.isSuccess() }
        assertThat(sut.loadMore(Timeline.PaginationDirection.BACKWARDS).isSuccess).isTrue()
        answer = Result.failure(AN_EXCEPTION)
        assertThat(sut.loadMore(Timeline.PaginationDirection.BACKWARDS).exceptionOrNull()).isEqualTo(AN_EXCEPTION)
    }

    @Test
    fun `test - delete item should call the timeline redact method`() = runTest {
        val redactEventLambdaRecorder =
            lambdaRecorder<EventOrTransactionId, String?, Result<Unit>> { _, _ ->
                Result.success(Unit)
            }
        val fakeTimeline = FakeTimeline().apply {
            redactEventLambda = redactEventLambdaRecorder
        }
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(
                createTimelineResult = { Result.success(fakeTimeline) },
                roomCoroutineScope = backgroundScope,
            )
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            skipItems(2)
            sut.deleteItem(AN_EVENT_ID)
            redactEventLambdaRecorder.assertions().isCalledOnce().with(
                value(AN_EVENT_ID.toEventOrTransactionId()),
                value(null),
            )
        }
    }

    @Test
    fun `test - failing to load timeline should emit an error`() = runTest {
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(
                createTimelineResult = { Result.failure(AN_EXCEPTION) },
                roomCoroutineScope = backgroundScope,
            )
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            assertThat(awaitItem().isLoading()).isTrue()
            assertThat(sut.getLastData().isLoading()).isTrue()
            assertThat(awaitItem()).isEqualTo(
                AsyncData.Failure<GroupedMediaItems>(AN_EXCEPTION)
            )
        }
    }

    // AGENT-PLATFORM: Retry after a first load that failed reads the timeline again (W10 § 6.3)
    @Test
    fun `test - a restart after a failed first load tries the timeline again`() = runTest {
        var attempts = 0
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(
                createTimelineResult = {
                    attempts++
                    Result.failure(AN_EXCEPTION)
                },
                roomCoroutineScope = backgroundScope,
            )
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            assertThat(awaitItem().isLoading()).isTrue()
            assertThat(awaitItem()).isEqualTo(AsyncData.Failure<GroupedMediaItems>(AN_EXCEPTION))
            // Two taps on Retry: one more read
            sut.restart(backgroundScope)
            sut.restart(backgroundScope)
            assertThat(awaitItem().isLoading()).isTrue()
            assertThat(awaitItem()).isEqualTo(AsyncData.Failure<GroupedMediaItems>(AN_EXCEPTION))
        }
        assertThat(attempts).isEqualTo(2)
    }

    // AGENT-PLATFORM: a Retry while the timeline is being read starts no second read beside it (review of A16-1)
    @Test
    fun `test - a restart while the timeline is read starts nothing more`() = runTest {
        var attempts = 0
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(
                createTimelineResult = {
                    attempts++
                    Result.success(FakeTimeline())
                },
                roomCoroutineScope = backgroundScope,
            )
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            assertThat(awaitItem().isLoading()).isTrue()
            awaitItem()
            sut.restart(backgroundScope)
            sut.restart(backgroundScope)
            this@runTest.runCurrent()
            expectNoEvents()
        }
        assertThat(attempts).isEqualTo(1)
    }

    // AGENT-PLATFORM: Media and files opened again in the same visit of the chat (the staging walk, 2026-12-24)
    @Test
    fun `test - the shared timeline outlives the screen that opened it, and ends with the room`() = runTest {
        val paginate = lambdaRecorder<Timeline.PaginationDirection, Result<Boolean>> { Result.success(true) }
        val timeline = FakeTimeline().apply { paginateLambda = paginate }
        var attempts = 0
        val roomScope = CoroutineScope(coroutineContext + Job())
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(
                createTimelineResult = {
                    attempts++
                    Result.success(timeline)
                },
                roomCoroutineScope = roomScope,
            )
        )
        val firstVisit = Job()
        sut.start(CoroutineScope(coroutineContext + firstVisit))
        sut.groupedMediaItemsFlow().first { it.isSuccess() }
        firstVisit.cancel()
        advanceTimeBy(100)
        assertThat(timeline.closeCounter).isEqualTo(0)

        // Opened again: the known items at once, no loading, and older ones still come
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            assertThat(awaitItem().isSuccess()).isTrue()
            this@runTest.advanceTimeBy(100)
            expectNoEvents()
        }
        assertThat(sut.isReady).isTrue()
        assertThat(sut.loadMore(Timeline.PaginationDirection.BACKWARDS).isSuccess).isTrue()
        paginate.assertions().isCalledOnce()
        assertThat(attempts).isEqualTo(1)

        roomScope.cancel()
        advanceTimeBy(100)
        assertThat(timeline.closeCounter).isEqualTo(1)
    }

    // AGENT-PLATFORM: left before its first page came, it isn't loading for ever at the next opening
    @Test
    fun `test - the shared timeline comes though the screen that asked for it left before`() = runTest {
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(createTimelineResult = { Result.success(FakeTimeline()) }, roomCoroutineScope = backgroundScope)
        )
        val firstVisit = Job()
        sut.start(CoroutineScope(coroutineContext + firstVisit))
        firstVisit.cancel()
        assertThat(sut.groupedMediaItemsFlow().first { it.isSuccess() }.isSuccess()).isTrue()
    }

    // AGENT-PLATFORM: a viewer's own timeline is nobody else's
    @Test
    fun `test - a focused timeline is closed with its screen`() = runTest {
        val timeline = FakeTimeline()
        val room = FakeJoinedRoom(createTimelineResult = { Result.success(timeline) }, roomCoroutineScope = backgroundScope)
        val sut = createTimelineMediaGalleryDataSource(
            room = room,
            mediaTimeline = FocusedMediaTimeline(room = room, eventId = AN_EVENT_ID, onlyPinnedEvents = false, initialMediaItem = aMediaItemImage()),
        )
        val screen = Job()
        sut.start(CoroutineScope(coroutineContext + screen))
        advanceTimeBy(100)
        assertThat(timeline.closeCounter).isEqualTo(0)
        screen.cancel()
        advanceTimeBy(100)
        assertThat(timeline.closeCounter).isEqualTo(1)
    }

    @Test
    fun `test - failing to load a focused timeline keeps the item that was opened`() = runTest {
        val room = FakeJoinedRoom(
            createTimelineResult = { Result.failure(AN_EXCEPTION) },
            roomCoroutineScope = backgroundScope,
        )
        val initialMediaItem = aMediaItemImage()
        val sut = createTimelineMediaGalleryDataSource(
            room = room,
            mediaTimeline = FocusedMediaTimeline(
                room = room,
                eventId = AN_EVENT_ID,
                onlyPinnedEvents = false,
                initialMediaItem = initialMediaItem,
            ),
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            val item = awaitItem()
            assertThat(item.isSuccess()).isTrue()
            assertThat(item.dataOrNull()?.imageAndVideoItems).contains(initialMediaItem)
            expectNoEvents()
        }
        assertThat(sut.getLastData().isFailure()).isFalse()
    }

    // AGENT-PLATFORM: a focused viewer keeps its item, and says the timeline couldn't be read (review of A16-1)
    @Test
    fun `test - failing to load a focused timeline says why, and a restart clears it`() = runTest {
        var attempts = 0
        val room = FakeJoinedRoom(
            createTimelineResult = {
                attempts++
                Result.failure(AN_EXCEPTION)
            },
            roomCoroutineScope = backgroundScope,
        )
        val sut = createTimelineMediaGalleryDataSource(
            room = room,
            mediaTimeline = FocusedMediaTimeline(room = room, eventId = AN_EVENT_ID, onlyPinnedEvents = false, initialMediaItem = aMediaItemImage()),
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            assertThat(awaitItem().isSuccess()).isTrue()
            sut.readFailure.test {
                assertThat(expectMostRecentItem() ?: awaitItem()).isEqualTo(AN_EXCEPTION)
            }
            cancelAndIgnoreRemainingEvents()
        }
        sut.restart(backgroundScope)
        assertThat(sut.readFailure.value).isNull()
        // The restart reads the timeline a second time, and says why again when it fails again
        sut.readFailure.test {
            assertThat(awaitItem()).isNull()
            assertThat(awaitItem()).isEqualTo(AN_EXCEPTION)
        }
        assertThat(attempts).isEqualTo(2)
    }

    @Test
    fun `test - when timeline emits new data, the flow emits the data`() = runTest {
        val timelineItems = MutableStateFlow<List<MatrixTimelineItem>>(emptyList())
        val fakeTimeline = FakeTimeline(
            timelineItems = timelineItems,
        )
        val sut = createTimelineMediaGalleryDataSource(
            room = FakeJoinedRoom(
                createTimelineResult = { Result.success(fakeTimeline) },
                roomCoroutineScope = backgroundScope,
            )
        )
        sut.start(backgroundScope)
        sut.groupedMediaItemsFlow().test {
            assertThat(awaitItem().isLoading()).isTrue()
            assertThat(sut.getLastData().isLoading()).isTrue()
            assertThat(awaitItem()).isEqualTo(
                AsyncData.Success(
                    GroupedMediaItems(
                        imageAndVideoItems = persistentListOf(),
                        fileItems = persistentListOf(),
                    )
                )
            )
            timelineItems.emit(
                listOf(
                    MatrixTimelineItem.Event(
                        uniqueId = A_UNIQUE_ID,
                        event = anEventTimelineItem(
                            content = aMessageContent(
                                messageType = ImageMessageType(
                                    filename = "body.jpg",
                                    caption = "body.jpg caption",
                                    formattedCaption = FormattedBody(MessageFormat.HTML, "formatted"),
                                    source = MediaSource("url"),
                                    info = ImageInfo(
                                        height = 10L,
                                        width = 5L,
                                        mimetype = MimeTypes.Jpeg,
                                        size = 888L,
                                        thumbnailInfo = ThumbnailInfo(
                                            height = 10L,
                                            width = 5L,
                                            mimetype = MimeTypes.Jpeg,
                                            size = 111L,
                                        ),
                                        thumbnailSource = MediaSource("url_thumbnail"),
                                        blurhash = A_BLUR_HASH,
                                    )
                                )
                            )
                        ),
                    )
                )
            )
            assertThat(awaitItem()).isEqualTo(
                AsyncData.Success(
                    GroupedMediaItems(
                        imageAndVideoItems = persistentListOf(
                            MediaItem.Image(
                                id = A_UNIQUE_ID,
                                eventId = AN_EVENT_ID,
                                mediaInfo = MediaInfo(
                                    filename = "body.jpg",
                                    fileSize = 888L,
                                    caption = "body.jpg caption",
                                    htmlCaption = "formatted",
                                    mimeType = MimeTypes.Jpeg,
                                    formattedFileSize = "888 Bytes",
                                    fileExtension = "jpg",
                                    senderId = A_USER_ID,
                                    senderName = "alice",
                                    senderAvatar = null,
                                    dateSent = "0 Day false",
                                    dateSentFull = "0 Full false",
                                    sentTimeMillis = 0L, // AGENT-PLATFORM
                                    waveform = null,
                                    duration = null
                                ),
                                mediaSource = MediaSource("url"),
                                thumbnailSource = MediaSource("url_thumbnail"),
                                blurHash = A_BLUR_HASH,
                                validationState = noopValidationState,
                            )
                        ),
                        fileItems = persistentListOf()
                    )
                )
            )
        }
    }
}

private val noopValidationState = NoopContentValidationState()

internal fun TestScope.createTimelineMediaGalleryDataSource(
    room: JoinedRoom = FakeJoinedRoom(
        liveTimeline = FakeTimeline(),
    ),
    mediaTimeline: MediaTimeline? = null,
): TimelineMediaGalleryDataSource {
    return TimelineMediaGalleryDataSource(
        room = room,
        mediaTimeline = mediaTimeline ?: LiveMediaTimeline(room),
        timelineMediaItemsFactory = createTimelineMediaItemsFactory(),
        mediaItemsPostProcessor = MediaItemsPostProcessor(),
    )
}

fun TestScope.createTimelineMediaItemsFactory() = TimelineMediaItemsFactory(
    dispatchers = testCoroutineDispatchers(),
    virtualItemFactory = VirtualItemFactory(
        dateFormatter = FakeDateFormatter(),
    ),
    eventItemFactory = EventItemFactory(
        fileSizeFormatter = FakeFileSizeFormatter(),
        fileExtensionExtractor = FileExtensionExtractorWithoutValidation(),
        dateFormatter = FakeDateFormatter(),
        contentValidationCache = NoopEventContentValidationCache(noopValidationState),
    )
)
