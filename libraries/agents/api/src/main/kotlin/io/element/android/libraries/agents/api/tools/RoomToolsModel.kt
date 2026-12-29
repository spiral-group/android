/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.tools

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.matrix.api.roomlist.SpiralLatestEventRow

/*
 * Room tools as the app holds them: plain values, one for each type of the SDK's tools module (`spiral-platform::tools`, its FFI
 * `spiral_platform/tools.rs`). Nothing here decides anything: every rule (reading the wire, the kinds' table, the form, the rows, the
 * banner, the refusals) is [RoomToolsRules], which is the SDK's. Where a screen needs a rule's answer on a value, the value carries it,
 * resolved when it was read (a tool's [RoomTool.toolKind] and [RoomTool.moment], a label's kind).
 */

/** The kinds of tools this build knows, in the order every list shows them ([RoomToolsRules.kinds]). */
enum class RoomToolKind {
    Translate,
    Simplify,
    Correct,
    Rephrase,
    Summarize,
    Custom,
    LiveTranslate,
    CallSummary,
    CallRecording,
}

/** When a tool runs. */
enum class ToolMoment {
    Messages,
    Calls,
}

/** What a tool does: the `params` of the wire. */
sealed interface ToolParams {
    data class Translate(val targetLanguage: String) : ToolParams
    data object Simplify : ToolParams
    data object Correct : ToolParams
    data class Rephrase(val instruction: String) : ToolParams
    data object Summarize : ToolParams
    data class Custom(val instruction: String) : ToolParams
    data class LiveTranslate(val language: String) : ToolParams
    data object CallSummary : ToolParams
    data object CallRecording : ToolParams

    /** Newer than this build: kept, never dropped, and only turned off here. */
    data class Unknown(val wireKind: String) : ToolParams
}

/** Whose messages a tool takes. */
sealed interface AudienceScope {
    data object Anyone : AudienceScope
    data object OwnerOnly : AudienceScope

    /** Everyone but the owner. */
    data object NonSelfNonOwner : AudienceScope
    data class SpecificSenders(val members: List<String>) : AudienceScope
    data class EveryoneExcept(val members: List<String>) : AudienceScope

    /** One this build can't read in full: never anyone, and its tool only turns off. */
    data class Unknown(val tag: String, val members: List<String>) : AudienceScope
}

/** When a tool runs: the `trigger` of the wire. */
sealed interface ToolTrigger {
    data class OnMessage(val senderScope: AudienceScope) : ToolTrigger
    data class OnVoiceCall(val speakerScope: AudienceScope) : ToolTrigger

    /** Newer than this build. */
    data class Unknown(val wireKind: String) : ToolTrigger
}

/** The server's answer for this reader. The audience the owner chose stays private. */
enum class ToolAppliesToViewer {
    Yes,
    No,

    /** A call tool, which has no sender: the detail has no such row. */
    NotApplicable,

    /** The server couldn't tell, or says it in a newer word: never a "no". */
    Unknown,
}

/**
 * One tool of `GET /rooms/{room}/tools`.
 *
 * @property rowKey a row's identity: the tool's id, else its place in the read.
 * @property id the person's own agents' tools only.
 * @property kind the wire's `tool_kind`, which may be newer than this build.
 * @property triggerKind the wire's `trigger_kind`, likewise.
 * @property targetLanguage public, of every agent's translation.
 * @property params own agents' only.
 * @property trigger own agents' only.
 * @property appliesToViewer whether it takes the reader's own messages.
 * @property toolKind [kind] as this build knows it; null for a newer one.
 * @property moment [triggerKind] as this build knows it; null for a newer one.
 */
@Immutable
data class RoomTool(
    val rowKey: String,
    val id: String?,
    val kind: String,
    val triggerKind: String,
    val targetLanguage: String?,
    val params: ToolParams?,
    val trigger: ToolTrigger?,
    val appliesToViewer: ToolAppliesToViewer,
    val toolKind: RoomToolKind?,
    val moment: ToolMoment?,
)

/** A language to translate into. */
@Immutable
data class CatalogLanguage(
    /** Sent back byte for byte. */
    val code: String,
    /** In English, for a phone that has no name for it. */
    val displayName: String,
)

