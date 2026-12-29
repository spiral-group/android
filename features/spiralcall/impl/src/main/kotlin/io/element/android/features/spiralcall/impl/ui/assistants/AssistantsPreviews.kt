/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.features.spiralcall.impl.language.LanguageOffer
import io.element.android.features.spiralcall.impl.ui.AVAILABLE
import io.element.android.features.spiralcall.impl.ui.CallColors
import io.element.android.features.spiralcall.impl.ui.CallPeer
import io.element.android.features.spiralcall.impl.ui.CallScreenState
import io.element.android.features.spiralcall.impl.ui.CallScreenView
import io.element.android.features.spiralcall.impl.ui.CallStatus
import io.element.android.features.spiralcall.impl.ui.CapsuleAgent
import io.element.android.features.spiralcall.impl.ui.CornerTileHand
import io.element.android.features.spiralcall.impl.ui.LanguageLabel
import io.element.android.features.spiralcall.impl.ui.LocalCallColors
import io.element.android.features.spiralcall.impl.ui.NeighbourLanguagePage
import io.element.android.features.spiralcall.impl.ui.SpokenLanguagePageState
import io.element.android.features.spiralcall.impl.ui.UKRAINIAN
import io.element.android.features.spiralcall.impl.ui.aCallScreenState
import io.element.android.features.spiralcall.impl.ui.aTranslateButtonState
import io.element.android.features.spiralcall.impl.ui.callColors
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.matrix.api.spiral.calls.AssistantDockButton
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

private val MINE = CapsuleAgent("@assistant-me:spiral.md", "Me · assistant", null)
private val BOHDANS = CapsuleAgent("@assistant-bohdan:spiral.md", "Bohdan's helper", null)
private val MIRAS = CapsuleAgent("@assistant-mira:spiral.md", "Mira Testova · assistant", null)
private val POLISH = LanguageLabel("pl", "PL", "Polish")
private val ENGLISH = LanguageLabel("en", "EN", "English")
private val GERMAN = LanguageLabel("de", "DE", "German")
private val REMOTE = VideoSource(identity = "@mira:spiral.md:PIXEL", trackId = "TR_remote", isLocal = false)
private val LOCAL = VideoSource(identity = "@me:spiral.md:PHONE", trackId = "TR_local", isLocal = true)
private val YOUR_ASSISTANT = SheetText.of(SpiralStrings.screen_native_call_agent_pill_your_assistant)

fun anAssistantsPillState(
    agent: CapsuleAgent = MINE,
    line: SheetText = YOUR_ASSISTANT,
    slot: AgentPill.Slot = AgentPill.Slot.Avatar,
    chip: AgentPill.Chip? = null,
    others: Int = 0,
    spoken: SheetText = line,
) = AssistantsPillState(agent, slot, line, chip, spoken, others, second = BOHDANS.takeIf { others == 1 })

private val LISTENING = anAssistantsPillState(
    line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_listening),
    chip = AgentPill.Chip.Listening,
    others = 1,
)
private val TRANSLATING = anAssistantsPillState(
    line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_translating),
    chip = AgentPill.Chip.Translation(listOf("UA"), more = 0),
    spoken = airing(UKRAINIAN),
)

/** As AssistantsPages words it for a screen reader: every language, whatever the pill has room for. */
private fun airing(vararg languages: LanguageLabel) = SheetText.of(
    SpiralStrings.a11y_native_call_agent_block_airing,
    SheetText.Arg.Text(YOUR_ASSISTANT),
    SheetText.Arg.Languages(persistentListOf(*languages)),
)

class AssistantsPillImmutableListPreviewParam : PreviewParameterProvider<ImmutableList<AssistantsPillState>> {
    override val values = sequenceOf(
        persistentListOf(
            anAssistantsPillState(),
            LISTENING,
            TRANSLATING,
            anAssistantsPillState(
                line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_translating),
                chip = AgentPill.Chip.Translation(listOf("UA", "EN"), more = 2),
                others = 2,
                spoken = airing(UKRAINIAN, ENGLISH, POLISH, GERMAN),
            ),
            anAssistantsPillState(line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_taking_notes), chip = AgentPill.Chip.Notes),
            anAssistantsPillState(line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_original_voice), chip = AgentPill.Chip.OriginalVoice),
        ),
        persistentListOf(
            anAssistantsPillState(
                line = SheetText.of(SpiralStrings.screen_native_call_assistants_joins_when_answered),
                slot = AgentPill.Slot.DimmedAvatar,
            ),
            anAssistantsPillState(line = SheetText.of(SpiralStrings.screen_native_call_agent_center_leaving), slot = AgentPill.Slot.DimmedAvatar),
            anAssistantsPillState(line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_recording_not_saved), slot = AgentPill.Slot.Failure),
            anAssistantsPillState(line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_translation_paused), slot = AgentPill.Slot.Paused),
            anAssistantsPillState(agent = MIRAS, line = SheetText.Plain("Mira Testova"), others = 1),
        ),
    )
}

