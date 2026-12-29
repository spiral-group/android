/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.matrix.api.spiral.calls.AgentPillFacts
import io.element.android.libraries.matrix.api.spiral.calls.AssistantDockFacts
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatus
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatusFacts
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.TranslationAction
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionFacts
import org.junit.Test
import org.junit.runner.RunWith

/**
 * How a call shows its assistants through the app's own way to Rust: each fact lands where it is meant to and each answer comes back as
 * itself. The rules themselves are the vectors' (`SpiralCallPresentationVectorsTest`).
 */
@RunWith(AndroidJUnit4::class)
class SpiralCallAgentsOnDeviceTest {
    private val rules = RustSpiralCallAgents()

    @Test
    fun thePillSaysWhatItsAgentDoes() {
        fun pill(event: AgentShown.Event, isTakingNotes: Boolean = false, failed: AgentPillFacts.FailedDelivery? = null) =
            rules.pill(AgentPillFacts(event, isLeaving = false, isTakingNotes, failed, joinsWhenAnswered = false))

        val translating = pill(AgentShown.Event.AiringTranslation(listOf("uk", "en", "pl")))
        assertThat(translating.line).isEqualTo(AgentPill.Line.Translating)
        assertThat(translating.chip).isEqualTo(AgentPill.Chip.Translation(listOf("UA", "EN"), more = 1))
        assertThat(translating.spokenLanguages).containsExactly("uk", "en", "pl").inOrder()
        val failed = pill(AgentShown.Event.Failure, failed = AgentPillFacts.FailedDelivery.Recording)
        assertThat(failed.line).isEqualTo(AgentPill.Line.RecordingNotSaved)
        assertThat(failed.slot).isEqualTo(AgentPill.Slot.Failure)
        assertThat(failed.isCritical).isTrue()
        val idle = AgentShown.Event.Idle(role = null, languages = emptyList())
        assertThat(pill(idle, isTakingNotes = true).chip).isEqualTo(AgentPill.Chip.Notes)
        assertThat(pill(idle).line).isEqualTo(AgentPill.Line.Identity)
        val coming = rules.pill(AgentPillFacts(idle, isLeaving = false, isTakingNotes = false, failedDelivery = null, joinsWhenAnswered = true))
        assertThat(coming.slot).isEqualTo(AgentPill.Slot.DimmedAvatar)
    }

    @Test
    fun theStatusFollowsTheStage() {
        fun status(stage: AssistantStatusFacts.Stage, nowMs: Long = 0) =
            rules.status(AssistantStatusFacts(stage, isRinging = false, isPrivateCall = false, nowMs))

        assertThat(status(AssistantStatusFacts.Stage.Loading).line).isNull()
        assertThat(status(AssistantStatusFacts.Stage.NotInCall(isPaused = true)).line).isEqualTo(AssistantStatus.Line.Paused)
        val joining = AssistantStatusFacts.Stage.Joining(isEndRequested = false, startedAtMs = 1_000)
        assertThat(status(joining, 2_000)).isEqualTo(AssistantStatus(AssistantStatus.Line.Joining, isCritical = false, nextLookAtMs = 21_000))
        assertThat(status(joining, 21_000).line).isEqualTo(AssistantStatus.Line.StillJoining)
        val limited = AssistantStatusFacts.Stage.InCall(SHOWN, hasLimitPause = true, isSyncing = false, hasNothingToTranslate = false, isOwnerLeft = false)
        assertThat(status(limited).isCritical).isTrue()
        assertThat(status(limited.copy(hasLimitPause = false)).line).isEqualTo(AssistantStatus.Line.Translating(listOf("uk")))
        assertThat(status(limited.copy(shown = SHOWN.copy(isStandby = true), hasLimitPause = false, hasNothingToTranslate = true)).line)
            .isEqualTo(AssistantStatus.Line.NothingToTranslate)
    }

    @Test
    fun theTranslationsActionAndTheButtonsReadTheirFacts() {
        val running = TranslationActionFacts(
            stage = TranslationActionFacts.Stage.InCall,
            isPrivateCall = false,
            isTranslationOn = true,
            hasControl = true,
            isPresent = true,
            pickedLanguage = "pl",
            translationLanguage = "uk",
            isAlone = false,
            isStarting = false,
            questionJob = AssistantJob.Summary,
            isStartOffered = false,
        )
        val answer = rules.translationAction(running)
        assertThat(answer.action).isEqualTo(TranslationAction.TranslateInto("pl"))
        assertThat(answer.pendingJob).isEqualTo(AssistantJob.Summary)
        assertThat(rules.translationAction(running.copy(pickedLanguage = null)).action).isEqualTo(TranslationAction.Stop)
        val alone = running.copy(stage = TranslationActionFacts.Stage.NotInCall, isTranslationOn = false, isAlone = true)
        assertThat(rules.translationAction(alone).action).isEqualTo(TranslationAction.Start(isAlone = true))

        val buttons = rules.dock(
            AssistantDockFacts(
                isTakingNotes = true,
                busy = listOf(AssistantJob.Summary),
                doesBusyTakeTaps = true,
                block = AgentTranslationBlock.Paused,
                isTalkUnavailable = true,
                recordingCover = RecordingCover.Phase.Recording,
            )
        ).associateBy { it.job }
        assertThat(buttons.keys).containsExactlyElementsIn(AssistantJob.entries).inOrder()
        assertThat(buttons.getValue(AssistantJob.Translation).isRefused).isTrue()
        val notes = buttons.getValue(AssistantJob.Summary)
        assertThat(notes.isOn && notes.isBusy && notes.takesTapsWhileBusy).isTrue()
        assertThat(buttons.getValue(AssistantJob.Recording).cover).isEqualTo(RecordingCover.Phase.Recording)
        assertThat(buttons.getValue(AssistantJob.Conversation).isEnabled).isFalse()
    }

    @Test
    fun whoseAnAssistantIsAndWhetherMineAreRead() {
        assertThat(rules.owner(AGENT, listOf("@ann:spiral.md", OWNER))).isEqualTo(OWNER)
        assertThat(rules.isListRead(isAvailable = false, isConfigured = true, hasFinishedRead = false)).isFalse()
    }

    private companion object {
        const val AGENT = "@assistant-bob:spiral.md"
        const val OWNER = "@bob:spiral.md"
        val SHOWN = AgentShown(
            presence = AgentShown.Presence.Present,
            event = AgentShown.Event.Idle(role = null, languages = listOf("uk")),
            languages = listOf("uk"),
            style = null,
            isRecording = false,
            isSummaryArmed = false,
            isConversationActive = false,
            isPaused = false,
            isStandby = false,
            isAiring = false,
            isTranslating = true,
        )
    }
}
