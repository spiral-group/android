/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.tools

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.PublicTool
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.agents.api.tools.ToolAppliesToViewer
import io.element.android.libraries.agents.api.tools.ToolFormScope
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.agents.api.tools.ToolRowTap
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import io.element.android.libraries.agents.api.tools.ToolsSeedAgent
import io.element.android.libraries.agents.api.tools.ToolsTimelineEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.spiralToolsRedactedMembershipEvent
import java.security.MessageDigest

/**
 * The SDK's room tools vectors (`crates/spiral-platform/tests/vectors/room-tools.json`, the same file byte for byte) through the app's own
 * wrapper, [RustRoomToolsRules], on a device: the Kotlin values the screens get say what the crate's own run says. The areas whose answer
 * reaches the app through the wrapper: the room's read, a catalogue, a scope, the writes and the arm's body, the form for an edit, a row
 * and its tap, the gray rows, the banner, the seed's re-read and the offer. Each case is read as the crate's test reads it
 * (`tests/tools.rs`). A tool comes to the wrapper as the app gets it: inside a room's read, which the wrapper parses. W3's tool rows
 * (W3 § 11) go through the same way.
 *
 * A membership the timeline redacted live (`{"redacted": …}` in a window) is made as `Room.spiralToolsRedactedMembership` makes it, through
 * the SDK's pure `spiralToolsRedactedMembershipEvent` with the case's `memberState` of that user.
 *
 * Not run here, as no screen of this build reaches them: `callTranslation` and `disableResult`, the chat's call translation store and
 * its turn-off (AD38: Android doesn't wire call translation yet; they run when it does), and the areas the wrapper has no route for.
 */
@RunWith(AndroidJUnit4::class)
class RoomToolsVectorsTest {
    private val rules = RustRoomToolsRules()

    private val vectors: List<JsonObject> by lazy {
        val bytes = asset(VECTORS)
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonArray.map { it.jsonObject }
    }

    private fun each(area: String, count: Int, check: (JsonObject) -> Unit) {
        val cases = vectors.filter { it.text("area") == area }
        assertThat(cases).hasSize(count)
        val failures = cases.mapNotNull { case ->
            try {
                check(case)
                null
            } catch (e: AssertionError) {
                "${case.text("id")}: ${e.message}"
            }
        }
        assertWithMessage(area).that(failures).isEmpty()
    }

    @Test
    fun forEditVectors() = each("forEdit", 9) { case ->
        val tool = ownTool(case.getValue("params"), case.getValue("trigger"), toolKind = "translate", id = "t")
        val form = rules.formForEdit(tool.params!!, tool.trigger!!)
        val got = form?.let {
            buildJsonObject {
                put("kind", rules.kindWire(it.kind))
                put("language", it.language)
                put("instruction", it.instruction)
                put("scope", it.scope.tag())
                putJsonArray("members") { it.members.forEach { member -> add(JsonPrimitive(member)) } }
            }
        } ?: JsonNull
        assertThat(got).isEqualTo(case.getValue("form"))
    }

    @Test
    fun tapVectors() = each("tap", 15) { case ->
        val trigger = case["trigger"]
        val triggerKind = ((trigger as? JsonObject)?.get("kind") as? JsonPrimitive)?.contentOrNull ?: "on_message"
        val tool = ownTool(case["params"] ?: JsonNull, trigger ?: JsonNull, case.text("toolKind")!!, case.text("toolId"), triggerKind)
        val opens = when (rules.toolTap(tool, case.getValue("isMine").jsonPrimitive.boolean, case.kinds("catalog"))) {
            is ToolRowTap.EditForm -> "form"
            ToolRowTap.CallTranslation -> "callTranslation"
            ToolRowTap.UnavailableDialog -> "unavailableDialog"
            ToolRowTap.NeedsUpdateDialog -> "needsUpdateDialog"
            ToolRowTap.NotEditableHereDialog -> "notEditableHereDialog"
            ToolRowTap.Detail -> "detail"
        }
        assertThat(opens).isEqualTo(case.text("opens"))
    }