@PreviewsDayNight
@Composable
internal fun AssistantsPillPreview(@PreviewParameter(
    AssistantsPillImmutableListPreviewParam::class
) pills: ImmutableList<AssistantsPillState>) = ElementPreview {
    Column(
        modifier = Modifier.fillMaxWidth().background(callColors().background).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // As over an audio call's controls; the landscape previews of the call have it beside them
        for (pill in pills) AssistantsPill(pill, onClick = {}, isAcross = true, modifier = Modifier.widthIn(max = 312.dp))
    }
}

/** A video call is dark in the light theme too: what failed reads on it as well. */
@PreviewsDayNight
@Composable
internal fun AssistantsPillOnVideoPreview() = ElementPreview {
    CompositionLocalProvider(LocalCallColors provides CallColors.dark) {
        Box(modifier = Modifier.background(callColors().background).padding(16.dp)) {
            AssistantsPill(
                state = anAssistantsPillState(
                    line = SheetText.of(SpiralStrings.screen_native_call_agent_pill_recording_not_saved),
                    slot = AgentPill.Slot.Failure,
                ),
                onClick = {},
                isAcross = true,
                modifier = Modifier.widthIn(max = 312.dp),
            )
        }
    }
}

private fun dock(
    isInteractive: Boolean = true,
    coverAgent: CapsuleAgent? = null,
    on: Set<AssistantJob> = emptySet(),
    off: Set<AssistantJob> = emptySet(),
    busy: Set<AssistantJob> = emptySet(),
    refused: AssistantJob? = null,
    pending: AssistantJob? = null,
    cover: RecordingCover.Phase? = null,
) = AssistantsDockState(
    buttons = AssistantJob.entries.map { job ->
        AssistantDockButton(
            job = job,
            isOn = job in on,
            isEnabled = job !in off,
            isBusy = job in busy,
            takesTapsWhileBusy = false,
            isRefused = job == refused,
            isPending = job == pending,
            cover = cover.takeIf { job == AssistantJob.Recording },
        )
    }.toImmutableList(),
    isInteractive = isInteractive,
    coverAgent = coverAgent,
    refusedFor = null,
    waitsFor = null,
)

private fun page(
    status: SheetText?,
    dock: AssistantsDockState?,
    vararg blocks: AssistantsBlock,
    face: CapsuleAgent? = MINE,
    title: SheetText = SheetText.of(SpiralStrings.screen_native_call_assistants_your_assistant),
    page: AssistantsPage = AssistantsPage.Own,
    isStatusCritical: Boolean = false,
    isLoading: Boolean = false,
    isInCall: Boolean = false,
    question: AssistantsQuestion? = null,
) = AssistantsPageState(
    page = page,
    title = title,
    status = status,
    isStatusCritical = isStatusCritical,
    isLoading = isLoading,
    face = face,
    ownAgentId = "mine".takeIf { page == AssistantsPage.Own && face != null },
    removal = if (isInCall) AssistantRemoval("session", question = null, isBusy = false, isAsked = false) else null,
    dock = dock,
    question = question,
    blocks = blocks.toList().toImmutableList(),
)

private fun action(
    action: AssistantsAction,
    label: Int,
    style: AssistantsBlock.Action.Style = AssistantsBlock.Action.Style.Primary,
    isBusy: Boolean = false,
    isEnabled: Boolean = true,
) = AssistantsBlock.Action(action, SheetText.of(label), style, isBusy, isEnabled)

private fun notice(icon: AssistantsIcon, title: Int, detail: Int?, tone: AssistantsBlock.Notice.Tone = AssistantsBlock.Notice.Tone.Critical) =
    AssistantsBlock.Notice(icon, SheetText.of(title), detail?.let { SheetText.of(it) }, tone)

private fun language(detail: Int?, language: LanguageLabel = UKRAINIAN) = AssistantsBlock.Language(
    SheetText.of(SpiralStrings.screen_native_call_assistants_translate_into),
    language,
    detail?.let { SheetText.of(it) },
)

