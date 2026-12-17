/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.platform

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.core.AgentsEffect
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.core.AgentsRetryTicket
import io.element.android.libraries.agents.api.core.AgentsTicket
import io.element.android.libraries.agents.api.core.FailureCode
import io.element.android.libraries.agents.api.core.ReadOutcome
import io.element.android.libraries.agents.api.core.ReadVerdict
import io.element.android.libraries.feed.api.core.FeedCoreView
import io.element.android.libraries.feed.api.core.FeedEffect
import io.element.android.libraries.feed.api.core.FeedListAnswer
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedListValues
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.core.FeedTicket
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiClient
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSpiralAgentsCore
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSpiralFeedCore
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSpiralPlatformSync
import io.element.android.libraries.platformsync.api.SyncLine
import org.junit.Test
import org.matrix.rustcomponents.sdk.SpiralAgentsEffect
import org.matrix.rustcomponents.sdk.SpiralAgentsOutcome
import org.matrix.rustcomponents.sdk.SpiralAgentsResource
import org.matrix.rustcomponents.sdk.SpiralCounts
import org.matrix.rustcomponents.sdk.SpiralFeedEffect
import org.matrix.rustcomponents.sdk.SpiralFeedList
import org.matrix.rustcomponents.sdk.SpiralFeedListAnswer
import org.matrix.rustcomponents.sdk.SpiralFeedListValues
import org.matrix.rustcomponents.sdk.SpiralFeedListView
import org.matrix.rustcomponents.sdk.SpiralPlatformConfig
import org.matrix.rustcomponents.sdk.SpiralPlatformEffects
import org.matrix.rustcomponents.sdk.SpiralPostState
import org.matrix.rustcomponents.sdk.SpiralPostValues
import org.matrix.rustcomponents.sdk.SpiralSyncStatus
import org.matrix.rustcomponents.sdk.SpiralVerdict
import kotlin.time.Duration.Companion.seconds

class RustSpiralPlatformTest {
    private val feed = FakeFfiSpiralFeedCore()
    private val agents = FakeFfiSpiralAgentsCore()
    private var config: SpiralPlatformConfig? = null
    private var me: String? = null
    private lateinit var sink: SpiralPlatformEffects

    private val platform = RustSpiralPlatform(
        FakeFfiClient(spiralPlatformSyncResult = { config, me, effects ->
            this.config = config
            this.me = me
            sink = effects
            FakeFfiSpiralPlatformSync(feed = feed, agents = agents)
        }),
        me = "@alice:spiral.md",
    )

    @Test
    fun `one sync per client, over the platform's address, for its own account`() {
        val first = platform.open("https://spiral.md/")
        assertThat(platform.open("https://other.invalid/")).isSameInstanceAs(first)
        assertThat(config?.baseUrl).isEqualTo("https://spiral.md/")
        assertThat(config?.userAgent).isNull()
        assertThat(me).isEqualTo("@alice:spiral.md")
    }

    @Test
    fun `each store's core forgets the one before, and only the newest sink is asked`() {
        val sync = platform.open("https://spiral.md/")
        val firstEffects = mutableListOf<FeedEffect>()
        sync.feedCores.create { firstEffects += it }
        val secondEffects = mutableListOf<FeedEffect>()
        sync.feedCores.create { secondEffects += it }

        sink.onFeedEffects(listOf(SpiralFeedEffect.ReadList(SpiralFeedList.Author("@bob:spiral.md"), ULong.MAX_VALUE)))

        assertThat(feed.calls).containsExactly("forget", "forget")
        assertThat(firstEffects).isEmpty()
        val read = secondEffects.single() as FeedEffect.ReadList
        assertThat(read.list).isEqualTo(FeedListId.Author("@bob:spiral.md"))
        // A ticket goes back as it came, whatever its size.
        assertThat(read.ticket.toSpiral()).isEqualTo(ULong.MAX_VALUE)
    }

    @Test
    fun `a destroyed sync lets go of the stores' sinks`() {
        val sync = platform.open("https://spiral.md/")
        val feedEffects = mutableListOf<FeedEffect>()
        val agentsEffects = mutableListOf<AgentsEffect>()
        sync.feedCores.create { feedEffects += it }
        sync.agentsCores.create { agentsEffects += it }

        platform.destroy()
        // A batch the SDK's task still delivers reaches no store of before.
        sink.onFeedEffects(listOf(SpiralFeedEffect.DeleteDraft("k1")))
        sink.onAgentsEffects(listOf(SpiralAgentsEffect.Read(SpiralAgentsResource.Spaces, 1u, null)))

        assertThat(feedEffects).isEmpty()
        assertThat(agentsEffects).isEmpty()
    }

    @Test
    fun `a sink that throws loses its batch, not the next one`() {
        val sync = platform.open("https://spiral.md/")
        var batches = 0
        sync.feedCores.create {
            batches++
            error("a bug")
        }
        sink.onFeedEffects(listOf(SpiralFeedEffect.DeleteDraft("k1")))
        sink.onFeedEffects(listOf(SpiralFeedEffect.DeleteDraft("k2")))
        assertThat(batches).isEqualTo(2)
    }

