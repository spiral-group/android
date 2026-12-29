/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistants
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsFactory
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsHost
import io.element.android.features.spiralcall.impl.agentcenter.FakeAgentCenter
import io.element.android.features.spiralcall.impl.agentcenter.FakePickedAssistant
import io.element.android.features.spiralcall.impl.language.CallLanguage
import io.element.android.features.spiralcall.impl.language.CallLanguages
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.language.aCallLanguage
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.session.FakeCallTransport
import io.element.android.features.spiralcall.impl.session.membership
import io.element.android.features.spiralcall.impl.transport.CallTransportFactory
import io.element.android.libraries.agents.api.OwnAgentsOfAccounts
import io.element.android.libraries.agents.test.FakeOwnAgents
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.spiral.SpiralMemberHint
import io.element.android.libraries.matrix.api.spiral.calls.SpiralAssistantChat
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslations
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslatedCall
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRtcSession
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallRules
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallTranslation
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import io.element.android.features.spiralcall.impl.session.FakeSpiralRtcSession as FakeCallRtcSession

/** Opening a call's session on its room (check of a fix): a room taken is given back on every way out. */
private const val ASSISTANT = "@assistant-me:server.org"
private const val BOBS_ASSISTANT = "@assistant-bob:server.org"

/** Mine too, though its name doesn't say so: only the list of my agents does. */
private const val MY_SECOND = "@assistant-me-2:server.org"

/** Bob, who may write the hint, names an agent that never joined: the SDK counts it active. */
private val MADE_UP_HINT = SpiralMemberHint(serviceMembers = listOf("@assistant-madeup:server.org"), activeServiceMembersCount = 1)

