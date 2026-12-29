/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.agentcenter

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentArtifact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterCandidate
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterEffect
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterOwnAgent
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRequest
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRoomRead
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterUndoEnd
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentFact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinCheck
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentLimitStop
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentPause
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralAgentCenter
import io.element.android.libraries.matrix.api.spiral.agentcenter.TryAgainFacts
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceTranslationParams
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.matrix.impl.spiral.calls.RustSpiralCallRoster
import io.element.android.libraries.matrix.impl.spiral.calls.aRoster
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.SpiralCallAgentDocument
import org.matrix.rustcomponents.sdk.SpiralCallLink
import org.matrix.rustcomponents.sdk.spiralAgentStateParse
import java.security.MessageDigest

/**
 * agent-center.json (1.0.5, R8), the SDK's `crates/spiral-platform/tests/vectors`, run by iOS too: the Agent Center of a call as scripts
 * of steps, through the app's own way to Rust (`RustSpiralAgentCenters`: every argument, effect, answer and snapshot in the app's types)
 * and the SDK's Kotlin bindings, on a device. The reader and the writer below follow the SDK's `tests/agent_center.rs`.
 */
@RunWith(AndroidJUnit4::class)
class SpiralAgentCenterVectorsTest {
    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }
    private val centers = RustSpiralAgentCenters()

    @Test
    fun rustRunsEveryScriptAsAgreed() {
        val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
        val failures = cases.mapNotNull { case ->
            runCatching { run(case) }.exceptionOrNull()?.let { "${case.text("id")} «${case.text("from")}»: ${it.message}" }
        }
        assertWithMessage("${failures.size} of ${cases.size}").that(failures).isEmpty()
        // Last, so a new case is compared before a count left behind fails
        assertThat(cases).hasSize(409)
    }

    private fun run(case: JsonObject) {
        val given = case.getValue("given").jsonObject
        val center = centers.create(RoomId(given.text("room")), isConfigured = given.flag("configured") ?: true)
        center.use {
            var now = 0L
            case.getValue("steps").jsonArray.map { it.jsonObject }.forEachIndexed { index, step ->
                val what = step.getValue("do").jsonObject
                what["now"]?.let { now = it.jsonPrimitive.long }
                val done = center.perform(what, now)
                // Whatever a case names: each «Undo» that ends says how, and one that is done says so both ways
                (done as? Done.Step)?.step?.let { ended ->
                    val undone = ended.effects.filterIsInstance<AgentCenterEffect.Ended>().filter { it.action is AgentCenterAction.UndoChatTranslation }
                    check(ended.undoEnds.map { it == AgentCenterUndoEnd.Done } == undone.map { it.isDone }) { "step $index: ${ended.undoEnds} for $undone" }
                }
                val expected = step["expect"]?.jsonObject ?: return@forEachIndexed
                check(center, done, expected, at = "step $index (${what.text("op")})")
            }
        }
    }

    /** The keys [expected] names, exactly but for the snapshot's, of which only the named ones are compared. */
    private fun check(center: SpiralAgentCenter, done: Done, expected: JsonObject, at: String) {
        expected.forEach { (key, value) ->
            val step = (done as? Done.Step)?.step
            when (key) {
                "effects" -> same("$at effects", JsonArray(step!!.effects.map { JsonPrimitive(it.text()) }), value)
                "bodies" -> value.jsonObject.forEach { (ticket, body) ->
                    val request = step!!.effects.filterIsInstance<AgentCenterEffect.Request>().single { it.ticket == ticket.toLong() }.request
                    val sent = (request as? AgentCenterRequest.PutControl)?.body ?: (request as AgentCenterRequest.Attach).body
                    same("$at body $ticket", Json.parseToJsonElement(sent), body)
                }
                "used" -> same("$at used", JsonArray(step!!.usedSessions.map { JsonPrimitive(it) }), value)
                "undo_ends" -> {
                    val undone = step!!.effects.filterIsInstance<AgentCenterEffect.Ended>().mapNotNull { it.action as? AgentCenterAction.UndoChatTranslation }
                    val ends = undone.zip(step.undoEnds) { action, end -> listOf(action.agentUserId, end.name.snake()).json() }
                    same("$at undo_ends", JsonArray(ends), value)
                }
                "changed" -> same("$at changed", JsonPrimitive(step!!.snapshot != null), value)
                "next_look_at_ms" -> same("$at next_look_at_ms", JsonPrimitive(step!!.nextLookAtMs), value)
                "snapshot" -> {
                    subset("$at snapshot", center.snapshot().json(), value)
                    // The step's own snapshot is the same one
                    step?.snapshot?.let { subset("$at the step's snapshot", it.json(), value) }
                }
                "value" -> same("$at value", (done as Done.Value).value, value)
                else -> error("$at: unknown expectation $key")
            }
        }
    }

    private fun same(what: String, got: JsonElement, expected: JsonElement) = check(got == expected) { "$what: got $got, expected $expected" }

    private fun subset(what: String, got: JsonElement, expected: JsonElement) {
        when {
            got is JsonObject && expected is JsonObject -> expected.forEach { (key, value) -> subset("$what.$key", got[key] ?: JsonNull, value) }
            got is JsonArray && expected is JsonArray -> {
                check(got.size == expected.size) { "$what: got $got, expected $expected" }
                got.forEachIndexed { index, item -> subset("$what[$index]", item, expected[index]) }
            }
            else -> same(what, got, expected)
        }
    }

    private sealed interface Done {
        data class Step(val step: AgentCenterStep) : Done

        data class Value(val value: JsonElement) : Done

        data object Nothing : Done
    }

    private fun SpiralAgentCenter.perform(what: JsonObject, now: Long): Done = when (val op = what.text("op")) {
        "pocket_pair_changed" -> {
            pocketPairChanged(what.textOrNull("session") ?: "session-1", what.textsOrNull("pair"))
            Done.Nothing
        }
        "my_language_changed" -> {
            myLanguageChanged(what.text("language"))
            Done.Nothing
        }
        "stage" -> {
            val own = what.textsOrNull("roster").orEmpty()
            Done.Value(stage(RustSpiralCallRoster(aRoster(agents = own)), own, what.textOrNull("picked")).json())
        }
        "block" -> {
            val shown = what["own"]?.takeUnless { it is JsonNull }?.jsonObject
            val own = listOfNotNull(shown?.text("mxid"))
            val block = translationBlock(RustSpiralCallRoster(aRoster(agents = own)), own, shown?.shown(), what.textOrNull("picked"))
            Done.Value(JsonPrimitive(block?.name?.snake()))
        }
        "overrides" -> Done.Value(
            overrides(what.text("mxid"), now).let {
                buildJsonObject {
                    put("languages", it.languages.json())
                    put("recording", it.isRecording)
                    put("summary", it.isSummary)
                    put("conversation", it.isConversation)
                    put("leaving", it.isLeaving)
                }
            }
        )
        "switch_write_out" -> Done.Value(JsonPrimitive(switchWriteOut(what.text("session"), what.switch())))
        "start_failure" -> Done.Value(
            centers.startFailure(what.getValue("candidate").jsonObject.candidate(), what["failure"].joinFailure(), what["check"].joinCheck())
                ?.json() ?: JsonNull
        )
        else -> Done.Step(step(op, what, now))
    }

    private fun SpiralAgentCenter.step(op: String, what: JsonObject, now: Long): AgentCenterStep = when (op) {
        "reload" -> reload(now)
        "refresh_join_checks" -> refreshJoinChecks(now)
        "attach" -> attach(what.text("agent"), what.getValue("params").jsonObject.attach(), what.textOrNull("job")?.job(), now)
        "remove" -> remove(what.text("session"), now)
        "resume" -> resume(what.text("agent"), now)
        "remove_from_chat" -> removeFromChat(what.text("mxid"), now)
        "set_switch" -> setSwitch(what.text("session"), what.switch(), what.flag("enabled")!!, now)
        "set_translation" -> setTranslation(what.text("session"), what.getValue("params").jsonObject.translation(), now)
        "disable_translation" -> disableTranslation(what.text("session"), what.textOrNull("row")?.row() ?: AgentCenterRow.Translation, now)
        "undo_chat_translation" -> undoChatTranslation(what.text("mxid"), now)
        "switch_to_interpreter" -> switchToInterpreter(what.text("session"), what.textsOrNull("pair")!!, now)
        "switch_to_talk" -> switchToTalk(what.text("session"), now)
        "try_again" -> tryAgain(what.text("job").job(), what.getValue("facts").jsonObject.facts(), now)
        "settle" -> settle(
            what.getValue("documents").jsonObject.roster(
                agents = what.textsOrNull("agents").orEmpty(),
                people = what.textsOrNull("people").orEmpty(),
                link = if (what.textOrNull("link") == "up") SpiralCallLink.UP else SpiralCallLink.CONNECTING,
            ),
            now,
        )
        "clear_error" -> clearError()
        "look" -> look(now)
        "stop" -> stop()
        "answer" -> answer(what.getValue("ticket").jsonPrimitive.long, what.answer(), now)
        else -> error("unknown op $op")
    }

    private companion object {
        const val VECTORS = "vectors/agent-center.json"

        // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a, which Kotlin SDK 26.12.17-spiral.19 was built from
        const val VECTORS_SHA256 = "f1d98e8ff164b8dd449a63813c2e1a6a9c60a6c710384858cbc1081584abb155"
    }
}