private val START = action(AssistantsAction.StartTranslation, SpiralStrings.screen_native_call_assistants_start_translation)
private val COST = SpiralStrings.screen_native_call_assistants_start_translation_detail
private val OTHERS = AssistantsBlock.Others(2, persistentListOf(BOHDANS, MIRAS))
private val CANCEL = action(AssistantsAction.Back, CommonStrings.action_cancel, AssistantsBlock.Action.Style.Secondary)
private val NOT_IN_CALL = SheetText.of(SpiralStrings.screen_native_call_assistants_not_in_call)
private val LISTENS = SheetText.of(SpiralStrings.screen_native_call_agent_pill_listening)
private val TRANSLATES = SheetText.of(SpiralStrings.screen_native_call_assistants_translating, listOf(UKRAINIAN))
private val STOP = action(
    AssistantsAction.StopTranslation,
    SpiralStrings.screen_native_call_assistants_stop_translation,
    AssistantsBlock.Action.Style.Destructive,
)

/** Mine isn't in the call: where the sheet rests. */
internal val ASSISTANTS_NOT_IN_CALL = page(NOT_IN_CALL, dock(pending = AssistantJob.Translation), language(COST), START)

internal val ASSISTANTS_LISTENING = page(LISTENS, dock(pending = AssistantJob.Translation), language(COST), START, OTHERS, isInCall = true)

internal val ASSISTANTS_TRANSLATING = page(
    TRANSLATES,
    dock(on = setOf(AssistantJob.Translation), off = setOf(AssistantJob.Conversation)),
    language(detail = null),
    STOP,
    OTHERS,
    isInCall = true,
)

internal val ASSISTANTS_RECORD_ASKED = page(
    LISTENS,
    dock(pending = AssistantJob.Recording),
    notice(
        AssistantsIcon.Recording,
        SpiralStrings.screen_native_call_assistants_record_confirm_title,
        SpiralStrings.screen_native_call_assistants_record_confirm_message,
        AssistantsBlock.Notice.Tone.Recording,
    ),
    action(AssistantsAction.Confirm(AssistantJob.Recording), SpiralStrings.screen_native_call_assistants_record_confirm_action),
    CANCEL,
    isInCall = true,
    question = AssistantsQuestion.Start(AssistantJob.Recording, agentUserId = null),
)

private val LIMIT = page(
    SheetText.of(SpiralStrings.screen_native_call_assistants_status_limit),
    dock(on = setOf(AssistantJob.Summary), refused = AssistantJob.Translation),
    AssistantsBlock.Notice(
        AssistantsIcon.Limit,
        SheetText.of(SpiralStrings.screen_native_call_assistants_limit_title),
        SheetText.of(
            SpiralStrings.screen_agent_usage_category_paused,
            SheetText.Arg.Text(SheetText.of(SpiralStrings.screen_agent_usage_category_call_translation)),
        ),
        AssistantsBlock.Notice.Tone.Critical,
    ),
    action(AssistantsAction.OpenLimit("mine"), SpiralStrings.screen_native_call_assistants_my_limit, AssistantsBlock.Action.Style.Secondary),
    OTHERS,
    isStatusCritical = true,
    isInCall = true,
)

private fun reason(icon: AssistantsIcon, title: Int, detail: Int, action: AssistantsBlock.Action?, status: SheetText = NOT_IN_CALL) =
    page(status, dock(refused = AssistantJob.Translation), *listOfNotNull(notice(icon, title, detail), action).toTypedArray())

private val FOREIGN = page(
    status = SheetText.of(SpiralStrings.screen_native_call_assistants_owner, "Mira Testova"),
    title = SheetText.of(SpiralStrings.screen_native_call_assistants_owner_assistant, "Mira"),
    dock = dock(
        isInteractive = false,
        on = setOf(AssistantJob.Translation, AssistantJob.Recording),
        off = AssistantJob.entries.toSet(),
    ),
    blocks = arrayOf(
        AssistantsBlock.Fact(
            AssistantsIcon.Translate,
            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_translates_you, listOf(POLISH)),
            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_for_language, listOf(POLISH)),
            isCritical = false,
        ),
        AssistantsBlock.Fact(
            AssistantsIcon.Recording,
            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_records_you),
            SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_records_you_detail),
            isCritical = true,
        ),
        action(
            AssistantsAction.AskRemoveFromChat(MIRAS.userId),
            SpiralStrings.screen_native_call_assistants_remove_from_chat,
            AssistantsBlock.Action.Style.Destructive,
        ),
    ),
    face = MIRAS,
    page = AssistantsPage.Foreign(MIRAS.userId),
)

private fun row(agent: CapsuleAgent, title: SheetText, detail: SheetText?, isPicked: Boolean?, isBusy: Boolean = false) =
    AssistantsBlock.Assistant(agent, title, detail, AssistantsEvent.OpenForeign(agent.userId), isPicked, isBusy, isLoading = false)

