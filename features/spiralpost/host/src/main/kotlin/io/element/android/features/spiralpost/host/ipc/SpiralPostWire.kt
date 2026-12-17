/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.ipc

import android.view.MotionEvent
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The limits of what crosses between the main process and `:posts` (W9 § 3.2, § 8.6; I3a plan L2), and the checks both sides make.
 * `:posts` runs hostile code, so the main process checks every call from it here and drops what doesn't fit; `:posts` checks the
 * main process's calls too, as the cheaper half of the same rule.
 */
object SpiralPostWire {
    /** Slots are `0 until MAX_SLOTS`: the most live posts a phone gets (W9 § 8.7). */
    const val MAX_SLOTS = 6

    /** The shell's own bound on a request (`LIMITS`): 64 KiB of JSON. */
    const val MAX_ARGS_BYTES = 64 * 1024

    /** The shell's own bound on requests in flight per post. */
    const val MAX_IN_FLIGHT = 32

    /** The shell's ids are `host-<n>`; a longer one is not the shell's. */
    const val MAX_ID_LENGTH = 128

    /** A log line, a mount's failure, a result's error: what the relay cuts them to (I3a). */
    const val MAX_TEXT = 2_000

    /** A reply or a push, from the main process (a roster with 64×64 pictures stays far below it). */
    const val MAX_PAYLOAD_BYTES = 8 * 1024 * 1024

    /**
     * An artifact's entry, as the relay reads it: a bound on the read, not the artifact's rule. The entry sits inside a container the
     * main process already held to the SDK's bound (`spiralPostArtifactOpens`, 2 MiB), so one past this never comes.
     */
    const val MAX_SOURCE_BYTES = 2 * 1024 * 1024

    /**
     * An artifact's document as the SDK writes it: its source embedded as one JSON string, where a character takes at most six bytes
     * (`\u003c`, `\u0000`), and a page of markup around it.
     */
    const val MAX_DOCUMENT_BYTES = 6 * MAX_SOURCE_BYTES + 16 * 1024

    /** The most of a post's title a mount carries, in code points: the shell's own cap (`main.ts`), and iOS's. */
    const val MAX_TITLE_CODE_POINTS = 200

    /** [title] as a mount carries it, its first [MAX_TITLE_CODE_POINTS] code points: a surrogate pair is never split. */
    fun mountTitle(title: String): String {
        if (title.codePointCount(0, title.length) <= MAX_TITLE_CODE_POINTS) return title
        return title.substring(0, title.offsetByCodePoints(0, MAX_TITLE_CODE_POINTS))
    }

    /** A policy, the shell's or an artifact's, as the SDK writes it: a few hundred characters. */
    const val MAX_POLICY_LENGTH = 4 * 1024

    /** What `status`, `layout` or `mount` answers through the host channel is small; anything larger is not the shell's. */
    const val MAX_RESULT_BYTES = 16 * 1024

    /** Every method a post may be granted (W9 § 3.2): the nine capabilities, nothing else. */
    val methods = setOf(
        "app.context.read",
        "members.basic.read",
        "state.shared.read",
        "state.shared.write",
        "state.private.read",
        "state.private.write",
        "time.read",
        "ui.haptic",
        "ui.expand",
    )

    /**
     * The runtimes this build's shell plays, as `:posts` checks a mount's: the SDK's list (W9 vectors `supported_runtimes`), which the main
     * process decided by. `:posts` loads no SDK, so it holds its copy as it holds [methods].
     */
    val runtimes = setOf("1", "1.1", "1.2", "1.3")

    private val idCharacters = Regex("[A-Za-z0-9_.:-]+")
    private val digestPattern = Regex("[0-9a-f]{64}")
    private val languagePattern = Regex("[a-z]{2,3}")

    fun isSlot(slot: Int) = slot in 0 until MAX_SLOTS

    fun isRequestId(id: String?) = id != null && id.length in 1..MAX_ID_LENGTH && idCharacters.matches(id)

    fun isMethod(method: String?) = method != null && method in methods

    fun isDigest(digest: String) = digestPattern.matches(digest)

    fun isLanguage(language: String) = languagePattern.matches(language)

    fun isRuntime(runtime: String) = runtime in runtimes

    /** The most fingers a forwarded touch carries (a person's hand; the platform's own cap is 16). */
    const val MAX_POINTERS = 10

    /** A coordinate past this many pixels from the post's corner is no touch on it. */
    const val MAX_COORDINATE = 100_000f