    @Test
    fun toolRowVectors() = each("toolRow", 11) { case ->
        val tool = read(case.getValue("tool").jsonObject)
        val row = if (case.getValue("isMine").jsonPrimitive.boolean) rules.ownToolRow(tool, case.kinds("catalog")) else rules.othersToolRow(tool)
        val subtitle = when (val subtitle = row.subtitle) {
            null -> JsonNull
            is ToolRowSubtitle.Runs -> array("runs", subtitle.moment?.let { rules.momentWire(it) }, subtitle.audience?.tag())
            is ToolRowSubtitle.RunsNotEditable -> array("runsNotEditable", subtitle.moment?.let { rules.momentWire(it) }, subtitle.audience.tag())
            ToolRowSubtitle.NeedsUpdate -> array("needsUpdate")
            ToolRowSubtitle.Unavailable -> array("unavailable")
        }
        // A kind newer than this build has no kind in its label: the title is the tool's own tag
        val title = if (row.title.kind == null) tool.kind else label(row.title)
        assertThat(buildJsonObject {
            put("title", title)
            put("subtitle", subtitle)
        }).isEqualTo(case.getValue("row"))
    }

    @Test
    fun rowsVectors() = each("rows", 21) { case ->
        val me = case.text("me")!!
        val sender = case.text("sender")!!
        val event = case.getValue("event")
        val raw = raw(event)
        val isFallback = (event as? JsonObject)?.text("type") == "com.spiral.tools.changed"
        val row = if (isFallback) {
            rules.fallbackRow(raw, sender, me)
        } else {
            rules.stateRow(raw, sender, case.text("stateKey") ?: (event as? JsonObject)?.text("state_key").orEmpty(), me)
        }
        val agent = case.text("senderName")!!
        val lines = row?.let { JsonArray(it.lines.map { line -> line(line, agent) }) } ?: JsonNull
        assertThat(lines).isEqualTo(case.getValue("lines"))
        case["byYou"]?.let { byYou -> assertThat(row?.isByYou).isEqualTo(byYou.jsonPrimitive.boolean) }
    }

    @Test
    fun bannerVectors() = each("banner", 38) { case ->
        val events = timeline(case)
        val seed = case.getValue("seed").jsonArray.map { agent ->
            ToolsSeedAgent(
                agentUserId = agent.jsonObject.text("agent")!!,
                ownerUserId = agent.jsonObject.text("owner")!!,
                tools = agent.jsonObject.getValue("tools").jsonArray.map { tool ->
                    val language = tool.jsonObject.text("language")
                    PublicTool(tool.jsonObject.text("id"), tool.jsonObject.text("kind")!!, "on_message", language, ToolLabel(null, language))
                },
            )
        }
        val items = rules.banner(events, seed, case.getValue("seedAt").jsonPrimitive.longOrNull!!)
        events.forEach { it.close() }
        assertThat(items.map { it.id }).isEqualTo(case.texts("items"))
        case["languages"]?.let { languages ->
            assertThat(JsonArray(items.map { JsonPrimitive(it.tool.targetLanguage) })).isEqualTo(languages)
        }
    }

    @Test
    fun seedRejoinVectors() = each("seedRejoin", 15) { case ->
        val events = timeline(case)
        val joins = rules.seedRejoins(events, case.text("me")!!, (case["notBefore"] as? JsonPrimitive)?.longOrNull)
        events.forEach { it.close() }
        assertThat(joins).isEqualTo(case.texts("joins"))
    }

    @Test
    fun offerVectors() = each("offer", 5) { case ->
        val offer = rules.offer(case.texts("available"))
        assertThat(offer.text.map(rules::kindWire)).isEqualTo(case.texts("text"))
        assertThat(offer.calls.map(rules::kindWire)).isEqualTo(case.texts("calls"))
        assertThat(offer.quick.map(rules::kindWire)).isEqualTo(case.texts("quick"))
        assertThat(offer.hasMoreThanQuick).isEqualTo(case.getValue("hasMore").jsonPrimitive.boolean)
    }

    @Test
    fun writeVectors() {
        // A success (200 or 202) is read by the generated client (ControlSetResponse), which the wrapper never sees: no route, counted
        val successes = vectors.filter { it.text("area") == "write" && it.getValue("status").jsonPrimitive.content in setOf("200", "202") }
        assertThat(successes.map { it.text("id") }).containsExactly("write-18", "write-19", "write-20", "write-22", "write-23")
        each("write", 23) { case ->
            if (case in successes) return@each
            val problemType = (raw(case.getValue("body"))?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject)?.text("type")
            val error = rules.writeError(case.getValue("status").jsonPrimitive.content.toInt(), problemType, rules.kindFromWire(case.text("kind")!!))
            assertThat(buildJsonObject {
                put("error", error.text())
                put("closes", error.closesForm)
            }).isEqualTo(case.getValue("expect"))
        }
    }

    @Test
    fun armBodyVectors() = each("armBody", 2) { case ->
        val tool = ownTool(case.getValue("params"), case.getValue("trigger"), toolKind = "translate", id = "t")
        val body = rules.armBody(tool.params!!, tool.trigger!!, case.text("replaces"))
        assertThat(Json.parseToJsonElement(body)).isEqualTo(case.getValue("body"))
    }

