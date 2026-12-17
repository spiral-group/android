/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.api.RoomToolsBannerEvent
import io.element.android.features.roomtools.api.RoomToolsBannerState
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.rest.ToolsApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.PublicTool
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsBannerItem
import io.element.android.libraries.agents.api.tools.ToolsSeedAgent
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.agents.test.FakeToolsTimelineEvent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.MembershipChange
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.RoomMembershipContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemDebugInfoProvider
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.aTimelineItemDebugInfo
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.testCoroutineDispatchers
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/**
 * The banner's presenter: what it gives the SDK's rules and what it does with their answer. The rules themselves (which tools show, the
 * departures, the re-joins) are proven by the SDK's vectors (banner-*, seedRejoin-*, newestServerTime-*) and on a device.
 */
class RoomToolsBannerPresenterTest {
    private val me = UserId("@me:matrix.org")
    private val nova = "@assistant-nova:matrix.org"
    private val items = MutableStateFlow<List<MatrixTimelineItem>>(emptyList())
    private var seedResult: suspend () -> AgentPlatformResult<okhttp3.ResponseBody> = { seedBody() }
    private var seedReads = 0
    private val clock = FakeSystemClock(epochMillisResult = 5_000)

    /** What the rules were given, each call. */
    private val windows = mutableListOf<List<String>>()
    private val seeds = mutableListOf<Pair<List<ToolsSeedAgent>, Long>>()
    private val floors = mutableListOf<Long?>()
    private var bannerItems = listOf<ToolsBannerItem>()
    private var rejoins = listOf<String>()
    private val seedOfRead = listOf(ToolsSeedAgent(nova, "@a:matrix.org", emptyList()))

    // Redacted memberships whose member state the store won't read, from the next one asked
    private var unreadableMemberships = 0
    private val rules = FakeRoomToolsRules(
        redactedMembershipResult = { eventId, userId, ts ->
            if (unreadableMemberships > 0) {
                unreadableMemberships--
                Result.failure(IllegalStateException("store unavailable"))
            } else {
                Result.success(FakeToolsTimelineEvent("""{"redacted_membership":"$eventId","user":"$userId"}""", ts))
            }
        },
        parseRoomToolsResult = { body -> RoomToolsRead(A_ROOM_ID, persistentListOf()).takeIf { body == SEED_BODY } },
        seedResult = { seedOfRead },
        bannerResult = { events, seed, at ->
            windows += events.map { (it as FakeToolsTimelineEvent).rawJson }
            seeds += seed to at
            bannerItems
        },
        seedRejoinsResult = { _, _, floor ->
            floors += floor
            rejoins
        },
    )

    @Test
    fun `every sent event of the window goes to the rules in its order, its JSON as it is where the rules read it, whoever sent it`() = runTest {
        items.value = listOf(
            tools(1, sender = nova, ts = 100),
            message(2, sender = "@bob:matrix.org", ts = 150),
            membership(3, nova, MembershipChange.KICKED, ts = 200),
            membership(4, "@bob:matrix.org", MembershipChange.JOINED, ts = 250),
            fallback(5, sender = nova, ts = 300),
            fallback(6, sender = "@eve:matrix.org", ts = 350),
        )
        test { await ->
            await()
            assertThat(windows.last()).containsExactly(
                toolsJson(nova, 100),
                """{"origin_server_ts":150}""",
                memberJson(nova, 200),
                // Every membership and stand-in as it is, whoever's: the rules say what counts
                memberJson("@bob:matrix.org", 250),
                fallbackJson(nova, 300),
                fallbackJson("@eve:matrix.org", 350),
            ).inOrder()
        }
    }

    @Test
    fun `a membership the timeline redacted live goes to the banner as the SDK reads it from the member state, an agent's or a person's`() =
        runTest {
            items.value = listOf(
                redactedMembership(1, nova, MembershipChange.LEFT, ts = 200),
                redactedMembership(2, "@bob:matrix.org", MembershipChange.LEFT, ts = 250),
            )
            test { await ->
                await()
                assertThat(rules.redactedMemberships).containsExactly(Triple("\$e1", nova, 200L), Triple("\$e2", "@bob:matrix.org", 250L)).inOrder()
                assertThat(windows.last()).containsExactly(
                    """{"redacted_membership":"${'$'}e1","user":"$nova"}""",
                    """{"redacted_membership":"${'$'}e2","user":"@bob:matrix.org"}""",
                ).inOrder()
            }
        }

