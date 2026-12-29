/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.contacts

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.spiral.contacts.ContactStoreChange
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneBookEntry
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupRound
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStart
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStep
import io.element.android.libraries.matrix.api.spiral.contacts.StoredContactMatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.SpiralContactProfileAnswer
import org.matrix.rustcomponents.sdk.spiralContactMatchStays
import org.matrix.rustcomponents.sdk.spiralContactProfilesToCheck
import java.security.MessageDigest

/**
 * phone-lookup.json (1.0.5), the SDK's `crates/spiral-platform/tests/vectors`, as its `tests/phone_lookup.rs` runs them: through the app's
 * own types ([RustSpiralPhoneLookupRules]) and the SDK's Kotlin bindings, on a device. Every number and person in it is made up.
 */
@RunWith(AndroidJUnit4::class)
class SpiralPhoneLookupVectorsTest {
    private val rules = RustSpiralPhoneLookupRules()

    private val cases: List<JsonObject> by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    }

    @Test
    fun rustGivesEveryCaseTheAgreedAnswer() {
        val areas = mapOf<String, Pair<Int, (JsonObject) -> String?>>(
            "hash" to (5 to ::hash),
            "e164" to (18 to { case -> differs(JsonPrimitive(rules.isE164(case.text("number"))), case["is_e164"]) }),
            "failure" to (27 to { case -> differs(rules.failure(answer(case.getValue("answer")))?.json() ?: JsonNull, case["failure"]) }),
            "refusal" to (13 to { case -> differs(rules.refusal(answer(case.getValue("status")))?.json() ?: JsonNull, case["refusal"]) }),
            "round" to (58 to { case -> Rounds().run(case) }),
            "rounds" to (56 to ::rounds),
            "profile" to (9 to { case -> differs(JsonPrimitive(spiralContactMatchStays(profile(case.getValue("answer")))), case["stays"]) }),
            "people" to (2 to ::people),
        )
        val failures = areas.flatMap { (name, area) ->
            val (count, run) = area
            val own = cases.filter { it.text("area") == name }
            assertWithMessage("$name: the count").that(own).hasSize(count)
            own.mapNotNull { case -> run(case)?.let { "${case.text("id")} (${case.text("from")}): $it" } }
        }
        assertWithMessage("a case is in an area no test runs").that(areas.values.sumOf { it.first }).isEqualTo(cases.size)
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }

    /** What reaches a log or a crash report: counts, never a number, a hash or a person. */
    @Test
    fun nothingOfThePhoneBookIsPrinted() {
        val hash = "PD9EcajCnThpdwiiNjxGkgkJyMIqwHd5U8ac2CqT8Wk"
        val printed = StringBuilder()
        fun <T> T.print(): T = also { printed.append(it).append('\n') }
        rules.round(aStart().print()).use { round ->
            round.start().print()
            round.status(status().print()).print()
            val entries = listOf(PhoneBookEntry(0, "+380501234567"), PhoneBookEntry(1, "+380501234567")).print()
            val stored = listOf(StoredContactMatch("stored-id", 0, "+380501234567", "@olena:spiral.md")).print()
            assertThat(round.book(entries, stored, cursor = null).print()).isEqualTo(PhoneLookupStep.Lookup(1, listOf(hash)))
            val found = PhoneLookupAnswer.Http(
                200,
                """{"matches":[{"hash":"$hash","user_id":"@olena:spiral.md"}],"remaining_today":2999,"resets_at":"2026-12-22T00:00:00Z"}""",
            )
            val done = round.answer(1, found.print()).print() as PhoneLookupStep.Done
            val write = done.outcome.store.print() as ContactStoreChange.Write
            assertThat(write.keep).containsExactly("stored-id")
            assertThat(write.cursor).isEqualTo(hash)
            write.add.print()
            ContactStoreChange.Remember(write.memory).print()
            aStart(memory = write.memory, lastStatus = found).print()
            // Its secret, and the marks of the numbers
            val kept = Json.parseToJsonElement(write.memory).jsonObject
            listOf("secret", "asked").forEach { assertThat(printed.toString()).doesNotContain(kept.text(it)) }
            assertThat(write.memory).doesNotContain(hash)
        }
        listOf("380", "PD9E", "olena", "stored-id").forEach { assertWithMessage(printed.toString()).that(printed.contains(it)).isFalse() }
    }

    /** A hash is read off a round of one number, as the vectors say. */
    private fun hash(case: JsonObject): String? = rules.round(aStart()).use { round ->
        round.start()
        round.status(status())
        val step = round.book(listOf(PhoneBookEntry(0, case.text("number"))), emptyList(), cursor = null)
        differs(strings((step as PhoneLookupStep.Lookup).hashes), JsonArray(listOf(case.getValue("hash"))))
    }

    /** Rounds one after another, each with the memory that the ones before it left, unless its `given` has one. */
    private fun people(case: JsonObject): String? =
        differs(strings(spiralContactProfilesToCheck(case.getValue("user_ids").jsonArray.map { it.string() })), case["people"])

    private fun rounds(case: JsonObject): String? {
        val rounds = Rounds()
        case.getValue("rounds").jsonArray.forEachIndexed { index, round -> rounds.run(round.jsonObject)?.let { return "round $index, $it" } }
        return null
    }

    private inner class Rounds {
        /**
         * A memory that nothing is in yet, with the secret that the SDK's own runner has: two numbers in thousands may share a mark, and which do
         * is up to the secret, which the SDK makes at random where there is no memory.
         */
        private var memory: String? = FRESH_MEMORY

        fun run(case: JsonObject): String? {
            rules.round(start(case.getValue("given").jsonObject)).use { round ->
                case.getValue("steps").jsonArray.forEachIndexed { index, element ->
                    val step = element.jsonObject
                    val expected = step.getValue("expect")
                    val got = round.call(step.getValue("do"))
                    if (got is PhoneLookupStep.Done) keep(got.outcome.store)
                    step["memory"]?.let { wanted -> differs(kept(), wanted)?.let { return "step $index, memory: $it" } }
                    differs(sorted(got?.json(expected) ?: JsonNull), sorted(expected))?.let { return "step $index: $it" }
                }
            }
            return null
        }

        /** Refreshed by hand unless [given] says more. */
        private fun start(given: JsonObject) = PhoneLookupStart(
            canReadContacts = given["can_read_contacts"]?.jsonPrimitive?.booleanOrNull ?: true,
            reason = when (val reason = given["reason"]?.stringOrNull()) {
                "opened" -> PhoneLookupReason.Opened
                null, "refreshed" -> PhoneLookupReason.Refreshed
                "book_changed" -> PhoneLookupReason.BookChanged
                else -> error("a reason the vectors don't define: $reason")
            },
            nowMs = given["now"]?.jsonPrimitive?.longOrNull ?: NOW,
            memory = given["memory"]?.stringOrNull() ?: memory,
            lastStatus = given["last_status"]?.takeUnless { it is JsonNull }?.let(::answer),
        )

        private fun keep(change: ContactStoreChange) {
            when (change) {
                ContactStoreChange.Leave -> Unit
                ContactStoreChange.Empty -> memory = FRESH_MEMORY
                is ContactStoreChange.Remember -> memory = change.memory
                is ContactStoreChange.Write -> memory = change.memory
            }
        }

        /** What the vectors name of the memory; its marks are three bytes each, in base64. */
        private fun kept(): JsonElement {
            val kept = Json.parseToJsonElement(checkNotNull(memory)).jsonObject
            val counts = listOf("asked", "waiting").associateWith { JsonPrimitive(kept.text(it).length / 4) }
            return JsonObject(listOf("at", "spent_until", "paused_until", "region").associateWith { kept[it] ?: JsonNull } + counts)
        }
    }

    private fun aStart(memory: String? = null, lastStatus: PhoneLookupAnswer? = null) =
        PhoneLookupStart(canReadContacts = true, PhoneLookupReason.Refreshed, NOW, memory, lastStatus)

    private fun PhoneLookupRound.call(what: JsonElement): PhoneLookupStep? {
        if (what is JsonPrimitive) {
            return when (what.content) {
                "start" -> start()
                "book_unreadable" -> bookUnreadable()
                else -> error("a call the vectors don't define: $what")
            }
        }
        val call = what.jsonObject
        call["status"]?.let { return status(answer(it)) }
        call["answer"]?.let { return answer(call.getValue("batch").jsonPrimitive.int, answer(it)) }
        val book = call.getValue("book").jsonObject
        val entries = when (val entries = book.getValue("entries")) {
            is JsonArray -> entries.map { PhoneBookEntry(it.jsonArray[0].jsonPrimitive.int, it.jsonArray[1].string()) }
            else -> {
                val many = entries.jsonObject
                val digits = many.getValue("digits").jsonPrimitive.int
                List(many.getValue("count").jsonPrimitive.int) { PhoneBookEntry(it, many.text("prefix") + it.toString().padStart(digits, '0')) }
            }
        }
        val stored = book.getValue("stored").jsonArray.map { it.jsonObject }.map {
            StoredContactMatch(it.text("id"), it["contact"]?.jsonPrimitive?.intOrNull, it.text("number"), it.text("user_id"))
        }
        return book(entries, stored, book["cursor"]?.stringOrNull())
    }

    /** The step in the vectors' words; a batch in the ones [expected] uses. */
    private fun PhoneLookupStep.json(expected: JsonElement): JsonElement = when (this) {
        PhoneLookupStep.ReadStatus -> JsonPrimitive("read_status")
        is PhoneLookupStep.ReadBook -> one("read_book", one("region", JsonPrimitive(region)))
        is PhoneLookupStep.Lookup -> {
            val isCounted = "count" in (expected as? JsonObject)?.get("lookup")?.jsonObject.orEmpty()
            one(
                "lookup",
                if (isCounted) {
                    JsonObject(
                        mapOf(
                            "batch" to JsonPrimitive(batch),
                            "count" to JsonPrimitive(hashes.size),
                            "first" to JsonPrimitive(hashes.first()),
                            "last" to JsonPrimitive(hashes.last()),
                        )
                    )
                } else {
                    JsonObject(mapOf("batch" to JsonPrimitive(batch), "hashes" to strings(hashes)))
                },
            )
        }
        is PhoneLookupStep.Done -> one(
            "done",
            JsonObject(mapOf("result" to outcome.result.json(), "store" to outcome.store.json(), "check_profiles" to strings(outcome.checkProfiles))),
        )
    }

    private fun PhoneLookupResult.json(): JsonElement = when (this) {
        is PhoneLookupResult.Matched -> one(
            "matched",
            JsonObject(mapOf("not_asked" to JsonPrimitive(notAsked), "resets_at_ms" to JsonPrimitive(resetsAt?.toEpochMilliseconds()))),
        )
        PhoneLookupResult.NothingToAsk -> JsonPrimitive("nothing_to_ask")
        PhoneLookupResult.NoContactsPermission -> JsonPrimitive("no_contacts_permission")
        PhoneLookupResult.NumberRequired -> JsonPrimitive("number_required")
        PhoneLookupResult.Unavailable -> JsonPrimitive("unavailable")
        PhoneLookupResult.NotForThisAccount -> JsonPrimitive("not_for_this_account")
        PhoneLookupResult.BookUnreadable -> JsonPrimitive("book_unreadable")
        is PhoneLookupResult.Failed -> one("failed", failure.json())
    }

    private fun ContactStoreChange.json(): JsonElement = when (this) {
        ContactStoreChange.Leave -> JsonPrimitive("leave")
        ContactStoreChange.Empty -> JsonPrimitive("empty")
        is ContactStoreChange.Remember -> JsonPrimitive("remember")
        is ContactStoreChange.Write -> one(
            "write",
            JsonObject(
                mapOf(
                    "cursor" to JsonPrimitive(cursor),
                    "keep" to strings(keep),
                    "add" to JsonArray(add.map { JsonArray(listOf(JsonPrimitive(it.entry), JsonPrimitive(it.userId))) }),
                )
            ),
        )
    }

    private fun PhoneLookupFailure.json(): JsonElement = when (this) {
        PhoneLookupFailure.Unavailable -> JsonPrimitive("unavailable")
        PhoneLookupFailure.NumberRequired -> JsonPrimitive("number_required")
        PhoneLookupFailure.NotForThisAccount -> JsonPrimitive("not_for_this_account")
        is PhoneLookupFailure.QuotaReached -> one(
            "quota_reached",
            JsonObject(mapOf("remaining" to JsonPrimitive(remaining), "resets_at_ms" to JsonPrimitive(resetsAt?.toEpochMilliseconds()))),
        )
        PhoneLookupFailure.BatchTooLarge -> JsonPrimitive("batch_too_large")
        PhoneLookupFailure.InvalidRequest -> JsonPrimitive("invalid_request")
        PhoneLookupFailure.Unauthorized -> JsonPrimitive("unauthorized")
        is PhoneLookupFailure.Network -> one("network", one("may_have_been_sent", JsonPrimitive(mayHaveBeenSent)))
        is PhoneLookupFailure.Server -> one("server", JsonPrimitive(status))
    }

    private fun answer(answer: JsonElement): PhoneLookupAnswer {
        if (answer is JsonPrimitive) {
            return when (answer.content) {
                "not_sent" -> PhoneLookupAnswer.NotSent
                "no_platform" -> PhoneLookupAnswer.NoPlatform
                else -> error("an answer the vectors don't define: $answer")
            }
        }
        answer.jsonObject["http"]?.jsonArray?.let { http ->
            val body = http[1]
            return PhoneLookupAnswer.Http(http[0].jsonPrimitive.int, body.stringOrNull() ?: body.toString(), http.getOrNull(2)?.jsonPrimitive?.int)
        }
        return PhoneLookupAnswer.NoAnswer(answer.jsonObject.getValue("no_answer").jsonObject.getValue("may_have_been_sent").jsonPrimitive.boolean)
    }

    private fun profile(answer: JsonElement): SpiralContactProfileAnswer = when {
        answer is JsonObject -> SpiralContactProfileAnswer.Refused(answer.text("refused"))
        answer.string() == "found" -> SpiralContactProfileAnswer.Found
        answer.string() == "no_answer" -> SpiralContactProfileAnswer.NoAnswer
        else -> error("an answer the vectors don't define: $answer")
    }

    /** What the store gets, and whose profiles are read, in one order. */
    private fun sorted(step: JsonElement): JsonElement = when (step) {
        is JsonObject -> JsonObject(
            step.mapValues { (key, value) ->
                if (key in ANY_ORDER && value is JsonArray) JsonArray(value.sortedBy { it.toString() }) else sorted(value)
            }
        )
        else -> step
    }

    private fun status() = PhoneLookupAnswer.Http(
        200,
        """{"available":true,"phone":{"region":"UA"},"lookup":{"allowed":true,"remaining_today":3000,"resets_at":"2026-12-22T00:00:00Z"}}""",
    )

    private fun differs(got: JsonElement, expected: JsonElement?): String? = if (got == expected) null else "got $got, expected $expected"

    private fun one(key: String, value: JsonElement) = JsonObject(mapOf(key to value))

    private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

    private fun JsonObject.text(key: String): String = getValue(key).string()

    private fun JsonElement.string(): String = checkNotNull(stringOrNull()) { "$this is no text" }

    private fun JsonElement.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private companion object {
        const val VECTORS = "vectors/phone-lookup.json"

        // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a, which Kotlin SDK 26.12.17-spiral.19 was built from
        const val VECTORS_SHA256 = "dc46758f7a0a4cf1a53ae9bfda27af7f28f7f1177e464c7eca058ca63a959ef3"

        const val FRESH_MEMORY =
            """{"v":1,"secret":"BwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwc","at":null,"spent_until":null,"paused_until":null,"region":null,"asked":"","waiting":""}"""

        /** When a round is that names no time. */
        const val NOW = 1_797_800_000_000L

        val ANY_ORDER = setOf("keep", "add", "check_profiles")
    }
}