    @Test
    fun catalogVectors() = each("catalog", 2) { case ->
        val catalog = rules.parseCatalog(case.getValue("body").toString())
        val got = catalog?.let {
            buildJsonObject {
                put("available", JsonArray(it.availableToolKinds.map(::JsonPrimitive)))
                put("text", JsonArray(it.textLanguages.map { language -> JsonPrimitive(language.code) }))
                put("voice", JsonArray(it.voiceLanguages.map { language -> JsonPrimitive(language.code) }))
                put("consent", JsonArray(rules.kinds().filter { kind -> kind in it.aiConsentKinds }.map { kind -> JsonPrimitive(rules.kindWire(kind)) }))
                put("offer", JsonArray(rules.offer(it.availableToolKinds).kinds.map { kind -> JsonPrimitive(rules.kindWire(kind)) }))
            }
        } ?: JsonNull
        assertThat(got).isEqualTo(case.getValue("expect"))
    }

    @Test
    fun roomReadVectors() = each("roomRead", 5) { case ->
        val read = rules.parseRoomTools(case.getValue("body").toString())
        val got = read?.let {
            JsonArray(
                it.agents.map { agent ->
                    buildJsonObject {
                        put("agent", agent.agentId.value)
                        put("mine", agent.isMine)
                        put("owner", agent.ownerMatrixUserId)
                        put(
                            "rows",
                            JsonArray(
                                agent.tools.map { tool ->
                                    JsonArray(
                                        listOf(
                                            JsonPrimitive(tool.rowKey),
                                            JsonPrimitive(tool.kind),
                                            JsonPrimitive(tool.params != null),
                                            JsonPrimitive(tool.trigger != null),
                                            JsonPrimitive(tool.appliesToViewer.wire()),
                                        )
                                    )
                                }
                            ),
                        )
                    }
                }
            )
        } ?: JsonNull
        assertThat(got).isEqualTo(case.getValue("expect"))
        // Each agent's IDs as the read keeps them, raw, whether they parse as MXIDs or not
        case["ids"]?.let { wanted ->
            val ids = read?.agents.orEmpty().map { agent ->
                JsonArray(listOf(JsonPrimitive(agent.agentId.value), JsonPrimitive(agent.matrixUserId), JsonPrimitive(agent.ownerMatrixUserId)))
            }
            assertThat(JsonArray(ids)).isEqualTo(wanted)
        }
    }

    @Test
    fun scopeOfVectors() = each("scopeOf", 6) { case ->
        val scope = rules.scopeOf(case.text("flatTag")!!, case.texts("flatMembers"))
        val members = when (scope) {
            is AudienceScope.SpecificSenders -> scope.members
            is AudienceScope.EveryoneExcept -> scope.members
            is AudienceScope.Unknown -> scope.members
            else -> emptyList()
        }
        assertThat(buildJsonObject {
            put("tag", scope.tag())
            put("members", JsonArray(members.map(::JsonPrimitive)))
            put("known", scope !is AudienceScope.Unknown)
        }).isEqualTo(buildJsonObject {
            put("tag", case.getValue("tag"))
            put("members", case.getValue("members"))
            put("known", case.getValue("known"))
        })
    }

    @Test
    fun scopeVectors() = each("scope", 11) { case ->
        // The FFI reads a scope only inside a trigger, which is how a read carries it
        val trigger = buildJsonObject {
            put("kind", "on_message")
            put("sender_scope", case.getValue("wire"))
        }
        val scope = (ownTool(JsonObject(mapOf("kind" to JsonPrimitive("simplify"))), trigger, "simplify", "t").trigger as ToolTrigger.OnMessage).senderScope
        val members = when (scope) {
            is AudienceScope.SpecificSenders -> scope.members
            is AudienceScope.EveryoneExcept -> scope.members
            is AudienceScope.Unknown -> scope.members
            else -> emptyList()
        }
        assertThat(buildJsonObject {
            put("tag", scope.tag())
            put("members", JsonArray(members.map(::JsonPrimitive)))
            put("known", scope !is AudienceScope.Unknown)
        }).isEqualTo(buildJsonObject {
            put("tag", case.getValue("tag"))
            put("members", case.getValue("members"))
            put("known", case.getValue("known"))
        })
    }

