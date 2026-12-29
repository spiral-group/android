/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.agentcenter.BOHDANS_AGENT
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.features.spiralcall.impl.agentcenter.MY_AGENT
import io.element.android.features.spiralcall.impl.agentcenter.MY_SECOND_AGENT
import io.element.android.features.spiralcall.impl.agentcenter.aCallAssistantsState
import io.element.android.features.spiralcall.impl.agentcenter.aCandidate
import io.element.android.features.spiralcall.impl.agentcenter.aReadSnapshot
import io.element.android.features.spiralcall.impl.agentcenter.anAgentSession
import io.element.android.features.spiralcall.impl.agentcenter.anArtifact
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.ui.CallNames
import io.element.android.features.spiralcall.impl.ui.LanguageLabel
import io.element.android.features.spiralcall.impl.ui.MemberProfile
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentPause
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatus
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatusFacts
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.TranslationAction
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionAnswer
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.matrix.test.spiral.calls.aCallAgent
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import io.element.android.libraries.matrix.test.spiral.calls.aTranslationOption
import io.element.android.libraries.matrix.test.spiral.calls.anAgentShown
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import java.time.ZoneOffset
import kotlin.time.Instant

/** What the sheet and the pill say at each stage Rust names (W8 § 8 and 10). How the buttons look and which action there is, Rust says. */
class AssistantsPagesTest {
    private val rules = FakeSpiralCallAgents(owner = { agent, people -> people.firstOrNull { it == BOHDAN }.takeIf { agent == BOHDANS_AGENT } })
    private val canStart = aCallTranslationState(production = SpiralCallTranslationState.Production("uk", speakers = null))

    @Test
    fun `while mine are read everything stands in its place and nothing is said`() {
        val page = own(aCallAssistantsState(stage = OwnAssistantStage.Loading))
        assertThat(page.isLoading).isTrue()
        assertThat(page.dock?.isInteractive).isFalse()
        assertThat(page.dock?.buttons).hasSize(4)
        assertThat(page.blocks).containsExactly(AssistantsBlock.Placeholder, AssistantsBlock.Placeholder)
    }

