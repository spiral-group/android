/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.tools

import androidx.compose.runtime.Immutable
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