    /** W3 § 11's tool rows, which the timeline draws, through the same wrapper. */
    @Test
    fun w3ToolRows() {
        val cases = Json.parseToJsonElement(asset("vectors/tool_rows.json").decodeToString()).jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(15)
        val failures = cases.mapNotNull { vector ->
            val agent = vector.text("agent") ?: "@assistant-bob:matrix.org"
            val row = rules.stateRow(w3Event(vector, agent), sender = agent, stateKey = agent, ownUserId = "@alice:matrix.org")
            val words = row?.lines?.map { w3Words(it, "agent") }.orEmpty()
            val byYou = row?.isByYou ?: false
            if (words == vector.texts("row") && byYou == ((vector["byMe"] as? JsonPrimitive)?.boolean ?: false)) null else "$vector: $words, $byYou"
        }
        assertThat(failures).isEmpty()
    }

    // The room's read a tool comes in, as the app gets it

    private fun ownTool(params: JsonElement, trigger: JsonElement, toolKind: String, id: String?, triggerKind: String = "on_message"): RoomTool =
        read(buildJsonObject {
            id?.let { put("id", it) }
            put("tool_kind", toolKind)
            put("trigger_kind", triggerKind)
            put("params", params)
            put("trigger", trigger)
            put("applies_to_viewer", "unknown")
        })

    private fun read(tool: JsonObject): RoomTool {
        val body = buildJsonObject {
            put("room_id", "!r:h")
            putJsonArray("agents") {
                add(buildJsonObject {
                    put("agent_id", "a")
                    put("matrix_user_id", "@assistant-a:h")
                    put("display_name", "A")
                    put("is_mine", true)
                    putJsonArray("tools") { add(tool) }
                })
            }
        }
        return checkNotNull(rules.parseRoomTools(body.toString())).agents.single().tools.single()
    }

    private fun timeline(case: JsonObject): List<ToolsTimelineEvent> {
        val me = case.text("me")!!
        return case.getValue("events").jsonArray.mapNotNull { event ->
            val redacted = (event as? JsonObject)?.get("redacted") as? JsonObject
            if (redacted != null) {
                val user = redacted.text("user")!!
                val memberState = (case["memberState"] as? JsonObject)?.get(user)?.takeUnless { it is JsonNull }?.toString()
                RustToolsTimelineEvent(
                    spiralToolsRedactedMembershipEvent(redacted.text("event_id")!!, user, redacted.getValue("ts").jsonPrimitive.long, memberState, me)
                )
            } else {
                raw(event)?.let { rules.timelineEvent(it, me) }
            }
        }
    }

    // As the crate's test writes them

    private fun label(label: ToolLabel): String {
        var name = label.kind?.let(rules::kindWire) ?: "unknown"
        label.language?.let { name = "$name:$it" }
        label.instruction?.let { name = "$name|$it" }
        return name
    }

    private fun line(line: ToolsRowLine, agent: String): JsonElement {
        fun keyed(key: String, byYou: Boolean, args: List<String>) =
            JsonArray((listOf(if (byYou) "${key}_by_you" else key) + (if (byYou) emptyList() else listOf(agent)) + args).map(::JsonPrimitive))
        return when (line) {
            is ToolsRowLine.TurnedOn -> keyed("state_event_spiral_tool_on", line.isByYou, listOf(label(line.tool)))
            is ToolsRowLine.TurnedOff -> keyed("state_event_spiral_tool_off", line.isByYou, listOf(label(line.tool)))
            is ToolsRowLine.TurnedOffBySystem -> array("state_event_spiral_tool_off_by_system", label(line.tool), agent)
            is ToolsRowLine.LanguageChanged -> keyed("state_event_spiral_tool_language_changed", line.isByYou, listOf(line.from, line.to))
            is ToolsRowLine.Changed -> keyed("state_event_spiral_tool_changed", line.isByYou, listOf(label(line.tool)))
            is ToolsRowLine.Snapshot -> if (line.tools.isEmpty()) {
                array("state_event_spiral_tools_off", agent)
            } else {
                array("state_event_spiral_tools_active", agent, line.tools.joinToString(" · ", transform = ::label))
            }
            ToolsRowLine.Updated -> array("state_event_spiral_tools_updated", agent)
        }
    }

    private fun w3Event(vector: JsonObject, agent: String): String = buildJsonObject {
        put("type", "com.spiral.tools")
        put("state_key", agent)
        put("sender", agent)
        putJsonObject("content") {
            put("by", vector.text("by") ?: "@bob:matrix.org")
            putJsonArray("tools") {
                for (tool in vector.texts("tools")) {
                    add(buildJsonObject {
                        put("tool", tool.substringBefore(' '))
                        if (' ' in tool) put("target_language", tool.substringAfter(' '))
                    })
                }
            }
            when (val changes = vector.getValue("changes")) {
                is JsonArray -> put("changes", changes)
                else -> if (vector.text("changes") == "newer") put("changes", "of a newer shape")
            }
        }
    }.toString()