class MatrixCallSessionsTest {
    @Test
    fun `a session that throws while it is made gives its room back`() = runTest {
        val room = FakeBaseRoom(spiral = FakeSpiralRoom(createRtcSessionResult = { throw AN_EXCEPTION }))
        val opened = runCatchingExceptions {
            sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope)
        }
        assertThat(opened.isFailure).isTrue()
        room.assertDestroyed()
    }

    @Test
    fun `an open cut off while its session is made (the registry's bound) gives its room back`() = runTest {
        val room = FakeBaseRoom(spiral = FakeSpiralRoom(createRtcSessionResult = { error("never reached") }))
        val opening = launch { sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope) }
        runCurrent()
        opening.cancel()
        runCurrent()
        room.assertDestroyed()
    }

    @Test
    fun `a call reads the room's member hint and its members, and leaves the joined hinted agents out`() = runTest {
        val opened = open(
            // A renamed chat with my assistant: no heroes to say who it is with
            info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList()),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = listOf(aRoomMember(A_SESSION_ID), aRoomMember(UserId(ASSISTANT))),
        )
        assertThat(opened.scope).isEqualTo(CallScope.ASSISTANT)
        opened.discard()
    }

    @Test
    fun `a made-up agent in the hint doesn't make a chat with a person the assistant's`() = runTest {
        // Bob, who may write the hint, names an agent that never joined: the SDK counts it active (no member event)
        val opened = open(
            info = aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(A_USER_ID_2))),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf("@assistant-madeup:server.org"), activeServiceMembersCount = 1)),
            members = listOf(aRoomMember(A_SESSION_ID), aRoomMember(A_USER_ID_2)),
        )
        assertThat(opened.scope).isEqualTo(CallScope.DIRECT)
        opened.discard()
    }

    @Test
    fun `a call with a person has its assistants`() = runTest {
        val opened = open(aRoomInfo(isDirect = true, activeMembersCount = 2), Result.success(SpiralMemberHint(emptyList(), 0)), members = null)
        assertThat(opened.scope).isNotEqualTo(CallScope.ASSISTANT)
        assertThat(opened.session.assistantControls).isNotNull()
    }

    @Test
    fun `only a call in a chat with nobody but assistants can have the interpreter`() = runTest {
        val asked = mutableListOf<Boolean>()
        val room = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                createRtcSessionResult = { Result.success(FakeCallRtcSession(CallLog())) },
                memberHintResult = { Result.failure(AN_EXCEPTION) }
            ),
        )
        val assistants = CallAssistantsFactory { _, _, isWithAssistants ->
            asked += isWithAssistants
            { host, scope -> someAssistants(host, scope) }
        }
        for (hero in listOf(A_USER_ID_2, UserId(ASSISTANT))) {
            room.givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(hero))))
            val opened = sessionsOn(room, callAssistants = assistants)
                .open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope)
            assertThat(checkNotNull(opened).session.assistantControls).isNotNull()
            opened.discard()
        }
        assertThat(asked).containsExactly(false, true).inOrder()
    }

    @Test
    fun `made-up agents in the hint don't make a big private group ring`() = runTest {
        val people = (1..9).map { aRoomMember(UserId("@person$it:server.org")) }
        val opened = open(
            info = aRoomInfo(isPublic = false, joinedMembersCount = 10),
            hint = Result.success(
                SpiralMemberHint(serviceMembers = listOf(ASSISTANT, "@agent-madeup-1:server.org", "@agent-madeup-2:server.org"), activeServiceMembersCount = 3)
            ),
            members = people + aRoomMember(UserId(ASSISTANT)),
        )
        // Ten joined, one of them the hinted assistant: nine is over the ring limit
        assertThat(opened.session.config.freshCall).isEqualTo(FreshCall.NOTIFICATION)
        opened.discard()
    }

    @Test
    fun `a group of eight people and their hinted agent rings`() = runTest {
        val people = (1..8).map { aRoomMember(UserId("@person$it:server.org")) }
        val opened = open(
            info = aRoomInfo(isPublic = false, joinedMembersCount = 9),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = people + aRoomMember(UserId(ASSISTANT)),
        )
        assertThat(opened.session.config.freshCall).isEqualTo(FreshCall.RING)
        opened.discard()
    }

    @Test
    fun `members that don't hold every joined one are no answer, the SDK's count, held to the hinted agents`() = runTest {
        val opened = open(
            info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList()),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = listOf(aRoomMember(A_SESSION_ID)),
        )
        assertThat(opened.scope).isEqualTo(CallScope.ASSISTANT)
        opened.discard()
    }

    @Test
    fun `members that can't be read are no answer, the SDK's count, held to the hinted agents`() = runTest {
        val opened = open(
            info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList()),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = null,
        )
        assertThat(opened.scope).isEqualTo(CallScope.ASSISTANT)
        opened.discard()
    }

    @Test
    fun `a member hint that can't be read leaves nobody out, as before the hint, fewer rings, never a failed call`() = runTest {
        val dm = open(
            info = aRoomInfo(isDm = true, rawName = "My assistant", joinedMembersCount = 2, heroes = emptyList()),
            hint = Result.failure(AN_EXCEPTION),
            members = null,
        )
        assertThat(dm.scope).isEqualTo(CallScope.DIRECT)
        dm.discard()
        val group = open(info = aRoomInfo(isPublic = false, joinedMembersCount = 9), hint = Result.failure(AN_EXCEPTION), members = null)
        assertThat(group.session.config.freshCall).isEqualTo(FreshCall.NOTIFICATION)
        group.discard()
    }

    @Test
    fun `a members read that never ends opens the call after 5 s, from the stored members it already published`() = runTest {
        val stored = persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(A_USER_ID_2))
        val fake = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                createRtcSessionResult = { Result.success(FakeSpiralRtcSession()) },
                memberHintResult = { Result.success(MADE_UP_HINT) },
            ),
        ).apply { givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(A_USER_ID_2)))) }
        // The stored members come at once, the server's never
        val room = object : BaseRoom by fake {
            override suspend fun updateMembers() {
                fake.givenRoomMembersState(RoomMembersState.Pending(stored))
                awaitCancellation()
            }
        }
        val opening = async { sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope) }
        advanceTimeBy(4_999)
        assertThat(opening.isCompleted).isFalse()
        advanceTimeBy(2)
        val opened = checkNotNull(opening.await())
        assertThat(opened.scope).isEqualTo(CallScope.DIRECT)
        opened.discard()
    }

    @Test
    fun `a members read that failed with every joined member stored uses them, not the SDK's count`() = runTest {
        lateinit var room: FakeBaseRoom
        room = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                createRtcSessionResult = { Result.success(FakeSpiralRtcSession()) },
                memberHintResult = { Result.success(MADE_UP_HINT) },
            ),
            updateMembersResult = {
                room.givenRoomMembersState(RoomMembersState.Error(AN_EXCEPTION, persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(A_USER_ID_2))))
            },
        ).apply { givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(A_USER_ID_2)))) }
        val opened = checkNotNull(sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope))
        assertThat(opened.scope).isEqualTo(CallScope.DIRECT)
        opened.discard()
    }

    // region The person's language (W8 § 3.5, A1): with the join, then each new code while the call runs

    @Test
    fun `a call joins with the language resolved from the kept catalog, and republishes each new code of the account's`() = runTest {
        val log = CallLog()
        val rtc = FakeCallRtcSession(log)
        val follows = mutableListOf<SessionId>()
        val codes = MutableSharedFlow<CallLanguage>()
        val languages = FakeCallLanguages(join = aCallLanguage("uk"), follow = { sessionId -> codes.also { follows += sessionId } })
        val noAgents = SpiralMemberHint(serviceMembers = emptyList(), activeServiceMembersCount = 0)
        val room = FakeBaseRoom(spiral = FakeSpiralRoom(createRtcSessionResult = { Result.success(rtc) }, memberHintResult = { Result.success(noAgents) }))
            .apply { givenRoomInfo(aRoomInfo(isPublic = false, joinedMembersCount = 3)) }
        val opened = checkNotNull(
            sessionsOn(room, languages, FakeSpiralCallRules(startRingsLambda = { _, _, _ -> true }), transportFactory = { _, _, _ -> FakeCallTransport(log) })
                .open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope)
        )
        opened.session.start()
        advanceTimeBy(1_000)
        assertThat(rtc.joins.single().language).isEqualTo("uk")
        assertThat(follows).containsExactly(A_SESSION_ID)

        codes.emit(aCallLanguage("en"))
        advanceTimeBy(1_000)
        assertThat(rtc.languages).containsExactly("en")
    }

    // endregion

    @Test
    fun `each call starts a translation of its own, for this account and this call's shape`() = runTest {
        val started = mutableListOf<SpiralTranslatedCall>()
        val translations = SpiralCallTranslations { call ->
            started += call
            FakeSpiralCallTranslation()
        }
        val room = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                createRtcSessionResult = { Result.success(FakeCallRtcSession(CallLog())) },
                memberHintResult = { Result.failure(AN_EXCEPTION) }
            ),
        )
        for ((hero, isEncrypted) in listOf(A_USER_ID_2 to true, UserId(ASSISTANT) to false)) {
            room.givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(hero)), isEncrypted = isEncrypted))
            checkNotNull(
                sessionsOn(room, callTranslations = translations)
                    .open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope)
            ).discard()
        }
        val ownIdentity = FakeCallRtcSession(CallLog()).ownIdentity
        assertThat(started).containsExactly(
            SpiralTranslatedCall(A_SESSION_ID, ownIdentity, isEncrypted = true, chat = null),
            SpiralTranslatedCall(A_SESSION_ID, ownIdentity, isEncrypted = false, chat = SpiralAssistantChat(joined = null, hinted = listOf(ASSISTANT))),
        ).inOrder()
    }

    // region Whom a call with assistants alone is with (Rust's rule, SDK spiral.13)

    @Test
    fun `beside somebody else's assistant my own is a helper, and the call has the name of whom Rust says it is with`() = runTest {
        val started = mutableListOf<SpiralTranslatedCall>()
        val opened = open(
            info = aRoomInfo(
                isDm = true,
                joinedMembersCount = 3,
                heroes = listOf(MatrixUser(UserId(ASSISTANT), "Mine"), MatrixUser(UserId(BOBS_ASSISTANT), "Bob's")),
            ),
            hint = Result.success(SpiralMemberHint(serviceMembers = listOf(ASSISTANT), activeServiceMembersCount = 1)),
            members = listOf(aRoomMember(A_SESSION_ID), aRoomMember(UserId(ASSISTANT)), aRoomMember(UserId(BOBS_ASSISTANT))),
            callTranslations = { call ->
                started += call
                FakeSpiralCallTranslation().apply { party = SpiralCallParty(agents = listOf(BOBS_ASSISTANT)) }
            },
        )
        assertThat(opened.scope).isEqualTo(CallScope.ASSISTANT)
        // All of them, as they are: who is whose isn't told here
        assertThat(started.single().chat)
            .isEqualTo(SpiralAssistantChat(joined = listOf(A_SESSION_ID.value, ASSISTANT, BOBS_ASSISTANT), hinted = listOf(ASSISTANT, BOBS_ASSISTANT)))
        assertThat(opened.title).isEqualTo("Bob's")
        assertThat(opened.peer).isEqualTo(UserId(BOBS_ASSISTANT))
        assertThat(opened.session.state.value.party.agents).containsExactly(BOBS_ASSISTANT)
        opened.discard()
    }

    /** The question before a call that ends another one names whom that call is then with ([MatrixCallTitles]). */
    @Test
    fun `the question before a call and the call's own title say the same name, beside somebody else's assistant too`() = runTest {
        val mine = MatrixUser(UserId(MY_SECOND), "Mine")
        val bobs = MatrixUser(UserId(BOBS_ASSISTANT), "Bob's")
        val olena = MatrixUser(A_USER_ID_2, "Olena")
        // By the list of my agents, as Rust tells it
        val translations = SpiralCallTranslations { call ->
            val hinted = call.chat?.hinted.orEmpty()
            FakeSpiralCallTranslation().apply {
                party = SpiralCallParty(agents = hinted.filterNot { agent -> agent in call.ownAgents.userIds }.ifEmpty { hinted })
            }
        }
        val ownAgents = FakeOwnAgents(listOf(MY_SECOND))
        val noHint = Result.success(SpiralMemberHint(serviceMembers = emptyList(), activeServiceMembersCount = 0))
        mapOf(listOf(mine, bobs) to "Bob's", listOf(mine) to "Mine", listOf(olena) to "Olena").forEach { (heroes, name) ->
            val info = aRoomInfo(isDm = true, name = "The chat", joinedMembersCount = heroes.size + 1L, heroes = heroes)
            val members = listOf(aRoomMember(A_SESSION_ID)) + heroes.map { aRoomMember(it.userId) }
            val opened = open(info, noHint, members, translations, ownAgents)
            val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, aRoom(info, noHint, members)) }
            val asked = MatrixCallTitles(FakeMatrixClientProvider { Result.success(client) }, translations, ownAgents).of(A_SESSION_ID, A_ROOM_ID)
            assertThat(listOf(asked, opened.title)).containsExactly(name, name)
            opened.discard()
        }
    }

    /** Whose an assistant with an unusual name is only the list of my agents says: kept on this phone, it is known before the call reads it. */
    @Test
    fun `my assistant with another name has its page from the first frame`() = runTest {
        val opened = openWithMySecond(known = listOf(MY_SECOND))
        val party = opened.session.state.value.party
        assertThat(party.agents).containsExactly(MY_SECOND)
        assertThat(party.areOwn).isTrue()
        // Kept, not read: one added on another device since isn't in it
        assertThat(asked.single().ownAgents).isEqualTo(SpiralOwnAgents.Kept(listOf(MY_SECOND)))
        opened.discard()
        // Never read: nobody's yet, and that is what Rust is told
        val unread = openWithMySecond(known = null)
        assertThat(unread.session.state.value.party.areOwn).isFalse()
        assertThat(asked.last().ownAgents).isEqualTo(SpiralOwnAgents.NotRead)
        unread.discard()
    }

    @Test
    fun `beside somebody else's assistant, mine with another name is a helper too, and the call log's peer is theirs`() = runTest {
        val opened = openWithMySecond(known = listOf(MY_SECOND), BOBS_ASSISTANT)
        assertThat(opened.peer).isEqualTo(UserId(BOBS_ASSISTANT))
        opened.discard()
    }

    private val asked = mutableListOf<SpiralTranslatedCall>()

    /** A chat with my second assistant and [others]; whom the call is with is told as Rust does, by the list it is given. */
    private suspend fun TestScope.openWithMySecond(known: List<String>?, vararg others: String): OpenedCall {
        val agents = listOf(MY_SECOND) + others
        return open(
            info = aRoomInfo(isDm = true, joinedMembersCount = agents.size + 1L, heroes = agents.map { MatrixUser(UserId(it)) }),
            hint = Result.success(SpiralMemberHint(serviceMembers = emptyList(), activeServiceMembersCount = 0)),
            members = (listOf(A_SESSION_ID.value) + agents).map { aRoomMember(UserId(it)) },
            callTranslations = { call ->
                asked += call
                val (mine, theirs) = agents.partition { agent -> agent in call.ownAgents.userIds }
                FakeSpiralCallTranslation().apply { party = SpiralCallParty(agents = theirs.ifEmpty { mine }, areOwn = theirs.isEmpty()) }
            },
            ownAgents = FakeOwnAgents(known),
        )
    }

    @Test
    fun `the chat's members go to Rust whole or not at all, and again when somebody joins`() = runTest {
        val translation = FakeSpiralCallTranslation()
        lateinit var room: FakeBaseRoom
        var members: List<RoomMember>? = null
        room = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                createRtcSessionResult = { Result.success(FakeCallRtcSession(CallLog())) },
                memberHintResult = { Result.success(SpiralMemberHint(emptyList(), 0)) },
            ),
            updateMembersResult = { members?.let { room.givenRoomMembersState(RoomMembersState.Ready(it.toImmutableList())) } },
        ).apply { givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, heroes = listOf(MatrixUser(UserId(ASSISTANT))))) }
        val opened = checkNotNull(
            sessionsOn(
                room,
                callRules = FakeSpiralCallRules(startRingsLambda = { _, _, _ -> false }),
                callTranslations = { translation },
                transportFactory = { _, _, _ -> FakeCallTransport(CallLog()) },
            )
                .open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = true, scope = backgroundScope)
        )
        fun chat() = translation.looks.last().facts.chat
        opened.session.start()
        advanceTimeBy(1_000)
        assertThat(chat()).isEqualTo(SpiralAssistantChat(joined = null, hinted = listOf(ASSISTANT)))
        val (me, mine, bobs) = listOf(A_SESSION_ID, UserId(ASSISTANT), UserId(BOBS_ASSISTANT)).map(::aRoomMember)
        // A part of them, as the store has it first
        room.givenRoomMembersState(RoomMembersState.Pending(persistentListOf(me)))
        advanceTimeBy(1_000)
        assertThat(chat()?.joined).isNull()
        room.givenRoomMembersState(RoomMembersState.Ready(persistentListOf(me, mine)))
        advanceTimeBy(1_000)
        assertThat(chat()?.joined).containsExactly(A_SESSION_ID.value, ASSISTANT)
        // Bob's joins: a list that is one short is none, and it is read again
        members = listOf(me, mine, bobs)
        room.givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 3, heroes = listOf(MatrixUser(UserId(ASSISTANT)))))
        advanceTimeBy(1_000)
        assertThat(chat()?.joined).containsExactly(A_SESSION_ID.value, ASSISTANT, BOBS_ASSISTANT)
        assertThat(translation.looks.mapNotNull { it.facts.chat?.joined?.size }.toSet()).containsExactly(2, 3)
        opened.session.hangUp()
        advanceTimeBy(5_000)
    }

    // endregion

    // region Whether the start rings (Rust's rule, SDK spiral.8), for this account

    @Test
    fun `a room that shows a call asks Rust with the users in it and this account, and a room without one with nobody`() = runTest {
        val asked = mutableListOf<Triple<Boolean, List<UserId>?, UserId>>()
        val rules = FakeSpiralCallRules(startRingsLambda = { isAnswer, participants, ownUserId ->
            asked += Triple(isAnswer, participants, ownUserId)
            true
        })
        val assistant = UserId(ASSISTANT)
        for (hasRoomCall in listOf(true, false)) {
            val log = CallLog()
            val rtc = FakeCallRtcSession(log).apply { memberships = { Result.success(listOf(membership(ASSISTANT, "AGENT"))) } }
            val room = FakeBaseRoom(
                spiral = FakeSpiralRoom(createRtcSessionResult = { Result.success(rtc) }, memberHintResult = { Result.failure(AN_EXCEPTION) }),
            ).apply { givenRoomInfo(aRoomInfo(isDm = true, joinedMembersCount = 2, hasRoomCall = hasRoomCall)) }
            val opened = checkNotNull(
                sessionsOn(room, callRules = rules, transportFactory = { _, _, _ -> FakeCallTransport(log) })
                    .open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope)
            )
            opened.session.start()
            advanceTimeBy(1_000)
            assertThat(rtc.joins.single().notificationType).isEqualTo(RtcNotificationType.RING)
        }
        assertThat(asked).containsExactly(
            Triple(false, listOf(assistant), A_SESSION_ID),
            Triple(false, emptyList<UserId>(), A_SESSION_ID),
        ).inOrder()
    }

    // endregion

    // region The call's encryption (iOS 1.0.5): an unknown one is asked of the server, briefly; still unknown, the call is encrypted

    @Test
    fun `a room whose encryption isn't known yet asks the server, and its encrypted answer makes an encrypted call`() = runTest {
        val opened = openOn(unknownEncryption(), encryption = { Result.success(true) })
        assertThat(opened.session.config.isRoomEncrypted).isTrue()
        assertThat(opened.isRoomEncrypted).isTrue()
        opened.discard()
    }

    @Test
    fun `an answer in a room whose encryption isn't known asks the server too`() = runTest {
        var asked = 0
        val opened = openOn(unknownEncryption(), isAnswer = true, encryption = { Result.success(true).also { asked++ } })
        assertThat(asked).isEqualTo(1)
        assertThat(opened.session.config.isRoomEncrypted).isTrue()
        opened.discard()
    }

    @Test
    fun `a server that doesn't say within 1,5 s makes the call encrypted, and the call opens then`() = runTest {
        val room = encryptionRoom(unknownEncryption()) { awaitCancellation() }
        val opening = async {
            sessionsOn(room).open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope)
        }
        advanceTimeBy(1_499)
        assertThat(opening.isCompleted).isFalse()
        advanceTimeBy(2)
        val opened = checkNotNull(opening.await())
        assertThat(opened.session.config.isRoomEncrypted).isTrue()
        opened.discard()
    }

    @Test
    fun `a server that can't say makes the call encrypted`() = runTest {
        val opened = openOn(unknownEncryption(), encryption = { Result.failure(AN_EXCEPTION) })
        assertThat(opened.session.config.isRoomEncrypted).isTrue()
        opened.discard()
    }

    @Test
    fun `a room the server says isn't encrypted has an unencrypted call, which its peers can hear`() = runTest {
        val opened = openOn(unknownEncryption(), encryption = { Result.success(false) })
        assertThat(opened.session.config.isRoomEncrypted).isFalse()
        opened.discard()
    }

    @Test
    fun `a room whose encryption is known asks nothing`() = runTest {
        val clear = openOn(aRoomInfo(isDm = true, joinedMembersCount = 2, isEncrypted = false), encryption = { error("not asked") })
        assertThat(clear.session.config.isRoomEncrypted).isFalse()
        clear.discard()
        val encrypted = openOn(aRoomInfo(isDm = true, joinedMembersCount = 2, isEncrypted = true), encryption = { error("not asked") })
        assertThat(encrypted.session.config.isRoomEncrypted).isTrue()
        encrypted.discard()
    }

    private fun unknownEncryption() = aRoomInfo(isDm = true, joinedMembersCount = 2).copy(isEncrypted = null)

    /** A room of [info] whose server answers [encryption] when its encryption is asked for. */
    private fun encryptionRoom(info: RoomInfo, encryption: suspend () -> Result<Boolean>): BaseRoom {
        val fake = FakeBaseRoom(
            spiral = FakeSpiralRoom(
                createRtcSessionResult = { Result.success(FakeSpiralRtcSession()) },
                memberHintResult = { Result.failure(AN_EXCEPTION) },
            ),
        ).apply { givenRoomInfo(info) }
        return object : BaseRoom by fake {
            override suspend fun getUpdatedIsEncrypted(): Result<Boolean> = encryption()
        }
    }

    private suspend fun TestScope.openOn(info: RoomInfo, isAnswer: Boolean = false, encryption: suspend () -> Result<Boolean>): OpenedCall =
        checkNotNull(
            sessionsOn(encryptionRoom(info, encryption))
                .open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = isAnswer, scope = backgroundScope)
        )

    // endregion

    /** Opens a call on a room of [info] whose hint reads [hint] and whose members load as [members] (null: the read fails). */
    private suspend fun TestScope.open(
        info: RoomInfo,
        hint: Result<SpiralMemberHint>,
        members: List<RoomMember>?,
        callTranslations: SpiralCallTranslations = SpiralCallTranslations { FakeSpiralCallTranslation() },
        ownAgents: OwnAgentsOfAccounts = FakeOwnAgents(),
    ): OpenedCall = checkNotNull(
        sessionsOn(aRoom(info, hint, members), callTranslations = callTranslations, ownAgents = ownAgents)
            .open("call", A_SESSION_ID, A_ROOM_ID, CallMedia.AUDIO, isAnswer = false, scope = backgroundScope)
    )

    private fun aRoom(info: RoomInfo, hint: Result<SpiralMemberHint>, members: List<RoomMember>?): FakeBaseRoom {
        lateinit var room: FakeBaseRoom
        room = FakeBaseRoom(
            spiral = FakeSpiralRoom(createRtcSessionResult = { Result.success(FakeSpiralRtcSession()) }, memberHintResult = { hint }),
            updateMembersResult = {
                room.givenRoomMembersState(
                    if (members == null) RoomMembersState.Error(AN_EXCEPTION) else RoomMembersState.Ready(members.toImmutableList())
                )
            },
        ).apply { givenRoomInfo(info) }
        return room
    }

    private fun TestScope.sessionsOn(
        room: BaseRoom,
        callLanguages: CallLanguages = FakeCallLanguages(),
        callRules: SpiralCallRules = FakeSpiralCallRules(),
        callTranslations: SpiralCallTranslations = SpiralCallTranslations { FakeSpiralCallTranslation() },
        transportFactory: CallTransportFactory = CallTransportFactory { _, _, _ -> error("no transport here") },
        callAssistants: CallAssistantsFactory = CallAssistantsFactory { _, _, _ -> { host, scope -> someAssistants(host, scope) } },
        ownAgents: OwnAgentsOfAccounts = FakeOwnAgents(),
    ): MatrixCallSessions {
        val client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) }
        val dispatcher = StandardTestDispatcher(testScheduler)
        return MatrixCallSessions(
            matrixClientProvider = FakeMatrixClientProvider { Result.success(client) },
            transportFactory = transportFactory,
            audio = FakeCallAudio(CallLog()),
            dispatcher = { dispatcher },
            clock = { testScheduler.currentTime },
            callRules = callRules,
            callLanguages = callLanguages,
            callTranslations = callTranslations,
            callAssistants = callAssistants,
            ownAgents = ownAgents,
        )
    }

    private fun someAssistants(host: CallAssistantsHost, scope: CoroutineScope) = CallAssistants(
        createCenter = { FakeAgentCenter() },
        rules = FakeSpiralCallAgents(),
        startFailure = { _, _, _ -> null },
        picks = FakePickedAssistant(),
        listeningLanguage = { Result.success(null) },
        host = host,
        scope = scope,
    )
}
