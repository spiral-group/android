/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.api.SpiralChangeStart
import io.element.android.features.spiralpost.api.SpiralOpenerNotice
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.features.spiralpost.impl.start.DefaultSpiralOpenedThreads
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.features.spiralpost.test.FakeSpiralPostThreadStarter
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentDetail
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.androidutils.toast.FakeToastHelper
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralPostStartsTest {
    private val roomId = RoomId("!group:server.org")
    private val dmId = RoomId("!dm:server.org")
    private val root = EventId("\$root")
    private val ann = anAgentCard(userId = UserId("@assistant-ann:server.org"))
    private val bob = anAgentCard(userId = UserId("@assistant-bob:server.org"), displayName = "Bob")
    private val store = FakeAgentsStore()
    private val routes = FakeHomeRoutes()
    private val openedThreads = DefaultSpiralOpenedThreads()
    private val snackbar = SnackbarDispatcher()
    private val systemToasts = FakeToastHelper()
    private val started = mutableListOf<UserId>()
    private val catalogueOpens = SpiralCatalogueOpens()

    private fun TestScope.starts(
        starter: FakeSpiralPostThreadStarter = FakeSpiralPostThreadStarter(
            startResult = { agent, _ ->
                started += agent
                SpiralThreadStart.Opened(dmId, root, notice = null)
            },
        ),
        agentsStore: FakeAgentsStore = store,
    ) = SpiralPostStarts(
        room = FakeBaseRoom(roomId = roomId, roomCoroutineScope = this),
        starter = starter,
        agentsStore = agentsStore,
        openedThreads = openedThreads,
        homeRoutes = routes,
        prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock()),
        snackbarDispatcher = snackbar,
        catalogueOpens = catalogueOpens,
        toasts = systemToasts,
    )

    private suspend fun toast() = snackbar.snackbarMessage.first()?.spiralText

    // I7 § 1.1: with one agent, «+» opens the catalogue over this room, as on iOS; the thread starts from a template's page
    @Test
    fun `one agent opens the catalogue over this room, and no thread`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))
        val opened = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { catalogueOpens.opens.collect { opened += it } }

        starts().open()
        advanceUntilIdle()

        assertThat(opened).hasSize(1)
        assertThat(started).isEmpty()
        assertThat(routes.opened).isEmpty()
        assertThat(store.reread).containsExactly(AgentsResource.Spaces)
    }

    // I7 § 6: a thread started from a template's page goes over this room and publishes into it, as iOS's catalogue's
    @Test
    fun `a thread from the catalogue opens over this room with its openers, and publishes into this room`() = runTest {
        val openers = mutableListOf<SpiralThreadOpeners>()
        val starts = starts(
            starter = FakeSpiralPostThreadStarter(
                startResult = { agent, given ->
                    started += agent
                    openers += given
                    SpiralThreadStart.Opened(dmId, root, notice = null)
                },
            ),
        )

        starts.fromCatalogue(bob.userId, SpiralThreadOpeners(words = "a quiz about cats"))
        advanceUntilIdle()

        assertThat(started).containsExactly(bob.userId)
        assertThat(openers).containsExactly(SpiralThreadOpeners(words = "a quiz about cats"))
        assertThat(routes.opened).containsExactly(HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId))
        assertThat(openedThreads.publishRoom(root)).isEqualTo(roomId)
    }

    @Test
    fun `an agent picked from several opens its thread over this room at once`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann, bob)))))
        val starts = starts()

        starts.open()
        advanceUntilIdle()
        starts.pick(ann.userId)
        advanceUntilIdle()

        assertThat(started).containsExactly(ann.userId)
        assertThat(routes.opened).containsExactly(HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId))
        assertThat(openedThreads.overRoom(root)).isEqualTo(roomId)
        // A thread from «+» publishes where its draft says, as before the catalogue
        assertThat(openedThreads.publishRoom(root)).isNull()
    }

    @Test
    fun `several agents are a picker, and a pick opens that agent's thread`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann, bob)))))
        val starts = starts()

        starts.open()
        advanceUntilIdle()
        assertThat(starts.picker.value).containsExactly(ann, bob).inOrder()
        assertThat(started).isEmpty()

        starts.pick(bob.userId)
        advanceUntilIdle()
        assertThat(starts.picker.value).isNull()
        assertThat(started).containsExactly(bob.userId)
    }

    @Test
    fun `no agents says so, and only the personal space's agents count`() = runTest {
        val company = anAgentSpace(id = "company", isPersonal = false, agents = listOf(ann))
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = emptyList()), company)))

        starts().open()
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_no_agents))
        assertThat(started).isEmpty()
    }

    @Test
    fun `a failed read is a failure, never no agents`() = runTest {
        store.givenRead(AgentsResource.Spaces, AgentsRead.Failed(AgentsError.Transport))

        starts().open()
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_agents_failure))
    }

    @Test
    fun `an old or incomplete read with no agents is a failure too`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = emptyList()))), isStale = true)

        starts().open()
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_agents_failure))
    }

    @Test
    fun `a thread whose code didn't go opens and says so`() = runTest {
        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ -> SpiralThreadStart.Opened(dmId, root, SpiralOpenerNotice.CodeNotSent) })

        starts(starter).pick(ann.userId)
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_code_not_sent))
        assertThat(routes.opened).hasSize(1)
    }

    @Test
    fun `a start that failed says so and opens nothing`() = runTest {
        starts(FakeSpiralPostThreadStarter(startResult = { _, _ -> SpiralThreadStart.Failed })).pick(ann.userId)
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
        assertThat(routes.opened).isEmpty()
    }

    @Test
    fun `an agent DM still an invite opens that invite, whose own Start accepts it, starts nothing and says to make the post again`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))

        starts(FakeSpiralPostThreadStarter(startResult = { _, _ -> SpiralThreadStart.AcceptInvite(dmId) })).fromCatalogue(ann.userId, SpiralThreadOpeners())
        advanceUntilIdle()

        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId))
        assertThat(openedThreads.overRoom(root)).isNull()
        // Drawn over the invite page, as on iOS: a snackbar was taken by the room's screen as the page opened, and never seen
        assertThat(systemToasts.shownToasts).containsExactly(SpiralStrings.screen_room_interactive_post_accept_invite_first)
        assertThat(toast()).isNull()
    }

    @Test
    fun `a DM the platform doesn't give back says why, in Message's words, and opens nothing`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))

        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ -> SpiralThreadStart.DmNotGiven(SpiralStrings.screen_feed_author_chat_failed) })
        starts(starter).fromCatalogue(ann.userId, SpiralThreadOpeners())
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_feed_author_chat_failed))
        assertThat(routes.opened).isEmpty()
    }

    @Test
    fun `change without an origin and no single agent says there is no origin`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann, bob)))))
        var agents: Result<List<UserId>>? = null
        val starter = FakeSpiralPostThreadStarter(changeResult = { _, personalAgents, _ ->
            agents = personalAgents()
            SpiralChangeStart.NoOrigin
        })

        starts(starter).change(aPost())
        advanceUntilIdle()

        assertThat(agents?.getOrNull()).containsExactly(ann.userId, bob.userId)
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_no_origin))
    }

    @Test
    fun `change of a post too large to seed says so and opens nothing`() = runTest {
        starts(FakeSpiralPostThreadStarter(changeResult = { _, _, _ -> SpiralChangeStart.TooLarge })).change(aPost())
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_change_too_large))
        assertThat(routes.opened).isEmpty()
    }

    @Test
    fun `change with an origin opens its thread over this room`() = runTest {
        val starter = FakeSpiralPostThreadStarter(changeResult = { request, _, _ ->
            assertThat(request.eventId).isEqualTo(EventId("\$post"))
            assertThat(request.sha256).isEqualTo("aa")
            SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmId, root, notice = null))
        })

        starts(starter).change(aPost())
        advanceUntilIdle()

        assertThat(routes.opened).containsExactly(HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId))
    }

    /** «Change» whose starter reads the agent DMs, and what it read. */
    private fun dmsRead(into: MutableList<Result<List<SpiralPostAgentDm>>>) = FakeSpiralPostThreadStarter(changeResult = { _, _, agentDms ->
        agentDms().also { into += it }.fold(onSuccess = { SpiralChangeStart.NoOrigin }, onFailure = { SpiralChangeStart.Failed })
    })

    private val annAgent = ann.copy(id = AgentId.of("agent-ann"))
    private val bobAgent = bob.copy(id = AgentId.of("agent-bob"))
    private val annsDm = RoomId("!ann-dm:server.org")
    private val bobsDm = RoomId("!bob-dm:server.org")

    private fun FakeAgentsStore.givenPage(card: AgentCard, ownerDm: RoomId?) =
        givenLoaded(AgentsResource.Agent(card.id), anAgentPage(anAgentDetail(id = card.id, userId = card.userId, ownerDmRoomId = ownerDm)))

    @Test
    fun `change reads the person's agent dms from the agents' read models, one per agent with an owner dm`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(annAgent, bobAgent)))))
        store.givenPage(annAgent, annsDm)
        // An agent with no owner DM yet, still none when read again: no pair
        store.givenPage(bobAgent, null)
        val read = mutableListOf<Result<List<SpiralPostAgentDm>>>()

        starts(dmsRead(read)).change(aPost())
        advanceUntilIdle()

        assertThat(read.single().getOrThrow()).containsExactly(SpiralPostAgentDm(annAgent.userId.value, annsDm.value))
        // Ann's held model has her DM: not read again; Bob's without one is read once
        assertThat(store.reread.filterIsInstance<AgentsResource.Agent>()).containsExactly(AgentsResource.Agent(bobAgent.id))
    }

    @Test
    fun `an agent whose held read model has no dm yet is read again once, and paired with the dm it now has`() = runTest {
        lateinit var fetching: FakeAgentsStore
        // Bob's DM was made after his model was read: the read brings it
        fetching = FakeAgentsStore(rereadResult = { resource -> if (resource == AgentsResource.Agent(bobAgent.id)) fetching.givenPage(bobAgent, bobsDm) })
        fetching.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(annAgent, bobAgent)))))
        fetching.givenPage(annAgent, annsDm)
        fetching.givenPage(bobAgent, null)
        val read = mutableListOf<Result<List<SpiralPostAgentDm>>>()

        starts(dmsRead(read), fetching).change(aPost())
        advanceUntilIdle()

        assertThat(fetching.reread.filterIsInstance<AgentsResource.Agent>()).containsExactly(AgentsResource.Agent(bobAgent.id))
        assertThat(read.single().getOrThrow())
            .containsExactly(SpiralPostAgentDm(annAgent.userId.value, annsDm.value), SpiralPostAgentDm(bobAgent.userId.value, bobsDm.value))
    }

    @Test
    fun `an agent whose read model isn't held is read, then paired`() = runTest {
        lateinit var fetching: FakeAgentsStore
        // Bob's model arrives with its read
        fetching = FakeAgentsStore(rereadResult = { resource -> if (resource == AgentsResource.Agent(bobAgent.id)) fetching.givenPage(bobAgent, bobsDm) })
        fetching.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(annAgent, bobAgent)))))
        fetching.givenPage(annAgent, annsDm)
        val read = mutableListOf<Result<List<SpiralPostAgentDm>>>()

        starts(dmsRead(read), fetching).change(aPost())
        advanceUntilIdle()

        assertThat(fetching.reread.filterIsInstance<AgentsResource.Agent>()).containsExactly(AgentsResource.Agent(bobAgent.id))
        assertThat(read.single().getOrThrow())
            .containsExactly(SpiralPostAgentDm(annAgent.userId.value, annsDm.value), SpiralPostAgentDm(bobAgent.userId.value, bobsDm.value))
    }

    @Test
    fun `an agent whose held read model has no dm and can't be read again keeps the held one, with no pair`() = runTest {
        val store = FakeAgentsStore(rereadResult = { resource -> if (resource is AgentsResource.Agent) error("offline") })
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(annAgent, bobAgent)))))
        store.givenPage(annAgent, annsDm)
        store.givenPage(bobAgent, null)
        val read = mutableListOf<Result<List<SpiralPostAgentDm>>>()

        starts(dmsRead(read), store).change(aPost())
        advanceUntilIdle()

        // Read, not failed: «Change» goes on with Ann's pair
        assertThat(read.single().getOrThrow()).containsExactly(SpiralPostAgentDm(annAgent.userId.value, annsDm.value))
    }

    @Test
    fun `an agent whose read model can't be read fails «Change» with a toast`() = runTest {
        val store = FakeAgentsStore(rereadResult = { error("offline") })
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(annAgent)))))
        val read = mutableListOf<Result<List<SpiralPostAgentDm>>>()

        starts(dmsRead(read), store).change(aPost())
        advanceUntilIdle()

        assertThat(read.single().isFailure).isTrue()
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
        assertThat(routes.opened).isEmpty()
    }

    @Test
    fun `change of a post with no code says it failed`() = runTest {
        starts().change(aPost().copy(artifactSource = null))
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
    }

    private fun aPost() = SpiralPostContent(
        title = "Poll",
        appId = "gen-1",
        displayAspect = 1.0,
        runtime = "1",
        isRuntimeSupported = true,
        plainBody = "Poll",
        eventId = EventId("\$post"),
        senderId = A_USER_ID,
        artifactSha256 = "aa",
        artifactSource = MediaSource("mxc://server.org/a"),
    )
}
