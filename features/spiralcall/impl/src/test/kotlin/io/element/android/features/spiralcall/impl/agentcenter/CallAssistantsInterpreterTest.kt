/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallRoster
import io.element.android.libraries.matrix.test.spiral.calls.aCallAgent
import io.element.android.libraries.matrix.test.spiral.calls.aCallAssistants
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import io.element.android.libraries.matrix.test.spiral.calls.anAgentShown
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The call with my assistant alone (W8 § 11.3 and 11.4): what a tap on Translation, on Talk or on a language comes to. The steps are Rust's. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallAssistantsInterpreterTest {
    private val talking = anAgentShown(isConversationActive = true)
    private val interpreting = anAgentShown(languages = listOf("uk", "fr"))

    @Test
    fun `while it talks Translation asks for the other language first, and the pick ends the talk and starts the interpreter as one`() = runTest {
        val call = started(talking, neighbour = "fr")
        call.assistants.set(AssistantJob.Translation, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.assistants.state?.request?.kind).isEqualTo(AssistantsRequest.Kind.PickNeighbour)
        assertThat(call.writes()).isEmpty()
        assertThat(call.host.interpreterStarts).isEqualTo(0)

        call.assistants.pickNeighbour("de")
        runCurrent()
        assertThat(call.writes()).containsExactly("to the interpreter [uk, de]")
        assertThat(call.neighbours.kept).isEqualTo("de")
    }

    @Test
    fun `the sound moves once the start is accepted, not when it is asked, and once a start`() = runTest {
        // A talk at the ear: were it refused to end, it would go on aloud
        val refused = started(talking, neighbour = "fr")
        refused.assistants.pickNeighbour("de")
        runCurrent()
        assertThat(refused.host.interpreterStarts).isEqualTo(0)
        refused.endLast(isDone = false)
        assertThat(refused.host.interpreterStarts).isEqualTo(0)
        refused.assistants.pickNeighbour("de")
        runCurrent()
        refused.endLast(isDone = true)
        assertThat(refused.host.interpreterStarts).isEqualTo(1)
        // Rust's own write of a newer pair, ended after it, is no start
        refused.assistants.onEnded(AgentCenterAsk(), AgentCenterAction.Translation("session"), isDone = true)
        runCurrent()
        assertThat(refused.host.interpreterStarts).isEqualTo(1)
    }

    @Test
    fun `at rest Translation starts with the last language picked, and without one asks for it`() = runTest {
        val first = started()
        first.assistants.set(AssistantJob.Translation, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(first.assistants.state?.request?.kind).isEqualTo(AssistantsRequest.Kind.PickNeighbour)
        first.assistants.pickNeighbour("fr")
        runCurrent()
        assertThat(first.writes()).containsExactly("translate [uk, fr]")

        // The next call has it
        val next = started(neighbour = first.neighbours.kept)
        assertThat(next.assistants.state?.pocket?.neighbour).isEqualTo("fr")
        next.assistants.set(AssistantJob.Translation, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(next.writes()).containsExactly("translate [uk, fr]")
        next.endLast(isDone = true)
        assertThat(next.host.interpreterStarts).isEqualTo(1)
    }

    @Test
    fun `without a language of mine the sheet opens, and nothing is asked for in another`() = runTest {
        val call = started(neighbour = "fr", mine = null)
        call.assistants.set(AssistantJob.Translation, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.assistants.state?.request?.kind).isEqualTo(AssistantsRequest.Kind.Open)
        assertThat(call.writes()).isEmpty()
        assertThat(call.host.interpreterStarts).isEqualTo(0)
    }

    @Test
    fun `Talk while it interprets is Rust's switch, and a switch that runs takes no other tap`() = runTest {
        val call = started(interpreting, neighbour = "fr", session = anAgentSession(pocket = listOf("uk", "fr")))
        call.assistants.set(AssistantJob.Conversation, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.writes()).containsExactly("to the talk")

        call.center.snapshot.value = call.center.snapshot.value.copy(switchingJob = AssistantJob.Conversation)
        runCurrent()
        call.assistants.set(AssistantJob.Conversation, isOn = true, MY_AGENT)
        call.assistants.set(AssistantJob.Translation, isOn = false, MY_AGENT)
        runCurrent()
        assertThat(call.writes()).hasSize(1)
        // Notes and Recording aren't held by it
        call.assistants.set(AssistantJob.Summary, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.writes().last()).isEqualTo("Summary true")
    }

    @Test
    fun `Talk at rest, and Talk off, are one switch each, and Translation off is a stop`() = runTest {
        val resting = started(neighbour = "fr")
        resting.assistants.set(AssistantJob.Conversation, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(resting.writes()).containsExactly("Conversation true")
        val busy = started(talking, neighbour = "fr")
        busy.assistants.set(AssistantJob.Conversation, isOn = false, MY_AGENT)
        runCurrent()
        assertThat(busy.writes()).containsExactly("Conversation false")
        val interpreter = started(interpreting, neighbour = "fr", session = anAgentSession(pocket = listOf("uk", "fr")))
        interpreter.assistants.set(AssistantJob.Translation, isOn = false, MY_AGENT)
        runCurrent()
        assertThat(interpreter.writes()).containsExactly("translate off")
    }

    @Test
    fun `Rust knows the newest pair before a write, so a pick made while one is on its way isn't lost`() = runTest {
        val call = started(talking, neighbour = "fr")
        assertThat(call.pairs()).containsExactly("pair session [uk, fr]")
        call.assistants.pickNeighbour("de")
        runCurrent()
        // «I speak» meanwhile: nothing runs yet, so only the pair moves
        call.host.language = "pl"
        call.assistants.myLanguageChanged("pl", previous = "uk", isPicked = true)
        runCurrent()
        assertThat(call.interpreterAsks().drop(1)).containsExactly("pair session [uk, de]", "to the interpreter [uk, de]", "pair session [pl, de]").inOrder()
        // The same again is no news
        call.found(talking)
        assertThat(call.pairs()).hasSize(3)
    }

    @Test
    fun `my language moves the interpreter that runs, and the other's picked as mine changes places with mine`() = runTest {
        val call = started(interpreting, neighbour = "fr", session = anAgentSession(pocket = listOf("uk", "fr")))
        call.host.language = "de"
        call.assistants.myLanguageChanged("de", previous = "uk", isPicked = true)
        runCurrent()
        assertThat(call.interpreterAsks().takeLast(2)).containsExactly("pair session [de, fr]", "translate [de, fr]").inOrder()

        call.host.language = "fr"
        call.assistants.myLanguageChanged("fr", previous = "de", isPicked = true)
        runCurrent()
        assertThat(call.interpreterAsks().takeLast(2)).containsExactly("pair session [fr, de]", "translate [fr, de]").inOrder()
        assertThat(call.neighbours.kept).isEqualTo("de")
        assertThat(call.assistants.state?.pocket).isEqualTo(PocketPair("fr", "de"))
        // No start: the sound stays where the person has it
        assertThat(call.host.interpreterStarts).isEqualTo(0)
    }

    @Test
    fun `another language of the other's moves the interpreter that runs, and the sound stays`() = runTest {
        val call = started(interpreting, neighbour = "fr", session = anAgentSession(pocket = listOf("uk", "fr")))
        call.assistants.pickNeighbour("de")
        runCurrent()
        assertThat(call.writes()).containsExactly("translate [uk, de]")
        call.endLast(isDone = true)
        assertThat(call.host.interpreterStarts).isEqualTo(0)
    }

    @Test
    fun `with mine not in the call it comes to interpret`() = runTest {
        val call = started(shown = null, neighbour = "fr", session = null)
        call.assistants.set(AssistantJob.Translation, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.writes()).containsExactly("attach mine Translation [uk, fr]")
        assertThat(call.host.interpreterStarts).isEqualTo(0)
        call.endLast(isDone = true)
        assertThat(call.host.interpreterStarts).isEqualTo(1)
    }

    @Test
    fun `the pair is forgotten when a person joins, whose call it is then, and when the call ends`() = runTest {
        val call = started(interpreting, neighbour = "fr", session = anAgentSession(pocket = listOf("uk", "fr")))
        call.host.translation = aCallTranslationState(isAlone = false)
        call.found(interpreting)
        assertThat(call.assistants.state?.pocket).isNull()
        assertThat(call.pairs().last()).isEqualTo("pair session null")
        call.assistants.pickNeighbour("de")
        runCurrent()
        assertThat(call.writes()).isEmpty()

        val ended = started(interpreting, neighbour = "fr", session = anAgentSession(pocket = listOf("uk", "fr")))
        ended.assistants.stop()
        ended.assistants.pickNeighbour("de")
        runCurrent()
        assertThat(ended.center.asked.takeLast(2)).containsExactly("pair session null", "stop").inOrder()
    }

    /** Else Rust takes «none» for the end of the pair it owes, and the interpreter stays without it once the person left (PK6). */
    @Test
    fun `a person who joins is told before the pair is gone, whoever looks first`() = runTest {
        val call = started(interpreting, neighbour = "fr", session = anAgentSession(pocket = listOf("uk", "fr")))
        val withAnna = FakeSpiralCallRoster(listOf(MY_AGENT), people = mapOf("@anna:spiral.test" to "uk"))
        val before = call.center.asked.size
        call.host.translation = aCallTranslationState(isAlone = false)
        call.assistants.follow(aCallAssistants(listOf(aCallAgent(MY_AGENT, isOwn = true, shown = interpreting))), withAnna)
        // The Agent Center's word and a pick come in the same moment
        call.center.snapshot.value = aReadSnapshot(listOf(anAgentSession(pocket = listOf("uk", "de"))))
        call.assistants.pickNeighbour("de")
        call.assistants.myLanguageChanged("pl", previous = "uk", isPicked = true)
        runCurrent()
        val asked = call.center.asked.drop(before).filter { it.startsWith("settle") || it.startsWith("pair") }
        assertThat(asked).containsExactly("settle $MY_AGENT", "pair session null").inOrder()
        // They left: the pair the sheet shows is told again
        call.host.translation = aCallTranslationState(isAlone = true)
        call.found(interpreting)
        assertThat(call.pairs().last()).isEqualTo("pair session [uk, fr]")
    }

    @Test
    fun `picked again while the assistant is still being added, the add is asked for with the newest, which Rust owes`() = runTest {
        val call = started(neighbour = "fr", session = null)
        call.assistants.pickNeighbour("de")
        call.assistants.pickNeighbour("es")
        runCurrent()
        assertThat(call.writes()).containsExactly("attach mine Translation [uk, de]", "attach mine Translation [uk, es]").inOrder()
        // Its session is there: my own language, picked meanwhile, asked for nothing, and is told now
        call.host.language = "pl"
        call.center.snapshot.value = aReadSnapshot(listOf(anAgentSession()))
        runCurrent()
        assertThat(call.pairs()).containsExactly("pair session [pl, es]")
    }

    @Test
    fun `hung up while a start is on its way, nothing is told, written or moved after the call's end`() = runTest {
        val call = started(talking, neighbour = "fr")
        call.assistants.pickNeighbour("de")
        runCurrent()
        call.assistants.stop()
        assertThat(call.pairs().last()).isEqualTo("pair session null")
        val asked = call.center.asked.toList()
        // A last look, a pick that was on its way, and the switch's own end come after it
        call.host.language = "pl"
        call.found(interpreting)
        call.assistants.myLanguageChanged("pl", previous = "uk", isPicked = true)
        call.endLast(isDone = true)
        assertThat(call.center.asked).isEqualTo(asked)
        assertThat(call.host.interpreterStarts).isEqualTo(0)
    }

    @Test
    fun `the pair is told by a look alone, and by the Agent Center's word alone`() = runTest {
        val looked = started(neighbour = "fr")
        // The code moved with the catalog, not by a pick: only the call's next look brings it
        looked.host.language = "pl"
        looked.assistants.follow(aCallAssistants(listOf(aCallAgent(MY_AGENT, isOwn = true))), FakeSpiralCallRoster(listOf(MY_AGENT)))
        assertThat(looked.pairs().last()).isEqualTo("pair session [pl, fr]")

        val said = started(neighbour = "fr", session = null)
        assertThat(said.pairs()).isEmpty()
        said.center.snapshot.value = aReadSnapshot(listOf(anAgentSession()))
        runCurrent()
        assertThat(said.pairs()).containsExactly("pair session [uk, fr]")
    }

    @Test
    fun `with no language of mine before, the other's picked as mine leaves none for them, and nothing is written`() = runTest {
        val call = started(interpreting, neighbour = "fr", mine = null, session = anAgentSession(pocket = listOf("uk", "fr")))
        call.host.language = "fr"
        call.assistants.myLanguageChanged("fr", previous = null, isPicked = true)
        runCurrent()
        assertThat(call.assistants.state?.pocket?.neighbour).isNull()
        assertThat(call.neighbours.kept).isEqualTo("fr")
        assertThat(call.interpreterAsks()).isEmpty()
    }

    @Test
    fun `there is an interpreter only while Rust says that the call is with my own assistant`() = runTest {
        val call = Call(this, session = anAgentSession(), isOwn = false)
        call.assistants.start()
        call.found(anAgentShown())
        assertThat(call.assistants.state?.pocket).isNull()
        call.assistants.pickNeighbour("fr")
        runCurrent()
        assertThat(call.interpreterAsks()).isEmpty()

        // My list was read: it is mine
        call.host.party = SpiralCallParty(agents = listOf(MY_AGENT), areOwn = true)
        call.found(anAgentShown())
        assertThat(call.assistants.state?.pocket).isNotNull()
        call.assistants.pickNeighbour("fr")
        runCurrent()
        assertThat(call.writes()).containsExactly("translate [uk, fr]")
    }

    @Test
    fun `the chat's «Call translation» isn't heard in it, nor when a person joins`() = runTest {
        val call = started(neighbour = "fr")
        assertThat(call.assistants.refreshTranslationFacts()).isTrue()
        call.host.translation = aCallTranslationState(isAlone = false)
        call.found(anAgentShown())
        assertThat(call.assistants.state?.pocket).isNull()
        assertThat(call.assistants.refreshTranslationFacts()).isTrue()
        runCurrent()
        assertThat(call.host.waitedFor).isEmpty()
        assertThat(call.chatReads).isEqualTo(0)

        // An ordinary call reads it
        val ordinary = Call(this, session = null, isPrivateCall = false)
        ordinary.assistants.start()
        assertThat(ordinary.assistants.refreshTranslationFacts()).isTrue()
        runCurrent()
        assertThat(ordinary.host.waitedFor).containsExactly("pl")
    }

    @Test
    fun `«Try again» names no language the interpreter goes into, which has two, and Rust's toggle taps the same button`() = runTest {
        // The talk went off, and the interpreter was refused
        val call = started(neighbour = "fr")
        call.host.translation = aCallTranslationState(isAlone = true, ownLanguage = "fr")
        call.assistants.tryAgain(AssistantJob.Translation)
        runCurrent()
        assertThat(checkNotNull(call.center.tryAgainFacts).ownLanguage).isNull()
        call.assistants.toggleJob(AssistantJob.Translation)
        runCurrent()
        assertThat(call.writes()).containsExactly("tryAgain Translation", "translate [uk, fr]").inOrder()
        // The interpreter that didn't stop, for a tap on Talk
        val stuck = started(interpreting, neighbour = "fr", session = anAgentSession(pocket = listOf("uk", "fr")))
        stuck.assistants.toggleJob(AssistantJob.Conversation)
        runCurrent()
        assertThat(stuck.writes()).containsExactly("to the talk")
    }

    @Test
    fun `any other call has no interpreter`() = runTest {
        val call = Call(this, session = anAgentSession(), isPrivateCall = false)
        call.assistants.start()
        call.found(anAgentShown())
        assertThat(call.assistants.state?.pocket).isNull()
        call.assistants.pickNeighbour("fr")
        runCurrent()
        assertThat(call.interpreterAsks()).isEmpty()
    }

    private fun TestScope.started(
        shown: AgentShown? = anAgentShown(),
        neighbour: String? = null,
        mine: String? = "uk",
        session: AgentCenterSession? = anAgentSession(),
    ) = Call(this, session, FakeNeighbourLanguages(neighbour)).apply {
        host.language = mine
        assistants.start()
        found(shown)
    }

    private class Call(
        private val test: TestScope,
        session: AgentCenterSession?,
        val neighbours: FakeNeighbourLanguages = FakeNeighbourLanguages(),
        isPrivateCall: Boolean = true,
        isOwn: Boolean = isPrivateCall,
        center: AgentCenterSnapshot = aReadSnapshot(listOfNotNull(session)),
    ) {
        val center = FakeAgentCenter(center, stage = { own, _ -> own.firstOrNull()?.let(OwnAssistantStage::InCall) ?: OwnAssistantStage.NotInCall("mine") })

        /** How often the chat's «Call translation» was read: it is on, in Polish. */
        var chatReads = 0
            private set

        val host = FakeCallAssistantsHost().apply {
            translation = aCallTranslationState(isAlone = true)
            party = SpiralCallParty(agents = listOf(MY_AGENT), areOwn = isOwn)
        }
        val assistants = CallAssistants(
            createCenter = { this.center },
            rules = FakeSpiralCallAgents(),
            startFailure = { _, failure, _ -> failure },
            picks = FakePickedAssistant(),
            listeningLanguage = {
                chatReads++
                Result.success("pl")
            },
            host = host,
            scope = test.backgroundScope,
            neighbour = neighbours.takeIf { isPrivateCall },
        )

        fun found(shown: AgentShown?, userId: String = MY_AGENT) {
            val agents = listOfNotNull(shown?.let { aCallAgent(userId, isOwn = userId == MY_AGENT, shown = it) })
            assistants.follow(aCallAssistants(agents), FakeSpiralCallRoster(agents.map { it.userId }))
            test.runCurrent()
        }

        /** What was asked last ends, as Rust says. */
        fun endLast(isDone: Boolean) {
            val (ask, action) = center.asks.last()
            assistants.onEnded(ask, action, isDone)
            test.runCurrent()
        }

        fun pairs() = center.asked.filter { it.startsWith("pair") }

        fun writes() = center.writes.filterNot { it.startsWith("pair") }

        /** The pairs and the writes, in the order Rust heard them. */
        fun interpreterAsks() = center.writes
    }
}
