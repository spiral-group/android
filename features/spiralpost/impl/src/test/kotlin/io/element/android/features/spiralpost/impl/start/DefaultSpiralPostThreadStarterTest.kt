/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.start

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralpost.api.SpiralAppArtifactStore
import io.element.android.features.spiralpost.api.SpiralArtifactOutcome
import io.element.android.features.spiralpost.api.SpiralChangeRequest
import io.element.android.features.spiralpost.api.SpiralChangeStart
import io.element.android.features.spiralpost.api.SpiralEditing
import io.element.android.features.spiralpost.api.SpiralOpenerNotice
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSeed
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.features.startchat.api.AgentChatAnswer
import io.element.android.features.startchat.api.AgentChatNotGivenBackException
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventWithRelations
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppOrigin
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedSeed
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOriginCheck
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRequestMember
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusedException
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.OriginCheckCall
import io.element.android.libraries.matrix.test.spiral.posts.RequestContentCall
import io.element.android.libraries.matrix.test.spiral.posts.SeedCheckCall
import io.element.android.libraries.matrix.test.spiral.posts.SeedContentCall
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultSpiralPostThreadStarterTest {
    private val agent = UserId("@assistant-alice:server.org")
    private val dmId = RoomId("!dm:server.org")
    private val groupId = RoomId("!group:server.org")
    private val rootId = EventId("\$root")

    /** What went into the DM, in order. */
    private val dmSends = mutableListOf<String>()
    private val requests = mutableListOf<RequestContentCall>()
    private val seeds = mutableListOf<SeedContentCall>()
    private var dmSend: (String) -> Result<EventId> = { Result.success(if (it == "root") rootId else EventId("\$opener")) }

    private var requestContent: (RequestContentCall) -> String? = { "root" }
    private var seedContent: (SeedContentCall) -> String? = { "seed" }
    private val seedChecks = mutableListOf<SeedCheckCall>()
    private var seedCheck: () -> SpiralSeedRefusal? = { null }
    private val seedPacks = mutableListOf<String>()
    private val packedSeed = SpiralPackedSeed(byteArrayOf(9, 9), "ss")
    private var seedPack: () -> Result<SpiralPackedSeed> = { Result.success(packedSeed) }
    private val fileChecks = mutableListOf<Pair<String, String>>()
    private var seedFileCheck: () -> SpiralSeedRefusal? = { null }

    /** Each upload's bytes, and how many messages had gone into the DM before it. */
    private val uploads = mutableListOf<Pair<ByteArray, Int>>()
    private var upload: () -> Result<SpiralEncryptedUpload> = { Result.success(SpiralEncryptedUpload("mxc://server.org/seed", SEED_FILE)) }
    private var ownServer: () -> Result<String> = { Result.success("server.org") }
    private var threadText: (String) -> String? = { "words" }
    private val originChecks = mutableListOf<OriginCheckCall>()
    private var originAnswer: SpiralPostOriginCheck = SpiralPostOriginCheck.Thread
    private val artifacts = FakeSpiralPostArtifacts(
        originCheckResult = {
            originChecks += it
            originAnswer
        },
        requestContentResult = {
            requests += it
            requestContent(it)
        },
        seedContentResult = {
            seeds += it
            seedContent(it)
        },
        seedCheckResult = {
            seedChecks += it
            seedCheck()
        },
        seedPackResult = {
            seedPacks += it
            seedPack()
        },
        seedFileCheckResult = { fileJson, server ->
            fileChecks += fileJson to server
            seedFileCheck()
        },
        threadTextResult = { root, inReplyTo, text ->
            assertThat(root).isEqualTo(rootId.value)
            assertThat(inReplyTo).isEqualTo(rootId.value)
            threadText(text)
        },
        livePostMarkerContentResult = { marker, action, _, threadRoot ->
            assertThat(action).isEqualTo(SpiralLivePostAction.Editing)
            "marker:${marker.eventId}@$threadRoot"
        },
    )

    private var artifactOutcome: SpiralArtifactOutcome = SpiralArtifactOutcome.Fetched(
        SpiralAppArtifact("aa", aSpiralAppManifest(), "export default () => null".encodeToByteArray(), isCompiled = false)
    )
    private val artifactStore = object : SpiralAppArtifactStore {
        override suspend fun artifact(sha256: String, source: MediaSource) = artifactOutcome
        override fun isReady(sha256: String) = false
        override fun forgetFinal(sha256: String) = Unit
    }

    private fun TestScope.dm(
        roomId: RoomId = dmId,
        withdraw: (List<UserId>) -> Result<Unit> = { Result.success(Unit) },
    ) = FakeJoinedRoom(
        baseRoom = FakeBaseRoom(
            roomId = roomId,
            roomCoroutineScope = backgroundScope,
            spiral = FakeSpiralRoom(
                events = FakeSpiralRoomEvents(
                    sendRawResult = { type, content, _ ->
                        assertThat(type).isEqualTo("m.room.message")
                        dmSends += content
                        dmSend(content)
                    },
                    withdrawVerificationResult = withdraw,
                ),
            ),
        ),
    )

    private fun TestScope.group() = FakeBaseRoom(
        roomId = groupId,
        initialRoomInfo = aRoomInfo(id = groupId, name = "Group"),
        roomCoroutineScope = backgroundScope,
    ).apply {
        givenRoomMembersState(
            RoomMembersState.Ready(
                persistentListOf(
                    // The requester: this session's user
                    aRoomMember(A_SESSION_ID, displayName = "Alice"),
                    aRoomMember(UserId("@bob:server.org"), displayName = "Bob"),
                    aRoomMember(UserId("@carol:server.org"), displayName = "Carol", membership = RoomMembershipState.INVITE),
                    aRoomMember(UserId("@bot:server.org"), displayName = "Bot", isServiceMember = true),
                    aRoomMember(UserId("@assistant-bob:server.org"), displayName = "Bob's assistant"),
                    aRoomMember(UserId("@assistant-dan:other.org"), displayName = "Dan's assistant"),
                )
            )
        )
    }

    private fun TestScope.client(dm: FakeJoinedRoom? = dm()) = FakeMatrixClient(
        spiral = FakeSpiralClient(
            ownServerNameResult = { ownServer() },
            uploadEncryptedMediaResult = { bytes ->
                uploads += bytes to dmSends.size
                upload()
            },
        ),
    ).apply {
        givenFindDmResult(Result.success(dmId))
        givenGetRoomResult(dmId, dm)
    }

    /** The person's own agent's DM, as its read model names it: the owner DM, for an origin's check. */
    private val namedDms: suspend () -> Result<List<SpiralPostAgentDm>> = { Result.success(listOf(SpiralPostAgentDm(agent.value, dmId.value))) }

    /** The agents Message's lookup was asked for. */
    private val messageLookups = mutableListOf<UserId>()

    /** Whether each lookup waited for an invite to reach the device. */
    private val lookupWaits = mutableListOf<Boolean>()

    /** What Message's lookup answers for the agent: by default, the DM [dmId]. */
    private var message: () -> AgentChatAnswer? = { AgentChatAnswer.Open(dmId) }

    private fun starter(client: FakeMatrixClient) = DefaultSpiralPostThreadStarter(
        client,
        artifacts,
        artifactStore,
        FakeStringProvider("s:"),
        SpiralAppLanguage { "uk" },
        { user, waitsForAnInvite ->
            messageLookups += user
            lookupWaits += waitsForAnInvite
            message()
        },
    )

    @Test
    fun `the root is the crate's request content, with the room's joined people as the roster has them`() = runTest {
        val start = starter(client()).start(agent, group(), SpiralThreadOpeners(), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Opened(dmRoomId = dmId, threadRoot = rootId, notice = null))
        assertThat(dmSends).containsExactly("root")
        val request = requests.single()
        assertThat(request.targetRoomId).isEqualTo(groupId.value)
        assertThat(request.targetRoomName).isEqualTo("Group")
        assertThat(request.body).isEqualTo("s:Group")
        assertThat(request.language).isEqualTo("uk")
        assertThat(request.ownUserId).isEqualTo(A_SESSION_ID.value)
        // Joined and not a service member, in the roster's order, the requester among them: the crate puts them first, drops this
        // server's agents and caps the list (spiral.30)
        assertThat(request.members).containsExactly(
            SpiralRequestMember(A_SESSION_ID.value, "Alice"),
            SpiralRequestMember("@bob:server.org", "Bob"),
            SpiralRequestMember("@assistant-bob:server.org", "Bob's assistant"),
            SpiralRequestMember("@assistant-dan:other.org", "Dan's assistant"),
        ).inOrder()
    }

    @Test
    fun `the thread goes into the DM Message opens with the agent`() = runTest {
        val start = starter(client()).start(agent, group(), SpiralThreadOpeners(), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Opened(dmRoomId = dmId, threadRoot = rootId, notice = null))
        assertThat(messageLookups).containsExactly(agent)
        // The platform's invite is taken from its answer, not waited for on the device, as iOS's postThreadDM
        assertThat(lookupWaits).containsExactly(false)
    }

    @Test
    fun `the DM Message opens takes the thread, never the device's other DM or a new one`() = runTest {
        val other = RoomId("!other:server.org")
        val created = mutableListOf<UserId>()
        val client = client().apply {
            givenFindDmResult(Result.success(other))
            givenGetRoomResult(other, dm(roomId = other))
            createDmResult = { user, _ ->
                created += user
                Result.success(other)
            }
        }

        val start = starter(client).start(agent, group(), SpiralThreadOpeners(), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Opened(dmRoomId = dmId, threadRoot = rootId, notice = null))
        assertThat(created).isEmpty()
    }

    /** A client on which the DM is [membership] for the person; [joined] records any join, which must never come from here. */
    private fun TestScope.dmClient(membership: CurrentUserMembership?, joined: MutableList<RoomId>, created: MutableList<UserId>) =
        client(dm = null).apply {
            givenFindDmResult(Result.success(null))
            createDmResult = { user, _ ->
                created += user
                Result.success(RoomId("!second:server.org"))
            }
            getRoomInfoLambda = { id ->
                membership?.let { Result.success(aRoomInfo(id = id, isDirect = true, currentUserMembership = it)) }
                    ?: Result.failure(IllegalStateException("not on the device"))
            }
            val accepted = dm()
            joinRoomLambda = { id ->
                joined += id
                givenGetRoomResult(id, accepted)
                Result.success(null)
            }
        }

    @Test
    fun `a DM still an invite is never joined here, its accept is asked for, nothing is sent and no other DM is made`() = runTest {
        val joined = mutableListOf<RoomId>()
        val created = mutableListOf<UserId>()

        val start = starter(dmClient(CurrentUserMembership.INVITED, joined, created)).start(agent, group(), SpiralThreadOpeners(), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.AcceptInvite(dmId))
        assertThat(joined).isEmpty()
        assertThat(created).isEmpty()
        assertThat(requests).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `change without an origin whose agent DM is still an invite asks for its accept too`() = runTest {
        val joined = mutableListOf<RoomId>()
        val created = mutableListOf<UserId>()

        val start = starter(dmClient(CurrentUserMembership.INVITED, joined, created))
            .change(aChange(), group(), personalAgents = { Result.success(listOf(agent)) }, agentDms = namedDms, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.AcceptInvite(dmId))
        assertThat(joined).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a DM the platform has just invited the person back to is an invite to accept, before the sync brings it`() = runTest {
        // Left on the device, or forgotten: the re-invite's answer is enough, as iOS's postThreadDM (RELEASE-1.0.5, slow connection)
        message = { AgentChatAnswer.Open(dmId, isPlatformInvite = true) }
        for (membership in listOf(CurrentUserMembership.LEFT, null)) {
            val joined = mutableListOf<RoomId>()
            val created = mutableListOf<UserId>()

            val start = starter(dmClient(membership, joined, created)).start(agent, group(), SpiralThreadOpeners(), sheet = null)

            assertThat(start).isEqualTo(SpiralThreadStart.AcceptInvite(dmId))
            assertThat(joined).isEmpty()
            assertThat(created).isEmpty()
            assertThat(requests).isEmpty()
            assertThat(dmSends).isEmpty()
        }
    }

    @Test
    fun `a DM the platform says is an invite is one to accept, though the device still holds it joined`() = runTest {
        // The person left on another device; this one's sync hasn't caught up, and its room would take the root (iOS checks the answer first)
        message = { AgentChatAnswer.Open(dmId, isPlatformInvite = true) }
        val joined = mutableListOf<RoomId>()
        val client = dmClient(CurrentUserMembership.JOINED, joined, mutableListOf()).apply { givenGetRoomResult(dmId, dm()) }

        val start = starter(client).start(agent, group(), SpiralThreadOpeners(), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.AcceptInvite(dmId))
        assertThat(joined).isEmpty()
        assertThat(requests).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `change without an origin, after the person left the agent's DM, asks for the accept of the platform's invite`() = runTest {
        message = { AgentChatAnswer.Open(dmId, isPlatformInvite = true) }
        val joined = mutableListOf<RoomId>()
        val created = mutableListOf<UserId>()

        val start = starter(dmClient(CurrentUserMembership.LEFT, joined, created))
            .change(aChange(), group(), personalAgents = { Result.success(listOf(agent)) }, agentDms = namedDms, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.AcceptInvite(dmId))
        assertThat(joined).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `change without an origin whose DM the platform didn't give back says why, with whether to retry`() = runTest {
        message = { AgentChatAnswer.Failed(AgentChatNotGivenBackException(messageResId = 7, canRetry = true)) }

        val start = starter(client()).change(aChange(), group(), personalAgents = { Result.success(listOf(agent)) }, agentDms = namedDms, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.DmNotGiven(7, canRetry = true))
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a DM the person left, or one not on the device, is neither joined nor replaced, and the start fails`() = runTest {
        for (membership in listOf(CurrentUserMembership.LEFT, null)) {
            val joined = mutableListOf<RoomId>()
            val created = mutableListOf<UserId>()

            val start = starter(dmClient(membership, joined, created)).start(agent, group(), SpiralThreadOpeners(), sheet = null)

            assertThat(start).isEqualTo(SpiralThreadStart.Failed)
            assertThat(joined).isEmpty()
            assertThat(created).isEmpty()
            assertThat(requests).isEmpty()
        }
    }

    @Test
    fun `an agent the lookup doesn't answer for starts in the device's joined DM with it, never a new one`() = runTest {
        // Message's lookup has no answer (not this platform's agent, or someone else's): the chat is found as with a person
        message = { null }
        val device = RoomId("!device:server.org")
        val client = client().apply {
            givenFindDmResult(Result.success(device))
            givenGetRoomResult(device, dm(roomId = device))
            createDmResult = { _, _ -> error("No DM is made for a thread") }
        }

        val start = starter(client).start(agent, group(), SpiralThreadOpeners(), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Opened(dmRoomId = device, threadRoot = rootId, notice = null))
    }

    @Test
    fun `Message finding no DM it may open fails the start, and no DM is made`() = runTest {
        // Message's lookup has no answer, and the device has no DM with the agent: Message would create one, which a thread never does
        message = { null }
        val created = mutableListOf<UserId>()
        val client = client().apply {
            givenFindDmResult(Result.success(null))
            createDmResult = { user, _ ->
                created += user
                Result.success(dmId)
            }
        }

        assertThat(starter(client).start(agent, group(), SpiralThreadOpeners(), sheet = null)).isEqualTo(SpiralThreadStart.Failed)
        assertThat(created).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a failed read of the device's DM fails the start, never taken as no DM to make one`() = runTest {
        message = { null }
        val created = mutableListOf<UserId>()
        val client = client().apply {
            givenFindDmResult(Result.failure(IllegalStateException("store closed")))
            createDmResult = { user, _ ->
                created += user
                Result.success(dmId)
            }
        }

        assertThat(starter(client).start(agent, group(), SpiralThreadOpeners(), sheet = null)).isEqualTo(SpiralThreadStart.Failed)
        assertThat(created).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a DM the platform doesn't give back says why, in Message's words, and sends nothing`() = runTest {
        for (canRetry in listOf(true, false)) {
            message = { AgentChatAnswer.Failed(AgentChatNotGivenBackException(messageResId = 7, canRetry = canRetry)) }

            val start = starter(client()).start(agent, group(), SpiralThreadOpeners(), sheet = null)

            assertThat(start).isEqualTo(SpiralThreadStart.DmNotGiven(7, canRetry = canRetry))
        }
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `any other failure of Message fails the start`() = runTest {
        message = { AgentChatAnswer.Failed(IllegalStateException("offline")) }

        assertThat(starter(client()).start(agent, group(), SpiralThreadOpeners(), sheet = null)).isEqualTo(SpiralThreadStart.Failed)
        assertThat(dmSends).isEmpty()
    }

    private val alice = aRoomMember(UserId("@alice:server.org"), displayName = "Alice")

    /** A room whose roster in hand is Alice alone, and whose load does [load] to the room's members, as the real room's does. */
    private fun TestScope.roomOfOne(load: FakeBaseRoom.() -> Unit) =
        FakeBaseRoom(roomId = groupId, initialRoomInfo = aRoomInfo(id = groupId, name = "Group"), roomCoroutineScope = backgroundScope).apply {
            givenRoomMembersState(RoomMembersState.Ready(persistentListOf(alice)))
            givenUpdateMembersResult { load() }
        }

    @Test
    fun `a roster of one whose load fails sends no root naming only the cached people`() = runTest {
        // The real room's load never throws: it leaves the roster in Error, the cached members still there
        val room = roomOfOne { givenRoomMembersState(RoomMembersState.Error(IllegalStateException("offline"), persistentListOf(alice))) }

        assertThat(starter(client()).start(agent, room, SpiralThreadOpeners(), sheet = null)).isEqualTo(SpiralThreadStart.Failed)
        assertThat(requests).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a roster in hand whose only person is the requester is loaded, and its failed load sends no root (iOS 58681e9661)`() = runTest {
        // Three in hand, one person: an invited guest, this server's agent and a service member are no people of the root
        val inHand = persistentListOf(
            alice,
            aRoomMember(UserId("@carol:server.org"), displayName = "Carol", membership = RoomMembershipState.INVITE),
            aRoomMember(UserId("@assistant-alice:server.org"), displayName = "Alice's assistant"),
            aRoomMember(UserId("@bot:server.org"), displayName = "Bot", isServiceMember = true),
        )
        var loads = 0
        val room = roomOfOne {
            loads++
            givenRoomMembersState(RoomMembersState.Error(IllegalStateException("offline"), inHand))
        }.apply { givenRoomMembersState(RoomMembersState.Ready(inHand)) }

        assertThat(starter(client()).start(agent, room, SpiralThreadOpeners(), sheet = null)).isEqualTo(SpiralThreadStart.Failed)
        assertThat(loads).isEqualTo(1)
        assertThat(requests).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a roster in hand with another person goes on without a load`() = runTest {
        val bob = aRoomMember(UserId("@bob:server.org"), displayName = "Bob")
        var loads = 0
        val room = roomOfOne { loads++ }.apply { givenRoomMembersState(RoomMembersState.Ready(persistentListOf(alice, bob))) }

        assertThat(starter(client()).start(agent, room, SpiralThreadOpeners(), sheet = null)).isInstanceOf(SpiralThreadStart.Opened::class.java)
        assertThat(loads).isEqualTo(0)
        assertThat(requests.single().members).containsExactly(SpiralRequestMember("@alice:server.org", "Alice"), SpiralRequestMember("@bob:server.org", "Bob"))
    }

    @Test
    fun `a roster of one whose load doesn't land sends no root either`() = runTest {
        // A load already running returns at once, the roster still pending; it never lands here
        val room = roomOfOne { givenRoomMembersState(RoomMembersState.Pending(persistentListOf(alice))) }

        assertThat(starter(client()).start(agent, room, SpiralThreadOpeners(), sheet = null)).isEqualTo(SpiralThreadStart.Failed)
        assertThat(requests).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a roster that can't be read uploads no seed's file, and the start fails as before`() = runTest {
        // The people are read before the file goes up: a stop here must leave no file nobody names
        val room = roomOfOne { givenRoomMembersState(RoomMembersState.Error(IllegalStateException("offline"), persistentListOf(alice))) }

        val start = starter(client()).start(agent, room, SpiralThreadOpeners(seed = SpiralSeed("Poll", "1:1", source = "code")), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Failed)
        assertThat(uploads).isEmpty()
        assertThat(fileChecks).isEmpty()
        assertThat(requests).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a roster of one whose load lands names everyone it found`() = runTest {
        val bob = aRoomMember(UserId("@bob:server.org"), displayName = "Bob")
        val room = roomOfOne { givenRoomMembersState(RoomMembersState.Ready(persistentListOf(alice, bob))) }

        assertThat(
            starter(client()).start(agent, room, SpiralThreadOpeners(), sheet = null)
        ).isInstanceOf(SpiralThreadStart.Opened::class.java)
        assertThat(requests.single().members).containsExactly(SpiralRequestMember("@alice:server.org", "Alice"), SpiralRequestMember("@bob:server.org", "Bob"))
    }

    @Test
    fun `a root the crate won't write sends nothing`() = runTest {
        requestContent = { null }

        assertThat(starter(client()).start(agent, group(), SpiralThreadOpeners(), sheet = null)).isEqualTo(SpiralThreadStart.Failed)
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a DM the person isn't in fails before anything is written`() = runTest {
        assertThat(
            starter(client(dm = null)).start(agent, group(), SpiralThreadOpeners(), sheet = null)
        ).isEqualTo(SpiralThreadStart.Failed)
        assertThat(requests).isEmpty()
    }

    @Test
    fun `the openers go marker, seed, words, each in the thread`() = runTest {
        val editing = SpiralEditing(roomId = groupId, eventId = EventId("\$live"), roomName = "Group", title = "Poll")
        val seed = SpiralSeed(title = "Poll", aspect = "4:3", source = "code", asks = "make it blue")

        val start = starter(
            client()
        ).start(agent, group(), SpiralThreadOpeners(editing = editing, seed = seed, words = "and red"), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Opened(dmId, rootId, notice = null))
        assertThat(dmSends).containsExactly("root", "marker:\$live@\$root", "seed", "words").inOrder()
        assertThat(seeds.single()).isEqualTo(
            SeedContentCall(rootId.value, rootId.value, "s:Poll", "Poll", "4:3", "ss", SEED_FILE, "server.org", "make it blue")
        )
    }

    @Test
    fun `the seed is checked with exactly what it will carry before the root goes`() = runTest {
        val seed = SpiralSeed(title = "Poll", aspect = "4:3", source = "code", asks = "make it blue")

        starter(client()).start(agent, group(), SpiralThreadOpeners(seed = seed), sheet = null)

        assertThat(seedPacks.single()).isEqualTo("code")
        assertThat(seedChecks.single()).isEqualTo(SeedCheckCall("s:Poll", "Poll", "4:3", "make it blue"))
        val sent = seeds.single()
        assertThat(SeedCheckCall(sent.body, sent.title, sent.aspect, sent.asks)).isEqualTo(seedChecks.single())
    }

    @Test
    fun `a seed too large for an encrypted event sends nothing at all, the root neither, and makes no DM`() = runTest {
        seedCheck = { SpiralSeedRefusal.TooLarge }
        val dmsCreated = mutableListOf<UserId>()
        val client = client().apply {
            givenFindDmResult(Result.success(null))
            createDmResult = { userId, _ ->
                dmsCreated += userId
                Result.success(dmId)
            }
        }
        val seed = SpiralSeed(title = "Snowman", aspect = "1:1", source = "x".repeat(70_000))

        val start = starter(client).start(agent, group(), SpiralThreadOpeners(seed = seed, words = "hi"), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.TooLarge)
        assertThat(dmSends).isEmpty()
        assertThat(requests).isEmpty()
        assertThat(dmsCreated).isEmpty()
        assertThat(messageLookups).isEmpty()
    }

    @Test
    fun `a seed check that fails is a failure that sends nothing, the root neither, and makes no DM`() = runTest {
        seedCheck = { throw IllegalStateException("ffi") }
        val dmsCreated = mutableListOf<UserId>()
        val client = client().apply {
            givenFindDmResult(Result.success(null))
            createDmResult = { userId, _ ->
                dmsCreated += userId
                Result.success(dmId)
            }
        }
        val seed = SpiralSeed(title = "Poll", aspect = "1:1", source = "code")

        val start = starter(client).start(agent, group(), SpiralThreadOpeners(seed = seed, words = "hi"), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Failed)
        assertThat(seedChecks).hasSize(1)
        assertThat(dmSends).isEmpty()
        assertThat(requests).isEmpty()
        assertThat(dmsCreated).isEmpty()
        assertThat(messageLookups).isEmpty()
    }

    @Test
    fun `change of a post whose code is too large to seed sends nothing and says so`() = runTest {
        seedCheck = { SpiralSeedRefusal.TooLarge }

        val start = starter(
            client()
        ).change(aChange(), group(), personalAgents = { Result.success(listOf(agent)) }, agentDms = { error("Not expected") }, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.TooLarge)
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a seed with no code sends nothing, uploads nothing, and says the code wasn't sent`() = runTest {
        seedPack = { Result.failure(SpiralSeedRefusedException(SpiralSeedRefusal.NoCode)) }

        val start = starter(
            client()
        ).start(agent, group(), SpiralThreadOpeners(seed = SpiralSeed("Poll", "1:1", source = ""), words = "hi"), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.CodeNotSent)
        assertThat(dmSends).isEmpty()
        assertThat(uploads).isEmpty()
        assertThat(messageLookups).isEmpty()
    }

    @Test
    fun `code past what a seed carries is too large before anything, the DM's lookup included`() = runTest {
        seedPack = { Result.failure(SpiralSeedRefusedException(SpiralSeedRefusal.SourceTooLarge(65_537))) }

        val start = starter(client()).start(agent, group(), SpiralThreadOpeners(seed = SpiralSeed("Poll", "1:1", source = "-".repeat(65_537))), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.TooLarge)
        assertThat(seedChecks).isEmpty()
        assertThat(dmSends).isEmpty()
        assertThat(uploads).isEmpty()
        assertThat(messageLookups).isEmpty()
    }

    @Test
    fun `a seed's file goes up before anything is said, and the seed names it on the session's own server`() = runTest {
        val seed = SpiralSeed(title = "Poll", aspect = "1:1", source = "code")

        val start = starter(client()).start(agent, group(), SpiralThreadOpeners(seed = seed, words = "hi"), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Opened(dmId, rootId, notice = null))
        // The packed bytes, uploaded with nothing in the DM yet; then the file checked as the seed will name it
        assertThat(uploads.single().first).isSameInstanceAs(packedSeed.packed)
        assertThat(uploads.single().second).isEqualTo(0)
        assertThat(fileChecks.single()).isEqualTo(SEED_FILE to "server.org")
        assertThat(dmSends).containsExactly("root", "seed", "words").inOrder()
        assertThat(seeds.single().sha256).isEqualTo("ss")
        assertThat(seeds.single().fileJson).isEqualTo(SEED_FILE)
        assertThat(seeds.single().ownServer).isEqualTo("server.org")
    }

    @Test
    fun `a DM still an invite uploads nothing`() = runTest {
        val start = starter(dmClient(CurrentUserMembership.INVITED, mutableListOf(), mutableListOf()))
            .start(agent, group(), SpiralThreadOpeners(seed = SpiralSeed("Poll", "1:1", source = "code")), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.AcceptInvite(dmId))
        assertThat(seedPacks).hasSize(1)
        assertThat(uploads).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `an upload that fails, a file Rust refuses, or no server name leave no root and say the code wasn't sent`() = runTest {
        val seed = SpiralSeed(title = "Poll", aspect = "1:1", source = "code")
        val cases = listOf<Pair<String, () -> Unit>>(
            "upload" to { upload = { Result.failure(IllegalStateException("offline")) } },
            "file check" to { seedFileCheck = { SpiralSeedRefusal.BadFile } },
            "server name" to { ownServer = { Result.failure(IllegalStateException("no user id")) } },
        )
        for ((name, breakIt) in cases) {
            upload = { Result.success(SpiralEncryptedUpload("mxc://server.org/seed", SEED_FILE)) }
            seedFileCheck = { null }
            ownServer = { Result.success("server.org") }
            breakIt()
            dmSends.clear()
            requests.clear()

            val start = starter(client()).start(agent, group(), SpiralThreadOpeners(seed = seed, words = "hi"), sheet = null)

            assertWithMessage(name).that(start).isEqualTo(SpiralThreadStart.CodeNotSent)
            assertWithMessage(name).that(dmSends).isEmpty()
            assertWithMessage(name).that(requests).isEmpty()
        }
    }

    @Test
    fun `change whose seed can't go says the code wasn't sent`() = runTest {
        upload = { Result.failure(IllegalStateException("offline")) }

        val start = starter(
            client()
        ).change(aChange(), group(), personalAgents = { Result.success(listOf(agent)) }, agentDms = namedDms, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.CodeNotSent)
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `a seed the crate refuses opens the thread and says the code wasn't sent, the words still go`() = runTest {
        seedContent = { null }
        val seed = SpiralSeed(title = "Poll", aspect = "1:1", source = "x".repeat(70_000))

        val start = starter(client()).start(agent, group(), SpiralThreadOpeners(seed = seed, words = "hi"), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Opened(dmId, rootId, SpiralOpenerNotice.CodeNotSent))
        assertThat(dmSends).containsExactly("root", "words").inOrder()
    }

    @Test
    fun `words that don't send open the thread and say the description wasn't sent`() = runTest {
        dmSend = { if (it == "words") Result.failure(IllegalStateException("offline")) else Result.success(rootId) }

        val start = starter(client()).start(agent, group(), SpiralThreadOpeners(words = "hi"), sheet = null)

        assertThat(start).isEqualTo(SpiralThreadStart.Opened(dmId, rootId, SpiralOpenerNotice.DescriptionNotSent))
    }

    @Test
    fun `not now on the resolve sheet for the root ends quietly`() = runTest {
        dmSend = { Result.failure(SpiralRawSendException.IdentityViolations(listOf(agent))) }

        val start = starter(
            client()
        ).start(agent, group(), SpiralThreadOpeners(words = "hi"), sheet = { _, _ -> SpiralRefusalAnswer.NotNow })

        assertThat(start).isEqualTo(SpiralThreadStart.NotNow)
        assertThat(dmSends).containsExactly("root")
    }

    @Test
    fun `a resolve sheet for the root that couldn't be shown fails the start, for the person to be told`() = runTest {
        dmSend = { Result.failure(SpiralRawSendException.IdentityViolations(listOf(agent))) }

        val start = starter(
            client()
        ).start(agent, group(), SpiralThreadOpeners(words = "hi"), sheet = { _, _ -> SpiralRefusalAnswer.NotShown })

        assertThat(start).isEqualTo(SpiralThreadStart.Failed)
        assertThat(dmSends).containsExactly("root")
    }

    private val originId = RoomId("!origin:server.org")
    private val originRoot = EventId("\$first")
    private val rawRoot = """{"type":"m.room.message","event_id":"${'$'}first"}"""

    /** What went into the origin's room, in order. */
    private val originSends = mutableListOf<String>()

    /** The origin's room, whose root read gives [rootRead]. */
    private fun TestScope.originRoom(
        rootRead: (EventId, SpiralRelationType?) -> Result<SpiralEventWithRelations> = { eventId, relationType ->
            assertThat(eventId).isEqualTo(originRoot)
            assertThat(relationType).isEqualTo(SpiralRelationType.REPLACEMENT)
            Result.success(SpiralEventWithRelations(rawRoot, emptyList()))
        },
    ): FakeJoinedRoom {
        val base = FakeBaseRoom(
            roomId = originId,
            initialRoomInfo = aRoomInfo(id = originId, isDirect = true),
            roomCoroutineScope = backgroundScope,
            spiral = FakeSpiralRoom(
                events = FakeSpiralRoomEvents(
                    sendRawResult = { _, content, _ ->
                        originSends += content
                        Result.success(EventId("\$marker"))
                    },
                    loadOrFetchEventWithRelationsResult = rootRead,
                ),
            ),
        )
        return FakeJoinedRoom(baseRoom = base)
    }

    /** The person's own agents' owner DMs, as the agents store's read models give them. */
    private val agentDm = SpiralPostAgentDm(agentUserId = agent.value, ownerDmRoomId = originId.value)

    private fun givenAnOrigin(threadRoot: String = originRoot.value) {
        artifactOutcome = SpiralArtifactOutcome.Fetched(
            SpiralAppArtifact(
                "aa",
                aSpiralAppManifest().copy(origin = SpiralAppOrigin(originId.value, threadRoot)),
                "export default () => null".encodeToByteArray(),
                isCompiled = false,
            )
        )
    }

    private suspend fun TestScope.changeWithOrigin(
        origin: FakeJoinedRoom?,
        threadRoot: String = originRoot.value,
        agentDms: suspend () -> Result<List<SpiralPostAgentDm>> = { Result.success(listOf(agentDm)) },
    ): SpiralChangeStart {
        givenAnOrigin(threadRoot)
        val client = client().apply { givenGetRoomResult(originId, origin) }
        return starter(client).change(aChange(), group(), personalAgents = { Result.success(listOf(agent)) }, agentDms = agentDms, sheet = null)
    }

    @Test
    fun `change whose origin rust calls its thread opens it with the editing marker`() = runTest {
        originAnswer = SpiralPostOriginCheck.Thread

        val start = changeWithOrigin(originRoom())

        assertThat(start).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(originId, originRoot, notice = null)))
        assertThat(originSends).containsExactly("marker:\$live@\$first")
        assertThat(dmSends).isEmpty()
        // Rust is asked with the person's agent DMs as the read models give them
        assertThat(originChecks).containsExactly(
            OriginCheckCall(SpiralAppOrigin(originId.value, originRoot.value), listOf(agentDm), rawRoot, A_SESSION_ID.value)
        )
    }

    @Test
    fun `change whose origin's root isn't at hand opens the origin thread with no marker`() = runTest {
        originAnswer = SpiralPostOriginCheck.RootNotAtHand

        val start = changeWithOrigin(originRoom())

        assertThat(start).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(originId, originRoot, notice = null)))
        assertThat(originSends).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `change whose origin rust calls no thread takes the no-origin path, nothing into the origin's room`() = runTest {
        originAnswer = SpiralPostOriginCheck.NotThread

        val start = changeWithOrigin(originRoom(), agentDms = { Result.success(emptyList()) })

        assertThat(originChecks.single().agentDms).isEmpty()
        assertThat(start).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmId, rootId, notice = null)))
        assertThat(originSends).isEmpty()
        assertThat(dmSends).containsExactly("root", "marker:\$live@\$root", "seed").inOrder()
        assertThat(seedPacks.single()).isEqualTo("export default () => null")
    }

    @Test
    fun `a root read that got no answer is asked as no root, and root not at hand opens with no marker`() = runTest {
        originAnswer = SpiralPostOriginCheck.RootNotAtHand

        val start = changeWithOrigin(originRoom(rootRead = { _, _ -> Result.failure(ClientException.Generic("error sending request", "Reqwest")) }))

        assertThat(originChecks.single().rootEvent).isNull()
        assertThat(originChecks.single().agentDms).containsExactly(agentDm)
        assertThat(start).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(originId, originRoot, notice = null)))
        assertThat(originSends).isEmpty()
    }

    @Test
    fun `a root the server doesn't have is no origin, never one out of reach`() = runTest {
        originAnswer = SpiralPostOriginCheck.RootNotAtHand
        val notFound = ClientException.MatrixApi(ErrorKind.NotFound, "M_NOT_FOUND", "Event not found.", null)

        val start = changeWithOrigin(originRoom(rootRead = { _, _ -> Result.failure(notFound) }), agentDms = namedDms)

        assertThat(originChecks).isEmpty()
        assertThat(start).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmId, rootId, notice = null)))
        assertThat(originSends).isEmpty()
        assertThat(dmSends).containsExactly("root", "marker:\$live@\$root", "seed").inOrder()
    }

    @Test
    fun `a root id that doesn't parse is no origin, whether the app or the sdk refuses it`() = runTest {
        originAnswer = SpiralPostOriginCheck.RootNotAtHand

        // The app's own parse
        val byTheApp = changeWithOrigin(originRoom(), threadRoot = "first", agentDms = namedDms)
        // The SDK's: ruma's parse error flattened into Generic, its name as the details
        val bySdk = changeWithOrigin(
            originRoom(rootRead = { _, _ -> Result.failure(ClientException.Generic("leading sigil is incorrect or missing", "MissingLeadingSigil")) }),
            agentDms = namedDms,
        )

        assertThat(originChecks).isEmpty()
        assertThat(byTheApp).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmId, rootId, notice = null)))
        assertThat(bySdk).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmId, rootId, notice = null)))
        assertThat(originSends).isEmpty()
    }

    @Test
    fun `a root read is definite only for not found or an id that doesn't parse`() {
        assertThat(ClientException.MatrixApi(ErrorKind.NotFound, "M_NOT_FOUND", "", null).isNoSuchEvent()).isTrue()
        for (variant in listOf("Empty", "InvalidCharacters", "InvalidServerName", "MaximumLengthExceeded", "MissingColon", "MissingLeadingSigil")) {
            assertThat(ClientException.Generic("bad id", variant).isNoSuchEvent()).isTrue()
        }
        assertThat(ClientException.MatrixApi(ErrorKind.Forbidden, "M_FORBIDDEN", "", null).isNoSuchEvent()).isFalse()
        assertThat(ClientException.Generic("error sending request", "Reqwest(reqwest::Error { kind: Request })").isNoSuchEvent()).isFalse()
        assertThat(ClientException.Generic("x", null).isNoSuchEvent()).isFalse()
        assertThat(IllegalStateException("timeout").isNoSuchEvent()).isFalse()
    }

    @Test
    fun `an origin room the person isn't in takes the no-origin path, nothing asked`() = runTest {
        // The person's agent DM is another room: the new thread goes there
        val start = changeWithOrigin(origin = null, agentDms = namedDms)

        assertThat(originChecks).isEmpty()
        assertThat(start).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmId, rootId, notice = null)))
    }

    @Test
    fun `change with an origin whose agent dms can't be read is a failure, nothing asked`() = runTest {
        val start = changeWithOrigin(originRoom(), agentDms = { Result.failure(IllegalStateException("offline")) })

        assertThat(start).isEqualTo(SpiralChangeStart.Failed)
        assertThat(originChecks).isEmpty()
        assertThat(originSends).isEmpty()
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `change without an origin and one personal agent starts a thread seeded with the post's code`() = runTest {
        val start = starter(
            client()
        ).change(aChange(), group(), personalAgents = { Result.success(listOf(agent)) }, agentDms = namedDms, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.Opened(SpiralThreadStart.Opened(dmId, rootId, notice = null)))
        assertThat(dmSends).containsExactly("root", "marker:\$live@\$root", "seed").inOrder()
        assertThat(seedPacks.single()).isEqualTo("export default () => null")
        assertThat(seeds.single().title).isEqualTo("Poll")
    }

    @Test
    fun `change without an origin and no single personal agent says there's no origin`() = runTest {
        val two = listOf(agent, UserId("@assistant-alice2:server.org"))

        assertThat(
            starter(client()).change(aChange(), group(), personalAgents = { Result.success(emptyList()) }, agentDms = { error("Not expected") }, sheet = null)
        )
            .isEqualTo(SpiralChangeStart.NoOrigin)
        assertThat(starter(client()).change(aChange(), group(), personalAgents = { Result.success(two) }, agentDms = { error("Not expected") }, sheet = null))
            .isEqualTo(SpiralChangeStart.NoOrigin)
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `change whose agents can't be read is a failure, never no origin`() = runTest {
        val start = starter(
            client()
        ).change(aChange(), group(), personalAgents = { Result.failure(IllegalStateException("offline")) }, agentDms = { error("Not expected") }, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.Failed)
    }

    @Test
    fun `change of a post whose code can't be loaded is a failure`() = runTest {
        artifactOutcome = SpiralArtifactOutcome.Unavailable

        val start = starter(
            client()
        ).change(aChange(), group(), personalAgents = { Result.success(listOf(agent)) }, agentDms = { error("Not expected") }, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.Failed)
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `change of a post whose file the server no longer has says so, nothing asked or sent (D10)`() = runTest {
        artifactOutcome = SpiralArtifactOutcome.NotFound

        val start = starter(
            client()
        ).change(aChange(), group(), personalAgents = { error("Not expected") }, agentDms = { error("Not expected") }, sheet = null)

        assertThat(start).isEqualTo(SpiralChangeStart.FileGone)
        assertThat(dmSends).isEmpty()
    }

    @Test
    fun `change of a post whose bytes were refused or too large stays a failure`() = runTest {
        for (outcome in listOf(SpiralArtifactOutcome.Refused, SpiralArtifactOutcome.TooLarge(3_000_000))) {
            artifactOutcome = outcome

            val start = starter(
                client()
            ).change(aChange(), group(), personalAgents = { error("Not expected") }, agentDms = { error("Not expected") }, sheet = null)

            assertThat(start).isEqualTo(SpiralChangeStart.Failed)
        }
    }

    private fun aChange() = SpiralChangeRequest(eventId = EventId("\$live"), title = "Poll", sha256 = "aa", source = MediaSource("mxc://server.org/a"))

    private companion object {
        /** An upload's `EncryptedFile`, as the SDK writes it; its key is the test's own. */
        const val SEED_FILE = """{"v":"v2","url":"mxc://server.org/seed","key":{"k":"test"},"iv":"iv","hashes":{"sha256":"h"}}"""
    }
}
