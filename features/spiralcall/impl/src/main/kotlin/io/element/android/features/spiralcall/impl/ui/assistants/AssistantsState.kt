/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import androidx.compose.runtime.Immutable
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.features.spiralcall.impl.ui.CapsuleAgent
import io.element.android.features.spiralcall.impl.ui.LanguageLabel
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.matrix.api.spiral.calls.AssistantDockButton
import kotlinx.collections.immutable.ImmutableList

/** The assistants on the call's screen (W8 § 8 and 10): the pill, and the sheet it opens. */
@Immutable
data class AssistantsUiState(
    /** «Assistant» first among the controls, the way to the sheet. Null where a call can have none, and on the assistant's page, which has its own. */
    val button: AssistantButtonState?,
    /** What the assistants in the call do; null while none is in it nor on its way, and on the assistant's own page, all about it ([stage]). */
    val pill: AssistantsPillState?,
    val sheet: AssistantsPageState?,
    /** Told once to a screen reader: mine came, left or failed. */
    val news: AssistantsNews?,
    /** The call ended with the pill in it: its row stays, so that «Call ended» moves nothing. */
    val isPillPlaceKept: Boolean,
    /** The call with my assistant alone is its page; null in any other call. */
    val stage: AssistantStageState?,
) {
    companion object {
        val NONE = AssistantsUiState(button = null, pill = null, sheet = null, news = null, isPillPlaceKept = false, stage = null)
    }
}

@Immutable
data class AssistantButtonState(
    /** Not before the call knows its assistants, nor once it is over: its place is there all the while. */
    val isEnabled: Boolean,
    val isInCall: Boolean,
) {
    companion object {
        val UNKNOWN = AssistantButtonState(isEnabled = false, isInCall = false)
    }
}

/** What the page of a call with my assistant says of it (iOS question 383): its line, and what needs to be known besides. */
@Immutable
data class AssistantStageState(
    /** What the voice round its face can't show, in Rust's order: a translation, a recording, or the limit that stopped it. Null else, its place kept. */
    val status: SheetText?,
    /** [status] is a limit. */
    val isLimit: Boolean,
    /** A summary or a recording of its didn't reach me; said under [status], its place kept too. */
    val isNotDelivered: Boolean,
    /** It interprets into this language of the person beside; null while it doesn't. */
    val interpretsInto: LanguageLabel?,
    /** The interpreter was asked for, and the assistant hasn't taken it up yet. */
    val isInterpreterPending: Boolean,
    /** «Assistant» stands in the controls. */
    val hasButton: Boolean,
    /** Not while my list of agents is read for the first time: until then nothing here is mine for certain. */
    val isButtonEnabled: Boolean,
    val isInCall: Boolean,
) {
    companion object {
        /** Nothing is known of it yet, or any more: everything keeps its place. */
        fun unknown(hasButton: Boolean) = AssistantStageState(
            status = null,
            isLimit = false,
            isNotDelivered = false,
            interpretsInto = null,
            isInterpreterPending = false,
            hasButton = hasButton,
            isButtonEnabled = false,
            isInCall = false,
        )
    }
}

/** [id] is its own, so the same words twice are two. */
@Immutable
data class AssistantsNews(val id: Long, val text: SheetText)

/** The pill over the controls: one line on the assistant Rust names, and another way to the sheet. */
@Immutable
data class AssistantsPillState(
    /** Whom it names. */
    val agent: CapsuleAgent,
    val slot: AgentPill.Slot,
    val line: SheetText,
    val chip: AgentPill.Chip?,
    /** What a screen reader says in the line's place. */
    val spoken: SheetText,
    /** The other agents in the call. */
    val others: Int,
    /** The only other one, whose small face stands on the picture's corner; null while there is none, or more than one. */
    val second: CapsuleAgent?,
)