/** Every stage Rust names, then what the sheet asks and the pages under it. */
class AssistantsPageStatePreviewParam : PreviewParameterProvider<AssistantsPageState> {
    override val values = sequenceOf(
        page(
            null,
            dock(isInteractive = false),
            AssistantsBlock.Placeholder,
            AssistantsBlock.Placeholder,
            face = null,
            isLoading = true,
        ),
        page(
            SheetText.of(SpiralStrings.screen_native_call_assistants_unavailable),
            dock = null,
            notice(
                AssistantsIcon.Offline,
                SpiralStrings.screen_native_call_assistants_unavailable,
                SpiralStrings.screen_native_call_assistants_unavailable_detail,
            ),
            action(AssistantsAction.ReadAgain, SpiralStrings.screen_native_call_assistants_try_again, AssistantsBlock.Action.Style.Secondary),
            face = null,
        ),
        page(SheetText.of(SpiralStrings.screen_native_call_assistants_none_of_your_own), dock = null, OTHERS, face = null),
        ASSISTANTS_NOT_IN_CALL,
        // Alone in the call
        page(
            NOT_IN_CALL,
            dock(),
            language(SpiralStrings.screen_native_call_assistants_start_translation_alone),
            START.copy(isEnabled = false),
        ),
        // On its way
        page(
            SheetText.of(SpiralStrings.screen_native_call_assistants_joining),
            dock(isInteractive = false, pending = AssistantJob.Summary),
            action(
                AssistantsAction.CancelJoin("session"),
                SpiralStrings.screen_native_call_assistants_cancel_join,
                AssistantsBlock.Action.Style.Secondary,
            ),
        ),
        ASSISTANTS_LISTENING,
        ASSISTANTS_TRANSLATING,
        // Another language picked, its move on the way
        page(
            TRANSLATES,
            dock(on = setOf(AssistantJob.Translation), off = setOf(AssistantJob.Conversation), busy = setOf(AssistantJob.Translation)),
            language(detail = null, language = POLISH),
            AssistantsBlock.Action(
                AssistantsAction.TranslateInto("pl"),
                SheetText.of(SpiralStrings.screen_native_call_assistants_translate_into_language, listOf(POLISH)),
                AssistantsBlock.Action.Style.Primary,
                isBusy = true,
            ),
            AssistantsBlock.Caption(SheetText.of(COST)),
            isInCall = true,
        ),
        // Talks, and takes notes
        page(
            SheetText.of(SpiralStrings.screen_native_call_assistants_job_talks),
            dock(on = setOf(AssistantJob.Conversation, AssistantJob.Summary), off = setOf(AssistantJob.Translation)),
            notice(
                AssistantsIcon.Talk,
                SpiralStrings.screen_native_call_assistants_talk_info_title,
                SpiralStrings.screen_native_call_assistants_talk_info_message,
                AssistantsBlock.Notice.Tone.Plain,
            ),
            isInCall = true,
        ),
        ASSISTANTS_RECORD_ASKED,
        // A write that was refused
        page(
            LISTENS,
            dock(refused = AssistantJob.Recording),
            notice(AssistantsIcon.Error, SpiralStrings.screen_native_call_assistants_error_changed, detail = null),
            action(
                AssistantsAction.TryAgain(AssistantJob.Recording),
                SpiralStrings.screen_native_call_assistants_try_again,
                AssistantsBlock.Action.Style.Secondary,
            ),
            isInCall = true,
        ),
        LIMIT,
        // Leaves
        page(
            SheetText.of(SpiralStrings.screen_native_call_assistants_leaving),
            dock(isInteractive = false),
            language(detail = null),
        ),
        // Why it can't come
        reason(
            AssistantsIcon.Paused,
            SpiralStrings.screen_native_call_assistants_reason_paused,
            SpiralStrings.screen_native_call_assistants_reason_paused_detail,
            action(AssistantsAction.Resume("mine"), SpiralStrings.screen_native_call_assistants_resume),
            status = SheetText.of(SpiralStrings.screen_native_call_assistants_status_paused),
        ),
        reason(
            AssistantsIcon.Lock,
            SpiralStrings.screen_native_call_assistants_reason_cannot_add_members,
            SpiralStrings.screen_native_call_assistants_reason_ask_to_join_detail,
            action(
                AssistantsAction.CopyId(MINE.userId),
                SpiralStrings.screen_native_call_assistants_copy_id,
                AssistantsBlock.Action.Style.Secondary,
            ),
        ),
        reason(
            AssistantsIcon.Error,
            SpiralStrings.screen_native_call_translate_block_consent_owner,
            SpiralStrings.screen_native_call_assistants_reason_consent_owner_detail,
            action(
                AssistantsAction.LearnMore(isOwn = true),
                SpiralStrings.screen_native_call_assistants_learn_more,
                AssistantsBlock.Action.Style.Secondary,
            ),
        ),
        // Somebody else's recording covers the call: the button, then why
        page(
            LISTENS,
            dock(
                off = setOf(AssistantJob.Recording),
                cover = RecordingCover.Phase.Recording,
                coverAgent = BOHDANS,
                pending = AssistantJob.Translation,
            ),
            language(COST),
            START,
            OTHERS,
            isInCall = true,
        ),
        page(
            LISTENS,
            dock = null,
            AssistantsBlock.Notice(
                AssistantsIcon.Recording,
                SheetText.of(SpiralStrings.screen_native_call_assistants_recording_covered, "Мирослава-Олександра"),
                SheetText.of(SpiralStrings.screen_native_call_assistants_recording_covered_card_detail),
                AssistantsBlock.Notice.Tone.Recording,
            ),
            action(AssistantsAction.Back, SpiralStrings.screen_native_call_assistants_recording_covered_got_it),
            isInCall = true,
        ),
        page(
            SheetText.of(SpiralStrings.screen_native_call_assistants_pick_footer),
            dock = null,
            row(MINE, SheetText.Plain("Me · assistant"), detail = null, isPicked = true),
            row(
                BOHDANS,
                SheetText.Plain("Робочий помічник відділу"),
                SheetText.of(SpiralStrings.screen_native_call_assistants_reason_paused),
                isPicked = false,
            ),
            face = null,
            title = SheetText.of(SpiralStrings.screen_native_call_assistants_which),
            page = AssistantsPage.Choose(AssistantJob.Summary),
        ),
        page(
            SheetText.Assistants(2),
            dock = null,
            row(
                BOHDANS,
                SheetText.Plain("Bohdan's helper"),
                SheetText.joined(
                    SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_status_translates_you, listOf(POLISH)),
                    SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_status_also_records),
                ),
                isPicked = null,
            ),
            row(
                MIRAS,
                SheetText.of(SpiralStrings.screen_native_call_assistants_owner_assistant, "Mira"),
                SheetText.of(SpiralStrings.screen_native_call_assistants_foreign_listening),
                isPicked = null,
            ),
            AssistantsBlock.Caption(SheetText.of(SpiralStrings.screen_native_call_assistants_others_footer)),
            face = null,
            title = SheetText.of(SpiralStrings.screen_native_call_assistants_in_call),
            page = AssistantsPage.InTheCall,
        ),
        FOREIGN,
    )
}

