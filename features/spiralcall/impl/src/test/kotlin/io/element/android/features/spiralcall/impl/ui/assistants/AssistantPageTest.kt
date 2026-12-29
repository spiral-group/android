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
import io.element.android.features.spiralcall.impl.agentcenter.PocketPair
import io.element.android.features.spiralcall.impl.agentcenter.aCallAssistantsState
import io.element.android.features.spiralcall.impl.agentcenter.aReadSnapshot
import io.element.android.features.spiralcall.impl.agentcenter.anAgentSession
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.ui.CallNames
import io.element.android.features.spiralcall.impl.ui.LanguageLabel
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentLimitStop
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatus
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatusFacts
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionAnswer
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionFacts
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.matrix.test.spiral.calls.aCallAgent
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import io.element.android.libraries.matrix.test.spiral.calls.anAgentShown
import io.element.android.libraries.spiral.strings.SpiralStrings
import org.junit.Test
import java.time.ZoneOffset
import kotlin.time.Instant

/** The page of the call with my assistant and its sheet (W8 § 8, 11.3 and 11.4): what they say, and what Rust is asked with. */
class AssistantPageTest {
    private val statuses = mutableListOf<AssistantStatusFacts>()
    private val actions = mutableListOf<TranslationActionFacts>()
    private val rules = FakeSpiralCallAgents(
        status = { facts ->
            statuses += facts
            AssistantStatus(AssistantStatus.Line.BothWays, isCritical = false, nextLookAtMs = null)
        },
        // The private call has no action of its own: its pair starts it
        translationAction = { facts ->
            actions += facts
            TranslationActionAnswer(action = null, pendingJob = facts.questionJob)
        },
    )

