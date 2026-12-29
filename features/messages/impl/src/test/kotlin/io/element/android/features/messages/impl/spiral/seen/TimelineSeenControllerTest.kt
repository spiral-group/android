/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.seen

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.TimelineController
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemReadMarkerModel
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.ReceiptType
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.FakeRoomLeaveWork
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.preferences.test.InMemorySessionPreferencesStore
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** The presenter-side rules of "New", the receipts and the opening (W3 § 3, A15 § 11.1). Rows here are written oldest first. */
class TimelineSeenControllerTest {
    @Test
    fun `leaving sends one FULLY_READ for the newest seen row`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2), row(3))
        h.controller.onAtEnd(false)
        h.onScreen(2)
        assertThat(h.sent).containsExactly("read $2")
        h.sent.clear()
        h.controller.stop()
        runCurrent()
        // The read receipt went already
        assertThat(h.sent).containsExactly("fully_read $2")
    }

    @Test
    fun `leaving an unread chat sends nothing`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2))
        h.controller.stop()
        runCurrent()
        assertThat(h.sent).isEmpty()
    }

    @Test
    fun `the room waits for the chat's work from its start, which ends after the receipts of leaving`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2))
        val (roomId, work) = h.leaveWork.registered.single()
        assertThat(roomId).isEqualTo(h.room.roomId)
        h.onScreen(2)
        assertThat(work.isActive).isTrue()
        h.controller.stop()
        assertThat(work.isActive).isTrue()
        runCurrent()
        assertThat(work.isCompleted).isTrue()
        assertThat(h.controller.isRunning).isFalse()
        assertThat(h.sent).contains("fully_read $2")
    }

    @Test
    fun `a failed FULLY_READ is retried once`() = runTest {
        val h = Harness(this, fullyRead = "$1", failFullyRead = true)
        h.build(row(1), row(2))
        h.controller.onAtEnd(false)
        h.onScreen(2)
        h.sent.clear()
        h.controller.stop()
        runCurrent()
        assertThat(h.sent.filter { it.startsWith("fully_read") }).containsExactly("fully_read $2", "fully_read $2")
    }

    @Test
    fun `recreation starts a new visit`() = runTest {
        val first = Harness(this, fullyRead = "$1")
        first.build(row(1), marker(), row(2))
        // A new node, a new controller: its first load adds nothing and "New" stands where the SDK put it
        val second = Harness(this, fullyRead = "$1")
        assertThat(second.build(row(1), marker(), row(2)).ids()).containsExactly("$1", "M", "$2").inOrder()
        assertThat(second.controller.state.value.hasNewBelow).isFalse()
    }

    @Test
    fun `backgrounding ends the visit - the row that arrives meanwhile is New, and the list opens at it`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), marker(), row(2))
        h.controller.onOpeningPlaced(isAwayFromEnd = false)
        h.onScreen(2)
        h.sent.clear()
        h.foreground.givenIsInForeground(false)
        runCurrent()
        // What was read is seen: the receipts go, and "New" above it goes
        assertThat(h.sent).containsExactly("read all", "fully_read $2").inOrder()
        assertThat(h.shown().ids()).containsExactly("$1", "$2").inOrder()
        // A row comes while away, at the end: it is New when the person comes back
        h.build(row(1), row(2), row(3))
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.AtRow(UniqueId("row-3")))
    }

    @Test
    fun `the room page on top - an arrival is New and the visit isn't ended`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2))
        h.onScreen(2)
        h.sent.clear()
        h.controller.onNodePaused()
        h.build(row(1), row(2), row(3))
        assertThat(h.sent).isEmpty()
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.AtRow(UniqueId("row-3")))
    }

    @Test
    fun `a row watched arriving takes no New`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1))
        assertThat(h.build(row(1), marker(), row(2)).ids()).containsExactly("$1", "$2").inOrder()
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
    }

    @Test
    fun `own message keeps a standing New`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), marker(), row(2))
        assertThat(h.build(row(1), marker(), row(2), row(3, mine = true)).ids()).containsExactly("$1", "M", "$2", "$3").inOrder()
    }

    @Test
    fun `own message from another device scrolls nothing, and is seen`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2))
        h.controller.onAtEnd(false)
        h.build(row(1), row(2), row(3, mine = true))
        // Not a row from someone else: no dot
        assertThat(h.controller.state.value.hasNewBelow).isFalse()
    }

    @Test
    fun `a row from someone else below the screen puts the dot on, the end takes it off`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1))
        h.controller.onAtEnd(false)
        h.build(row(1), row(2))
        assertThat(h.controller.state.value.hasNewBelow).isTrue()
        h.controller.onAtEnd(true)
        assertThat(h.controller.state.value.hasNewBelow).isFalse()
    }

    @Test
    fun `limited sync re-arms New and holds FULLY_READ`() = runTest {
        val h = Harness(this, fullyRead = "$2", unread = 0)
        h.build(row(1), row(2))
        h.onScreen(2)
        h.sent.clear()
        // The timeline is cleared and refilled with new ids: what lay between was never loaded
        h.build(row(30), row(31))
        h.onScreen(31)
        assertThat(h.sent).isEmpty()
        h.controller.stop()
        runCurrent()
        assertThat(h.sent).isEmpty()
    }

    @Test
    fun `opening - at the marker when it is loaded`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 1)
        h.build(row(1), marker(), row(2))
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.AtRow(MARKER_ID))
        h.controller.onOpeningPlaced(isAwayFromEnd = true)
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
        assertThat(h.controller.state.value.hasNewBelow).isTrue()
    }

    @Test
    fun `opening - nothing unread opens at the end`() = runTest {
        val h = Harness(this, fullyRead = "$2", unread = 0)
        h.build(row(1), row(2))
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
    }

    @Test
    fun `opening - the marker above the rows loads pages of 100 until it is placed`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 3, timestamp = Result.success(1001))
        h.timeline.paginateLambda = {
            h.pages++
            Result.success(false)
        }
        h.build(row(5), row(6))
        runCurrent()
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.LoadingRows)
        assertThat(h.controller.holdsBackPagination()).isTrue()
        assertThat(h.timeline.paginatePageSizes).containsExactly(100)
        // The page brings the marker
        h.build(row(1), marker(), row(5), row(6))
        runCurrent()
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.AtRow(MARKER_ID))
        assertThat(h.pages).isEqualTo(1)
    }

    @Test
    fun `opening - gives up after 5 pages, opens at the end, and the newest row then reads it`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 3, timestamp = Result.success(1001))
        h.timeline.paginateLambda = {
            h.pages++
            Result.success(false)
        }
        h.build(row(5), row(6))
        advanceTimeBy(1_000L * 6)
        assertThat(h.pages).isEqualTo(5)
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
        // Before giving up nothing passed what lies above; now the newest row allows it
        h.onScreen(6)
        assertThat(h.sent).contains("read all")
    }

    @Test
    fun `opening - a loader after 500 ms, and giving up after 4 s more`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 3, timestamp = Result.success(1001))
        h.timeline.paginateLambda = { Result.success(false) }
        // Pages that bring no build wait for one: the time runs out first
        h.timing = TimelineSeenController.Timing(pageBuildWait = kotlin.time.Duration.INFINITE)
        h.build(row(5), row(6))
        advanceTimeBy(499)
        assertThat(h.controller.state.value.isLoaderShown).isFalse()
        advanceTimeBy(2)
        assertThat(h.controller.state.value.isLoaderShown).isTrue()
        advanceTimeBy(4_000)
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
        assertThat(h.controller.state.value.isLoaderShown).isFalse()
    }

    @Test
    fun `opening - an error opens at the end`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 3, timestamp = Result.success(1001))
        h.timeline.paginateLambda = { Result.failure(IllegalStateException("offline")) }
        h.build(row(5), row(6))
        runCurrent()
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
    }

    @Test
    fun `opening - a link wins`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 3, timestamp = Result.success(1001))
        h.timeline.paginateLambda = { Result.success(false) }
        h.build(row(5), row(6))
        h.controller.onFocusRequested(EventId("$6"))
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
        assertThat(h.controller.holdsBackPagination()).isFalse()
    }

    @Test
    fun `opening - m fully_read on a row-less event before the rows opens at the end`() = runTest {
        val h = Harness(this, fullyRead = "\$reaction", unread = 1, timestamp = Result.success(2003))
        h.build(row(2), row(5), row(6))
        runCurrent()
        // The lookup placed it among the rows: nothing above, and "New" stands above the first row after it
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.AtRow(SPIRAL_MARKER_ID))
        assertThat(h.shown().ids()).containsExactly("$2", "M", "$5", "$6").inOrder()
    }

    @Test
    fun `no receipt before the opening is settled`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 1)
        h.build(row(1), marker(), row(2))
        h.onScreen(2)
        assertThat(h.sent).isEmpty()
    }

    @Test
    fun `receipt type follows Share presence`() = runTest {
        val h = Harness(this, fullyRead = "$1", isSharingPresence = false)
        h.build(row(1), row(2), row(3))
        h.onScreen(2)
        assertThat(h.sent).contains("read_private $2")
    }

    @Test
    fun `newest row marks the timeline read, an older one sends its receipt`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2), row(3, echo = true))
        h.controller.onAtEnd(false)
        h.onScreen(1)
        h.onScreen(3)
        // A local echo stands for the server row before it, the newest: the whole timeline is read
        assertThat(h.sent).containsExactly("read $1", "read all").inOrder()
    }

    @Test
    fun `at the end with nothing New, m fully_read follows once`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2))
        h.onScreen(2)
        h.onScreen(2)
        assertThat(h.sent.filter { it.startsWith("fully_read") }).containsExactly("fully_read $2")
    }

    @Test
    fun `thread, pinned, focused - no seen rows, upstream receipts kept`() = runTest {
        val thread = Harness(this, fullyRead = "$1", mode = Timeline.Mode.Thread(A_THREAD_ID))
        assertThat(thread.controller.isTracking).isFalse()
        val rows = listOf(row(1), marker(), row(2))
        assertThat(thread.build(*rows.toTypedArray())).isEqualTo(rows)
        assertThat(thread.sent).isEmpty()
        thread.controller.stop()
        runCurrent()
        // Nothing runs for it, so nothing is left behind by a thread that is never stopped
        assertThat(thread.leaveWork.registered).isEmpty()
        assertThat(thread.controller.isRunning).isFalse()
        // A detached timeline of the room keeps the SDK's marker
        val live = Harness(this, fullyRead = "$1")
        live.build(row(1))
        assertThat(live.build(row(1), marker(), row(2), isLive = false).ids()).containsExactly("$1", "M", "$2").inOrder()
    }

    @Test
    fun `detached to live switch adds nothing`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1))
        h.controller.onAtEnd(false)
        h.build(row(7), row(8), isLive = false)
        h.build(row(1), row(2))
        assertThat(h.controller.state.value.hasNewBelow).isFalse()
    }

    @Test
    fun `agent's echo of my tool change is no one's row`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1))
        h.controller.onAtEnd(false)
        val echo = aTimelineItemEvent(
            eventId = EventId("$2"),
            senderId = UserId("@assistant-me:server"),
            content = SpiralToolRowContent(ToolsRow(lines = emptyList(), isByYou = true), agentName = "Me", isState = true),
        ).copy(id = UniqueId("row-2"), sentTimeMillis = CAME_BACK_AT + 2)
        h.build(row(1), echo)
        assertThat(h.controller.state.value.hasNewBelow).isFalse()
    }

    @Test
    fun `rows that came after the last build - the end of a visit and leaving never read to the end`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1))
        h.controller.onAtEnd(false)
        // My own message, sent elsewhere, is the newest row and seen
        h.build(row(1), row(2, mine = true))
        // Another screen covers the chat: builds stop, and a message comes that the person never saw
        h.cover()
        h.messageCame("$3")
        h.foreground.givenIsInForeground(false)
        runCurrent()
        h.controller.stop()
        runCurrent()
        assertThat(h.sent.filter { it.endsWith(" all") }).isEmpty()
        assertThat(h.sent.first()).isEqualTo("read $2")
    }

    @Test
    fun `a message newer than the rows built, with no build yet - leaving never reads to the end`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1))
        h.controller.onAtEnd(false)
        h.build(row(1), row(2, mine = true))
        // A message came; the build that brings it hasn't reached the rows (cancelled, or still running)
        h.messageCame("$3")
        h.leave()
        assertThat(h.sent.filter { it.endsWith(" all") }).isEmpty()
        assertThat(h.sent).contains("read $2")
    }

    @Test
    fun `the newest row on screen reads to the end only when nothing came since the build`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2))
        h.messageCame("$3")
        h.onScreen(2)
        assertThat(h.sent).contains("read $2")
        assertThat(h.sent).doesNotContain("read all")
        h.build(row(1), row(2), row(3))
        h.onScreen(3)
        assertThat(h.sent).contains("read all")
    }

    // A game's move has no item in the SDK's timeline: only its latest event tells of it

    @Test
    fun `a move watched on the newest post - leaving reads it too`() = runTest {
        val h = readToTheEnd()
        h.moveCame()
        h.leave()
        assertThat(h.readReceipts()).containsExactly("read all")
    }

    @Test
    fun `a move that came before the chat was opened - a stay with the newest post on screen reads it too`() = runTest {
        val h = Harness(this, fullyRead = "$2")
        h.build(row(1), row(2))
        h.moveCame()
        h.onScreen(2)
        assertThat(h.sent).containsExactly("read $2")
        h.leave()
        assertThat(h.sent).containsExactly("read $2", "read all").inOrder()
    }

    @Test
    fun `a move watched before the app goes to the background - the end of the visit reads it too`() = runTest {
        val h = readToTheEnd()
        h.moveCame()
        h.toBackground()
        assertThat(h.readReceipts()).containsExactly("read all")
    }

    @Test
    fun `a move watched before another screen covers the chat - leaving from under it reads it too`() = runTest {
        val h = readToTheEnd()
        h.moveCame()
        h.cover()
        h.leaveFromUnder()
        assertThat(h.readReceipts()).containsExactly("read all")
    }

    @Test
    fun `a move that came under another screen - leaving keeps it unread`() = runTest {
        val h = readToTheEnd()
        h.cover()
        h.moveCame()
        h.leaveFromUnder()
        assertThat(h.readReceipts()).isEmpty()
    }

    @Test
    fun `a move that came under another screen - a stay with the chat back in front reads it`() = runTest {
        val h = readToTheEnd()
        h.cover()
        h.moveCame()
        h.controller.onNodeResumed()
        h.onScreen(2)
        assertThat(h.readReceipts()).isEmpty()
        h.leave()
        assertThat(h.readReceipts()).containsExactly("read all")
    }

    @Test
    fun `a move watched in the chat - the next look at the newest post reads it, the chat still in front`() = runTest {
        val h = readToTheEnd()
        h.clock.epochMillisResult += h.timing.watchedAfter.inWholeMilliseconds
        h.moveCame()
        h.onScreen(2)
        advanceTimeBy(h.timing.itemWait * 2)
        assertThat(h.readReceipts()).containsExactly("read all")
    }

    // A link to another chat brings the app back with this one in front for a moment, on its way there

    @Test
    fun `a move that came in the background - the chat in front for a moment only keeps it unread`() = runTest {
        val h = readToTheEnd()
        h.toBackground()
        h.sent.clear()
        h.moveCame()
        h.passInFront()
        assertThat(h.readReceipts()).isEmpty()
    }

    @Test
    fun `a message that came in the background, its row late - the chat in front for a moment only keeps it unread`() = runTest {
        val h = readToTheEnd()
        h.toBackground()
        h.sent.clear()
        h.messageCame("$3", hasItem = false)
        h.passInFront()
        assertThat(h.readReceipts()).isEmpty()
    }

    @Test
    fun `a message that comes as the person leaves, its row late - leaving keeps it unread`() = runTest {
        val h = readToTheEnd()
        h.messageCame("$3", hasItem = false)
        h.controller.onVisible(VisibleRows(UniqueId("row-2"), isMarkerOnScreenOrBelow = true))
        h.leave(meanwhile = { h.itemOf("$3") })
        assertThat(h.readReceipts()).isEmpty()
    }

    @Test
    fun `a move that came in the background - leaving keeps it unread`() = runTest {
        val h = readToTheEnd()
        h.toBackground()
        h.sent.clear()
        h.moveCame()
        h.leaveFromUnder()
        assertThat(h.readReceipts()).isEmpty()
    }

    @Test
    fun `a message and then a move, not built yet - neither the screen nor leaving reads to the end`() = runTest {
        val h = Harness(this, fullyRead = "$1")
        h.build(row(1), row(2))
        h.messageCame("$3")
        h.moveCame()
        h.onScreen(2)
        h.leave()
        assertThat(h.readReceipts()).containsExactly("read $2")
    }

    @Test
    fun `a message and then a move under another screen - neither leaving nor the rows of before read them`() = runTest {
        val h = readToTheEnd()
        h.cover()
        h.messageCame("$3")
        h.moveCame()
        // Back in front, the screen still tells of the rows built before it was covered
        h.controller.onNodeResumed()
        h.onScreen(2)
        h.cover()
        h.leaveFromUnder()
        assertThat(h.readReceipts()).isEmpty()
    }

    @Test
    fun `a focused event above New holds the receipts until the person scrolls away from it`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 1)
        h.controller.onFocusRequested(EventId("$5"))
        h.build(row(1), marker(), row(2), row(3), row(4), row(5))
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
        h.controller.onFocusFound()
        // "New" above the screen: what lies between wasn't read
        h.controller.onVisible(VisibleRows(UniqueId("row-5"), isMarkerOnScreenOrBelow = false))
        runCurrent()
        assertThat(h.sent).isEmpty()
        h.controller.onMoved()
        h.controller.onVisible(VisibleRows(UniqueId("row-4"), isMarkerOnScreenOrBelow = false))
        runCurrent()
        assertThat(h.sent).contains("read $4")
    }

    @Test
    fun `a focus whose scroll a drag interrupted - the next scroll lets it go`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 1)
        h.controller.onFocusRequested(EventId("$5"))
        h.build(row(1), marker(), row(2), row(3), row(4), row(5))
        // Found in the rows; the scroll to it, and its render, never finished
        h.controller.onFocusFound()
        h.controller.onVisible(VisibleRows(UniqueId("row-3"), isMarkerOnScreenOrBelow = false))
        runCurrent()
        assertThat(h.sent).isEmpty()
        h.controller.onMoved()
        h.controller.onVisible(VisibleRows(UniqueId("row-4"), isMarkerOnScreenOrBelow = false))
        runCurrent()
        assertThat(h.sent).contains("read $4")
    }

    @Test
    fun `a focus that never appears - failed, in a thread - holds nothing back`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 1)
        h.controller.onFocusRequested(EventId("\$elsewhere"))
        h.build(row(1), marker(), row(2), row(5))
        h.controller.onVisible(VisibleRows(UniqueId("row-5"), isMarkerOnScreenOrBelow = false))
        runCurrent()
        assertThat(h.sent).isEmpty()
        // The presenter clears it on a failure, its dialog's OK, and a thread elsewhere
        h.controller.onFocusCleared()
        h.controller.onVisible(VisibleRows(UniqueId("row-2"), isMarkerOnScreenOrBelow = false))
        runCurrent()
        assertThat(h.sent).contains("read $2")
    }

    @Test
    fun `jumping to live ends a focus`() = runTest {
        val h = Harness(this, fullyRead = "$1", unread = 1)
        h.controller.onFocusRequested(EventId("$5"))
        h.build(row(1), marker(), row(2), row(5))
        h.controller.onFocusCleared()
        h.controller.onVisible(VisibleRows(UniqueId("row-5"), isMarkerOnScreenOrBelow = false))
        runCurrent()
        assertThat(h.sent).isNotEmpty()
    }

    @Test
    fun `opening - a lookup that doesn't answer decides as a failed one after 2 s`() = runTest {
        val h = Harness(this, fullyRead = "\$unloaded", unread = 1, timestamp = null)
        h.timeline.paginateLambda = { Result.success(false) }
        h.build(row(5), row(6))
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Undecided)
        advanceTimeBy(2_001)
        // Above the rows, the side that passes nothing: the rows are loaded first
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.LoadingRows)
    }

    @Test
    fun `opening - a late answer of the lookup still places New`() = runTest {
        // m.fully_read on a reaction among the rows, learnt only after 3 s
        val h = Harness(this, fullyRead = "\$reaction", unread = 1, timestamp = Result.success(CAME_BACK_AT + 3), timestampAfter = 3_000)
        h.timeline.paginateLambda = { Result.success(false) }
        h.timing = TimelineSeenController.Timing(pageBuildWait = kotlin.time.Duration.INFINITE, loadingLimit = 10.seconds)
        h.build(row(2), row(5), row(6))
        advanceTimeBy(2_001)
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.LoadingRows)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.AtRow(SPIRAL_MARKER_ID))
        assertThat(h.shown().ids()).containsExactly("$2", "M", "$5", "$6").inOrder()
    }

    @Test
    fun `opening - a new m fully_read with a row doesn't wait for the old lookup`() = runTest {
        val h = Harness(this, fullyRead = "\$unloaded", unread = 1, timestamp = null)
        h.build(row(5), row(6))
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Undecided)
        h.fullyReadEventIdFlow.value = EventId("$5")
        runCurrent()
        assertThat(h.controller.state.value.opening).isEqualTo(SeenOpening.Settled)
    }

    @Test
    fun `m fully_read on an event not loaded, whose time can't be learned, is held - never sent behind it`() = runTest {
        // It may be a reaction newer than every row: the lookup failed and the timeline's start isn't reached
        val h = Harness(this, fullyRead = "\$reaction", unread = 0)
        h.build(row(30), row(31))
        h.onScreen(31)
        h.controller.stop()
        runCurrent()
        assertThat(h.sent.filter { it.startsWith("fully_read") }).isEmpty()
        assertThat(h.sent).isNotEmpty()
    }

    /** The chat in front with its newest post read. */
    private suspend fun TestScope.readToTheEnd() = Harness(this, fullyRead = "$1").apply {
        build(row(1), row(2))
        onScreen(2)
        assertThat(readReceipts()).containsExactly("read all")
        sent.clear()
    }

    private class Harness(
        private val scope: TestScope,
        fullyRead: String?,
        unread: Long = 0,
        timestamp: Result<Long>? = Result.failure(IllegalStateException("No such event")),
        /** How long the lookup takes, in ms. */
        timestampAfter: Long = 0,
        isSharingPresence: Boolean = true,
        failFullyRead: Boolean = false,
        mode: Timeline.Mode = Timeline.Mode.Live,
    ) {
        val sent = mutableListOf<String>()
        var pages = 0

        /** What the SDK's timeline has now, oldest first, and its latest event, which may have no item: the last build's, until more comes. */
        private val sdkItems = MutableStateFlow<List<MatrixTimelineItem>>(emptyList())
        private var sdkLatest: String? = null
        val fullyReadEventIdFlow = MutableStateFlow(fullyRead?.let(::EventId))
        val timeline = FakeTimeline(
            mode = mode,
            fullyReadEventIdFlow = fullyReadEventIdFlow,
            timelineItems = sdkItems,
            getLatestEventIdResult = { Result.success(sdkLatest?.let(::EventId)) },
            markAsReadResult = { type ->
                sent += "${type.label()} all"
                Result.success(Unit)
            },
            sendReadReceiptLambda = { eventId, type ->
                sent += "${type.label()} ${eventId.value}"
                if (failFullyRead && type == ReceiptType.FULLY_READ) Result.failure(IllegalStateException("down")) else Result.success(Unit)
            },
        )
        val baseRoom = FakeBaseRoom(
            initialRoomInfo = aRoomInfo(numUnreadMessages = unread),
            // Null: the lookup never answers
            eventTimestampResult = {
                delay(timestampAfter)
                timestamp ?: awaitCancellation()
            },
        )
        val room = FakeJoinedRoom(liveTimeline = timeline, baseRoom = baseRoom)
        val foreground = FakeAppForegroundStateService()
        val leaveWork = FakeRoomLeaveWork()
        val clock = FakeSystemClock(epochMillisResult = CAME_BACK_AT)
        var timing = TimelineSeenController.Timing()
        var output: List<TimelineItem> = emptyList()
        var builtLatest: String? = null
        private var input: List<TimelineItem> = emptyList()
        private var isLiveInput = true
        val controller: TimelineSeenController by lazy {
            TimelineSeenController(
                room = room,
                timelineController = TimelineController(room, timeline, scope.backgroundScope, scope.testCoroutineDispatchers()),
                sessionPreferencesStore = InMemorySessionPreferencesStore(isSendPublicReadReceiptsEnabled = isSharingPresence),
                foreground = foreground,
                roomLeaveWork = leaveWork,
                clock = clock,
                sessionCoroutineScope = scope.backgroundScope,
                repass = { output = controller.process(input, isLiveInput, builtLatest) },
                timing = timing,
            ).apply { onNodeResumed() }
        }

        private fun ReceiptType.label() = when (this) {
            ReceiptType.READ -> "read"
            ReceiptType.READ_PRIVATE -> "read_private"
            ReceiptType.FULLY_READ -> "fully_read"
        }

        /** Rows oldest first; the build gives them newest first, as upstream's. What comes out, oldest first. */
        suspend fun build(vararg rows: TimelineItem, isLive: Boolean = true): List<TimelineItem> {
            input = rows.toList().asReversed()
            isLiveInput = isLive
            if (isLive) {
                val eventIds = rows.mapNotNull { (it as? TimelineItem.Event)?.eventId }
                builtLatest = eventIds.lastOrNull()?.value
                sdkLatest = builtLatest
                sdkItems.value = eventIds.map(::sdkItem)
            }
            output = controller.process(input, isLive, builtLatest)
            scope.runCurrent()
            return output.asReversed()
        }

        private fun sdkItem(eventId: EventId) = MatrixTimelineItem.Event(UniqueId(eventId.value), anEventTimelineItem(eventId = eventId))

        /** A message the SDK's timeline has, and no build yet. */
        fun messageCame(eventId: String, hasItem: Boolean = true) {
            if (hasItem) itemOf(eventId)
            sdkLatest = eventId
        }

        /** The timeline's item of a message: it comes a moment after the SDK's latest event tells of it. */
        fun itemOf(eventId: String) {
            sdkItems.value += sdkItem(EventId(eventId))
        }

        /** A game's move: the SDK has it, and its timeline has no item of it. */
        fun moveCame() {
            sdkLatest = "\$move"
        }

        /** Another screen over the chat, after a stay in it. */
        fun cover() {
            clock.epochMillisResult += timing.watchedAfter.inWholeMilliseconds
            controller.onNodePaused()
            scope.runCurrent()
        }

        /** The app comes back with the chat in front, and another room replaces it at once. */
        fun passInFront() {
            foreground.givenIsInForeground(true)
            controller.onNodeResumed()
            onScreen(2)
            clock.epochMillisResult += timing.watchedAfter.inWholeMilliseconds / 2
            controller.onNodePaused()
            leaveFromUnder()
        }

        /** The node pauses with the activity, before the app counts as in the background. */
        fun toBackground() {
            cover()
            foreground.givenIsInForeground(false)
            scope.advanceTimeBy(timing.itemWait * 2)
        }

        /** Back from the chat in front: its node pauses and is destroyed in one go. */
        fun leave(meanwhile: () -> Unit = {}) {
            clock.epochMillisResult += timing.watchedAfter.inWholeMilliseconds
            controller.onNodePaused()
            leaveFromUnder(meanwhile)
        }

        fun leaveFromUnder(meanwhile: () -> Unit = {}) {
            controller.stop()
            scope.runCurrent()
            meanwhile()
            scope.advanceTimeBy(timing.itemWait * 2)
        }

        /** What was sent but for m.fully_read. */
        fun readReceipts() = sent.filterNot { it.startsWith("fully_read") }

        /** The last rows out, oldest first, a repass included. */
        fun shown(): List<TimelineItem> = output.asReversed()

        fun onScreen(n: Int) {
            controller.onVisible(VisibleRows(UniqueId("row-$n"), isMarkerOnScreenOrBelow = true))
            scope.runCurrent()
        }
    }

    private fun List<TimelineItem>.ids(): List<String> = map {
        when (it) {
            is TimelineItem.Event -> it.eventId?.value ?: it.id.value
            is TimelineItem.Virtual -> if (it.model == TimelineItemReadMarkerModel) "M" else it.id.value
            is TimelineItem.GroupedEvents -> it.id.value
        }
    }

    private companion object {
        const val CAME_BACK_AT = 2000L
        val MARKER_ID = UniqueId("sdk-marker")
        val SPIRAL_MARKER_ID = UniqueId("spiral_read_marker")

        /** A row from someone else, `$n`, sent n ms after the visit began: watched when it arrives at the end with the chat in front. */
        fun row(n: Int, mine: Boolean = false, echo: Boolean = false): TimelineItem.Event = aTimelineItemEvent(
            eventId = EventId("$$n"),
            isMine = mine || echo,
            senderId = if (mine || echo) A_SESSION_ID else UserId("@other:server"),
        ).copy(id = UniqueId("row-$n"), eventId = if (echo) null else EventId("$$n"), sentTimeMillis = CAME_BACK_AT + n)

        fun marker() = TimelineItem.Virtual(MARKER_ID, TimelineItemReadMarkerModel)
    }
}