/** The sheet at the half it opens at on a phone. */
@PreviewsDayNight
@Composable
internal fun AssistantsSheetPreview(@PreviewParameter(AssistantsPageStatePreviewParam::class) state: AssistantsPageState) = ElementPreview {
    SheetFrame(state, Modifier.fillMaxWidth().height(sheetHeight()))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetFrame(state: AssistantsPageState, modifier: Modifier = Modifier) {
    // Material's sheet draws in a window of its own, which a picture leaves out
    Surface(modifier, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        // raw: Material's sheet shape
        Column {
            Box(Modifier.align(Alignment.CenterHorizontally)) { BottomSheetDefaults.DragHandle() }
            AssistantsSheetContent(state, eventSink = {}, Modifier.fillMaxSize(), areAnswersAtFoot = !isHalfEnough())
        }
    }
}

@Composable
private fun sheetHeight() = if (isHalfEnough()) windowHeight() / 2 else restingHeight()

/** A call that can have assistants: «Assistant» among the controls, and with [pill] one of them in it. */
fun withAssistants(pill: AssistantsPillState? = null) =
    AssistantsUiState.NONE.copy(button = AssistantButtonState(isEnabled = true, isInCall = pill != null), pill = pill)

private fun aCall(
    pill: AssistantsPillState?,
    isRecording: Boolean = false,
    hasTranslation: Boolean = false,
    isHeard: Boolean = false,
    isVideo: Boolean = false,
) = aCallScreenState(
    status = CallStatus.Present(people = 2, agents = pill?.let { 1 + it.others } ?: 0),
    isRecording = isRecording,
    isCameraOn = isVideo,
    remoteVideo = REMOTE.takeIf { isVideo },
    localVideo = LOCAL.takeIf { isVideo },
    translate = if (hasTranslation) aTranslateButtonState(UKRAINIAN.takeIf { isHeard }) else null,
    heardIn = UKRAINIAN.takeIf { isHeard },
    assistants = withAssistants(pill),
)

/** The call with the pill: nobody in it yet, everything at once, a video call's, that with what stands over its picture, and the end. */
class CallScreenStateAssistantsPreviewParam : PreviewParameterProvider<CallScreenState> {
    override val values = sequenceOf(
        aCall(pill = null),
        aCall(LISTENING, isRecording = true, hasTranslation = true),
        aCall(TRANSLATING.copy(others = 1, second = BOHDANS), isRecording = true, hasTranslation = true, isHeard = true),
        aCall(TRANSLATING, isRecording = true, hasTranslation = true, isHeard = true, isVideo = true),
        aCall(TRANSLATING.copy(others = 1, second = BOHDANS), isRecording = true, hasTranslation = true, isHeard = true, isVideo = true)
            .copy(capsule = AVAILABLE),
        // The end stands where the call did, the pill's place empty
        aCallScreenState(
            status = CallStatus.Ended(CallEnd.RemoteEnded, durationMs = 252_000),
            signalBars = null,
            assistants = AssistantsUiState.NONE.copy(button = AssistantButtonState.UNKNOWN, isPillPlaceKept = true),
        ),
    )
}

@PreviewsDayNight
@Composable
internal fun CallScreenAssistantsPreview(@PreviewParameter(CallScreenStateAssistantsPreviewParam::class) state: CallScreenState) = ElementPreview {
    Call(state)
}

@Preview(widthDp = 760, heightDp = 360, device = "spec:width=760dp,height=360dp,orientation=landscape")
@Composable
internal fun CallScreenAssistantsLandscapePreview(@PreviewParameter(CallScreenStateAssistantsPreviewParam::class) state: CallScreenState) = ElementPreview {
    Call(state)
}

/** The head's menu, open: mine in a call between people. */
@PreviewsDayNight
@Composable
internal fun AssistantMenuItemsPreview() = ElementPreview {
    Column(Modifier.background(ElementTheme.colors.bgCanvasDefault)) { AssistantMenuItems(agentId = "mine", isRemovable = true, onPick = {}) }
}

/** The sheet over its call, as it opens. */
class CallAndSheetPairPreviewParam : PreviewParameterProvider<Pair<CallScreenState, AssistantsPageState>> {
    override val values = sequenceOf(
        aCall(pill = null) to ASSISTANTS_NOT_IN_CALL,
        aCall(LISTENING.copy(others = 2, second = null), hasTranslation = true) to ASSISTANTS_LISTENING,
        aCall(LISTENING.copy(others = 2, second = null), hasTranslation = true) to ASSISTANTS_RECORD_ASKED,
        aCall(TRANSLATING.copy(others = 2), hasTranslation = true, isHeard = true) to ASSISTANTS_TRANSLATING,
    )
}

@PreviewsDayNight
@Composable
internal fun CallWithAssistantsSheetPreview(
    @PreviewParameter(CallAndSheetPairPreviewParam::class) shown: Pair<CallScreenState, AssistantsPageState>,
) = ElementPreview {
    Box {
        Call(shown.first)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))) // raw: Material's scrim
        SheetFrame(shown.second, Modifier.fillMaxWidth().height(sheetHeight()).align(Alignment.BottomCenter))
    }
}