    @Test
    fun `a redacted membership the store couldn't read goes unsettled, never as no membership, and is asked again on the next diff`() =
        runTest {
            unreadableMemberships = Int.MAX_VALUE
            items.value = listOf(redactedMembership(1, nova, MembershipChange.LEFT, ts = 200))
            test { await ->
                await()
                assertThat(windows.last()).containsExactly("""{"unsettled_membership":"${'$'}e1","user":"$nova"}""")
                // Asked again at every read while the store fails, never kept as an answer
                val askedWhileFailing = rules.redactedMemberships.size
                assertThat(rules.redactedMemberships.distinct()).containsExactly(Triple("\$e1", nova, 200L))
                unreadableMemberships = 0
                items.value += message(2, sender = "@bob:matrix.org", ts = 250)
                await()
                assertThat(rules.redactedMemberships.size).isGreaterThan(askedWhileFailing)
                assertThat(windows.last()).containsExactly(
                    """{"redacted_membership":"${'$'}e1","user":"$nova"}""",
                    """{"origin_server_ts":250}""",
                ).inOrder()
            }
            // The stand-ins lent to the reads were closed once the next read began
            assertThat(rules.timelineEvents.filter { "unsettled_membership" in it.rawJson }.all { it.isClosed }).isTrue()
        }