    // A `MotionEvent`'s pointer ids are 0..31; pressure and size are fractions, a little over 1 on some screens
    private const val MAX_POINTER_ID = 31
    private const val MAX_EXTENT = 64f

    /** A gesture longer than this (ten minutes) isn't a person's: its events are refused. */
    const val MAX_GESTURE_MILLIS = 600_000L
    private const val ACTION_BITS = MotionEvent.ACTION_MASK or MotionEvent.ACTION_POINTER_INDEX_MASK

    private val touchActions = setOf(
        MotionEvent.ACTION_DOWN,
        MotionEvent.ACTION_UP,
        MotionEvent.ACTION_MOVE,
        MotionEvent.ACTION_CANCEL,
        MotionEvent.ACTION_POINTER_DOWN,
        MotionEvent.ACTION_POINTER_UP,
    )

    /**
     * Whether [touch] is a touch a screen could have made (AD68 (1)): one to [MAX_POINTERS] pointers, every per-pointer array of that
     * length, distinct pointer ids a `MotionEvent` takes, a touch action whose pointer index is in range (none on a down, which has one
     * pointer, nor an up), finite coordinates within [MAX_COORDINATE], and times in order within [MAX_GESTURE_MILLIS]. Both sides check
     * it: the main process before it sends, `:posts` before it builds the event.
     */
    fun isTouch(touch: SpiralPostTouch): Boolean {
        val count = touch.pointerIds.size
        val lengths = listOf(touch.toolTypes.size, touch.x.size, touch.y.size, touch.pressure.size, touch.size.size)
        val pointersFit = count in 1..MAX_POINTERS && lengths.all { it == count } &&
            touch.pointerIds.all { it in 0..MAX_POINTER_ID } && touch.pointerIds.toSet().size == count &&
            touch.toolTypes.all { it in MotionEvent.TOOL_TYPE_UNKNOWN..MotionEvent.TOOL_TYPE_ERASER }
        val timesFit = touch.downTime >= 0 && touch.eventTime in touch.downTime..touch.downTime + MAX_GESTURE_MILLIS
        return pointersFit && isTouchAction(touch, count) && isTouchPlace(touch) && timesFit
    }

    private fun isTouchAction(touch: SpiralPostTouch, count: Int): Boolean {
        val masked = touch.actionMasked
        if (masked !in touchActions || touch.action and ACTION_BITS.inv() != 0) return false
        val isPointerAction = masked == MotionEvent.ACTION_POINTER_DOWN || masked == MotionEvent.ACTION_POINTER_UP
        val indexFits = if (isPointerAction) touch.actionIndex < count else touch.actionIndex == 0
        // The first finger down and the last one up are alone on the screen
        val isAlone = masked != MotionEvent.ACTION_DOWN && masked != MotionEvent.ACTION_UP || count == 1
        return indexFits && isAlone
    }

    private fun isTouchPlace(touch: SpiralPostTouch): Boolean {
        val coordinates = touch.x.asList() + touch.y.asList()
        val extents = touch.pressure.asList() + touch.size.asList()
        return coordinates.all { it.isFinite() && it in -MAX_COORDINATE..MAX_COORDINATE } && extents.all { it.isFinite() && it in 0f..MAX_EXTENT }
    }

    private val hoverActions = setOf(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT)

    /**
     * Whether [hover] is one a screen reader's exploring finger could have made: a hover action and nothing else (no down, no button, no
     * pointer index), a time that isn't negative, finite coordinates within [MAX_COORDINATE]. Both sides check it, as for a touch.
     */
    fun isHover(hover: SpiralPostHover): Boolean {
        val isPlace = listOf(hover.x, hover.y).all { it.isFinite() && it in -MAX_COORDINATE..MAX_COORDINATE }
        return hover.action in hoverActions && hover.eventTime >= 0 && isPlace
    }