@Preview(widthDp = 411, heightDp = 891, device = "spec:width=411dp,height=891dp")
@Composable
internal fun CallWithAssistantsSheetWidePreview(
    @PreviewParameter(CallAndSheetPairPreviewParam::class) shown: Pair<CallScreenState, AssistantsPageState>,
) = CallWithAssistantsSheetPreview(shown)

@Composable
private fun Call(state: CallScreenState, cornerTile: CornerTileHand = remember { CornerTileHand() }) {
    CallScreenView(
        state = state,
        cornerTile = cornerTile,
        onMinimise = {},
        onOpenSettings = {},
        video = { source, _, modifier -> Box(modifier.background(if (source.isLocal) Color(0xFF8C96A8) else Color(0xFFD8DCE4))) }, // raw: a bright stand-in
        elapsedRealtime = { 1_000_000L },
    )
}

// region The call with my assistant alone

private val CHINESE = LanguageLabel("zh-Hant", "ZH", "Chinese (Traditional)")
private val FRENCH = LanguageLabel("fr", "FR", "French")
private val TALKS = SheetText.of(SpiralStrings.screen_native_call_assistants_job_talks)
private val RECORDS = SheetText.of(SpiralStrings.screen_native_call_agent_block_recording)
private val BOTH_WAYS = SheetText.of(SpiralStrings.screen_native_call_assistants_status_both_ways)
private val STARTS = SheetText.of(SpiralStrings.screen_native_call_assistants_status_starting)

