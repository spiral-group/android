/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.features.spiralcall.impl.ui.CallNames
import io.element.android.features.spiralcall.impl.ui.CapsuleAgent
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentArtifact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterCandidate
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.calls.AgentPillFacts
import io.element.android.libraries.matrix.api.spiral.calls.AssistantDockFacts
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.TranslationAction
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionAnswer
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionFacts
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * The sheet's pages of one moment of the call (W8 § 10, iOS `NativeCallAssistantGroups`): Rust says where mine stands, which action the
 * translation has and how the four buttons look ([rules]); this puts them in their order and names people.
 */
internal class AssistantsPages(
    private val state: CallAssistantsState,
    /** Null before the first look at the call. */
    private val translation: SpiralCallTranslationState?,
    private val question: AssistantsQuestion?,
    /** The language picked while my translation runs, until it is applied. */
    private val pickedLanguage: String?,
    private val isRemovalAsked: Boolean,
    private val isRinging: Boolean,
    private val nowMs: Long,
    private val rules: SpiralCallAgents,
    private val names: CallNames,
    private val words: AssistantsWords,
    /** The call is with my assistant alone: Translation is the interpreter, in turns with Talk (W8 § 11.4). */
    private val isAssistantPage: Boolean = false,
) {
    private val center = state.center
    private val own = state.ownAgent
    private val session = state.ownSession
    private val foreign = state.agents.filter { !it.isOwn }
    private val candidate: AgentCenterCandidate? = (state.stage as? OwnAssistantStage.NotInCall)?.let { stage ->
        center.candidates.firstOrNull { it.id == stage.agentId }
    }
    private val myLanguage = translation?.myLanguage.orEmpty()

    /** Somebody else's assistant makes my language, and mine would add nothing. */
    private val freeOption = translation?.takeIf { it.production == null }?.options?.firstOrNull { it.language == myLanguage && it.producers.isNotEmpty() }

    /** A tap on the four buttons or under them that Rust still works on. */
    private fun isOut(action: AgentCenterAction) = action in center.actionsInFlight

    private val isAdding = center.candidates.any { isOut(AgentCenterAction.Attach(it.id)) }

    private val isStartingTranslation =
        center.candidates.any { isOut(AgentCenterAction.Attach(it.id)) && state.sent[it.userId]?.translation != null } ||
            session != null && isOut(AgentCenterAction.Translation(session.sessionId))

    private val line = AssistantLine(state, isRinging, isAssistantPage, nowMs, rules, words)

    /** The status changes by itself then. */
    val nextLookAtMs: Long? get() = line.nextLookAtMs

    /** The assistant's own page. */
    fun stage(): AssistantStageState = line.stage(myLanguage, names)

    fun button() = AssistantButtonState(isEnabled = true, isInCall = state.agents.isNotEmpty())

    /** Null while no agent is in the call, nor mine on its way to one that rings (iOS `capsuleBlock`). */
    fun pill(): AssistantsPillState? {
        val agent = state.agents.firstOrNull { it.userId == state.pillAgent }
        val waiting = (state.stage as? OwnAssistantStage.Joining)?.takeIf { agent == null && isRinging }
        val userId = agent?.userId ?: waiting?.agentUserId ?: return null
        val controls = state.sessionOf(userId)
        val pill = rules.pill(
            AgentPillFacts(
                event = agent?.shown?.event ?: AgentShown.Event.Idle(role = null, languages = emptyList()),
                isLeaving = agent?.shown?.presence == AgentShown.Presence.Leaving,
                isTakingNotes = agent?.shown?.isSummaryArmed == true,
                failedDelivery = when {
                    controls?.summary?.delivery == AgentDelivery.Failed -> AgentPillFacts.FailedDelivery.Summary
                    controls?.recording?.delivery == AgentDelivery.Failed -> AgentPillFacts.FailedDelivery.Recording
                    else -> null
                },
                joinsWhenAnswered = waiting != null,
            )
        )
        val isOwn = agent?.isOwn != false
        val identity = if (isOwn) {
            SheetText.of(SpiralStrings.screen_native_call_agent_pill_your_assistant)
        } else {
            names.agent(userId).name?.let { SheetText.Plain(it.withoutRole()) } ?: SheetText.of(SpiralStrings.screen_native_call_control_agent)
        }
        val line = words.pillLine(pill.line)
        val name = SheetText.Arg.Text(identity)
        val languages = pill.spokenLanguages
        val spoken = when {
            languages != null -> SheetText.of(
                SpiralStrings.a11y_native_call_agent_block_airing,
                name,
                SheetText.Arg.Languages(languages.map(names::label).toImmutableList()),
            )
            line != null -> SheetText.of(SpiralStrings.a11y_native_call_agent_block_role, name, SheetText.Arg.Text(line))
            else -> SheetText.of(SpiralStrings.a11y_native_call_agent_pill_in_call, name)
        }
        val others = state.agents.filter { it.userId != userId }
        return AssistantsPillState(
            agent = names.agent(userId),
            slot = pill.slot,
            line = line ?: identity,
            chip = pill.chip,
            spoken = if (others.isEmpty()) {
                spoken
            } else {
                SheetText.of(SpiralStrings.a11y_native_call_agent_pill_other_agents, SheetText.Arg.Text(spoken), SheetText.Arg.Count(others.size))
            },
            others = others.size,
            second = others.singleOrNull()?.let { names.agent(it.userId) },
        )
    }

    fun page(page: AssistantsPage): AssistantsPageState = when (page) {
        AssistantsPage.Own -> ownPage()
        is AssistantsPage.Choose -> choosePage(page)
        AssistantsPage.InTheCall, is AssistantsPage.Foreign -> ForeignAssistants(state, translation, question, rules, names, words).page(page)
    }

    // region Mine

    private fun ownPage(): AssistantsPageState {
        val card = card()
        val body = when (state.stage) {
            OwnAssistantStage.Loading -> dock(AssistantDockFacts(), isInteractive = false) to listOf(AssistantsBlock.Placeholder, AssistantsBlock.Placeholder)
            OwnAssistantStage.Unavailable -> null to unavailable()
            OwnAssistantStage.NoAssistant -> null to emptyList()
            is OwnAssistantStage.InCall -> if (card == null) inCall() else null to card
            is OwnAssistantStage.Joining -> joining(state.stage.agentUserId)
            is OwnAssistantStage.NotInCall -> if (card == null) notInCall() else null to card
        }
        val isOthersShown = state.stage != OwnAssistantStage.Loading && state.stage != OwnAssistantStage.Unavailable && card == null && !isJobAsked()
        val others = AssistantsBlock.Others(foreign.size, foreign.take(MAX_FACES).map { names.agent(it.userId) }.toImmutableList())
            .takeIf { isOthersShown && foreign.isNotEmpty() && !isAssistantPage }
        val userId = when (val stage = state.stage) {
            is OwnAssistantStage.InCall -> stage.agentUserId
            is OwnAssistantStage.Joining -> stage.agentUserId
            is OwnAssistantStage.NotInCall -> candidate?.userId
            OwnAssistantStage.Loading,
            OwnAssistantStage.Unavailable,
            OwnAssistantStage.NoAssistant -> null
        }
        val status = line.status()
        return AssistantsPageState(
            page = AssistantsPage.Own,
            title = userId?.takeIf { center.ownAgentUserIds.size > 1 }?.let { ownFace(it).name }?.let(SheetText::Plain)
                ?: SheetText.of(SpiralStrings.screen_native_call_assistants_your_assistant),
            status = status.line?.let(words::status),
            isStatusCritical = status.isCritical,
            isLoading = state.stage == OwnAssistantStage.Loading,
            face = userId?.let(::ownFace),
            ownAgentId = userId?.let(::agentIdOf),
            removal = removal(),
            dock = body.first?.told(body.second, status.line?.let(words::status)),
            question = question,
            blocks = (body.second + listOfNotNull(others)).toImmutableList(),
        )
    }

    /** The words that stand under the buttons, or over them, for a screen reader on one that is red or ringed. */
    private fun AssistantsDockState.told(blocks: List<AssistantsBlock>, status: SheetText?): AssistantsDockState {
        val notice = blocks.firstNotNullOfOrNull { it as? AssistantsBlock.Notice }
        val isCritical = notice?.tone == AssistantsBlock.Notice.Tone.Critical
        val isStartAsked = blocks.any { it is AssistantsBlock.Action && it.action == AssistantsAction.StartTranslation && !it.isBusy }
        return copy(
            refusedFor = notice?.title.takeIf { isCritical },
            waitsFor = when {
                question is AssistantsQuestion.Start && notice != null && !isCritical -> notice.title
                isStartAsked -> SheetText.of(SpiralStrings.screen_native_call_assistants_start_translation)
                else -> status
            },
        )
    }

    private fun agentIdOf(userId: String): String? = center.candidates.firstOrNull { it.userId == userId }?.id

    private fun openLimit(agentId: String) = AssistantsBlock.Action(
        AssistantsAction.OpenLimit(agentId),
        SheetText.of(SpiralStrings.screen_native_call_assistants_my_limit),
        AssistantsBlock.Action.Style.Secondary,
    )

    /** By the room, else as my list of agents has it: one that never was in the room is known only there. */
    private fun ownFace(userId: String): CapsuleAgent {
        val known = names.agent(userId)
        val listed = center.candidates.firstOrNull { it.userId == userId } ?: return known
        return known.copy(
            name = if (names.isKnown(userId)) known.name else listed.displayName.ifBlank { known.name },
            avatarUrl = known.avatarUrl ?: listed.avatarUrl,
        )
    }

    private fun removal(): AssistantRemoval? {
        // Without it there is no call here
        if (isAssistantPage) return null
        val shown = own?.shown?.takeIf { it.presence != AgentShown.Presence.Leaving } ?: return null
        val session = session ?: return null
        return AssistantRemoval(
            sessionId = session.sessionId,
            question = words.removalQuestion(shown.isRecording, shown.isSummaryArmed),
            isBusy = isOut(AgentCenterAction.Remove(session.sessionId)),
            isAsked = isRemovalAsked,
        )
    }

    private fun unavailable() = listOf(
        AssistantsBlock.Notice(
            AssistantsIcon.Offline,
            SheetText.of(SpiralStrings.screen_native_call_assistants_unavailable),
            SheetText.of(SpiralStrings.screen_native_call_assistants_unavailable_detail),
            AssistantsBlock.Notice.Tone.Critical,
        ),
        tryAgain(AssistantsAction.ReadAgain).copy(isBusy = center.isLoading),
    )

    /** What takes the buttons' place while it is read, with one way back. */
    private fun card(): List<AssistantsBlock>? {
        val notice = when (question) {
            AssistantsQuestion.RecordingCovered -> state.cover?.takeIf { it.phase == RecordingCover.Phase.Recording }?.let {
                AssistantsBlock.Notice(
                    AssistantsIcon.Recording,
                    coverOwner()?.let { owner -> SheetText.of(SpiralStrings.screen_native_call_assistants_recording_covered, owner) }
                        ?: SheetText.of(SpiralStrings.screen_native_call_assistants_recording_covered_someone),
                    SheetText.of(SpiralStrings.screen_native_call_assistants_recording_covered_card_detail),
                    AssistantsBlock.Notice.Tone.Recording,
                )
            }
            AssistantsQuestion.NothingToTranslate -> translation?.takeIf { it.isNothingToTranslate }?.let {
                val language = SheetText.Arg.Languages(persistentListOf(names.label(it.myLanguage)))
                val person = it.speakers.singleOrNull()?.let(names::person)
                AssistantsBlock.Notice(
                    AssistantsIcon.Translate,
                    if (person == null) {
                        SheetText.of(SpiralStrings.screen_native_call_assistants_nothing_to_translate_everyone, language)
                    } else {
                        SheetText.of(
                            SpiralStrings.screen_native_call_assistants_nothing_to_translate_one,
                            SheetText.Arg.Text(SheetText.Plain(person)),
                            language,
                        )
                    },
                    SheetText.of(SpiralStrings.screen_native_call_assistants_nothing_to_translate_detail),
                    AssistantsBlock.Notice.Tone.Plain,
                )
            }
            is AssistantsQuestion.ConsentExplained -> AssistantsBlock.Notice(
                AssistantsIcon.People,
                SheetText.of(
                    if (question.isOwn) {
                        SpiralStrings.screen_native_call_translate_block_consent_owner
                    } else {
                        SpiralStrings.screen_native_call_assistants_reason_consent_room
                    }
                ),
                SheetText.of(SpiralStrings.screen_native_call_assistants_consent_room_explainer),
                AssistantsBlock.Notice.Tone.Plain,
            )
            is AssistantsQuestion.Start, is AssistantsQuestion.RemoveFromChat, null -> null
        } ?: return null
        return listOf(
            notice,
            AssistantsBlock.Action(
                AssistantsAction.Back,
                SheetText.of(SpiralStrings.screen_native_call_assistants_recording_covered_got_it),
                AssistantsBlock.Action.Style.Primary,
            ),
        )
    }

    private fun coverOwner(): String? {
        val cover = state.cover ?: return null
        val owner = cover.ownerUserId ?: cover.agentUserId?.let { rules.owner(it, names.people) }
        return owner?.let(names::person)
    }

    /** Notes, Recording or Talk asks: brief, and alone under the buttons. */
    private fun isJobAsked() = (question as? AssistantsQuestion.Start)?.let { it.job != AssistantJob.Translation && !state.isOn(it.job) } == true

    private fun inCall(): Pair<AssistantsDockState?, List<AssistantsBlock>> {
        val own = own ?: return dock(AssistantDockFacts(), isInteractive = false) to listOf(AssistantsBlock.Placeholder)
        val session = session
        val refusal = refusal(session)
        val pause = session?.translation?.pause
        val isTalking = own.shown.isConversationActive
        val isQuiet = !isTalking && refusal == null && pause == null
        val action = action(isStartOffered = false, asked = null).action
        val asked = askedJob(canRest = action is TranslationAction.Start && isQuiet)
        val refused = refusal?.first ?: AssistantJob.Translation.takeIf { pause != null }
        val isStartOffered = action is TranslationAction.Start && hasStart() && refused == null && !isTalking
        val dock = dock(
            AssistantDockFacts(
                isTranslating = state.isOwnTranslationOn,
                isTakingNotes = own.shown.isSummaryArmed,
                isRecording = own.shown.isRecording,
                isTalking = isTalking,
                isRecordingStopped = session?.recording?.isOver == true,
                busy = busyJobs(session),
                doesBusyTakeTaps = center.switchingJob == null,
                refused = refused,
                pending = center.switchingJob ?: action(isStartOffered, asked).pendingJob,
                isTranslationSyncing = session?.translation?.isSyncing == true,
                isTalkUnavailable = session?.conversation?.isAvailable == false,
                switchesTalkAndTranslation = isAssistantPage,
                recordingCover = state.cover?.phase,
            ),
            isInteractive = session != null && own.shown.presence == AgentShown.Presence.Present,
        )
        val blocks = buildList {
            session?.let { addAll(error(AgentCenterErrorScope.Session(it.sessionId, AgentCenterRow.Remove))) }
            when {
                asked != null -> addAll(question(asked, action))
                refusal != null -> {
                    add(words.refused(refusal.second))
                    // Final for one that left the chat: trying again never helps
                    if (refusal.second != AgentCenterError.AgentLeft) add(tryAgain(AssistantsAction.TryAgain(refusal.first)))
                }
                pause != null -> {
                    add(
                        AssistantsBlock.Notice(
                            AssistantsIcon.Limit,
                            SheetText.of(SpiralStrings.screen_native_call_assistants_limit_title),
                            words.pauseLine(CALL_TRANSLATION, pause),
                            AssistantsBlock.Notice.Tone.Critical,
                        )
                    )
                    agentIdOf(own.userId)?.let { add(openLimit(it)) }
                }
                isTalking && !isAssistantPage -> add(
                    AssistantsBlock.Notice(
                        AssistantsIcon.Talk,
                        SheetText.of(SpiralStrings.screen_native_call_assistants_talk_info_title),
                        SheetText.of(SpiralStrings.screen_native_call_assistants_talk_info_message),
                        AssistantsBlock.Notice.Tone.Plain,
                    )
                )
                // Its session isn't read yet: nothing can be asked of it
                action != null && session != null -> addAll(translation(action))
                else -> {
                    addAll(settingRows())
                    if (isAssistantPage && session != null && state.isOwnTranslationOn) add(stop())
                }
            }
            val delivery = session?.takeIf { !isTalking && !isJobAsked() }?.let { words.delivery(it.recording, it.summary) }
            if (delivery != null) add(AssistantsBlock.Caption(delivery))
        }
        return dock to blocks
    }

    private fun joining(userId: String): Pair<AssistantsDockState?, List<AssistantsBlock>> {
        val joining = center.sessions.firstOrNull { it.sessionId == (state.stage as? OwnAssistantStage.Joining)?.sessionId }
        val sent = state.sent[userId]
        val job = when {
            sent?.translation != null || joining?.translation?.isOn == true -> AssistantJob.Translation
            sent?.isConversation == true -> AssistantJob.Conversation
            sent?.isRecording ?: joining?.recording?.isEnabled == true -> AssistantJob.Recording
            sent?.isSummary ?: joining?.summary?.isEnabled == true -> AssistantJob.Summary
            else -> null
        }
        val blocks = buildList {
            if (job == AssistantJob.Translation) addAll(settingRows())
            add(
                AssistantsBlock.Action(
                    AssistantsAction.CancelJoin(joining?.sessionId.orEmpty()),
                    SheetText.of(SpiralStrings.screen_native_call_assistants_cancel_join),
                    AssistantsBlock.Action.Style.Secondary,
                    // Before its session is known there is nothing to cancel yet
                    isBusy = joining == null || joining.isEnding || isOut(AgentCenterAction.Remove(joining.sessionId)),
                )
            )
            joining?.let { addAll(error(AgentCenterErrorScope.Session(it.sessionId, AgentCenterRow.Remove))) }
        }
        return dock(AssistantDockFacts(pending = job), isInteractive = false) to blocks
    }

    private fun notInCall(): Pair<AssistantsDockState?, List<AssistantsBlock>> {
        val candidate = candidate ?: return dock(AssistantDockFacts(), isInteractive = false) to listOf(AssistantsBlock.Placeholder)
        val failure = state.startFailures[candidate.id]
        val isChecking = center.isCheckingJoins && candidate.id !in center.joinChecksAsked && failure == null
        val answer = action(isStartOffered = false, asked = null)
        val asked = askedJob(canRest = answer.action is TranslationAction.Start)
        val dock = dock(
            AssistantDockFacts(
                block = state.block,
                busy = listOfNotNull(addingJob().takeIf { isAdding }),
                pending = action(isStartOffered = hasStart() && failure == null && !isChecking, asked = asked).pendingJob,
                recordingCover = state.cover?.phase,
            ),
            isInteractive = !isAdding && !isChecking,
        )
        val blocks = when {
            // A tapped job's question stands over a join that failed too: its answer is the retry
            asked != null && !isChecking && (failure == null || question is AssistantsQuestion.Start) -> question(asked, answer.action)
            isChecking -> listOf(AssistantsBlock.Placeholder, AssistantsBlock.Placeholder)
            failure != null -> blocked(candidate, failure)
            else -> settingRows()
        }
        return dock to blocks
    }

    private fun addingJob(): AssistantJob? = center.candidates.firstNotNullOfOrNull { state.sent[it.userId] }?.let {
        when {
            it.translation != null -> AssistantJob.Translation
            it.isConversation -> AssistantJob.Conversation
            it.isRecording -> AssistantJob.Recording
            else -> AssistantJob.Summary
        }
    }

    /** Why it can't come, and the one way out of it. */
    private fun blocked(candidate: AgentCenterCandidate, failure: AgentJoinFailure): List<AssistantsBlock> = buildList {
        add(words.joinFailure(failure))
        addAll(error(AgentCenterErrorScope.Agent(candidate.id)))
        when (failure) {
            AgentJoinFailure.Paused -> add(
                AssistantsBlock.Action(
                    AssistantsAction.Resume(candidate.id),
                    SheetText.of(SpiralStrings.screen_native_call_assistants_resume),
                    AssistantsBlock.Action.Style.Primary,
                    isBusy = isOut(AgentCenterAction.Resume(candidate.id)),
                )
            )
            AgentJoinFailure.AiConsentOwner,
            AgentJoinFailure.AiConsentRoom -> add(
                AssistantsBlock.Action(
                    AssistantsAction.LearnMore(isOwn = failure == AgentJoinFailure.AiConsentOwner),
                    SheetText.of(SpiralStrings.screen_native_call_assistants_learn_more),
                    AssistantsBlock.Action.Style.Secondary,
                )
            )
            AgentJoinFailure.AskToJoin -> add(
                AssistantsBlock.Action(
                    AssistantsAction.CopyId(candidate.userId),
                    SheetText.of(SpiralStrings.screen_native_call_assistants_copy_id),
                    AssistantsBlock.Action.Style.Secondary,
                )
            )
            AgentJoinFailure.BudgetReached,
            is AgentJoinFailure.CategoryPaused -> add(openLimit(candidate.id))
            AgentJoinFailure.CannotJoinCalls,
            AgentJoinFailure.Failed,
            AgentJoinFailure.NeedsUpdate -> Unit
        }
    }

    // endregion

    // region The translation and the questions

    private fun hasStart() = translation?.production != null || freeOption != null

    /** The job whose question stands under the buttons: the one a tap asked, else the translation's, where the sheet rests. */
    private fun askedJob(canRest: Boolean): AssistantJob? = when (question) {
        is AssistantsQuestion.Start -> question.job.takeUnless(state::isOn)
        null -> AssistantJob.Translation.takeIf { canRest }
        else -> null
    }

    private fun action(isStartOffered: Boolean, asked: AssistantJob?): TranslationActionAnswer = rules.translationAction(
        TranslationActionFacts(
            stage = when (state.stage) {
                is OwnAssistantStage.InCall -> TranslationActionFacts.Stage.InCall
                is OwnAssistantStage.NotInCall -> TranslationActionFacts.Stage.NotInCall
                is OwnAssistantStage.Joining,
                OwnAssistantStage.Loading,
                OwnAssistantStage.NoAssistant,
                OwnAssistantStage.Unavailable -> TranslationActionFacts.Stage.Other
            },
            isPrivateCall = isAssistantPage,
            isTranslationOn = state.isOwnTranslationOn,
            hasControl = session != null,
            isPresent = own?.shown?.presence == AgentShown.Presence.Present,
            pickedLanguage = pickedLanguage,
            translationLanguage = ownTranslationLanguage(state),
            isAlone = translation?.isAlone == true,
            isStarting = isStartingTranslation,
            questionJob = asked,
            isStartOffered = isStartOffered,
        )
    )

    private fun question(job: AssistantJob, action: TranslationAction?): List<AssistantsBlock> {
        if (job == AssistantJob.Translation) return translation(action ?: TranslationAction.Start(isAlone = translation?.isAlone == true))
        val (notice, confirm) = words.question(job, state.cover, coverOwner())
        return listOf(
            notice,
            AssistantsBlock.Action(AssistantsAction.Confirm(job), confirm, AssistantsBlock.Action.Style.Primary),
            AssistantsBlock.Action(
                AssistantsAction.Back,
                SheetText.of(CommonStrings.action_cancel),
                AssistantsBlock.Action.Style.Secondary,
            ),
        )
    }

    private fun translation(action: TranslationAction): List<AssistantsBlock> = when (action) {
        is TranslationAction.Start -> startTranslation(action)
        TranslationAction.Stop -> languageRow(ownTranslationLanguage(state) ?: myLanguage) + stop()
        is TranslationAction.TranslateInto -> languageRow(action.language) + listOf(
            AssistantsBlock.Action(
                AssistantsAction.TranslateInto(action.language),
                SheetText.of(SpiralStrings.screen_native_call_assistants_translate_into_language, listOf(names.label(action.language))),
                AssistantsBlock.Action.Style.Primary,
                isBusy = isStartingTranslation,
            ),
            AssistantsBlock.Caption(SheetText.of(SpiralStrings.screen_native_call_assistants_start_translation_detail)),
        )
    }

    private fun stop() = AssistantsBlock.Action(
        AssistantsAction.StopTranslation,
        SheetText.of(
            // On standby it isn't translating yet
            if (own?.shown?.isStandby == true) {
                SpiralStrings.screen_native_call_assistants_stop_standby
            } else {
                SpiralStrings.screen_native_call_assistants_stop_translation
            }
        ),
        AssistantsBlock.Action.Style.Destructive,
        isBusy = isStartingTranslation || center.switchingJob != null,
    )

    /** What the translation is set to: the language it goes into, or the interpreter's two. */
    private fun settingRows(): List<AssistantsBlock> = if (isAssistantPage) {
        listOf(
            if (myLanguage.isEmpty()) AssistantsBlock.Placeholder else AssistantsBlock.PocketSide(isMine = true, names.label(myLanguage)),
            AssistantsBlock.PocketSide(isMine = false, state.pocket?.neighbour?.let(names::label)),
        )
    } else {
        languageRow(language = myLanguage)
    }

    private fun startTranslation(action: TranslationAction.Start): List<AssistantsBlock> {
        if (myLanguage.isEmpty()) return listOf(AssistantsBlock.Placeholder, AssistantsBlock.Placeholder)
        val free = freeOption
        val others = translation?.production?.speakers
        val detail = when {
            // In the cost line's place, so nothing moves when somebody comes
            action.isAlone -> SheetText.of(SpiralStrings.screen_native_call_assistants_start_translation_alone)
            free != null -> free.owners.firstOrNull()
                ?.let(names::person)
                ?.let { SheetText.of(SpiralStrings.screen_native_call_assistants_listen_free_by, it) }
                ?: SheetText.of(SpiralStrings.screen_native_call_assistants_listen_free)
            // Named or not said at all, as in the capsule
            others != null && others.all { names.person(it) != null } -> SheetText.of(
                SpiralStrings.screen_native_call_assistants_new_translation_others,
                SheetText.Arg.People(others.mapNotNull(names::person).toImmutableList()),
            )
            else -> SheetText.of(SpiralStrings.screen_native_call_assistants_start_translation_detail)
        }
        val title = if (free == null) {
            SpiralStrings.screen_native_call_assistants_translate_question_title
        } else {
            SpiralStrings.screen_native_call_assistants_listen_question_title
        }
        return listOf(
            AssistantsBlock.Language(SheetText.of(title), names.label(myLanguage), detail),
            if (free != null) {
                AssistantsBlock.Action(
                    AssistantsAction.ListenFree(myLanguage),
                    SheetText.of(SpiralStrings.screen_native_call_assistants_listen_language, listOf(names.label(myLanguage))),
                    AssistantsBlock.Action.Style.Primary,
                )
            } else {
                AssistantsBlock.Action(
                    AssistantsAction.StartTranslation,
                    SheetText.of(SpiralStrings.screen_native_call_assistants_start_translation),
                    AssistantsBlock.Action.Style.Primary,
                    isBusy = isStartingTranslation,
                    isEnabled = !action.isAlone,
                )
            },
        )
    }

    private fun languageRow(language: String): List<AssistantsBlock> = if (language.isEmpty()) {
        listOf(AssistantsBlock.Placeholder)
    } else {
        listOf(
            AssistantsBlock.Language(SheetText.of(SpiralStrings.screen_native_call_assistants_translate_into), names.label(language), detail = null)
        )
    }

    private fun busyJobs(session: AgentCenterSession?): List<AssistantJob> {
        val id = session?.sessionId ?: return emptyList()
        return AssistantJob.entries.filter { job ->
            val action = when (job) {
                AssistantJob.Translation -> AgentCenterAction.Translation(id)
                AssistantJob.Summary -> AgentCenterAction.Switch(id, VoiceSwitch.Summary)
                AssistantJob.Recording -> AgentCenterAction.Switch(id, VoiceSwitch.Recording)
                AssistantJob.Conversation -> AgentCenterAction.Switch(id, VoiceSwitch.Conversation)
            }
            isOut(action) || center.switchingJob == job
        }
    }

    /** A refused write, with the button that asked. */
    private fun refusal(session: AgentCenterSession?): Pair<AssistantJob, AgentCenterError>? {
        val error = center.lastError ?: return null
        val scope = center.lastErrorScope as? AgentCenterErrorScope.Session ?: return null
        if (scope.sessionId != session?.sessionId) return null
        val job = when (scope.row) {
            AgentCenterRow.Translation -> AssistantJob.Translation
            AgentCenterRow.Summary -> AssistantJob.Summary
            AgentCenterRow.Recording -> AssistantJob.Recording
            AgentCenterRow.MainJob -> AssistantJob.Conversation
            AgentCenterRow.Remove -> return null
        }
        return job to error
    }

    private fun error(scope: AgentCenterErrorScope) = words.refused(center, scope)

    private fun tryAgain(action: AssistantsAction) = AssistantsBlock.Action(
        action,
        SheetText.of(SpiralStrings.screen_native_call_assistants_try_again),
        AssistantsBlock.Action.Style.Secondary,
    )

    private fun dock(facts: AssistantDockFacts, isInteractive: Boolean) = AssistantsDockState(
        buttons = rules.dock(facts).toImmutableList(),
        isInteractive = isInteractive,
        coverAgent = state.cover?.takeIf { it.phase == RecordingCover.Phase.Recording }?.agentUserId?.let(names::agent),
        refusedFor = null,
        waitsFor = null,
    )

    // endregion

    private fun choosePage(page: AssistantsPage.Choose) = AssistantsPageState(
        page = page,
        title = SheetText.of(SpiralStrings.screen_native_call_assistants_which),
        status = SheetText.of(SpiralStrings.screen_native_call_assistants_pick_footer),
        isStatusCritical = false,
        isLoading = false,
        face = null,
        ownAgentId = null,
        removal = null,
        dock = null,
        question = null,
        blocks = center.candidates.map { candidate ->
            val face = ownFace(candidate.userId)
            AssistantsBlock.Assistant(
                agent = face,
                title = face.name?.let(SheetText::Plain) ?: SheetText.of(SpiralStrings.screen_native_call_assistants_your_assistant),
                detail = state.startFailures[candidate.id]?.let { words.joinFailure(it).title },
                event = AssistantsEvent.PickAgent(candidate.id, page.job),
                isPicked = candidate.id == state.pickedAgentId,
                isBusy = isOut(AgentCenterAction.Attach(candidate.id)),
                isLoading = false,
            )
        }.toImmutableList(),
    )
}

/** It stopped, or already went where it goes: another can't start in this call. */
internal val AgentArtifact.isOver: Boolean get() = isStopped || delivery is AgentDelivery.Delivered || delivery == AgentDelivery.Failed

/** The language my translation runs in: the platform's word, else its document's. */
internal fun ownTranslationLanguage(state: CallAssistantsState): String? =
    state.ownSession?.translation?.forLanguage ?: state.ownAgent?.shown?.languages?.firstOrNull()

/** The platform names a personal assistant «Alex Sample · assistant»: its owner's name, before the last dot. */
internal fun String.withoutRole(): String {
    val name = substringBeforeLast('·').trim() // dot: the platform's stored name
    val role = substringAfterLast('·', missingDelimiterValue = "").trim() // dot: the platform's stored name
    return if (name.isNotEmpty() && role.isNotEmpty()) name else trim()
}

/** The role of [withoutRole]'s name, «assistant» in its owner's language; null when the name holds none. */
internal fun String.role(): String? =
    substringAfterLast('·', missingDelimiterValue = "").trim() // dot: the platform's stored name
        .takeIf { it.isNotEmpty() && withoutRole() != trim() }

private const val MAX_FACES = 3
