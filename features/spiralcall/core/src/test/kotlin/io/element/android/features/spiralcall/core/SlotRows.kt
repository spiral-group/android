/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** The calls of a vector file's `calls`, by their key. */
internal fun callsOf(file: JsonObject): Map<String, CallRef> = file.getValue("calls").jsonObject.mapValues { (_, v) ->
    val o = v.jsonObject
    CallRef(o["id"].text!!, o["sessionId"].text!!, o["roomId"].text!!, o["ringEventId"].text)
}

/**
 * A slot row of a vector file (`call-lifecycle-vectors.json`'s `slots`, `ring-spend-vectors.json`'s `rows`): `given` runs
 * first, then `events`, and what they did is checked against the row's `slots`, `ringingId`, `effects`, `last`,
 * `lastEffects` and `only`. Null when the row passes, else what was wrong.
 */
internal class SlotRows(private val calls: Map<String, CallRef>) {
    fun failure(row: JsonObject): String? {
        val name = row["name"].text!!
        val (slots, effects) = runTimedSlots(start(row), row["events"].texts.map(::slotEvent))
        val tokens = effects.map(::token)
        val wrong = buildList {
            row["slots"]?.let { want -> slotsOf(want.jsonObject).let { if (slots.view != it.view) add("slots ${slots.view}, want ${it.view}") } }
            row["ringingId"].text?.let { if (slots.ringing?.id != it) add("ringing ${slots.ringing?.id}, want $it") }
            row["effects"]?.let { if (tokens != it.texts) add("effects $tokens, want ${it.texts}") }
            row["last"].text?.let { if (tokens.lastOrNull() != it) add("last ${tokens.lastOrNull()}, want $it") }
            row["lastEffects"]?.let { want ->
                val tail = tokens.takeLast(want.texts.size)
                if (tail != want.texts) add("last effects $tail, want ${want.texts}")
            }
            row["only"]?.let { only(it, tokens)?.let(::add) }
        }
        return wrong.takeIf { it.isNotEmpty() }?.let { "$name: ${it.joinToString("; ")} (effects $tokens)" }
    }

    private fun start(row: JsonObject): Slots {
        val start = row["start"]?.let { slotsOf(it.jsonObject) } ?: Slots()
        return runTimedSlots(start, row["given"].texts.map(::slotEvent)).first
    }

    private fun slotsOf(o: JsonObject) = Slots(
        ringing = o["ringing"].text?.let(calls::getValue),
        accepted = o["accepted"].text?.let(calls::getValue),
        active = o["active"].text?.let(calls::getValue),
        held = o["held"].text?.let(calls::getValue),
        ending = o["ending"].texts.toSet(),
    )

    /** "stopping a !A @11000": the event, when it came (0 without an `@`), and the rooms read without a call then (`!A`). */
    private fun slotEvent(token: String): TimedSlotEvent {
        val all = token.split(' ')
        val atMs = all.last().takeIf { it.startsWith('@') }?.drop(1)?.toLong() ?: 0L
        val noCall = all.filter { it.startsWith('!') }.toSet()
        return TimedSlotEvent(slotEventAt(all.filterNot { it.startsWith('@') || it.startsWith('!') }), atMs, noCall)
    }

    private fun slotEventAt(words: List<String>): SlotEvent {
        return when (words[0]) {
            "ring" -> SlotEvent.Ring(calls.getValue(words[1]), words.getOrNull(2)?.toLong() ?: 30_000L)
            "ringEnded" -> SlotEvent.RingEnded(words[1], RingOver.valueOf(constant(words[2])))
            "answer" -> SlotEvent.Answer(words[1])
            "answerGivenUp" -> SlotEvent.AnswerGivenUp(words[1])
            "register" -> SlotEvent.Register(calls.getValue(words[1]), activeCanBeHeld = words.getOrNull(2) != "unholdable")
            "swap" -> SlotEvent.Swap(activeCanBeHeld = words.getOrNull(1) != "unholdable")
            "stopping" -> SlotEvent.Stopping(words[1])
            "ended" -> SlotEvent.Ended(words[1])
            "endAll" -> SlotEvent.EndAll
            "tick" -> SlotEvent.Tick
            else -> error("unknown slot event $words")
        }
    }
}

/** A row's `only`: the effects of one type, in order. */
internal fun only(spec: JsonElement, tokens: List<String>): String? {
    val type = spec.jsonObject["type"].text!!
    val want = spec.jsonObject["effects"].texts
    val got = tokens.filter { it == type || it.startsWith("$type:") || it.startsWith("$type ") }
    return if (got != want) "$type effects $got, want $want" else null
}
