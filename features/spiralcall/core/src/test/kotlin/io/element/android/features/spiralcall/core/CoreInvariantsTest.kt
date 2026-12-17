/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.lang.reflect.Modifier
import java.util.Random

/**
 * What makes the core a core: it reads no clock, no randomness and no environment, performs nothing, and holds no
 * mutable state. Time comes in as an input, effects go out as values. The mutable collection interfaces Kotlin erases
 * to `java.util.Map` are checked on the sources by Konsist (`KonsistSpiralCallCoreTest`).
 */
class CoreInvariantsTest {
    private val root = File(Lifecycle::class.java.protectionDomain.codeSource.location.toURI())

    /** The module's compiled classes, read from the folder [Lifecycle] was loaded from. */
    private val classFiles: List<File> by lazy {
        check(root.isDirectory) { "The core's classes aren't a folder: $root" }
        root.walk().filter { it.isFile && it.extension == "class" }.toList()
    }

    @Test
    fun `the core reads no clock, no randomness, no environment and performs nothing`() {
        assertWithMessage("classes").that(classFiles).isNotEmpty()
        val found = classFiles.flatMap { file ->
            val pool = ConstantPool.read(file)
            pool.types.filter { type -> FORBIDDEN_TYPES.any { type.startsWith(it) } }.map { "${file.name}: type $it" } +
                pool.methods.filter { it in FORBIDDEN_METHODS }.map { "${file.name}: calls $it" }
        }
        assertWithMessage("forbidden references").that(found).isEmpty()
    }

    @Test
    fun `the scan sees a type in a descriptor and a call by its owner`() {
        // A test class that reads a clock and holds a Random: the reader must find both, or the scan above proves nothing.
        val witness = Witness::class.java
        val file = File(File(witness.protectionDomain.codeSource.location.toURI()), witness.name.replace('.', '/') + ".class")
        val pool = ConstantPool.read(file)
        assertWithMessage("types").that(pool.types).contains("java/util/Random")
        assertWithMessage("types").that(pool.types).contains("java/time/Instant")
        assertWithMessage("methods").that(pool.methods).contains("java/lang/System.nanoTime")
    }

    @Test
    fun `every value of the core is immutable`() {
        val loader = Lifecycle::class.java.classLoader
        val mutable = classFiles.flatMap { file ->
            val name = file.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.')
            Class.forName(name, false, loader).declaredFields
                .filter { !it.isSynthetic }
                .filter { !Modifier.isFinal(it.modifiers) || it.type.isArray || MUTABLE_TYPES.any { type -> type.isAssignableFrom(it.type) } }
                .map { "$name.${it.name}: ${it.type.simpleName}" }
        }
        assertWithMessage("fields that can change").that(mutable).isEmpty()
    }

    @Test
    fun `a call is torn down at most once, whatever comes`() {
        val events = listOf(
            CallEvent.Rang,
            CallEvent.TransportUp,
            CallEvent.MediaReady,
            CallEvent.PeerDeclined,
            CallEvent.PresenceChanged(Presence(human = true, authorizedHuman = true)),
            CallEvent.PresenceChanged(Presence()),
            CallEvent.PresenceChanged(Presence(agent = true, authorizedAgent = true)),
            CallEvent.PresenceChanged(Presence(sfuHuman = true)),
            CallEvent.TimerFired(CallTimer.RING),
            CallEvent.TimerFired(CallTimer.RECONNECT),
            CallEvent.TimerFired(CallTimer.PEER_WAIT),
            CallEvent.Reconnecting,
            CallEvent.Reconnected,
            CallEvent.TransportLost,
            CallEvent.RejoinConnected,
            CallEvent.RejoinFailed,
            CallEvent.Hold(HoldCause.PHONE_CALL),
            CallEvent.Hold(HoldCause.OTHER_CALL),
            CallEvent.Unhold(HoldCause.PHONE_CALL),
            CallEvent.Unhold(HoldCause.OTHER_CALL),
            CallEvent.HangUp(),
            CallEvent.CoreEnded,
            CallEvent.TornDown,
            CallEvent.StartFailed(CallFailure.COULD_NOT_CONNECT),
        )
        // The test draws the sequences; the core never sees the generator.
        val random = Random(20_261_128)
        repeat(2000) {
            val start = Lifecycle(CallScope.entries[random.nextInt(3)], isAnswer = random.nextBoolean())
            val sequence = List(1 + random.nextInt(14)) { events[random.nextInt(events.size)] }
            val (_, effects) = runLifecycle(start, sequence)
            assertWithMessage("$start $sequence").that(effects.count { it is CallEffect.TearDown }).isAtMost(1)
        }
    }

