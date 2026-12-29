/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import androidx.annotation.StringRes
import io.element.android.features.spiralcall.impl.ui.LanguageLabel
import io.element.android.libraries.agents.api.model.UsageCategory
import io.element.android.libraries.agents.api.rules.LimitDistance
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentArtifact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentLimitStop
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentPause
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.TranslationRefusalReason
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatus
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.spiral.strings.SpiralStrings
import java.time.DayOfWeek
import java.time.ZoneId
import kotlin.time.Instant

/** Rust's answers in words (W8 § 10 and 15, iOS `NativeCallAssistantsCopy`). */
internal class AssistantsWords(
    /** The wall clock: a pause is said by the day it ends. */
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
    private val label: (String) -> LanguageLabel,
) {
    fun status(line: AssistantStatus.Line): SheetText = when (line) {
        AssistantStatus.Line.Unavailable -> SheetText.of(SpiralStrings.screen_native_call_assistants_unavailable)
        AssistantStatus.Line.NoneOfYourOwn -> SheetText.of(SpiralStrings.screen_native_call_assistants_none_of_your_own)
        AssistantStatus.Line.Paused -> SheetText.of(SpiralStrings.screen_native_call_assistants_status_paused)
        AssistantStatus.Line.NotInCall -> SheetText.of(SpiralStrings.screen_native_call_assistants_not_in_call)
        AssistantStatus.Line.Leaving -> SheetText.of(SpiralStrings.screen_native_call_assistants_leaving)
        AssistantStatus.Line.JoinsWhenAnswered -> SheetText.of(SpiralStrings.screen_native_call_assistants_joins_when_answered)
        AssistantStatus.Line.Joining -> SheetText.of(SpiralStrings.screen_native_call_assistants_joining)
        AssistantStatus.Line.StillJoining -> SheetText.of(SpiralStrings.screen_native_call_assistants_still_joining)
        AssistantStatus.Line.Limit -> SheetText.of(SpiralStrings.screen_native_call_assistants_status_limit)
        AssistantStatus.Line.Starting -> SheetText.of(SpiralStrings.screen_native_call_assistants_status_starting)
        AssistantStatus.Line.NothingToTranslate -> SheetText.of(SpiralStrings.screen_native_call_assistants_status_nothing_to_translate)
        AssistantStatus.Line.Standby -> SheetText.of(SpiralStrings.screen_native_call_assistants_status_standby)
        AssistantStatus.Line.BothWays -> SheetText.of(SpiralStrings.screen_native_call_assistants_status_both_ways)
        AssistantStatus.Line.OwnerLeft -> SheetText.of(SpiralStrings.screen_native_call_assistants_status_owner_left)
        is AssistantStatus.Line.Translating -> SheetText.of(SpiralStrings.screen_native_call_assistants_translating, line.languages.map(label))
        AssistantStatus.Line.Talks -> SheetText.of(SpiralStrings.screen_native_call_assistants_job_talks)
        AssistantStatus.Line.TakingNotes -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_taking_notes)
        AssistantStatus.Line.Listening -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_listening)
    }

    /** Null: whose assistant it is. */
    fun pillLine(line: AgentPill.Line): SheetText? = when (line) {
        AgentPill.Line.JoinsWhenAnswered -> SheetText.of(SpiralStrings.screen_native_call_assistants_joins_when_answered)
        AgentPill.Line.Leaving -> SheetText.of(SpiralStrings.screen_native_call_agent_center_leaving)
        AgentPill.Line.SummaryNotSent -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_summary_not_sent)
        AgentPill.Line.RecordingNotSaved -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_recording_not_saved)
        AgentPill.Line.Translating -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_translating)
        AgentPill.Line.TranslationPaused -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_translation_paused)
        AgentPill.Line.OriginalVoice -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_original_voice)
        AgentPill.Line.Listening -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_listening)
        AgentPill.Line.TakingNotes -> SheetText.of(SpiralStrings.screen_native_call_agent_pill_taking_notes)
        AgentPill.Line.Identity -> null
    }

    /** Why mine can't come. */
    fun joinFailure(failure: AgentJoinFailure): AssistantsBlock.Notice {
        val (icon, title, detail) = when (failure) {
            AgentJoinFailure.Paused -> Triple(
                AssistantsIcon.Paused,
                SpiralStrings.screen_native_call_assistants_reason_paused,
                SpiralStrings.screen_native_call_assistants_reason_paused_detail,
            )
            AgentJoinFailure.AiConsentOwner -> Triple(
                AssistantsIcon.Error,
                SpiralStrings.screen_native_call_translate_block_consent_owner,
                SpiralStrings.screen_native_call_assistants_reason_consent_owner_detail,
            )
            AgentJoinFailure.AiConsentRoom -> Triple(
                AssistantsIcon.People,
                SpiralStrings.screen_native_call_assistants_reason_consent_room,
                SpiralStrings.screen_native_call_assistants_reason_consent_room_detail,
            )
            AgentJoinFailure.AskToJoin -> Triple(
                AssistantsIcon.Lock,
                SpiralStrings.screen_native_call_assistants_reason_cannot_add_members,
                SpiralStrings.screen_native_call_assistants_reason_ask_to_join_detail,
            )
            AgentJoinFailure.BudgetReached -> Triple(
                AssistantsIcon.Limit,
                SpiralStrings.screen_native_call_assistants_reason_budget,
                SpiralStrings.screen_native_call_assistants_reason_budget_detail,
            )
            is AgentJoinFailure.CategoryPaused -> return critical(
                AssistantsIcon.Paused,
                pauseLine(failure.category, failure.pause),
                SheetText.of(SpiralStrings.screen_native_call_assistants_reason_category_paused_detail).takeIf { failure.pause == null },
            )
            AgentJoinFailure.CannotJoinCalls -> Triple(
                AssistantsIcon.Muted,
                SpiralStrings.screen_native_call_assistants_reason_cannot_join_calls,
                SpiralStrings.screen_native_call_assistants_reason_cannot_join_calls_detail,
            )
            AgentJoinFailure.Failed -> Triple(
                AssistantsIcon.Error,
                SpiralStrings.screen_native_call_assistants_reason_failed,
                SpiralStrings.screen_native_call_assistants_reason_failed_detail,
            )
            AgentJoinFailure.NeedsUpdate ->
                return critical(AssistantsIcon.Error, SheetText.of(SpiralStrings.screen_native_call_assistants_reason_needs_update), detail = null)
        }
        return critical(icon, SheetText.of(title), SheetText.of(detail))
    }

    fun error(error: AgentCenterError): SheetText = when (error) {
        AgentCenterError.Conflict -> SheetText.of(SpiralStrings.screen_native_call_assistants_error_changed)
        AgentCenterError.Gone -> SheetText.of(SpiralStrings.screen_native_call_assistants_error_left)
        AgentCenterError.AgentLeft -> SheetText.of(SpiralStrings.screen_native_call_agent_center_error_agent_left)
        is AgentCenterError.ConversationRefused -> SheetText.of(SpiralStrings.screen_native_call_assistants_error_talk_refused)
        is AgentCenterError.TranslationPaused -> when (error.reason) {
            TranslationRefusalReason.AiLimit -> SheetText.of(SpiralStrings.screen_native_call_limit_used_up)
            TranslationRefusalReason.TranslationPaused,
            TranslationRefusalReason.CallCap -> pauseLine(CALL_TRANSLATION, error.pauseUntilEpochMs?.let(AgentPause::Until))
        }
        is AgentCenterError.Rejected,
        AgentCenterError.AgentPaused,
        AgentCenterError.Unavailable -> SheetText.of(SpiralStrings.screen_native_call_assistants_error_failed)
    }

    /** What failed of [scope], to be said where it was asked. */
    fun refused(center: AgentCenterSnapshot, scope: AgentCenterErrorScope): List<AssistantsBlock> =
        listOfNotNull(center.lastError?.takeIf { center.lastErrorScope == scope }?.let(::refused))

    fun refused(error: AgentCenterError) = critical(AssistantsIcon.Error, error(error), detail = null)

    /** «Call translation: paused until Monday, 3:00», as the limit's page says it. */
    fun pauseLine(category: String, pause: AgentPause?): SheetText {
        val name = SheetText.Arg.Text(SheetText.of(categoryName(category)))
        val until = (pause as? AgentPause.Until)?.atEpochMs ?: return SheetText.of(SpiralStrings.screen_agent_usage_category_paused, name)
        val zone = zone()
        val at = Instant.fromEpochMilliseconds(until)
        val time = SheetText.Arg.Time(until, zone)
        return when (LimitDistance.of(at, now(), zone)) {
            LimitDistance.Today -> SheetText.of(SpiralStrings.screen_agent_usage_category_paused_until_today, name, time)
            LimitDistance.Tomorrow -> SheetText.of(SpiralStrings.screen_agent_usage_category_paused_until_tomorrow, name, time)
            LimitDistance.Weekday -> SheetText.of(
                SpiralStrings.screen_agent_usage_category_paused_until_weekday,
                name,
                SheetText.Arg.Text(SheetText.of(untilWeekday(java.time.Instant.ofEpochMilli(until).atZone(zone).dayOfWeek))),
                time,
            )
            LimitDistance.Date ->
                SheetText.of(SpiralStrings.screen_agent_usage_category_paused_until_date, name, SheetText.Arg.Date(until, zone), time)
        }
    }

    /** What stopped mine in this call, on its page: a limit, or a pause and until when (iOS `NativeAgentCenterLimitStop.line`). */
    fun limit(stop: AgentLimitStop): SheetText = when (stop) {
        is AgentLimitStop.LimitReached -> SheetText.of(
            if (stop.isWeekly) SpiralStrings.screen_native_call_limit_used_up_this_week else SpiralStrings.screen_native_call_limit_used_up
        )
        is AgentLimitStop.CategoryPaused -> {
            // Translation stops by itself; any other category's pause ends what mine does in the call
            val isTranslation = stop.category == CALL_TRANSLATION
            val until = stop.untilEpochMs
            when {
                until == null && isTranslation -> SheetText.of(SpiralStrings.screen_native_call_limit_translation_paused)
                until == null -> SheetText.of(SpiralStrings.screen_native_call_limit_assistant_paused)
                isTranslation -> SheetText.of(SpiralStrings.screen_native_call_limit_translation_paused_until, SheetText.Arg.Text(until(until)))
                else -> SheetText.of(SpiralStrings.screen_native_call_limit_assistant_paused_until, SheetText.Arg.Text(until(until)))
            }
        }
    }

    /** «until Monday», as the limit's page says it. */
    private fun until(atEpochMs: Long): SheetText {
        val zone = zone()
        return when (LimitDistance.of(Instant.fromEpochMilliseconds(atEpochMs), now(), zone)) {
            LimitDistance.Today -> SheetText.of(SpiralStrings.screen_agent_usage_until_moment, SheetText.Arg.Time(atEpochMs, zone))
            LimitDistance.Tomorrow -> SheetText.of(SpiralStrings.screen_agent_usage_until_tomorrow)
            LimitDistance.Weekday -> SheetText.of(untilWeekday(java.time.Instant.ofEpochMilli(atEpochMs).atZone(zone).dayOfWeek))
            LimitDistance.Date -> SheetText.of(SpiralStrings.screen_agent_usage_until_moment, SheetText.Arg.Date(atEpochMs, zone))
        }
    }

    /** What a job asks before it starts. */
    fun question(job: AssistantJob, cover: RecordingCover?, coverOwner: String?): Pair<AssistantsBlock.Notice, SheetText> = when (job) {
        AssistantJob.Summary -> AssistantsBlock.Notice(
            AssistantsIcon.Notes,
            SheetText.of(SpiralStrings.screen_native_call_assistants_notes_confirm_title),
            SheetText.of(SpiralStrings.screen_native_call_assistants_notes_confirm_message),
            AssistantsBlock.Notice.Tone.Plain,
        ) to SheetText.of(SpiralStrings.screen_native_call_assistants_notes_confirm_action)
        AssistantJob.Recording -> AssistantsBlock.Notice(
            AssistantsIcon.Recording,
            SheetText.of(SpiralStrings.screen_native_call_assistants_record_confirm_title),
            when {
                cover?.phase != RecordingCover.Phase.Stopped -> SheetText.of(SpiralStrings.screen_native_call_assistants_record_confirm_message)
                coverOwner == null -> SheetText.of(SpiralStrings.screen_native_call_assistants_record_confirm_message_after_someone)
                else -> SheetText.of(SpiralStrings.screen_native_call_assistants_record_confirm_message_after_other, coverOwner)
            },
            AssistantsBlock.Notice.Tone.Recording,
        ) to SheetText.of(SpiralStrings.screen_native_call_assistants_record_confirm_action)
        AssistantJob.Conversation, AssistantJob.Translation -> AssistantsBlock.Notice(
            AssistantsIcon.Talk,
            SheetText.of(SpiralStrings.screen_native_call_assistants_talk_confirm_title),
            SheetText.of(SpiralStrings.screen_native_call_assistants_talk_confirm_message),
            AssistantsBlock.Notice.Tone.Plain,
        ) to SheetText.of(SpiralStrings.screen_native_call_assistants_talk_confirm_action)
    }

    /** Where a stopped recording went, else the notes; null while there is nothing to say. */
    fun delivery(recording: AgentArtifact, summary: AgentArtifact): SheetText? {
        if (!recording.isOver) return delivered(summary.delivery)
        if (recording.delivery == AgentDelivery.Pending) return SheetText.of(SpiralStrings.screen_native_call_assistants_delivery_pending)
        return delivered(recording.delivery) ?: SheetText.of(SpiralStrings.screen_native_call_assistants_recording_stopped)
    }

    private fun delivered(delivery: AgentDelivery): SheetText? = when (delivery) {
        is AgentDelivery.Delivered -> SheetText.of(
            if (delivery.target == OWNER_DM) {
                SpiralStrings.screen_native_call_assistants_delivered_owner_dm
            } else {
                SpiralStrings.screen_native_call_assistants_delivered_room
            }
        )
        AgentDelivery.Failed -> SheetText.of(SpiralStrings.screen_native_call_assistants_delivery_failed)
        // Notes are made when the call ends: nothing to tell during it
        AgentDelivery.Pending, AgentDelivery.NotArmed -> null
    }

    /** What still comes of its work when mine leaves; null when it has none, and then nothing is asked. */
    fun removalQuestion(isRecording: Boolean, isTakingNotes: Boolean): SheetText? = when {
        isRecording && isTakingNotes -> SheetText.of(SpiralStrings.screen_native_call_assistants_remove_confirm_message)
        isRecording -> SheetText.of(SpiralStrings.screen_native_call_assistants_remove_confirm_recording)
        isTakingNotes -> SheetText.of(SpiralStrings.screen_native_call_assistants_remove_confirm_notes)
        else -> null
    }

    private fun critical(icon: AssistantsIcon, title: SheetText, detail: SheetText?) =
        AssistantsBlock.Notice(icon, title, detail, AssistantsBlock.Notice.Tone.Critical)

    /** A category newer than this build is «Other». */
    @StringRes
    private fun categoryName(category: String): Int = when (UsageCategory.of(category)) {
        UsageCategory.Messages -> SpiralStrings.screen_agent_usage_category_messages
        UsageCategory.RoomTools -> SpiralStrings.screen_agent_usage_category_room_tools
        UsageCategory.Posts -> SpiralStrings.screen_agent_usage_category_posts
        UsageCategory.Calls -> SpiralStrings.screen_agent_usage_category_calls
        UsageCategory.CallTranslation -> SpiralStrings.screen_agent_usage_category_call_translation
        UsageCategory.CallSummaries -> SpiralStrings.screen_agent_usage_category_call_summaries
        UsageCategory.Other -> SpiralStrings.screen_agent_usage_category_other
    }

    @StringRes
    private fun untilWeekday(day: DayOfWeek): Int = when (day) {
        DayOfWeek.MONDAY -> SpiralStrings.screen_agent_usage_until_monday
        DayOfWeek.TUESDAY -> SpiralStrings.screen_agent_usage_until_tuesday
        DayOfWeek.WEDNESDAY -> SpiralStrings.screen_agent_usage_until_wednesday
        DayOfWeek.THURSDAY -> SpiralStrings.screen_agent_usage_until_thursday
        DayOfWeek.FRIDAY -> SpiralStrings.screen_agent_usage_until_friday
        DayOfWeek.SATURDAY -> SpiralStrings.screen_agent_usage_until_saturday
        DayOfWeek.SUNDAY -> SpiralStrings.screen_agent_usage_until_sunday
    }

    private companion object {
        const val OWNER_DM = "owner_dm"
    }
}

internal const val CALL_TRANSLATION = "call_translation"