/** The kinds a catalog offers ([RoomToolsRules.offer]), in this build's order; a kind newer than this build is left out. */
@Immutable
data class ToolOffer(
    val kinds: List<RoomToolKind>,
    /** The section of the kinds that act on messages. */
    val text: List<RoomToolKind>,
    /** The section of the call kinds. */
    val calls: List<RoomToolKind>,
    /** The rows under an own agent without tools. */
    val quick: List<RoomToolKind>,
    /** Whether «All tools» follows [quick]. */
    val hasMoreThanQuick: Boolean,
)

/** An agent's `GET …/tools/catalog` in a room, as much of it as the app uses. */
@Immutable
data class ToolCatalog(
    /** As the wire has them: a kind newer than this build is offered to nobody, but a tool of it can still be on. */
    val availableToolKinds: List<String>,
    /** What `translate` may translate into. */
    val textLanguages: List<CatalogLanguage>,
    /** What `live_translate` may. */
    val voiceLanguages: List<CatalogLanguage>,
    /** The kinds whose arm asks for the person's AI consent first, while it is off. A kind not here is decided by the arm's own refusal. */
    val aiConsentKinds: Set<RoomToolKind>,
) {
    /** The languages a form of [kind] chooses from; empty for a kind without one. */
    fun languages(kind: RoomToolKind): List<CatalogLanguage> = when (kind) {
        RoomToolKind.Translate -> textLanguages
        RoomToolKind.LiveTranslate -> voiceLanguages
        else -> emptyList()
    }
}

/**
 * A tool's name before it is words.
 *
 * @property kind null for a kind newer than this build: "Tool", never the raw tag.
 * @property language a translation's catalog code; null leaves the kind's name alone.
 * @property instruction the own rephrase's, which is its title in the owner's list.
 */
@Immutable
data class ToolLabel(
    val kind: RoomToolKind?,
    val language: String? = null,
    val instruction: String? = null,
)

/** Why a tool wasn't armed, edited or turned off. */
enum class ToolWriteError {
    /** Five tools of the agent are on in this room. The app doesn't count them: it arms and shows this. */
    CapReached,

    /** The same tool is on already. */
    Duplicate,

    /** The edited tool was turned off elsewhere. The form closes and the list is read again. */
    ReplacedGone,

    /** The kind needs the person's AI consent, which they haven't given: the form asks for it once, then arms again. */
    AiConsentRequired,
    DoesNotFireHere,

    /** What [DoesNotFireHere] can only mean for a call's summary or recording. */
    AgentDoesNotJoinCalls,
    Forbidden,
    Server,
    Unknown;

    val closesForm: Boolean get() = this == ReplacedGone
}

/** The choices of "Who". */
enum class ToolFormScope {
    Anyone,
    NonSelfNonOwner,
    OwnerOnly,
    SpecificSenders,
    EveryoneExcept,
}

/** What the arm form holds. [members] outlive a change of [scope]. */
@Immutable
data class ToolForm(
    val kind: RoomToolKind,
    val language: String,
    val instruction: String,
    val scope: ToolFormScope,
    val members: List<String>,
)

/** A tool as everyone in the room sees it. */
@Immutable
data class PublicTool(
    val id: String?,
    val kind: String,
    val trigger: String,
    val targetLanguage: String?,
    /** Its name, as everyone sees it. */
    val label: ToolLabel,
)

/** An agent of the room read taken when the room opens, for tools whose event isn't in the loaded timeline. */
@Immutable
data class ToolsSeedAgent(
    val agentUserId: String,
    val ownerUserId: String,
    val tools: List<PublicTool>,
)

@Immutable
data class ToolsBannerItem(
    /** Stable while the tool is on. */
    val id: String,
    val agentUserId: String,
    val ownerUserId: String,
    val tool: PublicTool,
)

/**
 * One event of the loaded timeline, read once for the tools rules ([RoomToolsRules.timelineEvent]). It holds memory of the SDK's: close it
 * when its item leaves the window. The rules only borrow it during a call.
 */
interface ToolsTimelineEvent : AutoCloseable {
    /** The server's time of the event, if it says one. */
    val originServerTs: Long?
}

/**
 * The gray row a tools event leaves in the timeline, before it is words.
 *
 * @property lines drawn one under the other.
 * @property isByYou all of it is the reader's own doing: it opens no "New" and isn't counted.
 */
@Immutable
data class ToolsRow(val lines: List<ToolsRowLine>, val isByYou: Boolean) : SpiralLatestEventRow