    @Test
    fun `the slots never hold one call twice, never hold or resume an ending one, and offer a kept ring at most once`() {
        val calls = listOf(
            CallRef("a", "@me", "!A", "\$a"),
            CallRef("b", "@me", "!B", "\$b"),
            CallRef("c", "@me", "!C", "\$c"),
            CallRef("a2", "@me", "!A", "\$a2"),
            CallRef("o", "@me", "!O"),
            CallRef("p", "@me", "!B"),
        )
        val random = Random(20_261_129)
        fun call() = calls[random.nextInt(calls.size)]
        fun event(): SlotEvent = when (random.nextInt(10)) {
            0, 1 -> SlotEvent.Ring(call(), if (random.nextInt(8) == 0) 0 else 30_000)
            2 -> SlotEvent.RingEnded(call().id, RingOver.entries[random.nextInt(RingOver.entries.size)])
            3 -> SlotEvent.Answer(call().id)
            4 -> SlotEvent.AnswerGivenUp(call().id)
            5 -> SlotEvent.Register(call(), activeCanBeHeld = random.nextInt(4) != 0)
            6 -> SlotEvent.Swap(activeCanBeHeld = random.nextInt(4) != 0)
            7 -> SlotEvent.Stopping(call().id)
            8 -> SlotEvent.Ended(call().id)
            else -> if (random.nextInt(4) == 0) SlotEvent.EndAll else SlotEvent.Register(call(), activeCanBeHeld = true)
        }
        repeat(3000) { SlotRun().run(1 + random.nextInt(16), random, maxStepMs = 25_000) { event() } }
    }

    @Test
    fun `a ring kept for a held or accepted call is offered at most once, never after its answer registered, and both of its outcomes happen`() {
        // Calls in three rooms; in each, the peer calling again with a new ring event and once more with another (so a
        // newer ring can replace a kept one while its call is still accepted), a redelivery of the first ring and an
        // outgoing call (no ring event) into it; and an outgoing call to a fourth room
        val calls = listOf("a", "b", "c").flatMap { id ->
            val room = "!" + id.uppercase()
            listOf(
                CallRef(id, "@me", room, "\$$id"),
                CallRef("${id}2", "@me", room, "\$${id}2"),
                CallRef("${id}3", "@me", room, "\$${id}3"),
                CallRef("${id}R", "@me", room, "\$$id"),
                CallRef("${id}O", "@me", room),
            )
        } + CallRef("o", "@me", "!O")
        val random = Random(20_261_130)
        fun call() = calls[random.nextInt(calls.size)]
        val rings = calls.filter { it.ringEventId != null }

        // Mostly the calls the slots hold, so calls get answered, registered, held and stopped
        fun idIn(slots: Slots) = (listOfNotNull(slots.ringing, slots.accepted, slots.active, slots.held) + slots.keptRings.map { it.call }).let { held ->
            if (held.isNotEmpty() && random.nextInt(5) != 0) held[random.nextInt(held.size)].id else call().id
        }
        fun event(slots: Slots): SlotEvent = when (random.nextInt(14)) {
            0, 1, 2, 3 -> SlotEvent.Ring(rings[random.nextInt(rings.size)], if (random.nextInt(6) == 0) 0 else 30_000)
            4, 5 -> SlotEvent.Answer(slots.ringing?.id?.takeIf { random.nextInt(5) != 0 } ?: call().id)
            6, 7 -> SlotEvent.Register(slots.accepted?.takeIf { random.nextInt(5) != 0 } ?: call(), activeCanBeHeld = random.nextInt(5) != 0)
            8, 9 -> SlotEvent.Stopping(idIn(slots))
            10 -> SlotEvent.Ended(idIn(slots))
            11 -> SlotEvent.AnswerGivenUp(idIn(slots))
            12 -> SlotEvent.RingEnded(idIn(slots), RingOver.entries[random.nextInt(RingOver.entries.size)])
            else -> if (random.nextInt(4) == 0) SlotEvent.EndAll else SlotEvent.Swap(activeCanBeHeld = random.nextInt(4) != 0)
        }
        val runs = List(30_000) { SlotRun().apply { run(4 + random.nextInt(20), random, maxStepMs = 8_000, draw = ::event) } }
        // The draw reaches both outcomes of a kept ring, or the checks prove nothing
        assertWithMessage("kept rings rung again").that(runs.sumOf { it.rungFromMemory }).isAtLeast(100)
        assertWithMessage("kept rings missed").that(runs.sumOf { it.missedFromMemory }).isAtLeast(100)
        assertWithMessage("kept rings whose answer registered").that(runs.sumOf { it.answeredWhileKept }).isAtLeast(100)
        assertWithMessage("kept answers' rings offered with their room read without a call").that(runs.sumOf { it.offeredWithoutCall }).isAtLeast(50)
        assertWithMessage("outgoing calls that changed the slots").that(runs.sumOf { it.outgoing }).isAtLeast(100)
        assertWithMessage("declines").that(runs.sumOf { it.declines }).isAtLeast(100)
    }