/** A page of the sheet: its head, the four buttons where it has them, and what goes under them, top to bottom. */
@Immutable
data class AssistantsPageState(
    val page: AssistantsPage,
    val title: SheetText,
    /** Null while it isn't known: its line keeps its height. */
    val status: SheetText?,
    val isStatusCritical: Boolean,
    /** My assistants are being read: everything stands in its place, and nothing is said of them. */
    val isLoading: Boolean,
    val face: CapsuleAgent?,
    /** Mine, by its agent's id: the head's menu leads to its profile and my limit. Null while it isn't known, and on every other page. */
    val ownAgentId: String?,
    /** «Remove from call» in the head's menu. */
    val removal: AssistantRemoval?,
    val dock: AssistantsDockState?,
    /** What a tap or the call asked or explained last, which stands in [blocks]; Back takes it away. Null at rest. */
    val question: AssistantsQuestion?,
    val blocks: ImmutableList<AssistantsBlock>,
)

/** Where the sheet is. */
@Immutable
sealed interface AssistantsPage {
    data object Own : AssistantsPage

    /** Which of my assistants comes, for [job]. */
    data class Choose(val job: AssistantJob) : AssistantsPage

    /** Everybody else's. */
    data object InTheCall : AssistantsPage

    data class Foreign(val userId: String) : AssistantsPage
}

/** Removing mine from the call: [question] is what still comes of its work; without any it goes at once. */
@Immutable
data class AssistantRemoval(val sessionId: String, val question: SheetText?, val isBusy: Boolean, val isAsked: Boolean)

@Immutable
data class AssistantsDockState(
    val buttons: ImmutableList<AssistantDockButton>,
    /** It takes taps: not while mine is on its way, nor on somebody else's page. */
    val isInteractive: Boolean,
    /** Whose recording covers the call. */
    val coverAgent: CapsuleAgent?,
    /** Why a red button is red, and what a ringed one waits for, for a screen reader: the words that stand under them. */
    val refusedFor: SheetText?,
    val waitsFor: SheetText?,
)

@Immutable
sealed interface AssistantsBlock {
    /** A row that is still read, at its size. */
    data object Placeholder : AssistantsBlock

    /** Something said in place: a question, a reason, a refusal. */
    data class Notice(val icon: AssistantsIcon, val title: SheetText, val detail: SheetText?, val tone: Tone) : AssistantsBlock {
        enum class Tone {
            Plain,

            /** Red glyph: a recording. */
            Recording,
            Critical,
        }
    }

    /** The language my assistant translates into, or that I would listen in; a tap picks another. */
    data class Language(val title: SheetText, val language: LanguageLabel, val detail: SheetText?) : AssistantsBlock

    /** One side of the interpreter, «I speak» or «Person next to you»; a tap picks another language. Null: none is picked yet. */
    data class PocketSide(val isMine: Boolean, val language: LanguageLabel?) : AssistantsBlock

    /** What somebody else's assistant does. */
    data class Fact(val icon: AssistantsIcon, val title: SheetText, val detail: SheetText?, val isCritical: Boolean) : AssistantsBlock

    data class Action(
        val action: AssistantsAction,
        val label: SheetText,
        val style: Style,
        val isBusy: Boolean = false,
        val isEnabled: Boolean = true,
    ) : AssistantsBlock {
        enum class Style { Primary, Secondary, Destructive, DestructivePrimary }
    }

    data class Caption(val text: SheetText) : AssistantsBlock

    /** «In the call: 2 more». */
    data class Others(val count: Int, val faces: ImmutableList<CapsuleAgent>) : AssistantsBlock

    /** An assistant of a list: one of mine to pick, or somebody else's to look at. */
    data class Assistant(
        val agent: CapsuleAgent,
        val title: SheetText,
        val detail: SheetText?,
        val event: AssistantsEvent,
        /** Null in a list that opens pages. */
        val isPicked: Boolean?,
        val isBusy: Boolean,
        val isLoading: Boolean,
    ) : AssistantsBlock
}