/** One line of a [ToolsRow]. Where `isByYou`, the line says "You" and names no agent; elsewhere the agent is the sender. */
sealed interface ToolsRowLine {
    data class TurnedOn(val isByYou: Boolean, val tool: ToolLabel) : ToolsRowLine
    data class TurnedOff(val isByYou: Boolean, val tool: ToolLabel) : ToolsRowLine
    data class TurnedOffBySystem(val tool: ToolLabel) : ToolsRowLine
    data class LanguageChanged(val isByYou: Boolean, val from: String, val to: String) : ToolsRowLine
    data class Changed(val isByYou: Boolean, val tool: ToolLabel) : ToolsRowLine

    /** The agent's tools now; none is "turned all tools off". */
    data class Snapshot(val tools: List<ToolLabel>) : ToolsRowLine

    /** "updated its tools": the event can't be read. */
    data object Updated : ToolsRowLine
}

/** A tool's row in the chat's tools, before it is words. */
@Immutable
data class ToolRow(val title: ToolLabel, val subtitle: ToolRowSubtitle?)

sealed interface ToolRowSubtitle {
    /** "Every message · for everyone"; a half this build doesn't know or may not say is left out. */
    data class Runs(val moment: ToolMoment?, val audience: AudienceScope?) : ToolRowSubtitle

    /** What it does, and "Can't be changed here": the form can't say it, so a tap offers only to turn it off. */
    data class RunsNotEditable(val moment: ToolMoment?, val audience: AudienceScope) : ToolRowSubtitle

    /** "Update Spiral": the trigger or the scope is newer than this build. */
    data object NeedsUpdate : ToolRowSubtitle

    /** The tool is on but can't fire for this agent here. */
    data object Unavailable : ToolRowSubtitle
}

/** What a tap on a tool's row opens. */
sealed interface ToolRowTap {
    data class EditForm(val kind: RoomToolKind) : ToolRowTap

    /** The call translation has its own screen. */
    data object CallTranslation : ToolRowTap

    /** "Not available here": Cancel or Turn off. */
    data object UnavailableDialog : ToolRowTap

    /** "Update Spiral": Cancel or Turn off. */
    data object NeedsUpdateDialog : ToolRowTap

    /** "Can't be changed here", which no update helps: Cancel or Turn off. */
    data object NotEditableHereDialog : ToolRowTap

    /** The read-only page, from the public fields. */
    data object Detail : ToolRowTap
}

/**
 * A chat's «Call translation» (ADR-0094 D9): «in calls here I listen in [language]; if nobody translates, my assistant does». The listening
 * language is kept on this phone; the server's `live_translate` tool is armed only while the second half is on.
 *
 * @property isEnabled the person listens in [language] in this chat's calls.
 * @property language a voice catalog code; empty while off.
 * @property translatesIfNobodyDoes the server's tool is armed.
 * @property toolId the armed tool.
 * @property agentId the person's agent it is armed for, or would be; null when none of theirs is in the chat.
 * @property isEditable whether it can be changed here: not one set for some speakers only, which is only turned off.
 * @property blocked why no assistant of theirs translates here, as far as the chat says: that there is none, or nothing. The other reasons come
 * with a store ([CallTranslationStep.Store]). Not read in what is wanted.
 */
@Immutable
data class CallTranslationTool(
    val isEnabled: Boolean,
    val language: String,
    val translatesIfNobodyDoes: Boolean,
    val toolId: String?,
    val agentId: AgentId?,
    val isEditable: Boolean,
    val blocked: CallTranslationBlock? = null,
)

/** Why the person's assistant doesn't translate in a chat though they want it to: only what is certain. */
enum class CallTranslationBlock {
    /** They have no assistant in the chat. */
    NoAssistant,

    /** They haven't allowed AI. */
    AiNotAllowed,

    /** The assistant has as many tools on in the chat as it can have. */
    CapReached,

    /** It would never translate here: a chat of two, or an assistant that joins no calls. */
    NotHere,
}

/**
 * What the person did that a store is for: the SDK decides by it alone who is asked about AI and whether the assistant is wanted. Of several
 * that one store is for, the first in this order; for one that turns the call translation off it makes no difference.
 */
sealed interface CallTranslationGesture {
    /**
     * Turned the call translation on. [neverAnswered]: the server has no decision of theirs about AI on this version of the text, and this
     * phone remembers no «Not now»; false when that isn't known. Worked out as each store begins.
     */
    data class TurnedOn(val neverAnswered: Boolean) : CallTranslationGesture