    /** [steps] events drawn by [draw] from the slots so far, every step checked; up to [maxStepMs] pass between two. */
    private class SlotRun {
        var rungFromMemory = 0
        var missedFromMemory = 0
        var declines = 0
        var outgoing = 0
        var answeredWhileKept = 0
        var offeredWithoutCall = 0

        fun run(steps: Int, random: Random, maxStepMs: Int, draw: (Slots) -> SlotEvent) {
            var slots = Slots()
            var atMs = 0L
            val seen = mutableListOf<SlotEvent>()
            val readings = if (random.nextBoolean()) listOf(false, false, true, null) else listOf(true, null)
            // How often each ring was kept, and how often a kept one was offered (rung or missed)
            val kept = mutableMapOf<CallRef, Int>()
            val offered = mutableMapOf<CallRef, Int>()
            // The kept rings whose accepted call has registered since they were kept: that call is the room's call the
            // screen joined, so they are spent and never rung or missed after
            val answered = mutableSetOf<CallRef>()
            // Whether each kept ring was kept for an answer, read off the slots when it was kept, not off the core's flag
            val keptForAnswer = mutableMapOf<CallRef, Boolean>()
            repeat(steps) {
                val e = draw(slots)
                atMs += random.nextInt(maxStepMs)
                seen += e
                // What the registry reads of each room's call now: none, one, or it can't tell (in half of the runs a
                // room may be read without one, so the other half keeps reaching a kept ring that rings)
                val roomCall = mutableMapOf<String, Boolean?>()
                fun roomHasCall(call: CallRef) = roomCall.getOrPut(call.roomId) { readings[random.nextInt(readings.size)] }
                val (next, effects) = slots.reduce(e, atMs, ::roomHasCall)
                val ending = slots.ending + next.ending
                val wrong = effects.filter { it is SlotEffect.Hold && it.id in ending || it is SlotEffect.Resume && it.id in ending }
                assertWithMessage("hold or resume of an ending call after $seen: $effects").that(wrong).isEmpty()
                val twice = next.active != null && next.active.id == next.held?.id
                assertWithMessage("one call active and held after $seen: $next").that(twice).isFalse()
                assertWithMessage("ring events kept after $seen: $next").that(next.endingRingEventIds.size).isAtMost(MAX_ENDING_RING_EVENT_IDS)

                // A kept ring belongs to a live accepted or held call of its room: so one per room, at most three
                val live = listOfNotNull(next.accepted, next.active, next.held).filter { it.id !in next.ending }
                val stale = next.keptRings.filter { k -> live.none { it.id == k.forCallId && it.roomId == k.call.roomId && it.sessionId == k.call.sessionId } }
                assertWithMessage("a kept ring without its live call after $seen: $next").that(stale).isEmpty()
                val rooms = next.keptRings.map { it.call.sessionId to it.call.roomId }
                assertWithMessage("two kept rings for a room after $seen: $next").that(rooms).containsNoDuplicates()
                if (e == SlotEvent.EndAll) {
                    assertWithMessage("rings kept after sign-out: $next").that(next.keptRings).isEmpty()
                    val rang = effects.filter { it is SlotEffect.ShowRing || it is SlotEffect.Missed }
                    assertWithMessage("a ring or missed call at sign-out after $seen: $effects").that(rang).isEmpty()
                }

                // Only the ring showing before the event can be declined: the person is never shown declining a ring
                // they didn't see
                val unseen = effects.filterIsInstance<SlotEffect.SendDecline>().filter { it.call != slots.ringing }
                assertWithMessage("a decline for a ring that wasn't showing after $seen: $effects").that(unseen).isEmpty()
                declines += effects.count { it is SlotEffect.SendDecline }
                if (e is SlotEvent.Register && e.call.ringEventId == null && next != slots) outgoing++
                val registeredAnswer = (e as? SlotEvent.Register)?.call?.id
                    ?.takeIf { it == slots.accepted?.id && it != slots.active?.id && it != slots.held?.id }
                val answeredNow = slots.keptRings.filter { it.forCallId == registeredAnswer }.map { it.call }
                answered += answeredNow
                answeredWhileKept += answeredNow.size
                val afterAnswer = effects.filter { (it as? SlotEffect.ShowRing)?.call in answered || (it as? SlotEffect.Missed)?.call in answered }
                assertWithMessage("a kept ring offered after its answer registered, after $seen: $effects").that(afterAnswer).isEmpty()
                // A ring kept for an answer given up never rings into a room read without a call: the peer is gone
                val givenUpAnswers = slots.keptRings.map { it.call }.filter { keptForAnswer[it] == true }
                val rungIntoNoCall = effects.filterIsInstance<SlotEffect.ShowRing>().filter { it.call in givenUpAnswers && roomCall[it.call.roomId] == false }
                assertWithMessage("a kept answer's ring rung into a room without a call, after $seen: $effects").that(rungIntoNoCall).isEmpty()
                offeredWithoutCall += effects.filterIsInstance<SlotEffect.Missed>().count { it.call in givenUpAnswers && roomCall[it.call.roomId] == false }

                // Never lost, never twice: a ring that stops being kept ends in exactly one way. It rings or is missed (a
                // decline would be caught above); or it is over silently because it was answered or declined elsewhere or given up, because a
                // live call of its room other than the one it was kept for took it over, because the accepted call it was
                // kept for registered (its screen joined the room's call, which is the ring), or because of sign-out
                val keptBefore = slots.keptRings.map { it.call }.toSet()
                next.keptRings.filter { it.call !in keptBefore }.forEach {
                    kept[it.call] = (kept[it.call] ?: 0) + 1
                    answered -= it.call
                    keptForAnswer[it.call] = slots.accepted?.id == it.forCallId
                }
                val released = keptBefore - next.keptRings.map { it.call }.toSet()
                val keptFor = slots.keptRings.associate { it.call to it.forCallId }
                fun outcomes(call: CallRef) = effects.count {
                    val ended = (it as? SlotEffect.ShowRing)?.call ?: (it as? SlotEffect.Missed)?.call ?: (it as? SlotEffect.SendDecline)?.call
                    ended == call
                }
                val liveAfter = listOfNotNull(next.accepted, next.active, next.held).filter { it.id !in next.ending }
                fun overSilently(call: CallRef) = e == SlotEvent.EndAll || call in answeredNow ||
                    e is SlotEvent.RingEnded && e.id == call.id && e.why in SILENT_RING_ENDS ||
                    e is SlotEvent.Register && e.call.ringEventId == null && e.call.roomId == call.roomId && e.call.sessionId == call.sessionId ||
                    liveAfter.any { it.id != keptFor[call] && it.roomId == call.roomId && it.sessionId == call.sessionId }
                val lost = released.filter { outcomes(it) == 0 && !overSilently(it) }
                assertWithMessage("a kept ring let go with no end after $seen: $effects").that(lost).isEmpty()
                val endedTwice = released.filter { outcomes(it) > 1 }
                assertWithMessage("a kept ring ended twice at once after $seen: $effects").that(endedTwice).isEmpty()
                val stillKept = next.keptRings.map { it.call }.filter { outcomes(it) > 0 }
                assertWithMessage("an ended ring still kept after $seen: $next").that(stillKept).isEmpty()
                val fromMemory = released.filter { outcomes(it) == 1 }
                fromMemory.forEach { offered[it] = (offered[it] ?: 0) + 1 }
                val tooOften = offered.filter { (call, times) -> times > kept.getOrDefault(call, 0) }
                assertWithMessage("a kept ring ended more often than it was kept after $seen: $effects").that(tooOften).isEmpty()
                rungFromMemory += effects.count { it is SlotEffect.ShowRing && it.call in fromMemory }
                missedFromMemory += effects.count { it is SlotEffect.Missed && it.call in fromMemory }
                slots = next
            }
        }
    }

