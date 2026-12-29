/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentFact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOwnerWrite
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentRecordingRefusal
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.test.spiral.agentcenter.anAgentCenterSnapshot
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallRoster
import io.element.android.libraries.matrix.test.spiral.calls.aCallAgent
import io.element.android.libraries.matrix.test.spiral.calls.aCallAssistants
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import io.element.android.libraries.matrix.test.spiral.calls.aTranslationOption
import io.element.android.libraries.matrix.test.spiral.calls.anAgentShown
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** What a call does with its assistants: what the Agent Center hears of the call, and what a tap comes to. What it decides is Rust's. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallAssistantsTest {
    @Test
    fun `it reads at the start, asks who could come once that is read, and reads again when a document changes`() = runTest {
        val call = started()
        assertThat(call.center.asked).containsExactly("reload", "settle ").inOrder()
        call.endReads()
        assertThat(call.center.asked).containsExactly("reload", "settle ", "joinChecks").inOrder()

        call.found(aCallAgent(MY_AGENT, isOwn = true))
        assertThat(call.center.asked.drop(3)).containsExactly("settle $MY_AGENT", "reload").inOrder()
        // The same roster again is no news
        call.found(aCallAgent(MY_AGENT, isOwn = true))
        assertThat(call.center.asked).hasSize(5)
        call.found()
        assertThat(call.center.asked.drop(5)).containsExactly("settle ", "reload").inOrder()
        // Nor does a read that isn't the first one ask who could come
        call.endReads()
        assertThat(call.center.asked.filter { it == "joinChecks" }).hasSize(1)
    }

    @Test
    fun `my assistants are read again when an assistant or its document changes and when the link is back, not for people nor a drop`() = runTest {
        val call = started(aReadSnapshot())
        val alone = FakeSpiralCallRoster()
        fun reads(roster: FakeSpiralCallRoster): Int {
            val before = call.center.asked.size
            call.assistants.follow(aCallAssistants(), roster)
            runCurrent()
            val asked = call.center.asked.drop(before)
            // Rust is told of every change
            assertThat(asked.first()).startsWith("settle")
            return asked.count { it == "reload" }
        }
        val joined = alone.copy(people = mapOf("@ann:spiral.test" to "uk"))
        assertThat(reads(joined)).isEqualTo(0)
        assertThat(reads(joined.copy(people = mapOf("@ann:spiral.test" to "pl")))).isEqualTo(0)
        assertThat(reads(alone.copy(agents = listOf(BOHDANS_AGENT)))).isEqualTo(1)
        val recording = alone.copy(agents = listOf(BOHDANS_AGENT), documents = "records")
        assertThat(reads(recording)).isEqualTo(1)
        // Offline it would only fail
        assertThat(reads(recording.copy(link = SpiralCallLink.Reconnecting))).isEqualTo(0)
        assertThat(reads(recording)).isEqualTo(1)
    }

    @Test
    fun `the next look is told which agents are mine and what my writes changed, and only when that is new`() = runTest {
        val call = started()
        assertThat(call.assistants.own.isListRead).isFalse()
        val override = AgentOverrides(languages = null, isRecording = true, isSummary = null, isConversation = null, isLeaving = false)
        call.center.overrides = mapOf(MY_AGENT to override)
        call.center.block = { AgentTranslationBlock.Talking }
        val session = anAgentSession(translationLanguage = "uk", summary = anArtifact(delivery = AgentDelivery.Failed))
        call.center.snapshot.value = aReadSnapshot(listOf(session)).copy(
            ownerWrites = listOf(AgentOwnerWrite(MY_AGENT, AgentFact.Recording(isOn = true), expiresAtMs = null))
        )
        call.found(aCallAgent(MY_AGENT, isOwn = true))

        assertThat(call.assistants.ownAgents).containsExactly(MY_AGENT)
        val own = call.assistants.own
        assertThat(own.overrides).containsExactly(MY_AGENT, override)
        assertThat(own.failedDeliveries).containsExactly(MY_AGENT)
        assertThat(own.isTranslationOn).isTrue()
        assertThat(own.translationLanguage).isEqualTo("uk")
        assertThat(own.block).isEqualTo(AgentTranslationBlock.Talking)
        assertThat(own.isListRead).isTrue()
        val looks = call.host.looks
        call.found(aCallAgent(MY_AGENT, isOwn = true))
        assertThat(call.host.looks).isEqualTo(looks)
    }

    @Test
    fun `an answer to a tap turns one thing on, once`() = runTest {
        val call = started(aReadSnapshot(listOf(anAgentSession())), aCallAgent(MY_AGENT, isOwn = true))
        call.assistants.set(AssistantJob.Recording, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.center.writes).containsExactly("Recording true")
        // It shows at once, so the second tap finds it so already, and neither repeats nor undoes it
        call.found(aCallAgent(MY_AGENT, isOwn = true, shown = anAgentShown(isRecording = true)))
        call.assistants.set(AssistantJob.Recording, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.center.writes).hasSize(1)
        call.assistants.set(AssistantJob.Recording, isOn = false, MY_AGENT)
        call.assistants.set(AssistantJob.Summary, isOn = true, MY_AGENT)
        call.assistants.set(AssistantJob.Conversation, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.center.writes.drop(1)).containsExactly("Recording false", "Summary true", "Conversation true").inOrder()
    }

    @Test
    fun `leaving right after a removal sends the removal first, and nothing asked later`() = runTest {
        val call = started(aReadSnapshot(listOf(anAgentSession())), aCallAgent(MY_AGENT, isOwn = true))
        call.assistants.remove("session")
        runCurrent()
        call.assistants.stop()
        call.assistants.set(AssistantJob.Recording, isOn = true, MY_AGENT)
        call.assistants.sheetOpened()
        runCurrent()
        assertThat(call.center.asked.takeLast(2)).containsExactly("remove session", "stop").inOrder()
    }

    @Test
    fun `my translation starts in my language, and is heard as soon as it is made`() = runTest {
        val call = started(aReadSnapshot(listOf(anAgentSession())), aCallAgent(MY_AGENT, isOwn = true))
        call.host.translation = aCallTranslationState(production = SpiralCallTranslationState.Production("uk", speakers = null))
        call.assistants.startTranslation()
        runCurrent()
        assertThat(call.center.writes).containsExactly("translate uk")
        assertThat(call.host.waitedFor).containsExactly("uk")
        // Its write is out, so a second tap on Start asks for nothing
        call.center.snapshot.value = aReadSnapshot(listOf(anAgentSession()), actionsInFlight = listOf(AgentCenterAction.Translation("session")))
        call.assistants.startTranslation()
        runCurrent()
        assertThat(call.center.writes).hasSize(1)
    }

    @Test
    fun `a start that can't be says why in the sheet instead`() = runTest {
        val call = started(aReadSnapshot(listOf(anAgentSession())), aCallAgent(MY_AGENT, isOwn = true))
        val production = SpiralCallTranslationState.Production("uk", speakers = null)

        fun request() = call.assistants.state?.request?.kind
        call.host.translation = aCallTranslationState(isAlone = true, production = production)
        call.assistants.startTranslation()
        runCurrent()
        assertThat(request()).isEqualTo(AssistantsRequest.Kind.Open)
        call.assistants.requestTaken(checkNotNull(call.assistants.state?.request).id)
        runCurrent()
        assertThat(request()).isNull()

        call.host.translation = aCallTranslationState(isNothingToTranslate = true)
        call.assistants.startTranslation()
        runCurrent()
        assertThat(request()).isEqualTo(AssistantsRequest.Kind.NothingToTranslate)

        // Somebody's assistant makes it already: heard, and nobody pays twice
        call.host.translation = aCallTranslationState(options = listOf(aTranslationOption("uk", producers = listOf(BOHDANS_AGENT))))
        call.assistants.startTranslation()
        runCurrent()
        assertThat(call.host.listened).containsExactly("uk")
        assertThat(call.center.writes).isEmpty()
    }

    @Test
    fun `with none of mine in the call the one picked for this chat comes for the job, else the sheet asks which`() = runTest {
        val two = aReadSnapshot(candidates = listOf(aCandidate(), aCandidate("second", MY_SECOND_AGENT)))
        val call = started(two)
        call.assistants.set(AssistantJob.Summary, isOn = true, agentUserId = null)
        runCurrent()
        assertThat(call.assistants.state?.request?.kind).isEqualTo(AssistantsRequest.Kind.Choose(AssistantJob.Summary))
        assertThat(call.center.writes).isEmpty()

        call.assistants.pick("second", AssistantJob.Summary)
        runCurrent()
        assertThat(call.center.writes).containsExactly("attach second Summary null")
        assertThat(call.assistants.state?.sent?.get(MY_SECOND_AGENT)?.isSummary).isTrue()
        assertThat(call.picks.agentId).isEqualTo("second")

        // The next call of the chat knows it
        val next = started(two, picks = call.picks)
        next.host.translation = aCallTranslationState(production = SpiralCallTranslationState.Production("uk", speakers = null))
        next.assistants.startTranslation()
        runCurrent()
        assertThat(next.center.writes).containsExactly("attach second Translation uk")
    }

    @Test
    fun `a language picked while mine translates moves it, once its last write is through`() = runTest {
        val session = anAgentSession(translationLanguage = "uk")
        val call = started(aReadSnapshot(listOf(session)), aCallAgent(MY_AGENT, isOwn = true, shown = anAgentShown(languages = listOf("uk"))))
        call.center.snapshot.value = aReadSnapshot(listOf(session), actionsInFlight = listOf(AgentCenterAction.Translation("session")))
        runCurrent()
        call.assistants.translateInto("pl")
        runCurrent()
        assertThat(call.host.spoken).isEmpty()

        call.center.snapshot.value = aReadSnapshot(listOf(session))
        runCurrent()
        call.assistants.translateInto("pl")
        runCurrent()
        // It becomes my language, which the call then says
        assertThat(call.host.spoken).containsExactly("pl")
        assertThat(call.center.writes).isEmpty()
        call.host.translation = aCallTranslationState(myLanguage = "pl", choice = "uk")
        call.assistants.myLanguageChanged("pl", previous = "uk", isPicked = true)
        assertThat(call.center.writes).containsExactly("translate pl")
        assertThat(call.host.waitedFor).containsExactly("pl")
        // The move failed: my language is there already, and only the translation goes again
        call.assistants.translateInto("pl")
        runCurrent()
        assertThat(call.host.spoken).hasSize(1)
        assertThat(call.center.writes).containsExactly("translate pl", "translate pl")
    }

    @Test
    fun `my language alone moves nothing while mine doesn't translate`() = runTest {
        val call = started(aReadSnapshot(listOf(anAgentSession())), aCallAgent(MY_AGENT, isOwn = true))
        call.assistants.myLanguageChanged("pl", previous = "uk", isPicked = true)
        runCurrent()
        assertThat(call.center.writes).isEmpty()
    }

    @Test
    fun `Continue makes the language mine, and starts once the call knows it`() = runTest {
        val call = started(aReadSnapshot(listOf(anAgentSession())), aCallAgent(MY_AGENT, isOwn = true))
        call.assistants.continueTranslation("pl")
        runCurrent()
        assertThat(call.host.spoken).containsExactly("pl")
        assertThat(call.center.writes).isEmpty()
        call.host.translation = aCallTranslationState(myLanguage = "pl", production = SpiralCallTranslationState.Production("pl", speakers = null))
        call.found(aCallAgent(MY_AGENT, isOwn = true))
        call.found(aCallAgent(MY_AGENT, isOwn = true))
        assertThat(call.center.writes).containsExactly("translate pl")

        // Made again meanwhile: only heard
        call.host.translation = aCallTranslationState(myLanguage = "pl", options = listOf(aTranslationOption("de")))
        call.assistants.continueTranslation("de")
        runCurrent()
        assertThat(call.host.listened).containsExactly("de")
        assertThat(call.host.spoken).hasSize(1)
        // Something was asked for each, so the menu offers them no more
        assertThat(call.host.dropped).containsExactly("pl", "de").inOrder()
    }

    @Test
    fun `Continue on my own language is asked again though mine counts as on, and its row goes with what was asked`() = runTest {
        val session = anAgentSession(translationLanguage = "uk")
        val call = started(aReadSnapshot(listOf(session)), aCallAgent(MY_AGENT, isOwn = true))
        call.host.translation = aCallTranslationState(production = SpiralCallTranslationState.Production("uk", speakers = null))
        call.assistants.continueTranslation("uk")
        runCurrent()
        assertThat(call.center.writes).containsExactly("translate uk")
        assertThat(call.host.dropped).containsExactly("uk")
    }

    @Test
    fun `Continue that can't be opens the sheet on why, and keeps its row`() = runTest {
        val call = started(aReadSnapshot(listOf(anAgentSession(translationLanguage = "uk"))), aCallAgent(MY_AGENT, isOwn = true))
        call.host.translation = aCallTranslationState(production = SpiralCallTranslationState.Production("uk", speakers = null))
        call.center.block = { AgentTranslationBlock.Talking }
        call.center.snapshot.value = aReadSnapshot(listOf(anAgentSession(translationLanguage = "uk", isTranslationSyncing = true)))
        runCurrent()
        call.assistants.continueTranslation("uk")
        // In another language it becomes mine first, and then finds the same
        runCurrent()
        assertThat(call.assistants.state?.request?.kind).isEqualTo(AssistantsRequest.Kind.Open)
        assertThat(call.center.writes).isEmpty()
        assertThat(call.host.dropped).isEmpty()
    }

    @Test
    fun `the chat's call translation is heard once an assistant makes it, from the first read that answered, once a call`() = runTest {
        val picks = FakePickedAssistant("mine")
        val call = started(aReadSnapshot(), picks = picks)
        val asked = mutableListOf<String?>()
        var answer = Result.failure<String?>(IllegalStateException())
        call.readListening = { picked -> answer.also { asked += picked } }
        // Not read is not off: the next read asks again
        assertThat(call.assistants.refreshTranslationFacts()).isFalse()
        runCurrent()
        assertThat(call.host.waitedFor).isEmpty()
        answer = Result.success("uk")
        assertThat(call.assistants.refreshTranslationFacts()).isTrue()
        runCurrent()
        assertThat(call.host.waitedFor).containsExactly("uk")
        // Changed meanwhile, it is the next call's
        answer = Result.success("pl")
        assertThat(call.assistants.refreshTranslationFacts()).isTrue()
        runCurrent()
        assertThat(call.host.waitedFor).containsExactly("uk")
        assertThat(asked).containsExactly("mine", "mine")
        // The wish starts nothing: the platform brings the assistant
        assertThat(call.center.writes).isEmpty()
    }

    @Test
    fun `a language picked in the call already isn't taken away by the chat's, and one that is off asks for nothing`() = runTest {
        val call = started(aReadSnapshot())
        // While the read is out
        call.readListening = {
            call.assistants.listeningPicked("pl")
            Result.success("uk")
        }
        call.assistants.refreshTranslationFacts()
        runCurrent()
        assertThat(call.host.waitedFor).isEmpty()

        val off = started(aReadSnapshot())
        off.assistants.refreshTranslationFacts()
        runCurrent()
        assertThat(off.host.waitedFor).isEmpty()
    }

    // Review (A4a): the original chosen, or an «Undo», is «nothing chosen» too, and a wish of the person's own is newer
    @Test
    fun `whatever the person asked to hear first, the chat's language read late never takes its place`() = runTest {
        val asks = listOf<Pair<String, (CallAssistants) -> Unit>>(
            "the original" to { it.listeningPicked(null) },
            "a language" to { it.listeningPicked("pl") },
            "stopped" to { it.stopTranslation() },
            "turned off in the sheet" to { it.set(AssistantJob.Translation, isOn = false, MY_AGENT) },
            "started" to { it.startTranslation() },
            "into another" to { it.translateInto("pl") },
            "continued" to { it.continueTranslation("pl") },
            "tried again" to { it.tryAgain(AssistantJob.Translation) },
            "picked an assistant" to { it.pick("mine", AssistantJob.Translation) },
            "undone" to { it.undoChatTool() },
            "speaks another" to { it.myLanguageChanged("pl", previous = "uk", isPicked = true) },
        )
        for ((name, ask) in asks) {
            val session = anAgentSession(translationLanguage = "uk")
            val call = started(aReadSnapshot(listOf(session)), aCallAgent(MY_AGENT, isOwn = true, shown = anAgentShown(languages = listOf("uk"))))
            var answer = Result.failure<String?>(IllegalStateException())
            call.readListening = { answer }
            call.assistants.refreshTranslationFacts()
            runCurrent()
            ask(call.assistants)
            runCurrent()
            val before = call.host.waitedFor.toList()
            answer = Result.success("de")
            assertThat(call.assistants.refreshTranslationFacts()).isTrue()
            runCurrent()
            assertWithMessage(name).that(call.host.waitedFor).isEqualTo(before)
        }
    }

    @Test
    fun `a job that isn't the translation leaves the chat's language to come`() = runTest {
        val call = started(aReadSnapshot(listOf(anAgentSession())), aCallAgent(MY_AGENT, isOwn = true))
        call.assistants.set(AssistantJob.Recording, isOn = true, MY_AGENT)
        call.readListening = { Result.success("uk") }
        runCurrent()
        call.assistants.refreshTranslationFacts()
        runCurrent()
        assertThat(call.host.waitedFor).containsExactly("uk")
    }

    @Test
    fun `the original chosen takes back the chat's language that still waits, and only that`() = runTest {
        val call = started(aReadSnapshot())
        call.readListening = { Result.success("uk") }
        call.assistants.refreshTranslationFacts()
        runCurrent()
        call.host.translation = aCallTranslationState().copy(pendingLanguage = "uk")
        call.assistants.listeningPicked(null)
        assertThat(call.host.waitedFor).containsExactly("uk", null).inOrder()
        // One the person's own start waits for is theirs, and Rust's to keep
        call.host.translation = aCallTranslationState().copy(pendingLanguage = "pl")
        call.assistants.listeningPicked(null)
        assertThat(call.host.waitedFor).hasSize(2)
    }

    // Review (A4a)
    @Test
    fun `Undo is asked of Rust for the one of mine the chat's tool turned on, whichever the buttons act on, and brings the original back`() = runTest {
        val byTool = aCallAgent(MY_SECOND_AGENT, isOwn = true, shown = anAgentShown(languages = listOf("uk")), isTranslationFromTool = true)
        // Its session isn't known, and nothing more is read or written for it here
        val call = started(aReadSnapshot(listOf(anAgentSession("first", MY_AGENT))), aCallAgent(MY_AGENT, isOwn = true), byTool)
        val before = call.center.asked.size
        call.assistants.undoChatTool()
        runCurrent()
        val second = anAgentSession("second", MY_SECOND_AGENT, translationLanguage = "uk")
        call.center.snapshot.value = aReadSnapshot(listOf(anAgentSession("first", MY_AGENT), second))
        call.found(aCallAgent(MY_AGENT, isOwn = true), byTool)
        assertThat(call.center.asked.drop(before)).containsExactly("undo $MY_SECOND_AGENT")
        assertThat(call.host.listened).containsExactly(null)
        assertThat(call.host.waitedFor).containsExactly(null)
    }

    @Test
    fun `an Undo that came to nothing is said where it was tapped, and an end beside an older error isn't one`() = runTest {
        val byTool = aCallAgent(MY_AGENT, isOwn = true, shown = anAgentShown(languages = listOf("uk")), isTranslationFromTool = true)
        val call = started(aReadSnapshot(listOf(anAgentSession(translationLanguage = "uk"))).copy(lastError = AgentCenterError.Unavailable), byTool)
        call.assistants.undoChatTool()
        runCurrent()
        val (ask, action) = call.center.asks.last()
        call.assistants.onEnded(ask, action, isDone = false)
        runCurrent()
        assertThat(call.host.failedUndos).isEqualTo(0)
        call.assistants.onUndoFailed()
        runCurrent()
        assertThat(call.host.failedUndos).isEqualTo(1)
    }

    @Test
    fun `every language of mine is told to Rust, before my translation moves to it, and only a pick moves that`() = runTest {
        val session = anAgentSession(translationLanguage = "uk")
        val call = started(aReadSnapshot(listOf(session)), aCallAgent(MY_AGENT, isOwn = true, shown = anAgentShown(languages = listOf("uk"))))
        val before = call.center.asked.size
        // The catalog came, or the app's own language changed
        call.assistants.myLanguageChanged("de", previous = null, isPicked = false)
        call.assistants.myLanguageChanged("pl", previous = "de", isPicked = true)
        assertThat(call.center.asked.drop(before)).containsExactly("speaks de", "speaks pl", "translate pl").inOrder()
        // While mine is still being added there is nothing of it to move
        val adding = started(aReadSnapshot())
        adding.assistants.myLanguageChanged("pl", previous = "uk", isPicked = true)
        assertThat(adding.center.asked.last()).isEqualTo("speaks pl")
    }

    @Test
    fun `my agents are unknown until my list was read, not none`() = runTest {
        val call = started(aReadSnapshot(candidates = emptyList()))
        assertThat(call.assistants.ownAgents).isEmpty()
        // The rest was read, and nothing but Rust's word tells it from an account without any
        val unread = started(aReadSnapshot(candidates = emptyList()).copy(isOwnAgentsRead = false))
        assertThat(unread.assistants.ownAgents).isNull()
    }

    @Test
    fun `turning a job off never brings an assistant, it reads again what is on`() = runTest {
        // In the call by its document, and its session isn't in the list yet
        val shown = anAgentShown(languages = listOf("uk"), isRecording = true)
        val call = started(aReadSnapshot(), aCallAgent(MY_AGENT, isOwn = true, shown = shown))
        call.host.translation = aCallTranslationState(production = SpiralCallTranslationState.Production("uk", speakers = null))
        val reads = call.center.asked.count { it == "reload" }
        call.assistants.set(AssistantJob.Recording, isOn = false, MY_AGENT)
        call.assistants.set(AssistantJob.Translation, isOn = false, MY_AGENT)
        call.assistants.toggleJob(AssistantJob.Recording)
        runCurrent()
        assertThat(call.center.writes).isEmpty()
        assertThat(call.assistants.state?.sent).isEmpty()
        assertThat(call.center.asked.count { it == "reload" }).isEqualTo(reads + 3)
    }

    @Test
    fun `what was asked of one of mine never reaches the other`() = runTest {
        val sessions = listOf(anAgentSession("first", MY_AGENT), anAgentSession("second", MY_SECOND_AGENT))
        val call = started(aReadSnapshot(sessions), aCallAgent(MY_AGENT, isOwn = true))
        // They changed places between the question and its answer
        call.found(aCallAgent(MY_SECOND_AGENT, isOwn = true))
        call.assistants.set(AssistantJob.Recording, isOn = true, MY_AGENT)
        runCurrent()
        assertThat(call.center.writes).isEmpty()
        call.assistants.set(AssistantJob.Recording, isOn = true, MY_SECOND_AGENT)
        runCurrent()
        assertThat(call.center.writes).containsExactly("Recording true")
    }

    @Test
    fun `Try again is Rust's to turn into a tap or a move, by what is on now`() = runTest {
        val shown = anAgentShown(isSummaryArmed = true)
        val call = started(aReadSnapshot(listOf(anAgentSession())), aCallAgent(MY_AGENT, isOwn = true, shown = shown))
        call.host.translation = aCallTranslationState(ownLanguage = "de")
        call.assistants.tryAgain(AssistantJob.Recording)
        runCurrent()
        assertThat(call.center.writes).containsExactly("tryAgain Recording")
        val facts = checkNotNull(call.center.tryAgainFacts)
        assertThat(listOf(facts.isTranslationOn, facts.isSummaryOn, facts.isRecordingOn, facts.isTalking)).containsExactly(false, true, false, false).inOrder()
        assertThat(facts.ownLanguage to facts.myLanguage).isEqualTo("de" to "uk")

        call.assistants.toggleJob(AssistantJob.Recording)
        call.host.translation = aCallTranslationState(choice = "de", options = listOf(aTranslationOption("uk")))
        call.assistants.moveTranslationToMyLanguage("session", "uk")
        runCurrent()
        assertThat(call.center.writes.drop(1)).containsExactly("Recording true", "translate uk").inOrder()
        assertThat(call.host.listened).containsExactly("uk")
    }

    @Test
    fun `the cover is the look's, which reads the refusal of my start and mine once they are known`() = runTest {
        val refusal = AgentRecordingRefusal(BOHDANS_AGENT, "@bohdan:spiral.test", atMs = 7)
        val call = started(aReadSnapshot().copy(isAvailable = false, ownAgentUserIds = emptyList(), isOwnAgentsRead = false))
        assertThat(call.assistants.ownAgents).isNull()
        call.center.snapshot.value = aReadSnapshot().copy(recordingRefusal = refusal)
        runCurrent()
        assertThat(call.assistants.ownAgents).containsExactly(MY_AGENT)
        assertThat(call.assistants.own.recordingRefusal).isEqualTo(refusal)

        val covered = RecordingCover(BOHDANS_AGENT, "@bohdan:spiral.test", RecordingCover.Phase.Recording)
        val agents = listOf(aCallAgent(BOHDANS_AGENT))
        call.assistants.follow(aCallAssistants(agents, recordingCover = covered), FakeSpiralCallRoster(listOf(BOHDANS_AGENT)))
        assertThat(call.assistants.state?.cover).isEqualTo(covered)
        call.assistants.follow(aCallAssistants(agents), FakeSpiralCallRoster(listOf(BOHDANS_AGENT)))
        assertThat(call.assistants.state?.cover).isNull()
    }

    @Test
    fun `of two assistants of mine the buttons act on the one in the call`() = runTest {
        val sessions = listOf(anAgentSession("other", MY_SECOND_AGENT), anAgentSession("here", MY_AGENT))
        val call = started(aReadSnapshot(sessions), aCallAgent(BOHDANS_AGENT), aCallAgent(MY_AGENT, isOwn = true))
        assertThat(call.assistants.state?.ownSession?.sessionId).isEqualTo("here")
        call.found(aCallAgent(BOHDANS_AGENT))
        // Neither has reached the call: the first on its way
        assertThat(call.assistants.state?.ownSession?.sessionId).isEqualTo("other")
        call.center.snapshot.value = aReadSnapshot(sessions.map { it.copy(isEnding = true) })
        runCurrent()
        assertThat(call.assistants.state?.ownSession).isNull()
    }

    private fun TestScope.started(
        snapshot: AgentCenterSnapshot = anAgentCenterSnapshot(),
        vararg agents: SpiralCallAgent,
        rules: FakeSpiralCallAgents = FakeSpiralCallAgents(),
        picks: FakePickedAssistant = FakePickedAssistant(),
    ) = Call(this, snapshot, rules, picks).apply {
        assistants.start()
        found(*agents)
    }

    private class Call(private val test: TestScope, snapshot: AgentCenterSnapshot, rules: FakeSpiralCallAgents, val picks: FakePickedAssistant) {
        val center = FakeAgentCenter(snapshot)

        /** What the chat's «Call translation» is read as, by whom it is read for. */
        var readListening: suspend (pickedAgentId: String?) -> Result<String?> = { Result.success(null) }
        val host = FakeCallAssistantsHost()
        val assistants = CallAssistants(
            createCenter = { center },
            rules = rules,
            startFailure = { _, failure, _ -> failure },
            picks = picks,
            listeningLanguage = { picked -> readListening(picked) },
            host = host,
            scope = test.backgroundScope,
        )

        fun found(vararg agents: SpiralCallAgent) {
            assistants.follow(aCallAssistants(agents.toList()), FakeSpiralCallRoster(agents.map { it.userId }))
            test.runCurrent()
        }

        /** Every read asked for so far ends. */
        fun endReads() {
            center.asks.toList().filter { it.second == AgentCenterAction.Reload }.forEach { assistants.onEnded(it.first, it.second, isDone = true) }
            test.runCurrent()
        }
    }
}