private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

// What a script says, as the app's types

private fun JsonObject.textOrNull(key: String): String? = get(key)?.jsonPrimitive?.contentOrNull
private fun JsonObject.text(key: String): String = checkNotNull(textOrNull(key)) { "$this has no $key" }
private fun JsonObject.flag(key: String): Boolean? = get(key)?.jsonPrimitive?.booleanOrNull
private fun JsonObject.textsOrNull(key: String): List<String>? = (get(key) as? JsonArray)?.map { it.jsonPrimitive.content }

private inline fun <reified T : Enum<T>> String.named(): T = enumValues<T>().single { it.name.snake() == this }
private fun JsonObject.switch(): VoiceSwitch = text("control").named()
private fun String.job(): AssistantJob = named()
private fun String.row(): AgentCenterRow = named()

/** Agents' documents by their Matrix user IDs, and who else is in the call: [people] as the call has them, agents and me among them. */
private fun JsonObject.roster(agents: List<String>, people: List<String>, link: SpiralCallLink) = RustSpiralCallRoster(
    aRoster(
        link = link,
        agents = agents,
        documents = map { (userId, document) -> SpiralCallAgentDocument(userId, checkNotNull(spiralAgentStateParse(document.toString()))) },
        speakers = people,
    )
)

private fun JsonObject.translation(): VoiceTranslationParams =
    textOrNull("for")?.let(VoiceTranslationParams::ForLanguage) ?: VoiceTranslationParams.Pocket(textsOrNull("pocket")!!)