    /** Only for the reader's own test: never part of the core. */
    @Suppress("unused")
    private class Witness(val random: Random, val at: java.time.Instant) {
        fun now() = System.nanoTime()
    }

    private companion object {
        /** The ends of a ring that show nothing and send nothing. */
        val SILENT_RING_ENDS = setOf(RingOver.ANSWERED_ELSEWHERE, RingOver.DECLINED_ELSEWHERE, RingOver.GIVEN_UP)

        /** Internal names, as prefixes. */
        val FORBIDDEN_TYPES = listOf(
            "java/time/",
            "kotlin/time/",
            "java/util/Random",
            "java/security/SecureRandom",
            "kotlin/random/",
            "java/util/UUID",
            "java/lang/Thread",
            "java/lang/Runtime",
            "java/lang/ProcessBuilder",
            "java/util/concurrent/",
            "kotlinx/coroutines/",
            "java/io/",
            "java/nio/",
            "kotlin/io/",
            "java/net/",
            "android/",
            "androidx/",
            "io/livekit/",
            "livekit/",
            "org/matrix/rustcomponents/",
            "timber/",
        )

        /** Owner and name of a method the core never calls. */
        val FORBIDDEN_METHODS = setOf(
            "java/lang/System.currentTimeMillis",
            "java/lang/System.nanoTime",
            "java/lang/System.getenv",
            "java/lang/System.getProperty",
            "java/lang/System.getProperties",
            "java/lang/Math.random",
            "java/lang/StrictMath.random",
        )

        val MUTABLE_TYPES = listOf(
            java.util.ArrayList::class.java,
            java.util.LinkedList::class.java,
            java.util.HashMap::class.java,
            java.util.HashSet::class.java,
            java.util.TreeMap::class.java,
            java.util.TreeSet::class.java,
            java.util.ArrayDeque::class.java,
            StringBuilder::class.java,
        )
    }
}

