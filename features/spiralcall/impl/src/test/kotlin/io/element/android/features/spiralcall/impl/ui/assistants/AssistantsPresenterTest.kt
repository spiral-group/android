/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.impl.agentcenter.AssistantsRequest
import io.element.android.features.spiralcall.impl.agentcenter.BOHDANS_AGENT
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.features.spiralcall.impl.agentcenter.MY_AGENT
import io.element.android.features.spiralcall.impl.agentcenter.MY_SECOND_AGENT
import io.element.android.features.spiralcall.impl.agentcenter.aCallAssistantsState
import io.element.android.features.spiralcall.impl.agentcenter.aReadSnapshot
import io.element.android.features.spiralcall.impl.agentcenter.anAgentSession
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.ui.CallScreenEvent
import io.element.android.features.spiralcall.impl.ui.CallScreenPresenter
import io.element.android.features.spiralcall.impl.ui.CallScreenState
import io.element.android.features.spiralcall.impl.ui.FakeCallRegistry
import io.element.android.features.spiralcall.impl.ui.PRESENTER_CALL
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentPause
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentRecordingRefusal
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatus
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.TranslationAction
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionAnswer
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.matrix.test.spiral.calls.aCallAgent
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import io.element.android.libraries.matrix.test.spiral.calls.anAgentShown
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.ZoneOffset
import kotlin.time.Instant

