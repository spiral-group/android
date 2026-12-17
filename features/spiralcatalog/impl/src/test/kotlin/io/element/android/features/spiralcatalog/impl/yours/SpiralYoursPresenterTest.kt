/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.threads.ThreadListItem
import io.element.android.libraries.matrix.api.room.threads.ThreadListItemEvent
import io.element.android.libraries.matrix.api.room.threads.ThreadListPaginationStatus
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.threads.FakeThreadsListService
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.Optional
import kotlin.time.Duration.Companion.milliseconds

/**
 * I7 row 22, «Yours» (§ 1.5, iOS `InteractivePostCatalogScreenViewModel` `load`/`rebuild`/`item(from:)`): the person's generation threads
 * from the DMs with their agents, newest activity first, in four states, and where a row goes. Which root is a request, and the room it
 * names, is Rust's (P-7 (a), `spiral_post_request_room_name`, SDK spiral.30): the fake answers as the vectors «request_room_name» do, and
 * the presenter shows what it answers.
 */
class SpiralYoursPresenterTest {
    private val here = RoomId("!group:server.org")
    private val annDm = RoomId("!ann-dm:server.org")
    private val bobDm = RoomId("!bob-dm:server.org")

    /** Every shipped language's request body, as the app hands them to Rust: the vectors' «Android's formats». */
    private val formats = listOf("Interactive post for «%1\$s»", "Інтерактивний пост для «%1\$s»", "Интерактивный пост для «%1\$s»")

    private val readBack = mutableListOf<Pair<String, List<String>>>()

    /** Rust's readings, from the vectors «request_room_name» («an English root, Android's formats», «a Ukrainian root…», «an empty name is none»). */
    private val rust = FakeSpiralPostArtifacts(
        requestRoomNameResult = { text, given ->
            readBack += text to given
            when (text) {
                "Interactive post for «Група»" -> "Група"
                "Інтерактивний пост для «Сім'я»" -> "Сім'я"
                "Interactive post for «A «B» C»" -> "A «B» C"
                // «Interactive post for «»», and any text no format holds
                else -> null
            }
        },
    )

    private val navigator = RecordingNavigator()
    private val client = FakeMatrixClient()
    private val starting = MutableStateFlow(false)
    private val snackbar = SnackbarDispatcher()

    private fun presenter(dms: SpiralYoursDms = SpiralYoursDms { Result.success(listOf(annDm, bobDm)) }) = SpiralYoursPresenter(
        publishRoomId = here,
        dms = dms,
        client = client,
        artifacts = rust,
        formats = { formats },
        navigator = navigator,
        starting = starting,
        snackbarDispatcher = snackbar,
    )