/** A class file's constant pool (JVMS § 4.4): the types it names, in class entries and descriptors, and the methods it calls. */
private class ConstantPool(val types: Set<String>, val methods: Set<String>) {
    companion object {
        fun read(file: File): ConstantPool = DataInputStream(file.inputStream().buffered()).use { input ->
            check(input.readInt() == 0xCAFEBABE.toInt()) { "Not a class file: $file" }
            input.readUnsignedShort()
            input.readUnsignedShort()
            val count = input.readUnsignedShort()
            val utf8 = arrayOfNulls<String>(count)
            val classIndex = IntArray(count) { -1 }
            val nameAndType = arrayOfNulls<Pair<Int, Int>>(count)
            val refs = mutableListOf<Pair<Int, Int>>()
            var i = 1
            while (i < count) {
                when (val tag = input.readUnsignedByte()) {
                    1 -> utf8[i] = input.readUTF()
                    3, 4 -> input.readInt()
                    5, 6 -> {
                        input.readLong()
                        // A long or a double takes two entries.
                        i++
                    }
                    7 -> classIndex[i] = input.readUnsignedShort()
                    8, 16, 19, 20 -> input.readUnsignedShort()
                    9, 17, 18 -> input.readInt()
                    10, 11 -> refs += input.readUnsignedShort() to input.readUnsignedShort()
                    12 -> nameAndType[i] = input.readUnsignedShort() to input.readUnsignedShort()
                    15 -> {
                        input.readUnsignedByte()
                        input.readUnsignedShort()
                    }
                    else -> error("Unknown constant tag $tag in $file")
                }
                i++
            }
            val classNames = classIndex.filter { it >= 0 }.mapNotNull { utf8[it] }.map { it.trimStart('[').removePrefix("L").removeSuffix(";") }
            val descriptorTypes = utf8.filterNotNull().flatMap { s -> Regex("L([\\w/$]+);").findAll(s).map { it.groupValues[1] } }
            val methods = refs.mapNotNull { (owner, nat) ->
                val ownerName = utf8.getOrNull(classIndex[owner]) ?: return@mapNotNull null
                val name = nameAndType[nat]?.first?.let { utf8[it] } ?: return@mapNotNull null
                "$ownerName.$name"
            }.toSet()
            ConstantPool((classNames + descriptorTypes).toSet(), methods)
        }
    }
}