    @Test
    fun `the banner is the rules' items, with the seed of the read and the phone's time it started`() = runTest {
        bannerItems = listOf(item("a"))
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            assertThat(await().items).containsExactly(item("a"))
            assertThat(seeds.last()).isEqualTo(seedOfRead to 5_000L)
        }
    }

    @Test
    fun `a seed that failed, or that the rules can't read, leaves the timeline alone`() = runTest {
        seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(403)) }
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            await()
            assertThat(seeds.map { it.first }.distinct()).containsExactly(emptyList<ToolsSeedAgent>())
        }
        seedResult = { AgentPlatformResult.Success("<html>".toResponseBody(JSON)) }
        test { await ->
            await()
            assertThat(seeds.map { it.first }.distinct()).containsExactly(emptyList<ToolsSeedAgent>())
        }
    }

    @Test
    fun `an event that leaves the window is closed, every event is closed when the banner goes, and none is used after`() = runTest {
        items.value = listOf(tools(1, sender = nova, ts = 100), message(2, sender = "@bob:matrix.org", ts = 150))
        test { await ->
            await()
            items.value = listOf(message(2, sender = "@bob:matrix.org", ts = 150))
            await()
            assertThat(rules.timelineEvents.filter { it.isClosed }.map { it.rawJson }).containsExactly(toolsJson(nova, 100))
        }
        assertThat(rules.timelineEvents).isNotEmpty()
        assertThat(rules.timelineEvents.all { it.isClosed }).isTrue()
    }

    @Test
    fun `the selection stays on its tool when the list changes, and a tap moves to the next and wraps`() = runTest {
        bannerItems = listOf(item("a"), item("b"))
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            val first = await()
            assertThat(first.selectedId).isEqualTo("a")
            first.eventSink(RoomToolsBannerEvent.Rotate)
            assertThat(await().selectedId).isEqualTo("b")
            bannerItems = listOf(item("c"), item("a"), item("b"))
            items.value = items.value + tools(2, sender = nova, ts = 500)
            val grown = await()
            assertThat(grown.selectedId).isEqualTo("b")
            grown.eventSink(RoomToolsBannerEvent.Rotate)
            assertThat(await().selectedId).isEqualTo("c")
        }
    }

    @Test
    fun `a timeline that is reset to nothing doesn't blank the banner`() = runTest {
        bannerItems = listOf(item("a"))
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            assertThat(await().isVisible).isTrue()
            items.value = emptyList()
            assertThat(await().isVisible).isTrue()
        }
    }

    @Test
    fun `a local agent's re-join is read again once, by its event id, above the window's newest time when the first read started`() = runTest {
        // Rule A9b, as iOS: the first window's joins are covered, its newest server time is the floor
        rejoins = listOf("\$old")
        items.value = listOf(tools(1, sender = nova, ts = 100), membership(2, nova, MembershipChange.JOINED, ts = 2_000))
        test { await ->
            await()
            assertThat(seedReads).isEqualTo(1)
            assertThat(floors.first()).isNull()
            // A kick and re-add: the rules name a join no read covered
            rejoins = listOf("\$old", "\$back")
            items.value = items.value + membership(3, nova, MembershipChange.JOINED, ts = 3_000)
            await()
            assertThat(seedReads).isEqualTo(2)
            assertThat(floors.last()).isEqualTo(2_000L)
            // The same join again asks nothing more
            items.value = items.value + message(4, sender = "@bob:matrix.org", ts = 4_000)
            await()
            assertThat(seedReads).isEqualTo(2)
        }
    }

    @Test
    fun `the first read waits for a window with a server time, and its floor is that window's newest time`() = runTest {
        test { await ->
            await()
            // A cold open: nothing loaded yet, so no floor and no read
            assertThat(seedReads).isEqualTo(0)
            items.value = listOf(tools(1, sender = nova, ts = 100), message(2, sender = "@bob:matrix.org", ts = 700))
            await()
            assertThat(seedReads).isEqualTo(1)
            // The next window is asked for re-joins above the first read's floor
            items.value = items.value + message(3, sender = "@bob:matrix.org", ts = 900)
            await()
            assertThat(floors.last()).isEqualTo(700L)
        }
    }

    @Test
    fun `a re-join's failed read is tried again, and a forbidden one is given up until a new re-join`() = runTest {
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            await()
            assertThat(seedReads).isEqualTo(1)
            seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(503)) }
            rejoins = listOf("\$back")
            items.value = items.value + membership(2, nova, MembershipChange.JOINED, ts = 2_000)
            await()
            assertThat(seedReads).isEqualTo(2)
            // Again after 2 s, then after 8 s more, when it answers
            delay(1_500)
            assertThat(seedReads).isEqualTo(3)
            seedResult = { seedBody() }
            delay(10_000)
            await()
            assertThat(seedReads).isEqualTo(4)
            assertThat(seeds.last().first).isEqualTo(seedOfRead)
            // A forbidden read is not tried again
            seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(403)) }
            rejoins = listOf("\$back", "\$again")
            items.value = items.value + membership(3, nova, MembershipChange.JOINED, ts = 3_000)
            await()
            delay(60_000)
            await()
            assertThat(seedReads).isEqualTo(5)
        }
    }

    @Test
    fun `a first read that fails at open is tried again after 2 s, and its seed then reaches the banner`() = runTest {
        seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            await()
            assertThat(seedReads).isEqualTo(1)
            assertThat(seeds.last().first).isEmpty()
            seedResult = { seedBody() }
            // The first read started past the debounce; its retry is 2 s after it failed
            delay(1_000)
            assertThat(seedReads).isEqualTo(1)
            await()
            assertThat(seedReads).isEqualTo(2)
            assertThat(seeds.last().first).isEqualTo(seedOfRead)
        }
    }

    @Test
    fun `the first read is tried at most four times, at 0, 2, 8 and 30 s, then the banner is left to the timeline`() = runTest {
        seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            await()
            assertThat(seedReads).isEqualTo(1)
            delay(2_000)
            assertThat(seedReads).isEqualTo(2)
            delay(8_000)
            assertThat(seedReads).isEqualTo(3)
            delay(30_000)
            assertThat(seedReads).isEqualTo(4)
            delay(120_000)
            await()
            assertThat(seedReads).isEqualTo(4)
            assertThat(seeds.map { it.first }.distinct()).containsExactly(emptyList<ToolsSeedAgent>())
        }
    }

    @Test
    fun `a forbidden or gone first read is not tried again`() = runTest {
        for (status in listOf(403, 404)) {
            seedReads = 0
            seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(status)) }
            items.value = listOf(tools(1, sender = nova, ts = 100))
            test { await ->
                await()
                delay(60_000)
                await()
                assertThat(seedReads).isEqualTo(1)
            }
        }
    }

    @Test
    fun `a retry keeps the first window's floor, and its seed carries the time its own attempt started`() = runTest {
        seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            await()
            assertThat(seedReads).isEqualTo(1)
            // A newer window while the first read waits to retry, and the phone's clock moves on
            items.value = items.value + message(2, sender = "@bob:matrix.org", ts = 900)
            clock.epochMillisResult = 9_000
            seedResult = { seedBody() }
            await()
            delay(2_000)
            await()
            assertThat(seedReads).isEqualTo(2)
            assertThat(seeds.last()).isEqualTo(seedOfRead to 9_000L)
            items.value = items.value + message(3, sender = "@bob:matrix.org", ts = 1_500)
            await()
            assertThat(floors.last()).isEqualTo(100L)
        }
    }

    @Test
    fun `a re-join's read during the first read's retries replaces them, and only it lands`() = runTest {
        seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            await()
            assertThat(seedReads).isEqualTo(1)
            // Before the first read's retry at 2 s, a re-join's read goes out and answers
            seedResult = { seedBody() }
            rejoins = listOf("\$back")
            items.value = items.value + membership(2, nova, MembershipChange.JOINED, ts = 2_000)
            await()
            assertThat(seedReads).isEqualTo(2)
            assertThat(seeds.last().first).isEqualTo(seedOfRead)
            // The first read's retries are gone: nothing more is read
            delay(60_000)
            await()
            assertThat(seedReads).isEqualTo(2)
        }
    }

    @Test
    fun `a re-join's read while the first read is still out replaces it, and only the re-join's read lands`() = runTest {
        val first = CompletableDeferred<AgentPlatformResult<okhttp3.ResponseBody>>()
        seedResult = { first.await() }
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            await()
            assertThat(seedReads).isEqualTo(1)
            // The first read hasn't answered when the re-join's window comes; the re-join's read starts later by the phone's clock
            clock.epochMillisResult = 7_000
            seedResult = { seedBody() }
            rejoins = listOf("\$back")
            items.value = items.value + membership(2, nova, MembershipChange.JOINED, ts = 2_000)
            await()
            assertThat(seedReads).isEqualTo(2)
            // The first read answers after it was replaced
            first.complete(seedBody())
            delay(60_000)
            await()
            assertThat(seedReads).isEqualTo(2)
            assertThat(seeds.filter { it.first.isNotEmpty() }.map { it.second }.distinct()).containsExactly(7_000L)
        }
    }

    @Test
    fun `a replaced read that answers anyway changes nothing, so a later window doesn't read the join again`() = runTest {
        // Reads the network finishes whatever happens to their caller. Both answer before anything is checked: a read that can't be
        // cancelled and never answers would keep the test from ending when a check fails
        val first = CompletableDeferred<AgentPlatformResult<okhttp3.ResponseBody>>()
        val rejoin = CompletableDeferred<AgentPlatformResult<okhttp3.ResponseBody>>()
        seedResult = { withContext(NonCancellable) { first.await() } }
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            // Whatever throws in between, both reads answer, so the test fails rather than waiting on them
            try {
                await()
                val readsAtOpen = seedReads
                seedResult = { withContext(NonCancellable) { rejoin.await() } }
                rejoins = listOf("\$back")
                items.value = items.value + membership(2, nova, MembershipChange.JOINED, ts = 2_000)
                await()
                val readsAfterRejoin = seedReads
                // The replaced first read gives up after the re-join's went out: the re-join's read is still the one out
                first.complete(AgentPlatformResult.Failure(AgentPlatformError.Http(403)))
                await()
                items.value = items.value + message(3, sender = "@bob:matrix.org", ts = 3_000)
                await()
                val readsAfterLaterWindow = seedReads
                rejoin.complete(seedBody())
                await()
                assertThat(readsAtOpen).isEqualTo(1)
                assertThat(readsAfterRejoin).isEqualTo(2)
                assertThat(readsAfterLaterWindow).isEqualTo(2)
                assertThat(seeds.last().first).isEqualTo(seedOfRead)
            } finally {
                first.complete(AgentPlatformResult.Failure(AgentPlatformError.Http(403)))
                rejoin.complete(seedBody())
            }
        }
    }

    @Test
    fun `leaving the room stops the first read's retries`() = runTest {
        seedResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }
        items.value = listOf(tools(1, sender = nova, ts = 100))
        test { await ->
            await()
            assertThat(seedReads).isEqualTo(1)
        }
        delay(60_000)
        assertThat(seedReads).isEqualTo(1)
    }

    private suspend fun TestScope.test(block: suspend TurbineTestContext<RoomToolsBannerState>.(suspend () -> RoomToolsBannerState) -> Unit) {
        val presenter = RoomToolsBannerPresenter(
            room = FakeJoinedRoom(baseRoom = FakeBaseRoom(sessionId = me, roomId = A_ROOM_ID), liveTimeline = FakeTimeline(timelineItems = items)),
            client = FakeAgentPlatformClient(tools = SeedToolsApi()),
            rules = rules,
            dispatchers = testCoroutineDispatchers(),
            clock = clock,
        )
        var last: RoomToolsBannerState? = null
        presenter.testWithLifecycleOwner {
            block {
                // Past the debounce; no new item is the last one standing
                delay(1_000)
                val state = try {
                    expectMostRecentItem()
                } catch (_: AssertionError) {
                    checkNotNull(last)
                }
                last = state
                state
            }
        }
    }

    /** The room's read as a suspending call, so that a test can keep it out; the rest is the generated fake's. */
    private inner class SeedToolsApi : ToolsApi by FakeToolsApi() {
        override suspend fun getRoomTools(roomId: String): AgentPlatformResult<okhttp3.ResponseBody> {
            // Counted as it is asked, so a read cancelled in its first virtual millisecond counts too
            seedReads++
            delay(1)
            return seedResult()
        }
    }

    private fun toolsJson(sender: String, ts: Long) =
        """{"type":"com.spiral.tools","sender":"$sender","state_key":"$sender","origin_server_ts":$ts,"content":{"tools":[]}}"""

    private fun fallbackJson(sender: String, ts: Long) =
        """{"type":"com.spiral.tools.changed","sender":"$sender","origin_server_ts":$ts,"content":{"tools":[]}}"""

    private fun memberJson(userId: String, ts: Long) =
        """{"type":"m.room.member","state_key":"$userId","origin_server_ts":$ts,"content":{"membership":"leave"}}"""

    private fun tools(index: Int, sender: String, ts: Long) =
        event(index, sender, StateContent(sender, OtherState.Custom("com.spiral.tools")), ts, toolsJson(sender, ts))

    private fun fallback(index: Int, sender: String, ts: Long) = event(index, sender, UnknownContent, ts, fallbackJson(sender, ts))

    private fun message(index: Int, sender: String, ts: Long) = event(index, sender, aMessageContent(), ts, json = "not read")

    private fun membership(index: Int, userId: String, change: MembershipChange, ts: Long) =
        event(index, userId, RoomMembershipContent(UserId(userId), null, change, null), ts, memberJson(userId, ts))

    /** A membership the timeline redacted live: its JSON is gone. */
    private fun redactedMembership(index: Int, userId: String, change: MembershipChange, ts: Long) =
        event(index, userId, RoomMembershipContent(UserId(userId), null, change, null), ts, json = null)

    private fun event(index: Int, sender: String, content: EventContent, ts: Long, json: String?) = MatrixTimelineItem.Event(
        UniqueId("item-$index"),
        anEventTimelineItem(
            eventId = EventId("\$e$index"),
            isRemote = true,
            sender = UserId(sender),
            timestamp = ts,
            content = content,
            debugInfoProvider = TimelineItemDebugInfoProvider { aTimelineItemDebugInfo(originalJson = json) },
        ),
    )

    private fun item(id: String) = ToolsBannerItem(id, nova, "@a:matrix.org", PublicTool(id, "simplify", "on_message", null, ToolLabel(null)))

    private fun seedBody() = AgentPlatformResult.Success(SEED_BODY.toResponseBody(JSON))

    private companion object {
        const val SEED_BODY = """{"room_id":"!room:matrix.org","agents":[]}"""
        val JSON = "application/json".toMediaType()
    }
}