private fun JsonObject.attach() = AgentCenterAttach(
    translation = get("translation")?.takeUnless { it is JsonNull }?.jsonObject?.translation(),
    isRecording = flag("recording") ?: false,
    isSummary = flag("summary") ?: false,
    isConversation = flag("conversation") ?: false,
)

private fun JsonObject.facts() = TryAgainFacts(
    isTranslationOn = flag("translation") ?: false,
    isSummaryOn = flag("summary") ?: false,
    isRecordingOn = flag("recording") ?: false,
    isTalking = flag("talking") ?: false,
    ownLanguage = textOrNull("own_language"),
    myLanguage = textOrNull("my_language") ?: "en",
)

private fun JsonObject.answer(): AgentCenterAnswer = when {
    get("http") is JsonArray -> getValue("http").jsonArray.let { http ->
        val body = when (val body = http.getOrNull(1)) {
            null, JsonNull -> ""
            is JsonPrimitive -> if (body.isString) body.content else body.toString()
            else -> body.toString()
        }
        AgentCenterAnswer.Http(http[0].jsonPrimitive.int, body, retryAfterS = http.getOrNull(2)?.jsonPrimitive?.int)
    }
    "own_agents" in this -> AgentCenterAnswer.OwnAgents((get("own_agents") as? JsonArray)?.map { it.jsonObject.ownAgent() })
    "catalog" in this -> AgentCenterAnswer.Catalog(
        (get("catalog") as? JsonArray)?.map { VoiceLanguage(it.jsonArray[0].jsonPrimitive.content, it.jsonArray[1].jsonPrimitive.content) }
    )
    "room" in this -> AgentCenterAnswer.Room(
        (getValue("room") as? JsonObject)?.let { AgentCenterRoomRead(it.textsOrNull("members")!!, it.flag("can_kick") ?: false) }
    )
    "done" in this -> AgentCenterAnswer.Done(getValue("done").jsonPrimitive.boolean)
    "kick" in this -> getValue("kick").jsonObject.let { kick ->
        val membership = kick.textOrNull("membership")?.let { name -> RoomMembershipState.entries.single { it.name.lowercase() == name } }
        AgentCenterAnswer.Kick(kick.flag("ok")!!, membership)
    }
    "resumed" in this -> AgentCenterAnswer.Resumed(getValue("resumed").jsonPrimitive.boolean)
    flag("cancelled") == true -> AgentCenterAnswer.Cancelled
    else -> error("unknown answer $this")
}