private fun aStage(
    status: SheetText? = null,
    isLimit: Boolean = false,
    isNotDelivered: Boolean = false,
    interpretsInto: LanguageLabel? = null,
    isInterpreterPending: Boolean = false,
    isInCall: Boolean = true,
) = AssistantStageState(status, isLimit, isNotDelivered, interpretsInto, isInterpreterPending, hasButton = true, isButtonEnabled = true, isInCall)

private fun anAssistantCall(
    stage: AssistantStageState,
    status: CallStatus = CallStatus.Present(people = 0, agents = 1),
    isRecording: Boolean = false,
    isCameraOn: Boolean = false,
    title: String = "Олена Коваль · асистент", // dot: the platform's stored name
) = aCallScreenState(
    status = status,
    title = title,
    connectedAtMs = if (status == CallStatus.Ringing) null else 1_000_000L - 252_000,
    signalBars = if (status is CallStatus.Present) 3 else null,
    isRecording = isRecording,
    isCameraOn = isCameraOn,
    localVideo = LOCAL.takeIf { isCameraOn },
    audioRoutes = AudioRoutes(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Speaker),
    avatarId = MINE.userId,
    peer = CallPeer(MINE.userId, isAgent = true).takeIf { status != CallStatus.Ringing },
    assistants = AssistantsUiState.NONE.copy(stage = stage),
)

private val INTERPRETS = anAssistantCall(aStage(BOTH_WAYS, interpretsInto = FRENCH))

/** The assistant's page: at rest, recording, interpreting, what it can't do, and the call's own states. */
class CallScreenStateAssistantPagePreviewParam : PreviewParameterProvider<CallScreenState> {
    override val values = sequenceOf(
        anAssistantCall(aStage()),
        anAssistantCall(aStage(RECORDS), isRecording = true),
        anAssistantCall(aStage(STARTS, interpretsInto = FRENCH, isInterpreterPending = true)),
        INTERPRETS,
        anAssistantCall(
            aStage(
                SheetText.of(
                    SpiralStrings.screen_native_call_limit_translation_paused_until,
                    SheetText.Arg.Text(SheetText.of(SpiralStrings.screen_agent_usage_until_monday)),
                ),
                isLimit = true,
            )
        ),
        anAssistantCall(aStage(isNotDelivered = true)),
        // It hasn't answered yet, and nothing is known of it
        anAssistantCall(AssistantStageState.unknown(hasButton = true), CallStatus.Ringing),
        anAssistantCall(aStage(isInCall = false), CallStatus.Reconnecting),
        anAssistantCall(aStage(), isCameraOn = true),
        anAssistantCall(AssistantStageState.unknown(hasButton = true), CallStatus.Ended(CallEnd.RemoteEnded, durationMs = 252_000)),
        // A person joined: an ordinary call, with the pill
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 1),
            title = "Олена Коваль · асистент", // dot: the platform's stored name
            avatarId = MINE.userId,
            assistants = withAssistants(LISTENING.copy(others = 0, second = null)),
        ),
        // A name longer than a line, with no role in it
        anAssistantCall(aStage(), title = "Мирослава Володимирівна Довгопрізвищенко-Коваленко"),
    )
}

@PreviewsDayNight
@Composable
internal fun CallAssistantPagePreview(@PreviewParameter(CallScreenStateAssistantPagePreviewParam::class) state: CallScreenState) = ElementPreview {
    Call(state)
}

@Preview(widthDp = 760, heightDp = 360, device = "spec:width=760dp,height=360dp,orientation=landscape")
@Composable
internal fun CallAssistantPageLandscapePreview(
    @PreviewParameter(CallScreenStateAssistantPagePreviewParam::class) state: CallScreenState,
) = ElementPreview {
    Call(state)
}

/** After a tap on the small picture: ours is large, and the other side is in the corner, a person or the assistant. */
class CallScreenStateSwappedPreviewParam : PreviewParameterProvider<CallScreenState> {
    override val values = sequenceOf(
        aCall(LISTENING, isVideo = true, isHeard = true, hasTranslation = true),
        // Their camera is off; the SFU paused their picture
        aCall(LISTENING, isVideo = true).copy(remoteVideo = null),
        aCall(LISTENING, isVideo = true).copy(isRemoteVideoPaused = true),
        anAssistantCall(aStage(), isCameraOn = true),
        anAssistantCall(aStage(interpretsInto = FRENCH), isCameraOn = true),
        anAssistantCall(aStage(RECORDS, isNotDelivered = true), isCameraOn = true, isRecording = true),
    )
}

@PreviewsDayNight
@Composable
internal fun CallScreenSwappedPreview(@PreviewParameter(CallScreenStateSwappedPreviewParam::class) state: CallScreenState) = ElementPreview {
    Call(state, CornerTileHand(isSwapped = true))
}