    /** The UTF-8 length of [text] if it is at most [max], else null; stops counting past [max]. */
    fun utf8Length(text: String, max: Int): Int? {
        if (text.length > max) return null
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            bytes += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1]) -> {
                    i++
                    4
                }
                else -> 3
            }
            if (bytes > max) return null
            i++
        }
        return bytes
    }

    /**
     * What `:posts` answers a method it doesn't know, before the main process hears of it: the SDK's words for it (the bridge_request
     * vectors), as this process loads no SDK. The method is echoed as UTF-8 with each lone surrogate made U+FFFD, cut to 64 bytes on a
     * character.
     */
    fun notGranted(method: String): String {
        // 64 characters are at least 64 bytes: the rest is never echoed, and a pair this splits would have been cut anyway
        val head = method.take(MAX_ECHOED_METHOD_BYTES)
        val encoder = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .replaceWith(REPLACEMENT_UTF8)
        val bytes = encoder.encode(CharBuffer.wrap(head))
        val utf8 = ByteArray(bytes.remaining()).also(bytes::get)
        var end = minOf(utf8.size, MAX_ECHOED_METHOD_BYTES)
        // Back to the start of a character: a continuation byte is 10xxxxxx
        while (end < utf8.size && end > 0 && utf8[end].toInt() and 0xC0 == 0x80) end--
        return "not granted: " + utf8.decodeToString(0, end)
    }

    private const val MAX_ECHOED_METHOD_BYTES = 64
    private val REPLACEMENT_UTF8 = "\uFFFD".encodeToByteArray()

    /** [text] cut to [max] characters, without splitting a surrogate pair. */
    fun cut(text: String, max: Int = MAX_TEXT): String {
        if (text.length <= max) return text
        val end = if (Character.isHighSurrogate(text[max - 1])) max - 1 else max
        return text.substring(0, end)
    }
}

/** How a mount ended (`ISpiralPostsClient.mounted`). */
enum class SpiralMountOutcome(val code: Int) {
    /** The app drew (or the shell's paint timeout passed with it running). */
    Painted(0),

    /** The shell or the runtime refused it; the detail says why. */
    Failed(1),

    /** A newer mount replaced it while it started (`spiral-mount-abandoned`). */
    Abandoned(2),

    /** No answer in the deadline, and the shell doesn't run it. */
    TimedOut(3),

    /** Its runtime is newer than this build's. */
    NeedsNewerApp(4),

    /** The slot can't play posts now: not open, the shell never came up, or `:posts` isn't live. */
    NotReady(5),

    /** Its arguments didn't pass the checks. */
    Refused(6),

    /** `:posts` went away before it answered. */
    Lost(7);

    companion object {
        fun of(code: Int): SpiralMountOutcome? = entries.firstOrNull { it.code == code }
    }
}

/** Why a slot's app went away (`ISpiralPostsClient.gone`). */
enum class SpiralGoneReason(val code: Int) {
    /** Its renderer crashed. */
    Crashed(0),

    /** Its renderer was killed: by the system for memory, or by the host. */
    Killed(1),

    /** It stopped answering: the host terminated its renderer. */
    Hung(2),

    /** It didn't unmount in time: the WebView was destroyed, never reused. */
    Wedged(3),

    /** `:posts` died (main side only). */
    ProcessDied(4),

    /** The slot was opened in the other theme: its WebView was made again, as `prefers-color-scheme` is read at its making. */
    Restyled(5);

    companion object {
        fun of(code: Int): SpiralGoneReason? = entries.firstOrNull { it.code == code }
    }
}

/**
 * How a kept app's return to a row ended (`ISpiralPostsClient.revealed`, W9 § 4.5.1, § 8.9): the cover lifts only on [Drawn].
 */
enum class SpiralRevealOutcome(val code: Int) {
    /** The page laid itself out at the row's size (or its budget passed) and drew twice. */
    Drawn(0),

    /** The page answered nothing in [SpiralPostDeadlines.PAINT]: the app is silent, a wedge. */
    Silent(1),

    /** The slot runs no such mount any more: its `gone` says what happened. */
    NotMounted(2);

    companion object {
        fun of(code: Int): SpiralRevealOutcome? = entries.firstOrNull { it.code == code }
    }
}

/**
 * `:posts`' deadlines (W9 § 4.2) and the one the main process derives from them, so the main process never gives up on a mount
 * `:posts` is still allowed to finish (that post would run with nobody to unmount it).
 */
object SpiralPostDeadlines {
    val SHELL_READY = 10.seconds
    val UNMOUNT = 3.seconds
    val MOUNT = 8.seconds
    val STATUS = 1.seconds

    /** A page back in a row: its layout at the row's size, at most [LAYOUT_BUDGET] by the clock, then two frames (iOS `paintDeadline`). */
    val PAINT = 2.seconds
    val LAYOUT_BUDGET = 1500.milliseconds

    /** The main process's wait for a reveal: `:posts`' own, and a margin for two Binder hops. */
    val REVEAL_MAIN = PAINT + 1.seconds

    /** The longest a start may take in `:posts`: the shell and its unmount, once more on a fresh WebView, the mount, a status after it. */
    val START = (SHELL_READY + UNMOUNT) * 2 + MOUNT + STATUS

    /** The main process's wait: the start, and a margin for two Binder hops and a busy main thread. */
    val MAIN = START + 5.seconds
}