private fun JsonObject.ownAgent() = AgentCenterOwnAgent(
    id = text("id"),
    userId = text("mxid"),
    displayName = textOrNull("name").orEmpty(),
    avatarUrl = textOrNull("avatar"),
    lifecycleState = textOrNull("state") ?: "active",
)

private fun JsonObject.shown(): AgentShown {
    val languages = textsOrNull("languages").orEmpty()
    return AgentShown(
        presence = AgentShown.Presence.Present,
        event = AgentShown.Event.Idle(role = null, languages = languages),
        languages = languages,
        style = null,
        isRecording = false,
        isSummaryArmed = false,
        isConversationActive = flag("talking") ?: false,
        isPaused = false,
        isStandby = false,
        isAiring = false,
        isTranslating = languages.isNotEmpty(),
    )
}

private fun JsonObject.candidate() = AgentCenterCandidate(
    id = text("id"),
    userId = text("mxid"),
    displayName = textOrNull("name").orEmpty(),
    avatarUrl = null,
    isRoomMember = flag("member") ?: false,
    isPaused = flag("paused") ?: false,
)

private fun JsonElement?.pause(): AgentPause? = when (this) {
    null, JsonNull -> null
    is JsonObject -> AgentPause.Until(getValue("until").jsonPrimitive.long)
    else -> AgentPause.UntilChanged.also { check(jsonPrimitive.content == "until_changed") }
}

private val joinFailures = listOf(
    AgentJoinFailure.Paused,
    AgentJoinFailure.AiConsentOwner,
    AgentJoinFailure.AiConsentRoom,
    AgentJoinFailure.AskToJoin,
    AgentJoinFailure.BudgetReached,
    AgentJoinFailure.CannotJoinCalls,
    AgentJoinFailure.Failed,
    AgentJoinFailure.NeedsUpdate,
)

private fun JsonElement?.joinFailure(): AgentJoinFailure? = when (this) {
    null, JsonNull -> null
    is JsonObject -> getValue("category_paused").jsonObject.let { AgentJoinFailure.CategoryPaused(it.text("category"), it["pause"].pause()) }
    else -> joinFailures.single { it.toString().snake() == jsonPrimitive.content }
}

private val joinChecks = listOf(
    AgentJoinCheck.Ok,
    AgentJoinCheck.Paused,
    AgentJoinCheck.AiConsentOwner,
    AgentJoinCheck.AskToJoin,
    AgentJoinCheck.AiConsentRoom,
    AgentJoinCheck.BudgetReached,
    AgentJoinCheck.Unknown,
)

private fun JsonElement?.joinCheck(): AgentJoinCheck? = when (this) {
    null, JsonNull -> null
    is JsonObject -> AgentJoinCheck.CategoryPaused(getValue("category_paused").pause())
    else -> joinChecks.single { it.toString().snake() == jsonPrimitive.content }
}

// What the app's types say, as the scripts write it

/** `AiConsentOwner` as `ai_consent_owner`: a case's name, or a `data object`'s. */
private fun String.snake(): String = replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

private fun List<String>?.json(): JsonElement = this?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull

private fun AgentCenterRequest.text(): String = when (this) {
    AgentCenterRequest.ListSessions -> "list_sessions"
    is AgentCenterRequest.ReadControls -> "read_controls:$sessionId"
    is AgentCenterRequest.PutControl -> "put_control:$sessionId:$control"
    is AgentCenterRequest.ReadProgress -> "read_progress:$sessionId"
    is AgentCenterRequest.JoinCheck -> "join_check:$agentId"
    is AgentCenterRequest.Attach -> "attach:$agentId"
    is AgentCenterRequest.End -> "end:$sessionId"
    is AgentCenterRequest.ReadUsage -> "read_usage:$agentId"
    AgentCenterRequest.ListOwnAgents -> "list_own_agents"
    AgentCenterRequest.ReadCatalog -> "read_catalog"
    is AgentCenterRequest.Resume -> "resume:$agentId"
}