    @Test
    fun `the line under the name is Rust's for the private call, of the assistant in it, mine by my list or not yet`() {
        val stage = pages(inCall(anAgentShown(languages = PAIR))).stage()
        assertThat(stage.status).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_status_both_ways))
        assertThat(statuses.single().isPrivateCall).isTrue()
        assertThat((statuses.single().stage as AssistantStatusFacts.Stage.InCall).shown.languages).isEqualTo(PAIR)
        assertThat(stage.isInCall).isTrue()

        // The platform hasn't answered: what it does is its own document's, not «loading»
        val unread = aCallAssistantsState(
            aReadSnapshot().copy(isAvailable = false),
            OwnAssistantStage.Loading,
            agents = listOf(aCallAgent(MY_AGENT, isOwn = false, shown = anAgentShown(isConversationActive = true))),
        )
        pages(unread).stage()
        assertThat((statuses.last().stage as AssistantStatusFacts.Stage.InCall).shown.isConversationActive).isTrue()
        // Nobody in the call: where mine stands
        assertThat(pages(aCallAssistantsState(pocket = PocketPair("uk", null))).stage().isInCall).isFalse()
        assertThat(statuses.last().stage).isInstanceOf(AssistantStatusFacts.Stage.NotInCall::class.java)
    }

    // The operator, 2026-11-08: the ring shows that it speaks, listens or waits; the line is for what the ring can't
    @Test
    fun `the line says a translation and a recording, never that it speaks, listens or waits`() {
        var line: AssistantStatus.Line? = null
        rules.status = { AssistantStatus(line, isCritical = false, nextLookAtMs = null) }
        fun said(of: AssistantStatus.Line?, shown: AgentShown = anAgentShown()): SheetText? {
            line = of
            return pages(inCall(shown)).stage().status
        }
        for (ring in listOf(AssistantStatus.Line.Talks, AssistantStatus.Line.Listening, AssistantStatus.Line.TakingNotes, AssistantStatus.Line.Leaving)) {
            assertThat(said(ring)).isNull()
        }
        assertThat(said(AssistantStatus.Line.Starting)).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_status_starting))
        assertThat(said(AssistantStatus.Line.Limit)).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_status_limit))
        val recording = anAgentShown(event = AgentShown.Event.Idle(AgentShown.Role.Recording, languages = emptyList()), isRecording = true)
        assertThat(said(AssistantStatus.Line.Listening, recording)).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_agent_block_recording))
        assertThat(said(AssistantStatus.Line.BothWays, recording)).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_status_both_ways))
    }

    @Test
    fun `the picture carries the other's language alone, ringed until the assistant takes it up, and none while it stands by`() {
        val starting = inCall(anAgentShown(languages = PAIR), anAgentSession(pocket = PAIR, isTranslationSyncing = true))
        assertThat(pages(starting).stage().interpretsInto).isEqualTo(FRENCH)
        assertThat(pages(starting).stage().isInterpreterPending).isTrue()
        val running = inCall(anAgentShown(languages = PAIR), anAgentSession(pocket = PAIR))
        assertThat(pages(running).stage().isInterpreterPending).isFalse()
        assertThat(pages(inCall(anAgentShown(languages = PAIR, isStandby = true))).stage().interpretsInto).isNull()
        assertThat(pages(inCall(anAgentShown())).stage().interpretsInto).isNull()
    }

    @Test
    fun `a limit is said in place of what it does, and what wasn't delivered under that`() {
        val failed = anAgentShown(event = AgentShown.Event.Failure)
        val notDelivered = pages(inCall(failed)).stage()
        assertThat(notDelivered.isNotDelivered).isTrue()
        assertThat(notDelivered.status).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_status_both_ways))
        assertThat(notDelivered.isLimit).isFalse()

        fun limit(stop: AgentLimitStop): SheetText? {
            val stage = pages(inCall(failed) { copy(limitStop = stop) }).stage()
            assertThat(stage.isLimit).isTrue()
            assertThat(stage.isNotDelivered).isFalse()
            return stage.status
        }
        assertThat(limit(AgentLimitStop.LimitReached(isWeekly = false))).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_limit_used_up))
        assertThat(limit(AgentLimitStop.LimitReached(isWeekly = true))).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_limit_used_up_this_week))
        assertThat(limit(AgentLimitStop.CategoryPaused("call_translation", null)))
            .isEqualTo(SheetText.of(SpiralStrings.screen_native_call_limit_translation_paused))
        assertThat(limit(AgentLimitStop.CategoryPaused("calls", MONDAY))).isEqualTo(
            SheetText.of(
                SpiralStrings.screen_native_call_limit_assistant_paused_until,
                SheetText.Arg.Text(SheetText.of(SpiralStrings.screen_agent_usage_until_monday)),
            )
        )
        // A category newer than this build ends its part as calls does
        assertThat(limit(AgentLimitStop.CategoryPaused("holograms", null))).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_limit_assistant_paused))
    }

    @Test
    fun `the sheet has the two languages, and Stop while it interprets`() {
        val resting = own(inCall(anAgentShown(), pair = PocketPair("uk", null)))
        assertThat(resting.blocks).containsExactly(mine(), AssistantsBlock.PocketSide(isMine = false, language = null)).inOrder()
        assertThat(actions.all { it.isPrivateCall }).isTrue()

        val running = own(inCall(anAgentShown(languages = PAIR), anAgentSession(pocket = PAIR)))
        assertThat(running.blocks.dropLast(1)).containsExactly(mine(), other()).inOrder()
        assertThat((running.blocks.last() as AssistantsBlock.Action).action).isEqualTo(AssistantsAction.StopTranslation)
        // One's own language isn't the other's
        val same = own(inCall(anAgentShown(), pair = PocketPair("uk", "uk")))
        assertThat(same.blocks.last()).isEqualTo(AssistantsBlock.PocketSide(isMine = false, language = null))
    }

    @Test
    fun `while it talks the pair stays, as a pick switches to it, and the two buttons take each other's place`() {
        val page = own(inCall(anAgentShown(isConversationActive = true)))
        assertThat(page.blocks).containsExactly(mine(), other()).inOrder()
        assertThat(rules.docks.last().switchesTalkAndTranslation).isTrue()
        assertThat(rules.docks.last().isTalking).isTrue()
    }

    @Test
    fun `a switch holds both buttons, and Stop, until Rust is through`() {
        val switching = own(
            inCall(anAgentShown(languages = PAIR), anAgentSession(pocket = PAIR)) { copy(switchingJob = AssistantJob.Conversation) }
        )
        assertThat(rules.docks.last().pending).isEqualTo(AssistantJob.Conversation)
        assertThat(rules.docks.last().doesBusyTakeTaps).isFalse()
        assertThat(switching.blocks.filterIsInstance<AssistantsBlock.Action>().single().isBusy).isTrue()
    }

    @Test
    fun `a refused second half is said on its button, with Try again, the first half done`() {
        val refused = own(
            inCall(anAgentShown()) {
                copy(lastError = AgentCenterError.Unavailable, lastErrorScope = AgentCenterErrorScope.Session("session", AgentCenterRow.Translation))
            }
        )
        assertThat(rules.docks.last().refused).isEqualTo(AssistantJob.Translation)
        assertThat(rules.docks.last().isTalking).isFalse()
        assertThat((refused.blocks[0] as AssistantsBlock.Notice).title).isEqualTo(SheetText.of(SpiralStrings.screen_native_call_assistants_error_failed))
        assertThat((refused.blocks[1] as AssistantsBlock.Action).action).isEqualTo(AssistantsAction.TryAgain(AssistantJob.Translation))
        // The interpreter that didn't stop for the talk: said on Talk, which was tapped
        own(
            inCall(anAgentShown(languages = PAIR), anAgentSession(pocket = PAIR)) {
                copy(lastError = AgentCenterError.Conflict, lastErrorScope = AgentCenterErrorScope.Session("session", AgentCenterRow.MainJob))
            }
        )
        assertThat(rules.docks.last().refused).isEqualTo(AssistantJob.Conversation)
    }

    @Test
    fun `it is neither removed from its own call nor shown among others`() {
        val state = inCall(anAgentShown()).let { it.copy(agents = it.agents + aCallAgent(BOHDANS_AGENT)) }
        val page = own(state)
        assertThat(page.removal).isNull()
        assertThat(page.blocks.none { it is AssistantsBlock.Others }).isTrue()
    }

    private fun mine() = AssistantsBlock.PocketSide(isMine = true, LanguageLabel("uk", "UA", null))

    private fun other() = AssistantsBlock.PocketSide(isMine = false, FRENCH)

    private fun inCall(
        shown: AgentShown,
        session: AgentCenterSession = anAgentSession(),
        pair: PocketPair = PocketPair("uk", "fr"),
        center: AgentCenterSnapshot.() -> AgentCenterSnapshot = { this },
    ) = aCallAssistantsState(
        center = aReadSnapshot(listOf(session)).center(),
        stage = OwnAssistantStage.InCall(MY_AGENT),
        agents = listOf(aCallAgent(MY_AGENT, isOwn = true, shown = shown)),
        pocket = pair,
    )

    private fun own(state: CallAssistantsState) = pages(state).page(AssistantsPage.Own)

    private fun pages(state: CallAssistantsState): AssistantsPages {
        val names = CallNames(emptyMap(), offer = null, FakeCallLanguages())
        return AssistantsPages(
            state = state,
            translation = aCallTranslationState(isAlone = true),
            question = null,
            pickedLanguage = null,
            isRemovalAsked = false,
            isRinging = false,
            nowMs = 0,
            rules = rules,
            names = names,
            words = AssistantsWords({ Instant.parse("2026-12-22T09:00:00Z") }, { ZoneOffset.UTC }, names::label),
            isAssistantPage = true,
        )
    }

    private companion object {
        val PAIR = listOf("uk", "fr")
        val FRENCH = LanguageLabel("fr", "FR", null)
        val MONDAY = Instant.parse("2026-12-28T03:00:00Z").toEpochMilliseconds()
    }
}