    private fun w3Words(line: ToolsRowLine, agentName: String): String {
        fun keyed(key: String, byYou: Boolean, what: String) = if (byYou) "${key}_by_you($what)" else "$key(agent, $what)"
        fun name(label: ToolLabel) = when (label.kind?.let(rules::kindWire)) {
            "call_recording" -> "recording"
            "translate" -> listOfNotNull("translate", label.language).joinToString(" ")
            else -> error("No W3 vector has $label")
        }
        return when (line) {
            is ToolsRowLine.TurnedOn -> keyed("on", line.isByYou, name(line.tool))
            is ToolsRowLine.TurnedOff -> keyed("off", line.isByYou, name(line.tool))
            is ToolsRowLine.TurnedOffBySystem -> "off_by_system(${name(line.tool)}, $agentName)"
            is ToolsRowLine.LanguageChanged -> keyed("language_changed", line.isByYou, "${line.from}, ${line.to}")
            is ToolsRowLine.Changed -> keyed("changed", line.isByYou, name(line.tool))
            is ToolsRowLine.Snapshot -> if (line.tools.isEmpty()) {
                "tools_off($agentName)"
            } else {
                "active($agentName, ${line.tools.joinToString(
                    " · ",
                    transform = ::name
                )})"
            }
            ToolsRowLine.Updated -> "updated($agentName)"
        }
    }

    private fun ToolWriteError.text() = when (this) {
        ToolWriteError.CapReached -> "screen_arm_tool_error_cap_reached"
        ToolWriteError.Duplicate -> "screen_arm_tool_error_duplicate"
        ToolWriteError.ReplacedGone -> "screen_arm_tool_error_replaced_gone"
        ToolWriteError.AiConsentRequired -> "ai_consent_required"
        ToolWriteError.DoesNotFireHere -> "screen_arm_tool_error_does_not_fire_here"
        ToolWriteError.AgentDoesNotJoinCalls -> "screen_arm_tool_error_agent_does_not_join_calls"
        ToolWriteError.Forbidden -> "screen_arm_tool_error_forbidden"
        ToolWriteError.Server -> "screen_arm_tool_error_server"
        ToolWriteError.Unknown -> "error_unknown"
    }

    private fun ToolAppliesToViewer.wire() = when (this) {
        ToolAppliesToViewer.Yes -> "yes"
        ToolAppliesToViewer.No -> "no"
        ToolAppliesToViewer.NotApplicable -> "not_applicable"
        ToolAppliesToViewer.Unknown -> "unknown"
    }

    private fun AudienceScope.tag(): String = when (this) {
        AudienceScope.Anyone -> "anyone"
        AudienceScope.OwnerOnly -> "owner_only"
        AudienceScope.NonSelfNonOwner -> "non_self_non_owner"
        is AudienceScope.SpecificSenders -> "specific_senders"
        is AudienceScope.EveryoneExcept -> "everyone_except"
        is AudienceScope.Unknown -> tag
    }

    private fun ToolFormScope.tag(): String = when (this) {
        ToolFormScope.Anyone -> "anyone"
        ToolFormScope.NonSelfNonOwner -> "non_self_non_owner"
        ToolFormScope.OwnerOnly -> "owner_only"
        ToolFormScope.SpecificSenders -> "specific_senders"
        ToolFormScope.EveryoneExcept -> "everyone_except"
    }

    private fun array(vararg parts: String?) = JsonArray(parts.map { JsonPrimitive(it) })

    /** An event of a vector: raw JSON text, an object to write as JSON, or none. */
    private fun raw(event: JsonElement): String? = when (event) {
        JsonNull -> null
        is JsonPrimitive -> event.content
        else -> event.toString()
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.texts(key: String): List<String> = (get(key) as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()

    /** A catalogue's kinds; null while it isn't read. */
    private fun JsonObject.kinds(key: String): List<String>? = (get(key) as? JsonArray)?.map { it.jsonPrimitive.content }

    private fun asset(name: String) = InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes() }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/room-tools.json"

        /** `crates/spiral-platform/tests/vectors/SHA256` at the SDK `e25081402` that Kotlin SDK spiral.17 was built from (unchanged since spiral.15). */
        const val VECTORS_SHA256 = "7db754e1c0a96d36fce45665bb0b1d6bf2ea1fc6e25d8be74b5a586feb92ad0b"
    }
}