enum class AssistantsIcon { Translate, Notes, Recording, Talk, Listening, Error, Paused, People, Lock, Limit, Muted, Offline, Remove }

/** What a button under the four does. */
@Immutable
sealed interface AssistantsAction {
    data object StartTranslation : AssistantsAction

    /** Somebody's assistant makes [language] already: hear it, free. */
    data class ListenFree(val language: String) : AssistantsAction

    data object StopTranslation : AssistantsAction

    data class TranslateInto(val language: String) : AssistantsAction

    /** The answer to the question of [job]. */
    data class Confirm(val job: AssistantJob) : AssistantsAction

    /** Back from a question or a card to the buttons. */
    data object Back : AssistantsAction

    data class TryAgain(val job: AssistantJob) : AssistantsAction

    data object ReadAgain : AssistantsAction

    data class CancelJoin(val sessionId: String) : AssistantsAction

    data class Resume(val agentId: String) : AssistantsAction

    /** Why everybody has to allow AI, and where; [isOwn]: the person themselves hasn't. */
    data class LearnMore(val isOwn: Boolean) : AssistantsAction

    data class CopyId(val userId: String) : AssistantsAction

    /** The page of one of mine, in the app; the call goes on, minimised. */
    data class OpenProfile(val agentId: String) : AssistantsAction

    /** My AI limit, likewise. */
    data class OpenLimit(val agentId: String) : AssistantsAction

    data class AskRemoveFromChat(val userId: String) : AssistantsAction

    data class RemoveFromChat(val userId: String) : AssistantsAction
}

sealed interface AssistantsEvent {
    /** «Assistant» among the controls, and every other way to my own page. */
    data object Open : AssistantsEvent

    /** The pill: that of somebody else's assistant opens on it, among the others. */
    data object OpenFromPill : AssistantsEvent

    data object Close : AssistantsEvent

    /** Back from a page of the sheet to the one before. */
    data object Back : AssistantsEvent

    data class TapJob(val job: AssistantJob) : AssistantsEvent

    data class Do(val action: AssistantsAction) : AssistantsEvent

    data object PickLanguage : AssistantsEvent

    /** «Person next to you». */
    data object PickNeighbour : AssistantsEvent

    data object OpenOthers : AssistantsEvent

    data class OpenForeign(val userId: String) : AssistantsEvent

    /** Mine, picked for [job]. */
    data class PickAgent(val agentId: String, val job: AssistantJob) : AssistantsEvent

    /** «Remove from call». */
    data object AskRemove : AssistantsEvent

    data object Remove : AssistantsEvent

    data object DismissRemove : AssistantsEvent
}

/** What the sheet asks or says in place, until it is answered. */
@Immutable
sealed interface AssistantsQuestion {
    /** Before [job] starts with [agentUserId], the one of mine it was asked about. */
    data class Start(val job: AssistantJob, val agentUserId: String?) : AssistantsQuestion

    /** Whose recording covers the call. */
    data object RecordingCovered : AssistantsQuestion

    data object NothingToTranslate : AssistantsQuestion

    /** «Learn more» on the consent to AI: the person's own that is missing ([isOwn]), or somebody else's in the chat. */
    data class ConsentExplained(val isOwn: Boolean) : AssistantsQuestion

    data class RemoveFromChat(val userId: String) : AssistantsQuestion

    /** Back takes it back. The translation's question is where the sheet rests, asked or not, so there Back has nothing to take. */
    val isForBack: Boolean get() = !(this is Start && job == AssistantJob.Translation)

    /** It is still about what the sheet shows: of the same assistant of mine, on the page it was asked on. */
    fun stands(state: CallAssistantsState?, page: AssistantsPage?): Boolean = when (this) {
        is Start -> page == AssistantsPage.Own && agentUserId == state?.ownUserId
        is RemoveFromChat -> page == AssistantsPage.Foreign(userId)
        RecordingCovered, NothingToTranslate, is ConsentExplained -> page == AssistantsPage.Own
    }
}
