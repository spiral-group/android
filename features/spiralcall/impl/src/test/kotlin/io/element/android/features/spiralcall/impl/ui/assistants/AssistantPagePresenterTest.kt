/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallMembership
import io.element.android.features.spiralcall.core.CallParticipant
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.DerivationInputs
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.derive
import io.element.android.features.spiralcall.impl.agentcenter.AssistantsRequest
import io.element.android.features.spiralcall.impl.agentcenter.BOHDANS_AGENT
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.features.spiralcall.impl.agentcenter.FakeNeighbourLanguages
import io.element.android.features.spiralcall.impl.agentcenter.MY_AGENT
import io.element.android.features.spiralcall.impl.agentcenter.PocketPair
import io.element.android.features.spiralcall.impl.agentcenter.aCallAssistantsState
import io.element.android.features.spiralcall.impl.agentcenter.aReadSnapshot
import io.element.android.features.spiralcall.impl.agentcenter.anAgentSession
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.language.aLanguageOffer
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.ui.CallScreenEvent
import io.element.android.features.spiralcall.impl.ui.CallScreenPresenter
import io.element.android.features.spiralcall.impl.ui.CallScreenState
import io.element.android.features.spiralcall.impl.ui.FakeCallRegistry
import io.element.android.features.spiralcall.impl.ui.PRESENTER_CALL
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.matrix.test.spiral.calls.aCallAgent
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import io.element.android.libraries.matrix.test.spiral.calls.anAgentShown
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The call with my assistant on the screen: whose page it is, from which frame, and what its taps come to. */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantPagePresenterTest {
    private val registry = FakeCallRegistry()
    private val languages = FakeCallLanguages(load = { false })
    private val neighbours = FakeNeighbourLanguages()

    @Test
    fun `it is the assistant's page from the ring on, without a pill, and its place is kept to the end`() = runTest {
        put(assistants = null, state = CallState.RINGING)
        presenter().test {
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(stage = AssistantStageState.unknown(hasButton = true)))
            // Its picture is an assistant's before it is in the call
            assertThat(state.avatarId).isEqualTo(MY_AGENT)
            put(inCall())
            assertThat(last().assistants.pill).isNull()
            assertThat(state.assistants.stage?.isInCall).isTrue()
            assertThat(state.translate).isNull()
            put(inCall(), end = CallEnd.RemoteEnded)
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(stage = AssistantStageState.unknown(hasButton = true)))
        }
    }

    @Test
    fun `somebody else's assistant has an ordinary call from the ring on, with the pill, and the page never shows`() = runTest {
        put(assistants = null, state = CallState.RINGING, party = WITH_BOHDANS)
        presenter().test {
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN))
            // Its picture is that assistant's
            assertThat(state.avatarId).isEqualTo(BOHDANS_AGENT)
            put(foreignCall(isRead = true), party = WITH_BOHDANS)
            val states = consumeItemsUntilTimeout()
            assertThat(states.map { it.assistants.stage }.toSet()).containsExactly(null)
            assertThat(states.last().assistants.pill).isNotNull()
            // The sheet has it among the others
            states.last().send(AssistantsEvent.OpenFromPill)
            assertThat(last().assistants.sheet?.page).isEqualTo(AssistantsPage.InTheCall)
        }
    }

    @Test
    fun `mine by the list alone has its page once that was read`() = runTest {
        put(foreignCall(isRead = false), party = SpiralCallParty(agents = listOf(MY_AGENT)))
        presenter().test {
            assertThat(last().assistants.stage).isNull()
            put(inCall())
            assertThat(last().assistants.stage?.isButtonEnabled).isTrue()
        }
    }

    @Test
    fun `before my sessions are read the page stands with nothing of mine to tap`() = runTest {
        put(foreignCall(isRead = false))
        presenter().test {
            val waiting = checkNotNull(last().assistants.stage)
            assertThat(waiting.hasButton).isTrue()
            assertThat(waiting.isButtonEnabled).isFalse()
        }
    }

    @Test
    fun `after a read that failed «Assistant» opens the sheet, which says so`() = runTest {
        val failed = aCallAssistantsState(
            aReadSnapshot().copy(isAvailable = false, ownAgentUserIds = emptyList(), isOwnAgentsRead = false, lastError = AgentCenterError.Unavailable),
            OwnAssistantStage.Unavailable,
            agents = listOf(aCallAgent(MY_AGENT)),
        )
        put(failed)
        presenter().test {
            assertThat(last().assistants.stage?.isButtonEnabled).isTrue()
            state.send(AssistantsEvent.Open)
            val sheet = checkNotNull(last().assistants.sheet)
            assertThat(sheet.blocks.filterIsInstance<AssistantsBlock.Action>().map { it.action }).containsExactly(AssistantsAction.ReadAgain)
        }
    }

    @Test
    fun `my assistant in a call with a person is no page`() = runTest {
        registry.put(call(inCall(), CallState.CONNECTED, people = emptyList()), scope = CallScope.DIRECT)
        presenter().test {
            assertThat(last().assistants.stage).isNull()
            assertThat(state.assistants.pill).isNotNull()
        }
    }

    @Test
    fun `a person who joins ends the page, and the sheet's other languages with it`() = runTest {
        put(inCall())
        presenter().test {
            last().send(AssistantsEvent.Open)
            last().send(AssistantsEvent.PickNeighbour)
            assertThat(last().neighbourLanguages).isNotNull()
            put(inCall(pocket = null), people = listOf(MIRA))
            assertThat(last().assistants.stage).isNull()
            // The controls stay where the page had them, «Assistant» the first
            assertThat(state.assistants.button).isEqualTo(AssistantButtonState(isEnabled = true, isInCall = true))
            assertThat(state.assistants.pill).isNotNull()
            assertThat(state.neighbourLanguages).isNull()
            // They leave: it is the page again, and nothing comes up by itself
            put(inCall())
            assertThat(last().assistants.stage).isNotNull()
            assertThat(state.neighbourLanguages).isNull()
        }
    }

    @Test
    fun `«Assistant» opens my sheet before my list says that the one in the call is mine`() = runTest {
        val unread = aCallAssistantsState(
            aReadSnapshot().copy(isAvailable = false),
            OwnAssistantStage.Loading,
            agents = listOf(aCallAgent(MY_AGENT, isOwn = false)),
            pocket = PocketPair("uk", null),
        )
        put(unread)
        presenter().test {
            last().send(AssistantsEvent.Open)
            assertThat(last().assistants.sheet?.page).isEqualTo(AssistantsPage.Own)
            assertThat(state.assistants.sheet?.isLoading).isTrue()
        }
    }

    @Test
    fun `Translation acts at once, Talk asks first`() = runTest {
        put(inCall())
        presenter().test {
            last().send(AssistantsEvent.Open)
            last().send(AssistantsEvent.TapJob(AssistantJob.Translation))
            assertThat(registry.assistants.writes).containsExactly("Translation true")
            last().send(AssistantsEvent.TapJob(AssistantJob.Conversation))
            assertThat(registry.assistants.writes).hasSize(1)
            assertThat(last().assistants.sheet?.question).isEqualTo(AssistantsQuestion.Start(AssistantJob.Conversation, MY_AGENT))
            state.send(AssistantsEvent.Do(AssistantsAction.Confirm(AssistantJob.Conversation)))
            last()
            assertThat(registry.assistants.writes).containsExactly("Translation true", "Conversation true").inOrder()
        }
    }

    @Test
    fun `the call that needs the other's language opens the sheet and its page, and the pick goes to it`() = runTest {
        put(inCall(pocket = PocketPair("uk", "fr")))
        presenter().test {
            last()
            put(inCall(pocket = PocketPair("uk", "fr"), request = AssistantsRequest(1, AssistantsRequest.Kind.PickNeighbour)))
            assertThat(last().assistants.sheet?.page).isEqualTo(AssistantsPage.Own)
            assertThat(registry.assistants.asked).contains("taken 1")
            assertThat(state.neighbourLanguages?.offer).isNull()
            // The last one picked is the ticked one
            assertThat(neighbours.offers.last()).isEqualTo("fr")
            neighbours.offer.value = aLanguageOffer(selected = "fr", phone = null)
            assertThat(last().neighbourLanguages?.offer?.selected).isEqualTo("fr")
            state.eventSink(CallScreenEvent.PickNeighbour("de"))
            assertThat(last().neighbourLanguages).isNull()
            assertThat(registry.assistants.writes).containsExactly("neighbour de")
            assertThat(state.assistants.sheet).isNotNull()
        }
    }

    @Test
    fun `other languages that couldn't be read say so, and closing them asks for nothing`() = runTest {
        put(inCall())
        presenter().test {
            last().send(AssistantsEvent.Open)
            last().send(AssistantsEvent.PickNeighbour)
            assertThat(last().neighbourLanguages?.isFailed).isTrue()
            state.eventSink(CallScreenEvent.DismissNeighbourLanguages)
            assertThat(last().neighbourLanguages).isNull()
            assertThat(registry.assistants.writes).isEmpty()
        }
    }

    @Test
    fun `«I speak» is my language at once, though the interpreter runs`() = runTest {
        put(inCall(anAgentShown(languages = listOf("uk", "fr"))))
        presenter().test {
            last().send(AssistantsEvent.Open)
            last().send(AssistantsEvent.PickLanguage)
            last().eventSink(CallScreenEvent.Speak("de"))
            last()
            assertThat(languages.picked).containsExactly("de")
        }
    }

    @Test
    fun `only whom the call is with is waited for, not a helper without its key`() = runTest {
        fun waiting(party: SpiralCallParty) = call(inCall(), CallState.CONNECTED, people = emptyList()).let { call ->
            val derived = checkNotNull(call.derived)
            val participants = derived.participants.map { if (it.isLocal) it else it.copy(mediaState = CallParticipant.MediaState.WAITING_FOR_KEYS) }
            call.copy(derived = derived.copy(participants = participants), party = party)
        }
        registry.put(waiting(WITH_BOHDANS), scope = CallScope.ASSISTANT)
        presenter().test {
            assertThat(last().peerNote).isNull()
            registry.put(waiting(SpiralCallParty(agents = listOf(MY_AGENT), areOwn = true)), scope = CallScope.ASSISTANT)
            assertThat(last().peerNote).isEqualTo(SeatNote.WAITING_FOR_KEYS)
        }
    }

    private lateinit var state: CallScreenState

    private suspend fun ReceiveTurbine<CallScreenState>.last(): CallScreenState {
        consumeItemsUntilTimeout().lastOrNull()?.let { state = it }
        return state
    }

    private fun CallScreenState.send(event: AssistantsEvent) = eventSink(CallScreenEvent.Assistants(event))

    private fun inCall(shown: AgentShown = anAgentShown(), pocket: PocketPair? = PocketPair("uk", null), request: AssistantsRequest? = null) =
        aCallAssistantsState(
            center = aReadSnapshot(listOf(anAgentSession())),
            stage = OwnAssistantStage.InCall(MY_AGENT),
            agents = listOf(aCallAgent(MY_AGENT, isOwn = true, shown = shown)),
            request = request,
            pocket = pocket,
        )

    private fun foreignCall(isRead: Boolean) = aCallAssistantsState(
        aReadSnapshot().copy(isAvailable = isRead, hasFinishedRead = isRead),
        if (isRead) OwnAssistantStage.NotInCall("mine") else OwnAssistantStage.Loading,
        agents = listOf(aCallAgent(BOHDANS_AGENT)),
    )

    private fun put(
        assistants: CallAssistantsState?,
        state: CallState = CallState.CONNECTED,
        end: CallEnd? = null,
        people: List<String> = emptyList(),
        party: SpiralCallParty = SpiralCallParty(agents = listOf(MY_AGENT), areOwn = true),
    ) = registry.put(call(assistants, state, people).copy(end = end, party = party), scope = CallScope.ASSISTANT)

    private fun call(assistants: CallAssistantsState?, state: CallState, people: List<String>) = CallSessionState.INITIAL.copy(
        state = state,
        connectedAtMs = 0L.takeIf { state == CallState.CONNECTED },
        translation = aCallTranslationState(isAlone = people.isEmpty()),
        assistants = assistants,
        derived = derive(
            DerivationInputs(
                memberships = listOf(ME, MY_AGENT).plus(people).map { CallMembership(it, "DEVICE", "$it:DEVICE") },
                transportParticipants = people.plus(MY_AGENT).map { TransportParticipant("$it:DEVICE", isAgent = it == MY_AGENT) },
                transportLocalIdentity = "$ME:DEVICE",
                ownIdentity = "$ME:DEVICE",
                isRoomEncrypted = false,
                agents = setOf(MY_AGENT),
            )
        ),
    )

    private fun TestScope.presenter() = CallScreenPresenter(
        callId = MutableStateFlow(PRESENTER_CALL),
        startAlert = MutableStateFlow(null),
        registry = registry,
        audio = FakeCallAudio(CallLog()),
        clock = { testScheduler.currentTime },
        hasCameraPermission = { true },
        onEndWhileStarting = {},
        languages = languages,
        assistants = AssistantsPresenter(FakeSpiralCallAgents(), { testScheduler.currentTime }, copy = {}, openInApp = { _, _ -> }),
        neighbours = neighbours,
    )

    private companion object {
        const val ME = "@me:spiral.test"
        const val MIRA = "@mira:spiral.test"
        val WITH_BOHDANS = SpiralCallParty(agents = listOf(BOHDANS_AGENT))
    }
}