    @Test
    fun `the Agents tab's reads and waits keep their own tickets, and a read this app has no reader for is answered at once`() {
        val sync = platform.open("https://spiral.md/")
        val effects = mutableListOf<AgentsEffect>()
        sync.agentsCores.create { effects += it }

        sink.onAgentsEffects(
            listOf(
                SpiralAgentsEffect.Read(SpiralAgentsResource.Outreach("a1", null), 7u, null),
                SpiralAgentsEffect.Read(SpiralAgentsResource.Activity("a1", "all"), 8u, 25u),
                SpiralAgentsEffect.Retry(SpiralAgentsResource.Spaces, 8u, 2_000u),
                SpiralAgentsEffect.CancelRetry(SpiralAgentsResource.Spaces, 8u),
            )
        )

        assertThat(effects).containsExactly(
            AgentsEffect.Read(AgentsResourceKey.Activity("a1", "all"), AgentsTicket(8), 25),
            AgentsEffect.Retry(AgentsResourceKey.Spaces, AgentsRetryTicket(8), 2.seconds),
            AgentsEffect.CancelRetry(AgentsResourceKey.Spaces, AgentsRetryTicket(8)),
        ).inOrder()
        assertThat(agents.calls).containsExactly("forget", "finish(7, ${SpiralAgentsOutcome.Failed("unknown_resource")}, false)").inOrder()
    }

    @Test
    fun `a list's answer is made inside the step from what the core holds, and a broken one is a failed read`() {
        val core = RustFeedCore(feed)
        feed.heldList = SpiralFeedListView(ids = listOf("p2"), nextCursor = "c", isStale = true)
        var held: FeedListValues? = null
        core.finishList(FeedTicket(3)) {
            held = it
            FeedListAnswer.Read(FeedListValues(listOf("p3", "p2"), null), newPosts = listOf("p4"))
        }
        assertThat(held).isEqualTo(FeedListValues(listOf("p2"), "c"))
        assertThat(feed.answered).isEqualTo(
            SpiralFeedListAnswer.Read(SpiralFeedListValues(listOf("p3", "p2"), null), emptyList(), emptyList(), listOf("p4"))
        )
        assertThat(core.isStale(FeedListId.Latest)).isTrue()

        core.finishList(FeedTicket(4)) { error("a bug") }
        assertThat(feed.answered).isEqualTo(SpiralFeedListAnswer.Failed)
    }

    @Test
    fun `a post state newer than this build is gone, never a crash`() {
        feed.posts = mapOf("p1" to SpiralPostValues("p1", "@bob:spiral.md", false, SpiralPostState.Other("archived"), SpiralCounts(1, 2, 3), true, false))
        val post = RustFeedCore(feed).post("p1")!!
        assertThat(post.state).isEqualTo(FeedPostState.Gone)
        assertThat(post.counts.comments).isEqualTo(2)
        assertThat(post.isLiked).isTrue()
    }

    @Test
    fun `a view's change is told, and a closed watch is ended`() {
        feed.status = SpiralSyncStatus.NO_CONNECTION
        val core = RustFeedCore(feed)
        var changes = 0
        val watch = core.watch(FeedCoreView.Status) { changes++ }
        assertThat(changes).isEqualTo(1)
        assertThat(core.status()).isEqualTo(SyncLine.NoConnection)
        watch.close()
        assertThat(feed.calls.single()).startsWith("unsubscribe(")
    }

    @Test
    fun `an answer's verdict is written inside the step, and a write that breaks does not break the step`() {
        agents.verdict = SpiralVerdict(write = true, writeNeedsAction = true, gone = false)
        val core = RustAgentsCore(agents)
        var written: ReadVerdict? = null
        core.finish(AgentsTicket(5), ReadOutcome.Read(rows = 3), hasNeedsAction = true) { written = it }
        assertThat(written).isEqualTo(ReadVerdict(write = true, writeNeedsAction = true, isGone = false))
        assertThat(agents.calls.single()).isEqualTo("finish(5, ${SpiralAgentsOutcome.Read(3u)}, true)")

        core.finish(AgentsTicket(6), ReadOutcome.NotFound, hasNeedsAction = false) { error("a bug") }
        assertThat(agents.calls).hasSize(2)
    }

    @Test
    fun `a failure after the app's own retries reaches the core as one, so it schedules none of its own`() {
        val core = RustAgentsCore(agents)
        core.finish(AgentsTicket(7), ReadOutcome.FailedAfterRetries(FailureCode("server_503")), hasNeedsAction = false) {}
        core.finish(AgentsTicket(8), ReadOutcome.Failed(FailureCode("server_503")), hasNeedsAction = false) {}
        assertThat(agents.calls).containsExactly(
            "finish(7, ${SpiralAgentsOutcome.FailedAfterRetries("server_503")}, false)",
            "finish(8, ${SpiralAgentsOutcome.Failed("server_503")}, false)",
        ).inOrder()
    }

    @Test
    fun `a sign-out pauses the sync until it is given back, and a destroyed one is told nothing`() {
        val calls = mutableListOf<String>()
        val platform = RustSpiralPlatform(FakeFfiClient(spiralPlatformSyncResult = { _, _, _ -> FakeFfiSpiralPlatformSync(calls) }), "@alice:spiral.md")
        val sync = platform.open("https://spiral.md/")
        sync.start(inBackground = true)
        platform.pauseForSignOut()
        sync.setForeground(true)
        platform.resumeAfterFailedSignOut()
        platform.destroy()
        // The screens end after the sign-out destroyed the client: nothing reaches the destroyed object.
        platform.pauseForSignOut()
        platform.resumeAfterFailedSignOut()
        sync.stop()
        sync.start(inBackground = false)
        sync.setForeground(false)
        sync.setLanguage("uk")
        sync.retryNow()
        sync.feedCores.create {}
        assertThat(calls).containsExactly("start(background)", "stop", "start", "stop", "destroy").inOrder()
    }
}