@Preview(widthDp = 760, heightDp = 360, device = "spec:width=760dp,height=360dp,orientation=landscape")
@Composable
internal fun CallScreenSwappedLandscapePreview(@PreviewParameter(CallScreenStateSwappedPreviewParam::class) state: CallScreenState) = ElementPreview {
    Call(state, CornerTileHand(isSwapped = true))
}

private val I_SPEAK = AssistantsBlock.PocketSide(isMine = true, UKRAINIAN)
private val BESIDE = AssistantsBlock.PocketSide(isMine = false, FRENCH)

private val ASSISTANT_INTERPRETS = page(BOTH_WAYS, dock(on = setOf(AssistantJob.Translation)), I_SPEAK, BESIDE, STOP)

/** The sheet of the assistant's page: the interpreter's two languages in the translation's place (W8 § 11.4). */
class AssistantsPageStatePocketPreviewParam : PreviewParameterProvider<AssistantsPageState> {
    override val values = sequenceOf(
        // Nobody's language was picked yet
        page(LISTENS, dock(), I_SPEAK, AssistantsBlock.PocketSide(isMine = false, language = null)),
        page(TALKS, dock(on = setOf(AssistantJob.Conversation)), I_SPEAK, BESIDE),
        // A language too long to stand beside its name
        page(LISTENS, dock(), AssistantsBlock.PocketSide(isMine = true, CHINESE), AssistantsBlock.PocketSide(isMine = false, CHINESE)),
        page(
            LISTENS,
            dock(pending = AssistantJob.Conversation),
            notice(
                AssistantsIcon.Talk,
                SpiralStrings.screen_native_call_assistants_talk_confirm_title,
                SpiralStrings.screen_native_call_assistants_talk_confirm_message,
                AssistantsBlock.Notice.Tone.Plain,
            ),
            action(AssistantsAction.Confirm(AssistantJob.Conversation), SpiralStrings.screen_native_call_assistants_talk_confirm_action),
            CANCEL,
            question = AssistantsQuestion.Start(AssistantJob.Conversation, agentUserId = null),
        ),
        // The talk goes off and the interpreter on: both are held
        page(STARTS, dock(busy = setOf(AssistantJob.Translation, AssistantJob.Conversation)), I_SPEAK, BESIDE),
        ASSISTANT_INTERPRETS,
        // The second half was refused: the talk stays off
        page(
            LISTENS,
            dock(refused = AssistantJob.Translation),
            notice(AssistantsIcon.Error, SpiralStrings.screen_native_call_assistants_error_failed, detail = null),
            action(
                AssistantsAction.TryAgain(AssistantJob.Translation),
                SpiralStrings.screen_native_call_assistants_try_again,
                AssistantsBlock.Action.Style.Secondary,
            ),
        ),
    )
}

@PreviewsDayNight
@Composable
internal fun AssistantPageSheetPreview(@PreviewParameter(AssistantsPageStatePocketPreviewParam::class) state: AssistantsPageState) = ElementPreview {
    SheetFrame(state, Modifier.fillMaxWidth().height(sheetHeight()))
}

@PreviewsDayNight
@Composable
internal fun CallAssistantPageWithSheetPreview() = ElementPreview {
    Box {
        Call(INTERPRETS)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))) // raw: Material's scrim
        SheetFrame(ASSISTANT_INTERPRETS, Modifier.fillMaxWidth().height(sheetHeight()).align(Alignment.BottomCenter))
    }
}

/** «Language of the person next to you»: the last one first and ticked, one's own not there; then a read that failed. */
class SpokenLanguagePageStateNeighbourPreviewParam : PreviewParameterProvider<SpokenLanguagePageState> {
    override val values = sequenceOf(
        SpokenLanguagePageState(
            LanguageOffer(
                languages = listOf("ar" to "Arabic", "en" to "English", "fr" to "French", "de" to "German", "pl" to "Polish", "es" to "Spanish")
                    .map { (code, name) -> VoiceLanguage(code, name) },
                suggested = listOf("fr", "en", "pl"),
                selected = "fr",
                phone = null,
            ),
            isFailed = false,
        ),
        SpokenLanguagePageState(offer = null, isFailed = true),
    )
}

@PreviewsDayNight
@Composable
internal fun NeighbourLanguagePagePreview(
    @PreviewParameter(SpokenLanguagePageStateNeighbourPreviewParam::class) state: SpokenLanguagePageState,
) = ElementPreview {
    NeighbourLanguagePage(state, eventSink = {}, modifier = Modifier.padding(top = 16.dp))
}

// endregion