private fun AgentCenterAction.text(): String = when (this) {
    AgentCenterAction.Reload -> "reload"
    AgentCenterAction.JoinChecks -> "join_checks"
    is AgentCenterAction.Attach -> "attach:$agentId"
    is AgentCenterAction.Remove -> "remove:$sessionId"
    is AgentCenterAction.Resume -> "resume:$agentId"
    is AgentCenterAction.RemoveFromChat -> "remove_from_chat:$agentUserId"
    is AgentCenterAction.Switch -> "switch:$sessionId:${control.name.snake()}"
    is AgentCenterAction.Translation -> "translation:$sessionId"
    is AgentCenterAction.PocketSwitch -> "pocket:$sessionId"
    is AgentCenterAction.UndoChatTranslation -> "undo:$agentUserId"
}

private fun AgentCenterEffect.text(): String = when (this) {
    is AgentCenterEffect.Request -> "request:$ticket:${request.text()}"
    is AgentCenterEffect.Cancel -> "cancel:$ticket"
    is AgentCenterEffect.Invite -> "invite:$ticket:$agentUserId"
    is AgentCenterEffect.Kick -> "kick:$ticket:$agentUserId"
    is AgentCenterEffect.ReadRoom -> "read_room:$ticket"
    is AgentCenterEffect.RefreshTranslationFacts -> "facts:$ticket"
    is AgentCenterEffect.MoveTranslationToMyLanguage -> "move:$sessionId:$language"
    is AgentCenterEffect.ToggleJob -> "toggle:${job.name.snake()}"
    is AgentCenterEffect.Ended -> "ended:${action.text()}:$isDone"
}

private fun AgentPause?.json(): JsonElement = when (this) {
    null -> JsonNull
    is AgentPause.Until -> buildJsonObject { put("until", atEpochMs) }
    AgentPause.UntilChanged -> JsonPrimitive("until_changed")
}

private fun AgentArtifact.json() = buildJsonObject {
    put("enabled", isEnabled)
    put("stopped", isStopped)
    put("revision", revision)
    put(
        "delivery",
        when (val delivery = delivery) {
            is AgentDelivery.Delivered -> buildJsonObject { put("delivered", delivery.target) }
            AgentDelivery.NotArmed,
            AgentDelivery.Pending,
            AgentDelivery.Failed -> JsonPrimitive(delivery.toString().snake())
        }
    )
}

private fun AgentCenterSession.json() = buildJsonObject {
    put("id", sessionId)
    put("agent", agentUserId)
    put("ending", isEnding)
    put("read", isControlsRead)
    put("recording", recording.json())
    put("summary", summary.json())
    put(
        "translation",
        buildJsonObject {
            put("revision", translation.revision)
            put("source", translation.source?.name?.snake())
            put("style", translation.style?.name?.snake())
            put("for_language", translation.forLanguage)
            put("pocket", translation.pocket.json())
            put("lanes", JsonArray(translation.lanes.map { listOf(it.speaker, it.input, it.language).json() }))
            put("on", translation.isOn)
            put("standby", translation.isStandby)
            put("syncing", translation.isSyncing)
            put("stopped_reason", translation.stoppedReason?.name?.snake())
            put("pause", translation.pause.json())
            put("languages", translation.languages.json())
        }
    )
    put(
        "conversation",
        buildJsonObject {
            put("available", conversation.isAvailable)
            put("revision", conversation.revision)
        }
    )
}

private fun AgentCenterError.json(): JsonElement = when (this) {
    is AgentCenterError.Rejected -> buildJsonObject { put("rejected", detail) }
    is AgentCenterError.ConversationRefused -> buildJsonObject { put("conversation_refused", detail) }
    is AgentCenterError.TranslationPaused -> buildJsonObject {
        put(
            "translation_paused",
            buildJsonObject {
                put("reason", reason.name.snake())
                put("until", pauseUntilEpochMs)
            }
        )
    }
    AgentCenterError.Conflict,
    AgentCenterError.Gone,
    AgentCenterError.AgentLeft,
    AgentCenterError.AgentPaused,
    AgentCenterError.Unavailable -> JsonPrimitive(toString().snake())
}

private fun AgentCenterErrorScope.json(): JsonElement = when (this) {
    is AgentCenterErrorScope.Session -> buildJsonObject {
        put("session", sessionId)
        put("row", row.name.snake())
    }
    is AgentCenterErrorScope.Agent -> buildJsonObject { put("agent", agentId) }
    is AgentCenterErrorScope.Foreign -> buildJsonObject { put("foreign", agentUserId) }
    AgentCenterErrorScope.Global -> JsonPrimitive("global")
}