    private fun givenDm(roomId: RoomId, threads: FakeThreadsListService) {
        client.givenGetRoomResult(roomId, FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = roomId), threadsListService = threads))
    }

    @Test
    fun `lists the request threads of every agent DM, newest activity first, each for the room Rust reads from its root`() = runTest {
        givenDm(
            annDm,
            endedList(
                thread("ann1", "Interactive post for «Група»", at = 100, latestAt = 500),
                thread("ann2", "Hello", at = 300),
            ),
        )
        givenDm(
            bobDm,
            endedList(
                thread("bob1", "Інтерактивний пост для «Сім'я»", at = 200),
                thread("bob2", "Interactive post for «»", at = 900, latestAt = 950),
            ),
        )

        presenter().test {
            val states = consumeItemsUntilPredicate { it.content is YoursContent.Threads }
            // Nothing found is never shown on the way to the list
            assertThat(states.map { it.content }).doesNotContain(YoursContent.Empty)
            val threads = (states.last().content as YoursContent.Threads).threads
            assertThat(threads.map { it.threadId }).containsExactly(threadId("ann1"), threadId("bob1")).inOrder()
            assertThat(threads.map { it.dmRoomId }).containsExactly(annDm, bobDm).inOrder()
            assertThat(threads.map { it.madeForRoom }).containsExactly("Група", "Сім'я").inOrder()
            // Its latest event, else its root
            assertThat(threads.map { it.lastActivity }).containsExactly(500L, 200L).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
        // Every root goes to Rust as written, with every shipped language's format
        val roots = readBack.map { it.first }
        assertThat(roots).containsAtLeast("Interactive post for «Група»", "Hello", "Інтерактивний пост для «Сім'я»", "Interactive post for «»")
        assertThat(readBack.map { it.second }.distinct()).containsExactly(formats)
    }

    @Test
    fun `the room a row names is Rust's reading of its root, as Rust gives it`() = runTest {
        givenDm(annDm, endedList(thread("ann1", "Interactive post for «A «B» C»", at = 100)))
        presenter(dms = { Result.success(listOf(annDm)) }).test {
            assertThat(awaitThreads().single().madeForRoom).isEqualTo("A «B» C")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `reads two pages of each DM's threads, and no more of a list that has ended`() = runTest {
        var annPages = 0
        var bobPages = 0
        val annStatus = MutableStateFlow<ThreadListPaginationStatus>(MORE)
        val bobStatus = MutableStateFlow<ThreadListPaginationStatus>(MORE)
        givenDm(
            annDm,
            FakeThreadsListService(
                items = MutableStateFlow(listOf(thread("ann1", "Interactive post for «Група»", at = 100))),
                paginationStatus = annStatus,
                paginate = {
                    annPages++
                    Result.success(Unit)
                },
            ),
        )
        givenDm(
            bobDm,
            FakeThreadsListService(
                items = MutableStateFlow(listOf(thread("bob1", "Інтерактивний пост для «Сім'я»", at = 200))),
                paginationStatus = bobStatus,
                paginate = {
                    bobPages++
                    bobStatus.value = END
                    Result.success(Unit)
                },
            ),
        )

        presenter().test {
            awaitThreads()
            consumeItemsUntilTimeout()
            assertThat(annPages).isEqualTo(2)
            assertThat(bobPages).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `placeholders show until the threads are read`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val items = MutableStateFlow<List<ThreadListItem>>(emptyList())
        val status = MutableStateFlow<ThreadListPaginationStatus>(MORE)
        givenDm(
            annDm,
            FakeThreadsListService(
                items = items,
                paginationStatus = status,
                paginate = {
                    // The first page comes when the server answers
                    answer.await()
                    items.value = listOf(thread("ann1", "Interactive post for «Група»", at = 100))
                    status.value = END
                    Result.success(Unit)
                },
            ),
        )
        presenter(dms = { Result.success(listOf(annDm)) }).test {
            assertThat(awaitItem().content).isEqualTo(YoursContent.Loading)
            assertThat(consumeItemsUntilTimeout().map { it.content }).containsNoneOf(YoursContent.Empty, YoursContent.Failed)
            answer.complete(Unit)
            assertThat(awaitThreads().map { it.threadId }).containsExactly(threadId("ann1"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `rows that reach the list after its read returned never follow a flash of the empty state`() = runTest {
        val items = MutableStateFlow<List<ThreadListItem>>(emptyList())
        val status = MutableStateFlow<ThreadListPaginationStatus>(MORE)
        givenDm(
            annDm,
            FakeThreadsListService(
                items = items,
                paginationStatus = status,
                paginate = {
                    status.value = END
                    // As the SDK's diff listener: the page's rows reach the list on another dispatcher, after the read has returned
                    backgroundScope.launch {
                        delay(100.milliseconds)
                        items.value = listOf(thread("ann1", "Interactive post for «Група»", at = 100))
                    }
                    Result.success(Unit)
                },
            ),
        )
        presenter(dms = { Result.success(listOf(annDm)) }).test {
            val shown = consumeItemsUntilPredicate { it.content is YoursContent.Threads }.map { it.content }
            assertThat(shown).doesNotContain(YoursContent.Empty)
            assertThat(shown.last()).isInstanceOf(YoursContent.Threads::class.java)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `DMs with no request thread show the empty state`() = runTest {
        givenDm(annDm, endedList(thread("ann1", "Hello", at = 100)))
        givenDm(bobDm, endedList())
        presenter().test {
            assertThat(awaitContent { it != YoursContent.Loading }).isEqualTo(YoursContent.Empty)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a person without an agent DM sees the empty state`() = runTest {
        presenter(dms = { Result.success(emptyList()) }).test {
            assertThat(awaitContent { it != YoursContent.Loading }).isEqualTo(YoursContent.Empty)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a read that leaves nothing shows Failed, never the empty state, and Retry reads again`() = runTest {
        val status = MutableStateFlow<ThreadListPaginationStatus>(MORE)
        var reads = 0
        val items = MutableStateFlow<List<ThreadListItem>>(emptyList())
        // The rows the second read brings
        val withRows = FakeThreadsListService(items = items, paginationStatus = status, paginate = {
            reads++
            if (reads == 1) {
                Result.failure(IllegalStateException("offline"))
            } else {
                items.value = listOf(thread("ann1", "Interactive post for «Група»", at = 100))
                status.value = END
                Result.success(Unit)
            }
        })
        givenDm(annDm, withRows)

        presenter(dms = { Result.success(listOf(annDm)) }).test {
            val failed = awaitState { it.content != YoursContent.Loading }
            assertThat(failed.content).isEqualTo(YoursContent.Failed)
            failed.eventSink(SpiralYoursEvent.Retry)
            assertThat(awaitThreads().map { it.threadId }).containsExactly(threadId("ann1"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `one DM that can't be read keeps the threads of the others`() = runTest {
        givenDm(
            annDm,
            FakeThreadsListService(
                items = MutableStateFlow(emptyList()),
                paginationStatus = MutableStateFlow(MORE),
                paginate = { Result.failure(IllegalStateException("offline")) },
            ),
        )
        givenDm(bobDm, endedList(thread("bob1", "Інтерактивний пост для «Сім'я»", at = 200)))
        presenter().test {
            val shown = awaitContent { it != YoursContent.Loading }
            assertThat(shown).isInstanceOf(YoursContent.Threads::class.java)
            assertThat((shown as YoursContent.Threads).threads.map { it.threadId }).containsExactly(threadId("bob1"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `agents' DMs that can't be read show Failed, never the empty state, and Retry reads them again`() = runTest {
        var reads = 0
        givenDm(annDm, endedList(thread("ann1", "Interactive post for «Група»", at = 100)))
        val dms = SpiralYoursDms {
            reads++
            if (reads == 1) Result.failure(IllegalStateException("offline")) else Result.success(listOf(annDm))
        }
        presenter(dms = dms).test {
            val failed = awaitState { it.content != YoursContent.Loading }
            assertThat(failed.content).isEqualTo(YoursContent.Failed)
            failed.eventSink(SpiralYoursEvent.Retry)
            assertThat(awaitThreads().map { it.threadId }).containsExactly(threadId("ann1"))
            assertThat(reads).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a thread that moves while Yours shows takes its new place`() = runTest {
        val items = MutableStateFlow(
            listOf(
                thread("ann1", "Interactive post for «Група»", at = 100, latestAt = 500),
                thread("ann2", "Інтерактивний пост для «Сім'я»", at = 200, latestAt = 300),
            ),
        )
        givenDm(annDm, FakeThreadsListService(items = items, paginationStatus = MutableStateFlow(END)))
        presenter(dms = { Result.success(listOf(annDm)) }).test {
            assertThat(awaitThreads().map { it.threadId }).containsExactly(threadId("ann1"), threadId("ann2")).inOrder()
            // The SDK keeps the list current: the agent answered in the second thread
            items.value = listOf(
                thread("ann1", "Interactive post for «Група»", at = 100, latestAt = 500),
                thread("ann2", "Інтерактивний пост для «Сім'я»", at = 200, latestAt = 800),
            )
            val moved = consumeItemsUntilPredicate { (it.content as? YoursContent.Threads)?.threads?.first()?.threadId == threadId("ann2") }
            assertThat((moved.last().content as YoursContent.Threads).threads.map { it.threadId })
                .containsExactly(threadId("ann2"), threadId("ann1"))
                .inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a row opens its thread in its DM, over the catalogue's room, where its post is published`() = runTest {
        givenDm(annDm, endedList(thread("ann1", "Interactive post for «Група»", at = 100)))
        presenter(dms = { Result.success(listOf(annDm)) }).test {
            val state = awaitState { it.content is YoursContent.Threads }
            state.eventSink(SpiralYoursEvent.Open((state.content as YoursContent.Threads).threads.single()))
            consumeItemsUntilTimeout()
            assertThat(navigator.opened).containsExactly(Triple(annDm, threadId("ann1"), here))
            assertThat(navigator.newOnes).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Describe a new one starts a new thread, with no seed`() = runTest {
        presenter(dms = { Result.success(emptyList()) }).test {
            awaitItem().eventSink(SpiralYoursEvent.DescribeNew)
            consumeItemsUntilTimeout()
            assertThat(navigator.newOnes).isEqualTo(1)
            assertThat(navigator.opened).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a new thread's start shows its progress over «Yours», where it was asked, until it ends`() = runTest {
        presenter(dms = { Result.success(emptyList()) }).test {
            assertThat(awaitState { it.content is YoursContent.Empty }.isStarting).isFalse()
            starting.value = true
            assertThat(awaitState { it.isStarting }.isStarting).isTrue()
            starting.value = false
            assertThat(awaitState { !it.isStarting }.isStarting).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an agent DM the person accepts later is read once joined, with no placeholders on the way`() = runTest {
        // Its invite not accepted yet: not joined, so nothing to read
        val annInfo = MutableStateFlow<Optional<RoomInfo>>(Optional.of(aRoomInfo(id = annDm, currentUserMembership = CurrentUserMembership.INVITED)))
        client.getRoomInfoFlowLambda = { id -> if (id == annDm) annInfo else flowOf(Optional.empty()) }
        presenter(dms = { Result.success(listOf(annDm)) }).test {
            awaitState { it.content is YoursContent.Empty }
            // The person's own Start on the invite
            givenDm(annDm, endedList(thread("ann1", "Interactive post for «Група»", at = 100)))
            annInfo.value = Optional.of(aRoomInfo(id = annDm, currentUserMembership = CurrentUserMembership.JOINED))
            val states = consumeItemsUntilPredicate { it.content is YoursContent.Threads }
            assertThat(states.map { it.content }).doesNotContain(YoursContent.Loading)
            assertThat((states.last().content as YoursContent.Threads).threads.map { it.threadId }).containsExactly(threadId("ann1"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a start that fails is told over «Yours», not left for the room under the catalogue`() = runTest {
        presenter(dms = { Result.success(emptyList()) }).test {
            awaitState { it.content is YoursContent.Empty }
            val failed = SnackbarMessage(CommonStrings.error_unknown)
            snackbar.post(failed)
            assertThat(awaitState { it.snackbarMessage != null }.snackbarMessage).isEqualTo(failed)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<SpiralYoursState>.awaitState(predicate: (SpiralYoursState) -> Boolean) =
        consumeItemsUntilPredicate(predicate = predicate).last()

    private suspend fun TurbineTestContext<SpiralYoursState>.awaitContent(predicate: (YoursContent) -> Boolean) =
        awaitState { predicate(it.content) }.content

    private suspend fun TurbineTestContext<SpiralYoursState>.awaitThreads() =
        (awaitContent { it is YoursContent.Threads } as YoursContent.Threads).threads
}

private val MORE = ThreadListPaginationStatus.Idle(hasMoreToLoad = true)
private val END = ThreadListPaginationStatus.Idle(hasMoreToLoad = false)

/** A DM's thread list holding [threads], read to its end by the first page. */
private fun endedList(vararg threads: ThreadListItem): FakeThreadsListService {
    val status = MutableStateFlow<ThreadListPaginationStatus>(MORE)
    return FakeThreadsListService(
        items = MutableStateFlow(threads.toList()),
        paginationStatus = status,
        paginate = {
            status.value = END
            Result.success(Unit)
        },
    )
}

private fun threadId(name: String) = ThreadId("\$$name")

/** A thread whose root says [root] at [at]; its latest event at [latestAt], when it has one. */
private fun thread(name: String, root: String, at: Long, latestAt: Long? = null) = ThreadListItem(
    rootEvent = event("\$$name", root, at, isOwn = true),
    latestEvent = latestAt?.let { event("\$$name-latest", "A draft", it, isOwn = false) },
    numberOfReplies = if (latestAt == null) 0 else 1,
)

private fun event(id: String, text: String, at: Long, isOwn: Boolean) = ThreadListItemEvent(
    eventId = EventId(id),
    senderId = if (isOwn) UserId("@alice:server.org") else UserId("@assistant-ann:server.org"),
    senderProfile = ProfileDetails.Unavailable,
    isOwn = isOwn,
    content = MessageContent(body = text, inReplyTo = null, isEdited = false, threadInfo = null, type = TextMessageType(text, null)),
    timestamp = at,
)

private class RecordingNavigator : SpiralYoursNavigator {
    val opened = mutableListOf<Triple<RoomId, ThreadId, RoomId>>()
    var newOnes = 0

    override fun openThread(dmRoomId: RoomId, threadId: ThreadId, publishRoomId: RoomId) {
        opened += Triple(dmRoomId, threadId, publishRoomId)
    }

    override fun describeNew() {
        newOnes++
    }
}