/** The assistants' sheet on the call's screen: what a tap opens, asks and sends, and what the call changes under it. */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantsPresenterTest {
    private val registry = FakeCallRegistry()
    private val rules = FakeSpiralCallAgents()
    private val languages = FakeCallLanguages()
    private val copied = mutableListOf<String>()
    private val opened = mutableListOf<SpiralTarget>()
    private var leaving: () -> Unit = {}

    @Test
    fun `the button is there while there is an Agent Center, the pill while an assistant is in the call`() = runTest {
        val mine = listOf(aCallAgent(MY_AGENT, isOwn = true))
        put(null)
        presenter().test {
            // Its place waits for it, so that nothing moves when it comes
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN))
            put(aCallAssistantsState())
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(button = AssistantButtonState(isEnabled = true, isInCall = false)))
            put(aCallAssistantsState(center = aReadSnapshot().copy(isConfigured = false)))
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE)
            put(aCallAssistantsState(agents = mine, pillAgent = MY_AGENT))
            assertThat(last().assistants.button).isEqualTo(AssistantButtonState(isEnabled = true, isInCall = true))
            assertThat(state.assistants.pill?.agent?.userId).isEqualTo(MY_AGENT)
            // Both keep their places when they go with the call: «Call ended» stands where the call did
            put(aCallAssistantsState(agents = mine, pillAgent = MY_AGENT), end = CallEnd.RemoteEnded)
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN, isPillPlaceKept = true))
        }
    }

    @Test
    fun `the button has its place while the call still starts, so that hang-up doesn't move when it is there`() = runTest {
        val callId = MutableStateFlow<String?>(null)
        presenter(callId).test {
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN))
            put(null)
            callId.value = PRESENTER_CALL
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN))
        }
    }

    @Test
    fun `a call that ends with no assistant in it keeps the button's place alone`() = runTest {
        put(aCallAssistantsState())
        presenter().test {
            last()
            put(aCallAssistantsState(), end = CallEnd.RemoteEnded)
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN))
        }
    }

    @Test
    fun `a call without assistants keeps no place for them, at its end either`() = runTest {
        registry.put(call(assistants = null, end = null).copy(isWithoutAssistants = true))
        presenter().test {
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE)
            registry.put(call(assistants = null, end = CallEnd.RemoteEnded).copy(isWithoutAssistants = true))
            assertThat(last().assistants).isEqualTo(AssistantsUiState.NONE)
        }
    }

    @Test
    fun `a question asked of one of mine isn't the other's when they change places, nor comes back with the first`() = runTest {
        put(inCall())
        presenter().test {
            last().open()
            last().send(AssistantsEvent.TapJob(AssistantJob.Recording))
            val asking = last()
            val other = aCallAssistantsState(
                center = aReadSnapshot(listOf(anAgentSession(agentUserId = MY_SECOND_AGENT))),
                stage = OwnAssistantStage.InCall(MY_SECOND_AGENT),
                agents = listOf(aCallAgent(MY_SECOND_AGENT, isOwn = true)),
            )
            put(other)
            assertThat(last().actions()).containsExactly(AssistantsAction.StartTranslation)
            // The tap that was on its way was for the first
            asking.send(AssistantsEvent.Do(AssistantsAction.Confirm(AssistantJob.Recording)))
            assertThat(registry.assistants.writes).isEmpty()
            put(inCall())
            assertThat(last().actions()).containsExactly(AssistantsAction.StartTranslation)
            state.send(AssistantsEvent.TapJob(AssistantJob.Recording))
            last().send(AssistantsEvent.Do(AssistantsAction.Confirm(AssistantJob.Recording)))
            last()
            assertThat(registry.assistants.setFor).containsExactly(MY_AGENT)
        }
    }

    @Test
    fun `removing somebody else's from the chat is asked on its page, and goes with it`() = runTest {
        val both = inCall().let {
            it.copy(
                center = it.center.copy(canRemoveOthersFromChat = true),
                agents = listOf(aCallAgent(BOHDANS_AGENT), aCallAgent(MY_AGENT, isOwn = true)),
                pillAgent = MY_AGENT,
            )
        }
        put(both)
        presenter().test {
            last().open()
            last().send(AssistantsEvent.OpenOthers)
            last().send(AssistantsEvent.OpenForeign(BOHDANS_AGENT))
            last().send(AssistantsEvent.Do(AssistantsAction.AskRemoveFromChat(BOHDANS_AGENT)))
            val asking = last()
            assertThat(asking.actions()).containsExactly(AssistantsAction.RemoveFromChat(BOHDANS_AGENT), AssistantsAction.Back).inOrder()
            // It left by itself, and came back: nobody asks any more
            put(inCall())
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Own)
            asking.send(AssistantsEvent.Do(AssistantsAction.RemoveFromChat(BOHDANS_AGENT)))
            put(both)
            last().send(AssistantsEvent.OpenForeign(BOHDANS_AGENT))
            assertThat(last().actions()).containsExactly(AssistantsAction.AskRemoveFromChat(BOHDANS_AGENT))
            assertThat(registry.assistants.writes).isEmpty()

            state.send(AssistantsEvent.Do(AssistantsAction.AskRemoveFromChat(BOHDANS_AGENT)))
            val sure = last()
            sure.send(AssistantsEvent.Do(AssistantsAction.RemoveFromChat(BOHDANS_AGENT)))
            sure.send(AssistantsEvent.Do(AssistantsAction.RemoveFromChat(BOHDANS_AGENT)))
            last()
            assertThat(registry.assistants.writes).containsExactly("removeFromChat $BOHDANS_AGENT")
        }
    }

    @Test
    fun `Back takes a question back first, then leaves the page, then the sheet`() = runTest {
        put(inCall())
        presenter().test {
            last().open()
            last().send(AssistantsEvent.TapJob(AssistantJob.Recording))
            last().send(AssistantsEvent.Back)
            assertThat(last().actions()).containsExactly(AssistantsAction.StartTranslation)
            // The translation's question is where the sheet rests: tapped again it is nothing to take back
            state.send(AssistantsEvent.TapJob(AssistantJob.Translation))
            last().send(AssistantsEvent.Back)
            assertThat(last().assistants.sheet).isNull()
        }
    }

    @Test
    fun `the pill opens the sheet, which is read again, and closing it leaves what failed behind`() = runTest {
        put(inCall())
        presenter().test {
            last().open()
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Own)
            assertThat(registry.assistants.asked).containsExactly("opened")
            expectNoEvents()
            state.send(AssistantsEvent.Close)
            assertThat(last().assistants.sheet).isNull()
            assertThat(registry.assistants.asked).containsExactly("opened", "closed").inOrder()
        }
    }

    @Test
    fun `a double tap on the answer turns the job on once`() = runTest {
        put(inCall())
        presenter().test {
            last().open()
            last().send(AssistantsEvent.TapJob(AssistantJob.Recording))
            val asking = last()
            assertThat(asking.actions()).contains(AssistantsAction.Confirm(AssistantJob.Recording))
            assertThat(registry.assistants.writes).isEmpty()
            // Both taps land on the same picture
            asking.send(AssistantsEvent.Do(AssistantsAction.Confirm(AssistantJob.Recording)))
            asking.send(AssistantsEvent.Do(AssistantsAction.Confirm(AssistantJob.Recording)))
            assertThat(last().actions()).doesNotContain(AssistantsAction.Confirm(AssistantJob.Recording))
            assertThat(registry.assistants.writes).containsExactly("Recording true")
        }
    }

    @Test
    fun `a second tap on a button that asks takes the question back, and one that is on goes off at once`() = runTest {
        put(inCall(anAgentShown(isSummaryArmed = true)))
        presenter().test {
            last().open()
            last().send(AssistantsEvent.TapJob(AssistantJob.Conversation))
            last().send(AssistantsEvent.TapJob(AssistantJob.Conversation))
            assertThat(last().actions()).containsExactly(AssistantsAction.StartTranslation)
            state.send(AssistantsEvent.TapJob(AssistantJob.Summary))
            assertThat(registry.assistants.writes).containsExactly("Summary false")
        }
    }

    @Test
    fun `a refused write shows on its button with its way back, and the job is as it was`() = runTest {
        val before = inCall()
        put(before)
        presenter().test {
            last().open()
            last().send(AssistantsEvent.TapJob(AssistantJob.Recording))
            last().send(AssistantsEvent.Do(AssistantsAction.Confirm(AssistantJob.Recording)))
            // Shown at once, its write on the way
            val out = listOf(AgentCenterAction.Switch("session", VoiceSwitch.Recording))
            put(inCall(anAgentShown(isRecording = true)).let { it.copy(center = it.center.copy(actionsInFlight = out)) })
            val busy = last().button(AssistantJob.Recording)
            assertThat(busy.isOn && busy.isBusy).isTrue()
            // Refused: Rust took it back, and says on which row
            val scope = AgentCenterErrorScope.Session("session", AgentCenterRow.Recording)
            put(before.copy(center = before.center.copy(lastError = AgentCenterError.Conflict, lastErrorScope = scope)))
            val refused = last()
            assertThat(refused.button(AssistantJob.Recording).isOn).isFalse()
            assertThat(refused.button(AssistantJob.Recording).isRefused).isTrue()
            assertThat(refused.assistants.news?.text).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_error_changed))
            refused.send(AssistantsEvent.Do(AssistantsAction.TryAgain(AssistantJob.Recording)))
            assertThat(registry.assistants.writes).containsExactly("Recording true", "tryAgain Recording").inOrder()
        }
    }

    @Test
    fun `a limit reached during the call takes the translation's place, whatever language was picked`() = runTest {
        rules.translationAction = { facts ->
            TranslationActionAnswer(
                when {
                    !facts.isTranslationOn -> TranslationAction.Start(isAlone = false)
                    facts.pickedLanguage != null -> TranslationAction.TranslateInto(checkNotNull(facts.pickedLanguage))
                    else -> TranslationAction.Stop
                },
                pendingJob = null,
            )
        }
        put(inCall(anAgentShown(languages = listOf("uk")), "uk"))
        presenter().test {
            last().open()
            last().send(AssistantsEvent.PickLanguage)
            assertThat(last().spokenLanguages).isNotNull()
            state.eventSink(CallScreenEvent.Speak("pl"))
            assertThat(last().actions()).containsExactly(AssistantsAction.TranslateInto("pl"))

            val session = anAgentSession(pause = AgentPause.UntilChanged)
            put(inCall(anAgentShown(isPaused = true)).let { it.copy(center = aReadSnapshot(listOf(session))) })
            val limited = last()
            assertThat(limited.sheet().blocks.filterIsInstance<AssistantsBlock.Notice>().single().title)
                .isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_limit_title))
            // Translating again later doesn't bring the old pick back
            put(inCall(anAgentShown(languages = listOf("uk")), "uk"))
            assertThat(last().actions()).containsExactly(AssistantsAction.StopTranslation)
        }
    }

    @Test
    fun `a language picked while mine translates is held for the sheet, and is the person's at once otherwise`() = runTest {
        put(inCall(anAgentShown(languages = listOf("uk")), "uk"))
        presenter().test {
            last().open()
            last().send(AssistantsEvent.PickLanguage)
            last().eventSink(CallScreenEvent.Speak("pl"))
            last()
            assertThat(languages.picked).isEmpty()
            state.send(AssistantsEvent.Do(AssistantsAction.TranslateInto("pl")))
            assertThat(registry.assistants.writes).containsExactly("into pl")

            put(inCall())
            last().send(AssistantsEvent.PickLanguage)
            last().eventSink(CallScreenEvent.Speak("de"))
            last()
            assertThat(languages.picked).containsExactly("de")
            // With the sheet closed the page is the menu's, whatever runs
            put(inCall(anAgentShown(languages = listOf("uk")), "uk"))
            last().send(AssistantsEvent.Close)
            last().eventSink(CallScreenEvent.ShowSpokenLanguages)
            last().eventSink(CallScreenEvent.Speak("fr"))
            last()
            assertThat(languages.picked).containsExactly("de", "fr").inOrder()
        }
    }

    @Test
    fun `two assistants - mine is the sheet's, the pill of somebody else's opens on theirs`() = runTest {
        val both = listOf(aCallAgent(BOHDANS_AGENT), aCallAgent(MY_AGENT, isOwn = true))
        put(inCall().copy(agents = both, pillAgent = MY_AGENT))
        presenter().test {
            assertThat(last().assistants.pill?.others).isEqualTo(1)
            state.open()
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Own)
            state.send(AssistantsEvent.OpenOthers)
            last().send(AssistantsEvent.OpenForeign(BOHDANS_AGENT))
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Foreign(BOHDANS_AGENT))
            // It left: its page and then the empty list go back by themselves
            put(inCall())
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Own)
            state.send(AssistantsEvent.Close)

            // What I hear is theirs
            put(inCall().copy(agents = both, pillAgent = BOHDANS_AGENT))
            // «Assistant» among the controls is the way to mine, whoever the pill names
            last().open()
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Own)
            state.send(AssistantsEvent.Close)
            last().send(AssistantsEvent.OpenFromPill)
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.InTheCall)
            state.send(AssistantsEvent.Back)
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Own)
            state.send(AssistantsEvent.Back)
            assertThat(last().assistants.sheet).isNull()
        }
    }

    @Test
    fun `a recording somebody else started first is explained at once in the open sheet, and goes when theirs stops`() = runTest {
        put(inCall())
        presenter().test {
            last().open()
            last()
            val cover = RecordingCover(BOHDANS_AGENT, null, RecordingCover.Phase.Recording)
            val covered = inCall().let {
                it.copy(cover = cover, center = it.center.copy(recordingRefusal = AgentRecordingRefusal(BOHDANS_AGENT, null, atMs = 7)))
            }
            put(covered)
            assertThat(last().sheet().dock).isNull()
            assertThat(state.actions()).containsExactly(AssistantsAction.Back)
            state.send(AssistantsEvent.Do(AssistantsAction.Back))
            assertThat(last().sheet().dock).isNotNull()
            // A tap on the covered button says it again, and starts nothing
            state.send(AssistantsEvent.TapJob(AssistantJob.Recording))
            assertThat(last().sheet().dock).isNull()
            put(covered.copy(cover = cover.copy(phase = RecordingCover.Phase.Stopped)))
            assertThat(last().sheet().dock).isNotNull()
            assertThat(registry.assistants.writes).isEmpty()
        }
    }

    @Test
    fun `removing one that records asks first, and a second yes sends nothing`() = runTest {
        put(inCall(anAgentShown(isRecording = true)))
        presenter().test {
            last().open()
            last().send(AssistantsEvent.AskRemove)
            val asked = last()
            assertThat(asked.sheet().removal?.isAsked).isTrue()
            assertThat(registry.assistants.writes).isEmpty()
            asked.send(AssistantsEvent.Remove)
            asked.send(AssistantsEvent.Remove)
            last()
            assertThat(registry.assistants.writes).containsExactly("remove session")
            // One with nothing to lose goes at once
            put(inCall())
            last().send(AssistantsEvent.AskRemove)
            assertThat(registry.assistants.writes).containsExactly("remove session", "remove session")
        }
    }

    @Test
    fun `what the call asks opens the sheet on it, once`() = runTest {
        put(aCallAssistantsState(request = AssistantsRequest(3, AssistantsRequest.Kind.Choose(AssistantJob.Summary))))
        presenter().test {
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Choose(AssistantJob.Summary))
            assertThat(registry.assistants.asked).contains("taken 3")
            put(aCallAssistantsState())
            last().send(AssistantsEvent.PickAgent("mine", AssistantJob.Summary))
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Own)
            assertThat(registry.assistants.writes).containsExactly("pick mine Summary")
        }
    }

    @Test
    fun `my limit and my assistant's profile open in the app, and the sheet stays until the screen is left`() = runTest {
        put(inCall())
        presenter().test {
            for (action in listOf(AssistantsAction.OpenLimit("mine"), AssistantsAction.OpenProfile("mine"))) {
                last().open()
                last().send(AssistantsEvent.Do(action))
                // An unlock taken back leaves the person where they were
                assertThat(last().assistants.sheet).isNotNull()
                leaving()
                assertThat(last().assistants.sheet).isNull()
            }
            assertThat(opened).containsExactly(SpiralTarget.AgentLimit("mine"), SpiralTarget.Agent("mine")).inOrder()
            assertThat(registry.assistants.writes).isEmpty()
        }
    }

    @Test
    fun `a question asked before mine came doesn't wait for it`() = runTest {
        put(aCallAssistantsState())
        presenter().test {
            last().open()
            last().send(AssistantsEvent.TapJob(AssistantJob.Conversation))
            assertThat(last().actions()).contains(AssistantsAction.Confirm(AssistantJob.Conversation))
            put(aCallAssistantsState(aReadSnapshot(listOf(anAgentSession())), OwnAssistantStage.Joining(MY_AGENT, "session")))
            last()
            put(inCall())
            assertThat(last().actions()).containsExactly(AssistantsAction.StartTranslation)
        }
    }

    @Test
    fun `mine that came, left or couldn't come is news once, and how it was at first isn't`() = runTest {
        put(inCall())
        presenter().test {
            assertThat(last().assistants.news).isNull()
            put(aCallAssistantsState())
            assertThat(last().assistants.news?.text).isEqualTo(SheetText.yourAssistantLeft)
            put(inCall())
            assertThat(last().assistants.news?.text).isEqualTo(SheetText.yourAssistantIsIn)
            val failed = aReadSnapshot().copy(joinFailures = mapOf("mine" to AgentJoinFailure.Failed))
            put(aCallAssistantsState(failed, startFailures = failed.joinFailures))
            val news = checkNotNull(last().assistants.news)
            assertThat(news.text).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_reason_failed))
            put(aCallAssistantsState(failed.copy(isLoading = true), startFailures = failed.joinFailures))
            assertThat(last().assistants.news).isEqualTo(news)
        }
    }

    @Test
    fun `still joining comes on its own`() = runTest {
        var now = 0L
        rules.status = { facts ->
            if (facts.nowMs < 50) {
                AssistantStatus(AssistantStatus.Line.Joining, isCritical = false, nextLookAtMs = 50)
            } else {
                AssistantStatus(AssistantStatus.Line.StillJoining, isCritical = false, nextLookAtMs = null)
            }
        }
        put(aCallAssistantsState(aReadSnapshot(listOf(anAgentSession())), OwnAssistantStage.Joining(MY_AGENT, "session")))
        presenter(clock = { now }).test {
            last().open()
            now = 50
            assertThat(last().sheet().status).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_still_joining))
        }
    }

    @Test
    fun `the translation's menu asks this call's assistants`() = runTest {
        put(inCall())
        presenter().test {
            last().eventSink(CallScreenEvent.ContinueTranslation("pl"))
            assertThat(registry.assistants.writes).containsExactly("continue pl")
            state.eventSink(CallScreenEvent.OpenOwnAssistant)
            assertThat(last().sheet().page).isEqualTo(AssistantsPage.Own)
            state.send(AssistantsEvent.Do(AssistantsAction.CopyId(MY_AGENT)))
            assertThat(copied).containsExactly(MY_AGENT)
        }
    }

    private lateinit var state: CallScreenState

    private suspend fun ReceiveTurbine<CallScreenState>.last(): CallScreenState {
        consumeItemsUntilTimeout().lastOrNull()?.let { state = it }
        return state
    }

    private fun CallScreenState.send(event: AssistantsEvent) = eventSink(CallScreenEvent.Assistants(event))

    private fun CallScreenState.open() = send(AssistantsEvent.Open)

    private fun CallScreenState.sheet() = checkNotNull(assistants.sheet)

    private fun CallScreenState.actions() = sheet().blocks.filterIsInstance<AssistantsBlock.Action>().map { it.action }

    private fun CallScreenState.button(job: AssistantJob) = checkNotNull(sheet().dock).buttons.single { it.job == job }

    private fun inCall(shown: AgentShown = anAgentShown(), translationLanguage: String? = null) = aCallAssistantsState(
        center = aReadSnapshot(listOf(anAgentSession(translationLanguage = translationLanguage))),
        stage = OwnAssistantStage.InCall(MY_AGENT),
        agents = listOf(aCallAgent(MY_AGENT, isOwn = true, shown = shown)),
    )

    private fun put(assistants: CallAssistantsState?, end: CallEnd? = null) = registry.put(call(assistants, end))

    private fun call(assistants: CallAssistantsState?, end: CallEnd?) = CallSessionState.INITIAL.copy(
        state = CallState.CONNECTED,
        end = end,
        connectedAtMs = 0,
        translation = aCallTranslationState(production = SpiralCallTranslationState.Production("uk", speakers = null)),
        assistants = assistants,
    )

    private fun TestScope.presenter(
        callId: MutableStateFlow<String?> = MutableStateFlow(PRESENTER_CALL),
        clock: () -> Long = { testScheduler.currentTime },
    ) = CallScreenPresenter(
        callId = callId,
        startAlert = MutableStateFlow(null),
        registry = registry,
        audio = FakeCallAudio(CallLog()),
        clock = clock,
        hasCameraPermission = { true },
        onEndWhileStarting = {},
        languages = languages,
        assistants = AssistantsPresenter(
            rules,
            clock,
            copied::add,
            { target, onLeaving ->
                opened += target
                leaving = onLeaving
            },
            now = { Instant.parse("2026-12-22T09:00:00Z") },
            zone = { ZoneOffset.UTC },
        ),
    )
}