    /** Turned «my assistant translates» on or off. */
    data object AssistantRow : CallTranslationGesture

    /** Picked another language, and nothing else. [neverAnswered] as in [TurnedOn]. */
    data class Language(val neverAnswered: Boolean) : CallTranslationGesture

    /** Any of these from the call, where nobody is asked. [isLanguage]: it was the language alone. */
    data class InCall(val isLanguage: Boolean) : CallTranslationGesture

    /** The same store again after its question about AI was answered «Not now». [wasRow]: it was for [AssistantRow]. */
    data class AfterNotNow(val wasRow: Boolean) : CallTranslationGesture
}

/** What to do next in a [CallTranslationWrite]. */
sealed interface CallTranslationStep {
    /** Read the room's tools, then [CallTranslationWrite.roomRead]. */
    data object ReadRoom : CallTranslationStep

    /**
     * Arm, an edit when [replacesToolId] names a tool, then [CallTranslationWrite.armed]. Refused for the want of the person's AI consent they
     * are asked for it, once in a store, only if [asksForAi]; else the refusal goes back as it came.
     */
    data class Arm(val agentId: AgentId, val language: String, val replacesToolId: String?, val asksForAi: Boolean) : CallTranslationStep

    /** Turn it off, then [CallTranslationWrite.disabled]. */
    data class Disable(val agentId: AgentId, val toolId: String) : CallTranslationStep

    /**
     * Keep [listenLanguage] on this phone, or none: stored. With [blocked] the person only listens in it, and that is why their assistant
     * doesn't translate.
     */
    data class Store(val listenLanguage: String?, val blocked: CallTranslationBlock?, override val remembersNotNow: Boolean) : End

    /** The change was refused, and their tool runs as it did: nothing is kept, and what was before stands, with the reason. */
    data class Refused(val block: CallTranslationBlock, override val remembersNotNow: Boolean) : End

    /** Failed: nothing is kept, and what was before stands. */
    data class Failed(override val remembersNotNow: Boolean) : End

    /** The last step. */
    sealed interface End : CallTranslationStep {
        /** They said «Not now» to a question that is put only once: this phone keeps that, whatever came of the store. */
        val remembersNotNow: Boolean
    }
}

/** How an arm of the call translation went. */
sealed interface CallTranslationArm {
    data object Armed : CallTranslationArm

    /** The person was asked about AI, and said «Not now» or closed the question. */
    data object NotNow : CallTranslationArm

    /** They were to be asked, and there was no page left to ask on. */
    data object NotAsked : CallTranslationArm

    /** As the server answered: the SDK tells a refusal from a failure. */
    data class Failed(val error: ToolWriteError) : CallTranslationArm
}

/**
 * One store of a chat's call translation, step by step, as the SDK plans it: [start], then each step done and answered with the method it
 * names, until a [CallTranslationStep.End]. One at a time in a chat; an answer out of turn fails it. It holds memory of the SDK's: close it.
 */
interface CallTranslationWrite : AutoCloseable {
    fun start(): CallTranslationStep

    /** [room] is null when it couldn't be read, which is no answer; [listenLanguage] what this phone keeps for the chat. */
    fun roomRead(room: RoomToolsRead?, listenLanguage: String?): CallTranslationStep

    fun armed(arm: CallTranslationArm): CallTranslationStep

    /** The turn-off's answer as it came: its HTTP [status], 0 when none did, and its [body]. Which answers mean off is the SDK's to say. */
    fun disabled(status: Int, body: String): CallTranslationStep
}

/** The kind of [ToolParams], case for case; null for one newer than this build. */
val ToolParams.kind: RoomToolKind?
    get() = when (this) {
        is ToolParams.Translate -> RoomToolKind.Translate
        ToolParams.Simplify -> RoomToolKind.Simplify
        ToolParams.Correct -> RoomToolKind.Correct
        is ToolParams.Rephrase -> RoomToolKind.Rephrase
        ToolParams.Summarize -> RoomToolKind.Summarize
        is ToolParams.Custom -> RoomToolKind.Custom
        is ToolParams.LiveTranslate -> RoomToolKind.LiveTranslate
        ToolParams.CallSummary -> RoomToolKind.CallSummary
        ToolParams.CallRecording -> RoomToolKind.CallRecording
        is ToolParams.Unknown -> null
    }
