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
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.Optional
import kotlin.time.Duration.Companion.minutes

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
    private val client = FakeMatrixClient()
    private val afterAccept = SpiralStartsAfterAccept()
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
        roomScope: CoroutineScope = this,
    ) = SpiralPostStarts(
        room = FakeBaseRoom(roomId = roomId, roomCoroutineScope = roomScope),
        starter = starter,
        agentsStore = agentsStore,
        openedThreads = openedThreads,
        homeRoutes = routes,
        prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock()),
        snackbarDispatcher = snackbar,
        catalogueOpens = catalogueOpens,
        client = client,
        afterAccept = afterAccept,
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

    // ---- D11 (operator 2026-12-21, «Одразу в потік»): a start that met its agent's DM as an invite goes on into its thread once accepted

    /** The person's membership of the agent's DM on the device; `null`: the DM isn't on the device yet. */
    private val dmMembership = MutableStateFlow<CurrentUserMembership?>(CurrentUserMembership.INVITED)

    private fun givenDmOnDevice() {
        client.getRoomInfoFlowLambda = { id ->
            if (id ==
                dmId) {
                    dmMembership.map { membership -> Optional.ofNullable(membership?.let { aRoomInfo(id = dmId, currentUserMembership = it) }) }
                } else {
                    flowOf(Optional.empty())
                }
        }
    }

    /** A starter that meets the DM as an invite first and opens the thread after, every start's openers recorded in [asked]. */
    private fun inviteThenOpened(asked: MutableList<Pair<UserId, SpiralThreadOpeners>>) = FakeSpiralPostThreadStarter(startResult = { agent, given ->
        asked += agent to given
        if (asked.size == 1) SpiralThreadStart.AcceptInvite(dmId) else SpiralThreadStart.Opened(dmId, root, notice = null)
    })

    // The room's start runs in the background here, as it waits on the DM, which only `runCurrent` runs

    /** The room's screen, then the DM's page over it: every screen of the room went. */
    private fun SpiralPostStarts.pageOverTheRoom() = shown().close()

    @Test
    fun `an agent DM still an invite opens that invite, says nothing and starts nothing before the accept`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)

        starts.fromCatalogue(ann.userId, SpiralThreadOpeners(words = "a quiz"))
        starts.pageOverTheRoom()
        runCurrent()

        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId))
        assertThat(asked).hasSize(1)
        assertThat(openedThreads.overRoom(root)).isNull()
        // No «make the post again»: the post goes on by itself once they accept
        assertThat(toast()).isNull()
        assertThat(afterAccept.isStartingIn(dmId).first()).isFalse()
    }

    @Test
    fun `once the person accepts the DM, the catalogue's start runs again with its openers and goes into its thread over this room`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)
        val openers = SpiralThreadOpeners(words = "a quiz about cats")
        starts.fromCatalogue(ann.userId, openers)
        starts.pageOverTheRoom()
        runCurrent()

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).containsExactly(ann.userId to openers, ann.userId to openers).inOrder()
        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId), HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId)).inOrder()
        assertThat(openedThreads.publishRoom(root)).isEqualTo(roomId)
        assertThat(toast()).isNull()
    }

    @Test
    fun `an agent picked from several goes on into its thread after the accept too`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)
        starts.pick(bob.userId)
        starts.pageOverTheRoom()
        runCurrent()

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked.map { it.first }).containsExactly(bob.userId, bob.userId)
        assertThat(routes.opened.last()).isEqualTo(HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId))
        // A new post from «+» isn't one the catalogue publishes here
        assertThat(openedThreads.publishRoom(root)).isNull()
    }

    @Test
    fun `«Change» goes on into its thread after the accept, for the same post`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<EventId>()
        val starter = FakeSpiralPostThreadStarter(changeResult = { request, _, _ ->
            asked += request.eventId
            if (asked.size == 1) SpiralChangeStart.AcceptInvite(dmId) else SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmId, root, notice = null))
        })
        val starts = starts(starter, roomScope = backgroundScope)
        starts.change(aPost())
        starts.pageOverTheRoom()
        runCurrent()

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).containsExactly(EventId("\$post"), EventId("\$post"))
        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId), HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId)).inOrder()
    }

    @Test
    fun `it runs once, and the DM joined again later starts nothing more`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        starts.pageOverTheRoom()
        runCurrent()
        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        dmMembership.value = CurrentUserMembership.LEFT
        runCurrent()
        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).hasSize(2)
        assertThat(routes.opened).hasSize(2)
    }

    @Test
    fun `an accept whose join comes down the sync late still runs the held start, once (iOS 58681e9661)`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)
        val openers = SpiralThreadOpeners(words = "a quiz")
        starts.fromCatalogue(ann.userId, openers)
        starts.pageOverTheRoom()
        runCurrent()

        // The person accepted; the join screen's own wait ran out long before the sync brought the room joined, and the device lost
        // the invite's room meanwhile
        advanceTimeBy(10.minutes)
        dmMembership.value = null
        runCurrent()
        advanceTimeBy(10.minutes)
        assertThat(asked).hasSize(1)

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()
        // A later sync that shows the room as an invite and joined again (distinct values, so the flow emits each) runs nothing more
        dmMembership.value = CurrentUserMembership.INVITED
        runCurrent()
        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()
        advanceTimeBy(10.minutes)

        assertThat(asked).containsExactly(ann.userId to openers, ann.userId to openers).inOrder()
        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId), HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId)).inOrder()
        assertThat(toast()).isNull()
    }

    @Test
    fun `a declined invite drops the start, and a later join starts nothing`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        starts.pageOverTheRoom()
        runCurrent()

        dmMembership.value = CurrentUserMembership.LEFT
        runCurrent()
        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).hasSize(1)
        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId))
    }

    @Test
    fun `the room's screen coming back before the accept drops the start`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)
        val screen = starts.shown()
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        runCurrent()
        // The DM's page over the room, then Back to it
        screen.close()
        starts.shown()

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).hasSize(1)
        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId))
    }

    @Test
    fun `the room's screen still up while the page opens keeps the start`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)
        val screen = starts.shown()
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        runCurrent()
        // Another screen of the room takes this one's place before it goes (the catalogue's over the room's): the count never touches 0
        val other = starts.shown()
        screen.close()
        other.close()

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).hasSize(2)
    }

    @Test
    fun `a DM left on the device before the platform's invite arrived is waited past`() = runTest {
        dmMembership.value = CurrentUserMembership.LEFT
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starts = starts(inviteThenOpened(asked), roomScope = backgroundScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        starts.pageOverTheRoom()
        runCurrent()

        dmMembership.value = null
        runCurrent()
        dmMembership.value = CurrentUserMembership.INVITED
        runCurrent()
        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).hasSize(2)
        assertThat(routes.opened.last()).isEqualTo(HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId))
    }

    @Test
    fun `a new start while one waits for its accept takes its place`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starter = FakeSpiralPostThreadStarter(startResult = { agent, given ->
            asked += agent to given
            if (agent == ann.userId) SpiralThreadStart.AcceptInvite(dmId) else SpiralThreadStart.Opened(dmId, root, notice = null)
        })
        val starts = starts(starter, roomScope = backgroundScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        runCurrent()

        starts.fromCatalogue(bob.userId, SpiralThreadOpeners())
        runCurrent()
        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked.map { it.first }).containsExactly(ann.userId, bob.userId).inOrder()
    }

    @Test
    fun `the room closing drops the start`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val roomScope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val starts = starts(inviteThenOpened(asked), roomScope = roomScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        starts.pageOverTheRoom()
        runCurrent()

        roomScope.cancel()
        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).hasSize(1)
    }

    @Test
    fun `a start after the accept that still meets an invite says it failed and opens no second page`() = runTest {
        givenDmOnDevice()
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starter = FakeSpiralPostThreadStarter(startResult = { agent, given ->
            asked += agent to given
            SpiralThreadStart.AcceptInvite(dmId)
        })
        val starts = starts(starter, roomScope = backgroundScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        starts.pageOverTheRoom()
        runCurrent()

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).hasSize(2)
        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId))
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
    }

    @Test
    fun `while the start runs after the accept, the DM's screen is told, and not after`() = runTest {
        givenDmOnDevice()
        val second = CompletableDeferred<SpiralThreadStart>()
        var asked = 0
        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ ->
            if (++asked == 1) SpiralThreadStart.AcceptInvite(dmId) else second.await()
        })
        val starts = starts(starter, roomScope = backgroundScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        starts.pageOverTheRoom()
        runCurrent()

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()
        assertThat(afterAccept.isStartingIn(dmId).first()).isTrue()
        assertThat(afterAccept.isStartingIn(roomId).first()).isFalse()

        second.complete(SpiralThreadStart.Opened(dmId, root, notice = null))
        runCurrent()
        assertThat(afterAccept.isStartingIn(dmId).first()).isFalse()
    }

    @Test
    fun `a start after the accept that fails says so, and the DM's screen is no longer told`() = runTest {
        givenDmOnDevice()
        var asked = 0
        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ ->
            if (++asked ==
            1) {
                SpiralThreadStart.AcceptInvite(dmId)
            } else {
                SpiralThreadStart.Failed
            }
        })
        val starts = starts(starter, roomScope = backgroundScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        starts.pageOverTheRoom()
        runCurrent()

        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()

        assertThat(asked).isEqualTo(2)
        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(CommonStrings.error_unknown))
        assertThat(afterAccept.isStartingIn(dmId).first()).isFalse()
    }

    @Test
    fun `the room closing while the start runs after the accept clears the DM's screen`() = runTest {
        givenDmOnDevice()
        var asked = 0
        val never = CompletableDeferred<SpiralThreadStart>()
        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ -> if (++asked == 1) SpiralThreadStart.AcceptInvite(dmId) else never.await() })
        val roomScope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val starts = starts(starter, roomScope = roomScope)
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        starts.pageOverTheRoom()
        runCurrent()
        dmMembership.value = CurrentUserMembership.JOINED
        runCurrent()
        assertThat(afterAccept.isStartingIn(dmId).first()).isTrue()

        roomScope.cancel()
        runCurrent()

        assertThat(afterAccept.isStartingIn(dmId).first()).isFalse()
    }

    @Test
    fun `a DM the platform doesn't give back says why, in Message's words, and opens nothing`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))

        val notGiven = SpiralThreadStart.DmNotGiven(SpiralStrings.screen_feed_author_chat_failed, canRetry = false)
        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ -> notGiven })
        starts(starter).fromCatalogue(ann.userId, SpiralThreadOpeners())
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_feed_author_chat_failed))
        assertThat(routes.opened).isEmpty()
    }

    @Test
    fun `a DM the platform didn't give back where a retry can help offers Retry, which starts the same thread again`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))
        val openers = SpiralThreadOpeners(words = "a poll")
        val asked = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
        val starter = FakeSpiralPostThreadStarter(startResult = { agent, given ->
            asked += agent to given
            if (asked.size == 1) {
                SpiralThreadStart.DmNotGiven(SpiralStrings.screen_feed_author_chat_failed, canRetry = true)
            } else {
                SpiralThreadStart.Opened(dmId, root, notice = null)
            }
        })
        val starts = starts(starter)
        starts.shown()
        starts.fromCatalogue(ann.userId, openers)
        advanceUntilIdle()

        val message = snackbar.snackbarMessage.first()!!
        assertThat(message.spiralText).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_feed_author_chat_failed))
        assertThat(message.actionResId).isEqualTo(CommonStrings.action_retry)
        assertThat(routes.opened).isEmpty()

        message.action()
        advanceUntilIdle()

        assertThat(asked).containsExactly(ann.userId to openers, ann.userId to openers).inOrder()
        assertThat(routes.opened).containsExactly(HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId))
    }

    @Test
    fun `a DM not given back once the room's screens went says why, with no Retry to start over another screen`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))
        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ ->
            SpiralThreadStart.DmNotGiven(SpiralStrings.screen_feed_author_chat_failed, canRetry = true)
        })
        val starts = starts(starter)
        starts.shown().close()

        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        advanceUntilIdle()

        val message = snackbar.snackbarMessage.first()!!
        assertThat(message.spiralText).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_feed_author_chat_failed))
        assertThat(message.actionResId).isNull()
    }

    @Test
    fun `Retry tapped after the room's screens went starts nothing`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))
        var asked = 0
        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ ->
            asked++
            SpiralThreadStart.DmNotGiven(SpiralStrings.screen_feed_author_chat_failed, canRetry = true)
        })
        val starts = starts(starter)
        val shown = starts.shown()
        starts.fromCatalogue(ann.userId, SpiralThreadOpeners())
        advanceUntilIdle()
        val message = snackbar.snackbarMessage.first()!!
        shown.close()

        message.action()
        advanceUntilIdle()

        assertThat(asked).isEqualTo(1)
        assertThat(routes.opened).isEmpty()
    }

    @Test
    fun `a DM the platform didn't give back where a retry can't help offers none`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann)))))
        val notGiven = SpiralThreadStart.DmNotGiven(SpiralStrings.screen_feed_author_chat_agent_paused, canRetry = false)
        val starter = FakeSpiralPostThreadStarter(startResult = { _, _ -> notGiven })

        starts(starter).fromCatalogue(ann.userId, SpiralThreadOpeners())
        advanceUntilIdle()

        val message = snackbar.snackbarMessage.first()!!
        assertThat(message.spiralText).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_feed_author_chat_agent_paused))
        assertThat(message.actionResId).isNull()
    }

    @Test
    fun `change whose DM the platform didn't give back offers Retry, which asks for the change again`() = runTest {
        var asked = 0
        val starter = FakeSpiralPostThreadStarter(changeResult = { _, _, _ ->
            asked++
            if (asked == 1) {
                SpiralChangeStart.DmNotGiven(SpiralStrings.screen_feed_author_chat_failed, canRetry = true)
            } else {
                SpiralChangeStart.AcceptInvite(dmId)
            }
        })
        val starts = starts(starter)
        starts.shown()
        starts.change(aPost())
        advanceUntilIdle()

        val message = snackbar.snackbarMessage.first()!!
        assertThat(message.actionResId).isEqualTo(CommonStrings.action_retry)

        message.action()
        advanceUntilIdle()

        assertThat(asked).isEqualTo(2)
        assertThat(routes.opened).containsExactly(HomeRoute.AgentInvite(dmId))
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
    fun `change of a post whose file is gone says the card's own line and opens nothing (D10)`() = runTest {
        starts(FakeSpiralPostThreadStarter(changeResult = { _, _, _ -> SpiralChangeStart.FileGone })).change(aPost())
        advanceUntilIdle()

        assertThat(toast()).isEqualTo(SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_post_file_gone))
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
