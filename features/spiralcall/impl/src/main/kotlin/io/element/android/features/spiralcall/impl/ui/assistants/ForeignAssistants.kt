/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.features.spiralcall.impl.ui.CallNames
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentStopReason
import io.element.android.libraries.matrix.api.spiral.calls.AssistantDockFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.toImmutableList

/** The sheet's pages on everybody else's assistants (W8 § 10.1): what each does, from my side, and nothing to change but its place here. */
internal class ForeignAssistants(
    state: CallAssistantsState,
    private val translation: SpiralCallTranslationState?,
    private val question: AssistantsQuestion?,
    private val rules: SpiralCallAgents,
    private val names: CallNames,
    private val words: AssistantsWords,
) {
    private val center = state.center
    private val foreign = state.agents.filter { !it.isOwn }

    /** The list, for the page of one that left too. */
    fun page(page: AssistantsPage): AssistantsPageState =
        (page as? AssistantsPage.Foreign)?.let { shown -> foreign.firstOrNull { it.userId == shown.userId }?.let { foreignPage(shown, it) } }
            ?: inTheCallPage()

    private fun isOut(action: AgentCenterAction) = action in center.actionsInFlight

    /** Everything shows, and nothing takes a tap. */
    private fun dock(facts: AssistantDockFacts) = AssistantsDockState(
        rules.dock(facts).toImmutableList(),
        isInteractive = false,
        coverAgent = null,
        refusedFor = null,
        waitsFor = null
    )

    private fun inTheCallPage() = AssistantsPageState(
        page = AssistantsPage.InTheCall,
        title = SheetText.of(SpiralStrings.screen_native_call_assistants_in_call),
        status = SheetText.Assistants(foreign.size),
        isStatusCritical = false,
        isLoading = false,
        face = null,
        ownAgentId = null,
        removal = null,
        dock = null,
        question = null,
        blocks = (
            foreign.flatMap { agent ->
                listOf(
                    AssistantsBlock.Assistant(
                        agent = names.agent(agent.userId),
                        title = foreignName(agent).first,
                        detail = foreignStatus(agent),
                        event = AssistantsEvent.OpenForeign(agent.userId),
                        isPicked = null,
                        isBusy = isOut(AgentCenterAction.RemoveFromChat(agent.userId)),
                        // Whether I listen to it is the call's to say, which it does at once
                        isLoading = false,
                    )
                ) + words.refused(center, AgentCenterErrorScope.Foreign(agent.userId))
            } + AssistantsBlock.Caption(SheetText.of(SpiralStrings.screen_native_call_assistants_others_footer))
            ).toImmutableList(),
    )

    private fun foreignPage(page: AssistantsPage.Foreign, agent: SpiralCallAgent): AssistantsPageState {
        val (name, owner) = foreignName(agent)
        val isRemovalAsked = center.canRemoveOthersFromChat && question == AssistantsQuestion.RemoveFromChat(agent.userId)
        val isRemoving = isOut(AgentCenterAction.RemoveFromChat(agent.userId))
        val shown = agent.shown
        val removal = SheetText.Arg.Text(name)
        return AssistantsPageState(
            page = page,
            title = name,
            status = owner,
            isStatusCritical = false,
            isLoading = false,
            face = names.agent(agent.userId),
            ownAgentId = null,
            removal = null,
            dock = dock(
                AssistantDockFacts(
                    isTranslating = shown.isTranslating && !shown.isStandby,
                    isTakingNotes = shown.isSummaryArmed,
                    isRecording = shown.isRecording,
                    isTalking = shown.isConversationActive,
                    isReadOnly = true,
                ),
            ).takeIf { !isRemovalAsked },
            question = question.takeIf { isRemovalAsked },
            blocks = buildList {
                when {
                    isRemovalAsked -> {
                        add(
                            AssistantsBlock.Notice(
                                AssistantsIcon.Remove,
                                SheetText.of(SpiralStrings.screen_native_call_assistants_remove_from_chat_title, removal),
                                SheetText.of(SpiralStrings.screen_native_call_assistants_remove_from_chat_message, removal),
                                AssistantsBlock.Notice.Tone.Plain,
                            )
                        )
                        add(
                            AssistantsBlock.Action(
                                AssistantsAction.RemoveFromChat(agent.userId),
                                SheetText.of(SpiralStrings.screen_native_call_assistants_remove),
                                AssistantsBlock.Action.Style.DestructivePrimary,
                                isBusy = isRemoving,
                            )
                        )
                        add(
                            AssistantsBlock.Action(
                                AssistantsAction.Back,
                                SheetText.of(CommonStrings.action_cancel),
                                AssistantsBlock.Action.Style.Secondary,
                            )
                        )
                    }
                    else -> {
                        addAll(foreignFacts(agent))
                        if (center.canRemoveOthersFromChat) {
                            add(
                                AssistantsBlock.Action(
                                    AssistantsAction.AskRemoveFromChat(agent.userId),
                                    SheetText.of(SpiralStrings.screen_native_call_assistants_remove_from_chat),
                                    AssistantsBlock.Action.Style.Destructive,
                                    isBusy = isRemoving,
                                )
                            )
                        }
                    }
                }
                addAll(words.refused(center, AgentCenterErrorScope.Foreign(agent.userId)))
            }.toImmutableList(),
        )
    }

    /** «Mira's assistant» for a personal one, else its own name; then its owner. */
    private fun foreignName(agent: SpiralCallAgent): Pair<SheetText, SheetText?> {
        val name = names.agent(agent.userId).name
        val owner = rules.owner(agent.userId, names.people)
        val ownerName = owner?.let(names::person)
        val title = when {
            ownerName != null && name?.withoutRole() != name -> SheetText.of(SpiralStrings.screen_native_call_assistants_owner_assistant, ownerName)
            name != null -> SheetText.Plain(name)
            else -> SheetText.of(SpiralStrings.screen_native_call_control_agent)
        }
        return title to owner?.let { names.agent(it).name }?.let { SheetText.of(SpiralStrings.screen_native_call_assistants_owner, it) }
    }

    private fun isHeard(agent: SpiralCallAgent) =
        translation?.options.orEmpty().any { it.language == translation?.listeningLanguage && agent.userId in it.producers }

    /** All it does in one line, from my side: the main thing, then what else. */
    private fun foreignStatus(agent: SpiralCallAgent): SheetText {
        val shown = agent.shown
        if (agent.stoppedReason == AgentStopReason.OwnerLeft) return SheetText.of(SpiralStrings.screen_native_call_assistants_status_owner_left)
        val main = when {
            agent.translatesMeInto.isNotEmpty() ->
                SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_status_translates_you, agent.translatesMeInto.map(names::label))
            shown.isStandby -> SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_standby, shown.languages.map(names::label))
            shown.isTranslating -> SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_translates, shown.languages.map(names::label))
            shown.isConversationActive -> SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_talks)
            shown.isRecording -> SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_status_records_you)
            shown.isSummaryArmed -> SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_notes)
            else -> SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_listening)
        }
        val hasMain = agent.translatesMeInto.isNotEmpty() || shown.isStandby || shown.isTranslating || shown.isConversationActive
        return SheetText.joined(
            main,
            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_status_also_records).takeIf { hasMain && shown.isRecording },
            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_status_also_notes)
                .takeIf { shown.isSummaryArmed && (hasMain || shown.isRecording) },
            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_you_listen).takeIf { isHeard(agent) },
        )
    }

    /** What it does, one row each, and what each means for me. */
    private fun foreignFacts(agent: SpiralCallAgent): List<AssistantsBlock> {
        val shown = agent.shown
        val rows = buildList {
            val translated = agent.translatesMeInto.ifEmpty { shown.languages.takeIf { shown.isTranslating && !shown.isStandby }.orEmpty() }.map(names::label)
            when {
                translated.isNotEmpty() -> add(
                    AssistantsBlock.Fact(
                        AssistantsIcon.Translate,
                        SheetText.of(
                            if (agent.translatesMeInto.isEmpty()) {
                                SpiralStrings.screen_native_call_assistants_foreign_translates
                            } else {
                                SpiralStrings.screen_native_call_assistants_foreign_translates_you
                            },
                            translated,
                        ),
                        SheetText.joined(
                            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_for_language, translated),
                            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_you_listen).takeIf { isHeard(agent) },
                        ),
                        isCritical = false,
                    )
                )
                shown.isStandby -> add(
                    AssistantsBlock.Fact(
                        AssistantsIcon.Translate,
                        SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_standby, shown.languages.map(names::label)),
                        detail = null,
                        isCritical = false,
                    )
                )
            }
            if (shown.isRecording) {
                add(
                    fact(
                        AssistantsIcon.Recording,
                        SpiralStrings.screen_native_call_assistants_foreign_records_you,
                        SpiralStrings.screen_native_call_assistants_foreign_records_you_detail,
                        isCritical = true,
                    )
                )
            }
            if (shown.isSummaryArmed) {
                add(
                    fact(
                        AssistantsIcon.Notes,
                        SpiralStrings.screen_native_call_assistants_foreign_notes,
                        SpiralStrings.screen_native_call_assistants_foreign_notes_detail,
                    )
                )
            }
            if (shown.isConversationActive) {
                add(
                    fact(
                        AssistantsIcon.Talk,
                        SpiralStrings.screen_native_call_assistants_foreign_talks,
                        SpiralStrings.screen_native_call_assistants_foreign_talks_detail,
                    )
                )
            }
        }
        return rows.ifEmpty {
            listOf(
                fact(
                    AssistantsIcon.Listening,
                    SpiralStrings.screen_native_call_assistants_foreign_listening,
                    SpiralStrings.screen_native_call_assistants_foreign_listening_detail,
                )
            )
        }
    }

    private fun fact(icon: AssistantsIcon, title: Int, detail: Int, isCritical: Boolean = false) =
        AssistantsBlock.Fact(icon, SheetText.of(title), SheetText.of(detail), isCritical)
}