private fun AgentJoinCheck.json(): JsonElement = when (this) {
    is AgentJoinCheck.CategoryPaused -> buildJsonObject { put("category_paused", pause.json()) }
    else -> JsonPrimitive(toString().snake())
}

private fun AgentJoinFailure.json(): JsonElement = when (this) {
    is AgentJoinFailure.CategoryPaused -> buildJsonObject {
        put(
            "category_paused",
            buildJsonObject {
                put("category", category)
                put("pause", pause.json())
            }
        )
    }
    else -> JsonPrimitive(toString().snake())
}

private fun AgentLimitStop.json(): JsonElement = when (this) {
    is AgentLimitStop.LimitReached -> buildJsonObject { put("limit_reached", buildJsonObject { put("weekly", isWeekly) }) }
    is AgentLimitStop.CategoryPaused -> buildJsonObject {
        put(
            "category_paused",
            buildJsonObject {
                put("category", category)
                put("until", untilEpochMs)
            }
        )
    }
}

private fun AgentFact.text(): String {
    fun Boolean.word() = if (this) "on" else "off"
    return when (this) {
        is AgentFact.Recording -> "recording:${isOn.word()}"
        is AgentFact.Summary -> "summary:${isOn.word()}"
        is AgentFact.Conversation -> "conversation:${isOn.word()}"
        is AgentFact.Translation -> "translation:${languages.joinToString(",")}"
        AgentFact.Leaving -> "leaving"
    }
}

private fun OwnAssistantStage.json(): JsonElement = when (this) {
    is OwnAssistantStage.InCall -> buildJsonObject { put("in_call", agentUserId) }
    is OwnAssistantStage.Joining -> buildJsonObject {
        put("joining", agentUserId)
        put("session", sessionId)
    }
    is OwnAssistantStage.NotInCall -> buildJsonObject { put("not_in_call", agentId) }
    OwnAssistantStage.Loading,
    OwnAssistantStage.Unavailable,
    OwnAssistantStage.NoAssistant -> JsonPrimitive(toString().snake())
}

private fun AgentCenterSnapshot.json(): JsonObject = buildJsonObject {
    put("configured", isConfigured)
    put("available", isAvailable)
    put("loading", isLoading)
    put("finished_read", hasFinishedRead)
    put("sessions", JsonArray(sessions.map { it.json() }))
    put(
        "candidates",
        buildJsonArray {
            candidates.forEach {
                add(
                    buildJsonObject {
                        put("id", it.id)
                        put("mxid", it.userId)
                        put("name", it.displayName)
                        put("avatar", it.avatarUrl)
                        put("member", it.isRoomMember)
                        put("paused", it.isPaused)
                    }
                )
            }
        }
    )
    put("languages", JsonArray(availableLanguages.map { listOf(it.code, it.displayName).json() }))
    put("error", lastError?.json() ?: JsonNull)
    put("scope", lastErrorScope.json())
    put("own_agents", ownAgentUserIds.json())
    put("own_agents_read", isOwnAgentsRead)
    put("join_checks", JsonObject(joinChecks.mapValues { it.value.json() }))
    put("join_checks_asked", joinChecksAsked.json())
    put("checking_joins", isCheckingJoins)
    put("join_failures", JsonObject(joinFailures.mapValues { it.value.json() }))
    put("join_started", JsonObject(joinStartedAtMs.mapValues { JsonPrimitive(it.value) }))
    put("accepted", acceptedAttaches.json())
    put("can_kick", canRemoveOthersFromChat)
    put("limit", limitStop?.json() ?: JsonNull)
    put(
        "owner_writes",
        buildJsonArray {
            ownerWrites.forEach {
                add(
                    buildJsonObject {
                        put("agent", it.agentUserId)
                        put("fact", it.fact.text())
                        put("expires", it.expiresAtMs)
                    }
                )
            }
        }
    )
    put(
        "recording_refusal",
        recordingRefusal?.let {
            buildJsonObject {
                put("agent", it.agentUserId)
                put("owner", it.ownerUserId)
                put("at", it.atMs)
            }
        } ?: JsonNull
    )
    put("in_flight", JsonArray(actionsInFlight.map { JsonPrimitive(it.text()) }))
    put("switching", switchingJob?.name?.snake())
}