    @Test
    fun `mine that couldn't be read are read again on a tap, and there is nothing to press meanwhile`() {
        val page = own(aCallAssistantsState(stage = OwnAssistantStage.Unavailable))
        assertThat(page.dock).isNull()
        assertThat(page.actions()).containsExactly(AssistantsAction.ReadAgain)
        assertThat(page.notice()?.title).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_unavailable))
    }

    @Test
    fun `without one of my own only the others are there`() {
        val state = aCallAssistantsState(stage = OwnAssistantStage.NoAssistant, agents = listOf(aCallAgent(BOHDANS_AGENT)))
        val page = own(state)
        assertThat(page.dock).isNull()
        assertThat((page.blocks.single() as AssistantsBlock.Others).count).isEqualTo(1)
    }

    @Test
    fun `not in the call the translation's question is where it rests, and alone it says why it waits`() {
        val page = own(aCallAssistantsState(), canStart)
        assertThat(page.dock?.isInteractive).isTrue()
        assertThat(rules.docks.last().pending).isEqualTo(AssistantJob.Translation)
        val row = page.blocks.first() as AssistantsBlock.Language
        assertThat(row.language.code).isEqualTo("uk")
        assertThat(row.detail).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_start_translation_detail))
        val start = page.blocks.last() as AssistantsBlock.Action
        assertThat(start.action).isEqualTo(AssistantsAction.StartTranslation)
        assertThat(start.isEnabled).isTrue()

        val alone = own(aCallAssistantsState(), canStart.copy(isAlone = true))
        // The same rows, so nothing moves when somebody comes
        assertThat(alone.blocks.map { it::class }).isEqualTo(page.blocks.map { it::class })
        assertThat((alone.blocks.first() as AssistantsBlock.Language).detail)
            .isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_start_translation_alone))
        assertThat((alone.blocks.last() as AssistantsBlock.Action).isEnabled).isFalse()
    }

    @Test
    fun `a language somebody's assistant makes already is offered free`() {
        val free = aCallTranslationState(options = listOf(aTranslationOption("uk", producers = listOf(BOHDANS_AGENT), owners = listOf(BOHDAN))))
        val page = own(aCallAssistantsState(), free)
        assertThat(page.actions()).containsExactly(AssistantsAction.ListenFree("uk"))
        assertThat((page.blocks.first() as AssistantsBlock.Language).detail)
            .isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_listen_free_by, "Bohdan"))
    }

    @Test
    fun `each reason it can't come has its one way out, and a check still out says nothing yet`() {
        val ways = mapOf(
            AgentJoinFailure.Paused to listOf(AssistantsAction.Resume("mine")),
            AgentJoinFailure.AiConsentRoom to listOf(AssistantsAction.LearnMore(isOwn = false)),
            AgentJoinFailure.AiConsentOwner to listOf(AssistantsAction.LearnMore(isOwn = true)),
            AgentJoinFailure.AskToJoin to listOf(AssistantsAction.CopyId(MY_AGENT)),
            AgentJoinFailure.Failed to emptyList(),
            AgentJoinFailure.BudgetReached to listOf(AssistantsAction.OpenLimit("mine")),
            AgentJoinFailure.CategoryPaused("calls", AgentPause.Until(MONDAY)) to listOf(AssistantsAction.OpenLimit("mine")),
        )
        for ((failure, actions) in ways) {
            val page = own(aCallAssistantsState(startFailures = mapOf("mine" to failure), block = AgentTranslationBlock.Paused), canStart)
            assertThat(page.notice()?.tone).isEqualTo(AssistantsBlock.Notice.Tone.Critical)
            assertThat(page.actions()).isEqualTo(actions)
            assertThat(rules.docks.last().block).isEqualTo(AgentTranslationBlock.Paused)
        }
        val checking = own(aCallAssistantsState(center = aReadSnapshot().copy(isCheckingJoins = true)), canStart)
        assertThat(checking.blocks).containsExactly(AssistantsBlock.Placeholder, AssistantsBlock.Placeholder)
        assertThat(checking.dock?.isInteractive).isFalse()
        // One whose answer is here isn't waited for
        val checked = own(aCallAssistantsState(center = aReadSnapshot().copy(isCheckingJoins = true, joinChecksAsked = listOf("mine"))), canStart)
        assertThat(checked.actions()).containsExactly(AssistantsAction.StartTranslation)
    }

    @Test
    fun `Learn more says whose consent is missing, and that it is given in Settings`() {
        fun card(isOwn: Boolean) = own(aCallAssistantsState(), canStart, AssistantsQuestion.ConsentExplained(isOwn))
        val explainer = SheetText.of(SpiralStrings.screen_native_call_assistants_consent_room_explainer)
        assertThat(card(isOwn = true).notice()?.title).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_translate_block_consent_owner))
        assertThat(card(isOwn = false).notice()?.title).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_reason_consent_room))
        assertThat(listOf(card(isOwn = true), card(isOwn = false)).map { it.notice()?.detail }).containsExactly(explainer, explainer)
        assertThat(card(isOwn = true).actions()).containsExactly(AssistantsAction.Back)
    }

    @Test
    fun `the buttons know the words that stand under them, for a screen reader`() {
        val asked = own(aCallAssistantsState(), canStart, AssistantsQuestion.Start(AssistantJob.Summary, MY_AGENT))
        assertThat(asked.question).isEqualTo(AssistantsQuestion.Start(AssistantJob.Summary, MY_AGENT))
        assertThat(asked.dock?.waitsFor).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_notes_confirm_title))
        assertThat(asked.dock?.refusedFor).isNull()
        val paused = own(aCallAssistantsState(startFailures = mapOf("mine" to AgentJoinFailure.Paused)), canStart)
        assertThat(paused.dock?.refusedFor).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_reason_paused))
        rules.status = { AssistantStatus(AssistantStatus.Line.Joining, isCritical = false, nextLookAtMs = null) }
        val joining = own(aCallAssistantsState(stage = OwnAssistantStage.Joining(MY_AGENT, sessionId = null)))
        assertThat(joining.dock?.waitsFor).isEqualTo(joining.status)
    }

    @Test
    fun `on its way the job it was called for is ringed and the join can be cancelled, once its session is known`() {
        val sent = mapOf(MY_AGENT to AgentCenterAttach(translation = null, isRecording = true, isSummary = false, isConversation = false))
        val accepted = own(aCallAssistantsState(stage = OwnAssistantStage.Joining(MY_AGENT, sessionId = null), sent = sent))
        assertThat(rules.docks.last().pending).isEqualTo(AssistantJob.Recording)
        assertThat(accepted.dock?.isInteractive).isFalse()
        assertThat((accepted.blocks.single() as AssistantsBlock.Action).isBusy).isTrue()

        val center = aReadSnapshot(listOf(anAgentSession()))
        val joining = aCallAssistantsState(center, OwnAssistantStage.Joining(MY_AGENT, "session"), sent = sent)
        val cancel = own(joining).blocks.single() as AssistantsBlock.Action
        assertThat(cancel.action).isEqualTo(AssistantsAction.CancelJoin("session"))
        assertThat(cancel.isBusy).isFalse()
        val cancelled = own(joining.copy(center = center.copy(actionsInFlight = listOf(AgentCenterAction.Remove("session")))))
        assertThat((cancelled.blocks.single() as AssistantsBlock.Action).isBusy).isTrue()
    }

    @Test
    fun `the status is asked with the call's own times, and says when it changes by itself`() {
        lateinit var asked: AssistantStatusFacts
        rules.status = {
            asked = it
            AssistantStatus(AssistantStatus.Line.Joining, isCritical = false, nextLookAtMs = 21_000)
        }
        val center = aReadSnapshot(listOf(anAgentSession())).copy(joinStartedAtMs = mapOf("session" to 1_000))
        val pages = pages(aCallAssistantsState(center, OwnAssistantStage.Joining(MY_AGENT, "session")), canStart)
        assertThat(pages.page(AssistantsPage.Own).status).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_joining))
        assertThat(asked.stage).isEqualTo(AssistantStatusFacts.Stage.Joining(isEndRequested = false, startedAtMs = 1_000))
        assertThat(asked.nowMs).isEqualTo(NOW_MS)
        assertThat(pages.nextLookAtMs).isEqualTo(21_000)
    }

    @Test
    fun `in the call its translation can be stopped, and one picked meanwhile is only offered`() {
        val shown = anAgentShown(languages = listOf("uk"))
        val state = inCall(shown, anAgentSession(translationLanguage = "uk"))
        val page = own(state, canStart)
        assertThat(page.actions()).containsExactly(AssistantsAction.StopTranslation)
        assertThat(page.removal?.question).isNull()

        rules.translationAction = { facts -> TranslationActionAnswer(TranslationAction.TranslateInto(checkNotNull(facts.pickedLanguage)), pendingJob = null) }
        val picked = own(state, canStart, picked = "pl")
        assertThat((picked.blocks.first() as AssistantsBlock.Language).language.code).isEqualTo("pl")
        assertThat(picked.actions()).containsExactly(AssistantsAction.TranslateInto("pl"))
    }

    @Test
    fun `a refused write stands on its button with Try again, and a final one without`() {
        fun refused(error: AgentCenterError) = inCall(anAgentShown(), anAgentSession()).let {
            it.copy(center = it.center.copy(lastError = error, lastErrorScope = AgentCenterErrorScope.Session("session", AgentCenterRow.Recording)))
        }
        val page = own(refused(AgentCenterError.Conflict), canStart)
        assertThat(rules.docks.last().refused).isEqualTo(AssistantJob.Recording)
        assertThat(page.notice()?.title).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_error_changed))
        assertThat(page.actions()).containsExactly(AssistantsAction.TryAgain(AssistantJob.Recording))
        assertThat(own(refused(AgentCenterError.AgentLeft), canStart).actions()).isEmpty()
        // The server's English isn't shown
        assertThat(own(refused(AgentCenterError.Rejected("Unprocessable")), canStart).notice()?.title)
            .isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_error_failed))
    }

    @Test
    fun `a limit reached during the call says until when, in the phone's own day`() {
        val state = inCall(anAgentShown(isPaused = true), anAgentSession(pause = AgentPause.Until(MONDAY)))
        val page = own(state, canStart)
        assertThat(page.actions()).containsExactly(AssistantsAction.OpenLimit("mine"))
        val notice = checkNotNull(page.notice())
        assertThat(rules.docks.last().refused).isEqualTo(AssistantJob.Translation)
        assertThat(notice.title).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_limit_title))
        assertThat(notice.detail).isEqualTo(
            SheetText.of(
                SpiralStrings.screen_agent_usage_category_paused_until_weekday,
                SheetText.Arg.Text(SheetText.of(SpiralStrings.screen_agent_usage_category_call_translation)),
                SheetText.Arg.Text(SheetText.of(SpiralStrings.screen_agent_usage_until_monday)),
                SheetText.Arg.Time(MONDAY, ZoneOffset.UTC),
            )
        )
    }

    @Test
    fun `a job asks before it starts, a second recorder's file is said, and the others' row waits`() {
        val others = listOf(aCallAgent(MY_AGENT, isOwn = true), aCallAgent(BOHDANS_AGENT))
        val state = inCall(anAgentShown(), anAgentSession()).copy(
            agents = others,
            cover = RecordingCover(BOHDANS_AGENT, ownerUserId = null, RecordingCover.Phase.Stopped),
        )
        val page = own(state, canStart, AssistantsQuestion.Start(AssistantJob.Recording, MY_AGENT))
        assertThat(page.notice()?.detail)
            .isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_record_confirm_message_after_other, "Bohdan"))
        assertThat(page.actions()).containsExactly(AssistantsAction.Confirm(AssistantJob.Recording), AssistantsAction.Back).inOrder()
        assertThat(page.blocks.filterIsInstance<AssistantsBlock.Others>()).isEmpty()
        assertThat(own(state, canStart).blocks.last()).isInstanceOf(AssistantsBlock.Others::class.java)
        // On already, elsewhere: nothing left to ask
        val on = state.copy(agents = listOf(aCallAgent(MY_AGENT, isOwn = true, shown = anAgentShown(isRecording = true))))
        assertThat(own(on, canStart, AssistantsQuestion.Start(AssistantJob.Recording, MY_AGENT)).actions())
            .doesNotContain(AssistantsAction.Confirm(AssistantJob.Recording))
    }

    @Test
    fun `whose recording it is stands in the buttons' place, by the name its owner has here`() {
        val state = inCall(anAgentShown(), anAgentSession()).copy(cover = RecordingCover(BOHDANS_AGENT, null, RecordingCover.Phase.Recording))
        val page = own(state, canStart, AssistantsQuestion.RecordingCovered)
        assertThat(page.dock).isNull()
        assertThat(page.notice()?.title).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_recording_covered, "Bohdan"))
        assertThat(page.actions()).containsExactly(AssistantsAction.Back)
        assertThat(own(state, canStart).dock?.coverAgent?.userId).isEqualTo(BOHDANS_AGENT)
    }

    @Test
    fun `removing asks what still comes of its work, and nothing when it has none`() {
        fun question(shown: AgentShown) = own(inCall(shown, anAgentSession()), canStart).removal?.question
        assertThat(question(anAgentShown())).isNull()
        assertThat(question(anAgentShown(isRecording = true))).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_remove_confirm_recording))
        assertThat(own(inCall(anAgentShown(presence = AgentShown.Presence.Leaving), anAgentSession()), canStart).removal).isNull()
    }

    @Test
    fun `my assistant's profile and my limit are a tap away once it is known, in the call or not, and nobody else's are`() {
        assertThat(own(aCallAssistantsState(), canStart).ownAgentId).isEqualTo("mine")
        assertThat(own(inCall(anAgentShown(), anAgentSession()), canStart).ownAgentId).isEqualTo("mine")
        assertThat(own(aCallAssistantsState(stage = OwnAssistantStage.Loading)).ownAgentId).isNull()
        val state = aCallAssistantsState(agents = listOf(aCallAgent(BOHDANS_AGENT)))
        for (page in listOf(AssistantsPage.InTheCall, AssistantsPage.Foreign(BOHDANS_AGENT), AssistantsPage.Choose(AssistantJob.Summary))) {
            assertThat(pages(state, canStart).page(page).ownAgentId).isNull()
        }
    }

    @Test
    fun `where a stopped recording went is said, and notes only once they went`() {
        fun caption(recording: AgentDelivery, isStopped: Boolean, summary: AgentDelivery = AgentDelivery.Pending): SheetText? {
            val session = anAgentSession(recording = anArtifact(isStopped = isStopped, delivery = recording), summary = anArtifact(delivery = summary))
            return own(inCall(anAgentShown(), session), canStart).blocks.filterIsInstance<AssistantsBlock.Caption>().singleOrNull()?.text
        }
        assertThat(caption(AgentDelivery.Pending, isStopped = false)).isNull()
        assertThat(caption(AgentDelivery.Pending, isStopped = true)).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_delivery_pending))
        assertThat(caption(AgentDelivery.Delivered("owner_dm"), isStopped = true))
            .isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_delivered_owner_dm))
        assertThat(caption(AgentDelivery.NotArmed, isStopped = false, summary = AgentDelivery.Failed))
            .isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_delivery_failed))
    }

    @Test
    fun `of several of mine each is named, and the list says why one can't come`() {
        val center = aReadSnapshot(candidates = listOf(aCandidate(), aCandidate("second", MY_SECOND_AGENT, "Work helper")))
        val state = aCallAssistantsState(center, startFailures = mapOf("second" to AgentJoinFailure.Paused), pickedAgentId = "mine")
        assertThat(own(state, canStart).title).isEqualTo(SheetText.Plain("Me · assistant"))
        val rows = pages(state, canStart).page(AssistantsPage.Choose(AssistantJob.Summary)).blocks.map { it as AssistantsBlock.Assistant }
        assertThat(rows.map { it.title }).containsExactly(SheetText.Plain("Me · assistant"), SheetText.Plain("Work helper")).inOrder()
        assertThat(rows.map { it.isPicked }).containsExactly(true, false).inOrder()
        assertThat(rows.last().detail).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_reason_paused))
        assertThat(rows.last().event).isEqualTo(AssistantsEvent.PickAgent("second", AssistantJob.Summary))
    }

    @Test
    fun `somebody else's is named by its owner, says what it does for me, and leaves the chat only where I may`() {
        val shown = anAgentShown(languages = listOf("de"), isRecording = true)
        val state = aCallAssistantsState(agents = listOf(aCallAgent(BOHDANS_AGENT, shown = shown, translatesMeInto = listOf("de"))))
        val row = pages(state, canStart).page(AssistantsPage.InTheCall).blocks.first() as AssistantsBlock.Assistant
        assertThat(row.title).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_owner_assistant, "Bohdan"))
        assertThat(row.detail).isEqualTo(
            SheetText.joined(
                SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_status_translates_you, listOf(GERMAN)),
                SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_status_also_records),
            )
        )
        val foreign = AssistantsPage.Foreign(BOHDANS_AGENT)
        val page = pages(state, canStart).page(foreign)
        assertThat(page.dock?.isInteractive).isFalse()
        assertThat(rules.docks.last().isReadOnly).isTrue()
        assertThat(page.actions()).isEmpty()

        val moderated = state.copy(center = state.center.copy(canRemoveOthersFromChat = true))
        assertThat(pages(moderated, canStart).page(foreign).actions()).containsExactly(AssistantsAction.AskRemoveFromChat(BOHDANS_AGENT))
        val asked = pages(moderated, canStart, AssistantsQuestion.RemoveFromChat(BOHDANS_AGENT)).page(foreign)
        assertThat(asked.dock).isNull()
        assertThat(asked.actions()).containsExactly(AssistantsAction.RemoveFromChat(BOHDANS_AGENT), AssistantsAction.Back).inOrder()
        // It went, or the right to remove it did, while the question stood
        assertThat(pages(state, canStart, AssistantsQuestion.RemoveFromChat(BOHDANS_AGENT)).page(foreign).actions()).isEmpty()
    }

    @Test
    fun `the pill names the agent Rust does, whose it is, and how many more there are`() {
        rules.pill = {
            val chip = AgentPill.Chip.Translation(listOf("UA"), more = 0)
            AgentPill(AgentPill.Slot.Avatar, AgentPill.Line.Translating, isCritical = false, chip, spokenLanguages = listOf("de"))
        }
        val agents = listOf(aCallAgent(MY_AGENT, isOwn = true), aCallAgent(BOHDANS_AGENT))
        val pill = checkNotNull(pages(aCallAssistantsState(agents = agents, pillAgent = MY_AGENT), canStart).pill())
        assertThat(pill.agent.userId).isEqualTo(MY_AGENT)
        assertThat(pill.line).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_agent_pill_translating))
        assertThat(pill.others).isEqualTo(1)
        val yours = SheetText.Arg.Text(SheetText.of(SpiralStrings.screen_native_call_agent_pill_your_assistant))
        val airing = SheetText.Res(
            SpiralStrings.a11y_native_call_agent_block_airing,
            persistentListOf(yours, SheetText.Arg.Languages(persistentListOf(GERMAN))),
        )
        assertThat(pill.spoken)
            .isEqualTo(SheetText.of(SpiralStrings.a11y_native_call_agent_pill_other_agents, SheetText.Arg.Text(airing), SheetText.Arg.Count(1)))

        rules.pill = { AgentPill(AgentPill.Slot.Avatar, AgentPill.Line.Identity, isCritical = false, chip = null, spokenLanguages = null) }
        val foreign = pages(aCallAssistantsState(agents = agents, pillAgent = BOHDANS_AGENT), canStart).pill()
        assertThat(foreign?.line).isEqualTo(SheetText.Plain("Bohdan Kovalenko"))
    }

    @Test
    fun `with nobody in the call there is no pill, and mine that comes when answered is named`() {
        assertThat(pages(aCallAssistantsState(), canStart).pill()).isNull()
        val joining = aCallAssistantsState(aReadSnapshot(listOf(anAgentSession())), OwnAssistantStage.Joining(MY_AGENT, "session"))
        assertThat(pages(joining, canStart).pill()).isNull()
        var isWaiting = false
        rules.pill = { facts ->
            isWaiting = facts.joinsWhenAnswered
            AgentPill(AgentPill.Slot.DimmedAvatar, AgentPill.Line.JoinsWhenAnswered, isCritical = false, chip = null, spokenLanguages = null)
        }
        assertThat(pages(joining, canStart, isRinging = true).pill()?.agent?.userId).isEqualTo(MY_AGENT)
        assertThat(isWaiting).isTrue()
    }

    private fun inCall(shown: AgentShown, session: AgentCenterSession) = aCallAssistantsState(
        center = aReadSnapshot(listOf(session)),
        stage = OwnAssistantStage.InCall(MY_AGENT),
        agents = listOf(aCallAgent(MY_AGENT, isOwn = true, shown = shown)),
    )

    private fun own(
        state: CallAssistantsState,
        translation: SpiralCallTranslationState? = null,
        question: AssistantsQuestion? = null,
        picked: String? = null,
    ) = pages(state, translation, question, picked).page(AssistantsPage.Own)

    private fun pages(
        state: CallAssistantsState,
        translation: SpiralCallTranslationState?,
        question: AssistantsQuestion? = null,
        picked: String? = null,
        isRinging: Boolean = false,
    ): AssistantsPages {
        val names = CallNames(PROFILES, offer = null, FakeCallLanguages())
        return AssistantsPages(
            state = state,
            translation = translation,
            question = question,
            pickedLanguage = picked,
            isRemovalAsked = false,
            isRinging = isRinging,
            nowMs = NOW_MS,
            rules = rules,
            names = names,
            words = AssistantsWords({ Instant.parse("2026-12-22T09:00:00Z") }, { ZoneOffset.UTC }, names::label),
        )
    }

    private fun AssistantsPageState.actions() = blocks.filterIsInstance<AssistantsBlock.Action>().map { it.action }

    private fun AssistantsPageState.notice() = blocks.filterIsInstance<AssistantsBlock.Notice>().firstOrNull()

    private companion object {
        const val BOHDAN = "@bohdan:spiral.test"
        const val NOW_MS = 5_000L
        val MONDAY = Instant.parse("2026-12-28T03:00:00Z").toEpochMilliseconds()
        val GERMAN = LanguageLabel("de", "DE", null)
        val PROFILES = mapOf(BOHDAN to MemberProfile("Bohdan Kovalenko", null), BOHDANS_AGENT to MemberProfile("Bohdan Kovalenko · assistant", null))
    }
}
