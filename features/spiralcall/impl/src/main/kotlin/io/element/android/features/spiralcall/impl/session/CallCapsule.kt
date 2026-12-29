/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslation
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How long the capsule shows an event (W8 § 7.4). */
val CAPSULE_DURATION: Duration = 5.seconds

/** The event the capsule shows; [id] is its own, so the same words twice are two events. */
data class ShownCapsuleEvent(val id: Long, val event: SpiralCapsuleEvent)

/**
 * What a call's translation tells the person, one event at a time (W8 § 7.4, iOS `NativeCallCapsuleQueue`): each for [CAPSULE_DURATION], in
 * the order they came, one that shows or waits never taken twice. Which events there are, and which no longer hold, Rust says
 * ([translation]).
 *
 * It tells only a person who sees the call's screen: what comes meanwhile is dropped, as its action stays in the menu. That somebody
 * translates them is told again until they saw it.
 *
 * On the session's thread; [onChange] is called after [shown] changed by itself.
 */
internal class CallCapsule(
    private val translation: SpiralCallTranslation,
    private val scope: CoroutineScope,
    private val onChange: () -> Unit,
) {
    var shown: ShownCapsuleEvent? = null
        private set
    private val waiting = ArrayDeque<SpiralCapsuleEvent>()
    private var isSeen = false
    private var lastId = 0L
    private var turn: Job? = null

    /** The language the capsule last named for the person's voice; null until it did. */
    private var announced: String? = null

    /** What Rust last answered whether somebody translates the person from, and that answer: the call is looked at far more often. */
    private var asked: SpokenLanguageAsk? = null
    private var answer: SpiralCapsuleEvent.TranslatingYou? = null

    private data class SpokenLanguageAsk(
        val myLanguage: String,
        val isLanguageChosen: Boolean,
        val translator: SpiralCallTranslationState.Translator?,
        val announced: String?,
    )

    /** The chat's tool was told of: once a call, as its «Undo» is for the start (iOS the same), and again after [tellToolAgain]. */
    private var isToolTold = false

    /**
     * After each look. [isConnected]: the call is, so that whoever translates the person has started for good. [toolLanguage] is what the
     * chat's «Call translation» has the person's own assistant make now; null when it isn't the tool that turned it on.
     */
    fun follow(events: List<SpiralCapsuleEvent>, state: SpiralCallTranslationState, isConnected: Boolean, toolLanguage: String? = null) {
        drop { translation.isStale(it) || it is SpiralCapsuleEvent.Available && it.language == state.choice }
        // Before the look's own «your assistant translates», which it explains
        if (toolLanguage != null && !isToolTold) {
            isToolTold = true
            add(SpiralCapsuleEvent.ToolSwitchedOn(toolLanguage))
        }
        events.forEach(::add)
        if (!isConnected) return
        val spoken = spokenLanguageEvent(state) ?: return
        // A confirmation follows the pick it confirms, or never: it counts as said at once. The first one counts once it shows
        if (spoken.isConfirmation) announced = spoken.language
        add(spoken)
    }

    /** An «Undo» came to nothing, and the tool still has my assistant translate: the next look tells of it again, with its «Undo». */
    fun tellToolAgain() {
        isToolTold = false
    }

    private fun spokenLanguageEvent(state: SpiralCallTranslationState): SpiralCapsuleEvent.TranslatingYou? {
        val ask = SpokenLanguageAsk(state.myLanguage, state.isLanguageChosen, state.yourTranslator, announced)
        if (ask != asked) {
            asked = ask
            answer = translation.spokenLanguageEvent(announced)
        }
        return answer
    }

    /**
     * The person's language moved from [old] to [new]. Only a pick is confirmed, and only while somebody translates them: not later, when
     * somebody starts again, nor a code that moved with the catalog.
     */
    fun languageChanged(old: String, new: String, isPicked: Boolean, isVoiceTranslated: Boolean) {
        if (announced == null) return
        val isSkipped = if (isPicked) !isVoiceTranslated else announced == old
        if (isSkipped) announced = new
    }

    /** The person sees the call's screen, or left it. */
    fun setSeen(seen: Boolean) {
        isSeen = seen
        if (seen) return
        waiting.clear()
        show(null)
    }

    /** The person answered event [id]: the next one shows. */
    fun done(id: Long) {
        if (shown?.id == id) advance()
    }

    private fun add(event: SpiralCapsuleEvent) {
        val isKnown = shown?.event == event || event in waiting
        if (!isSeen || isKnown) return
        if (shown == null) show(event) else waiting += event
    }

    private fun drop(isOver: (SpiralCapsuleEvent) -> Boolean) {
        waiting.removeAll(isOver)
        if (shown?.event?.let(isOver) == true) advance()
    }

    private fun advance() = show(waiting.removeFirstOrNull())

    private fun show(event: SpiralCapsuleEvent?) {
        turn?.cancel()
        shown = event?.let { ShownCapsuleEvent(++lastId, it) }
        if (event is SpiralCapsuleEvent.TranslatingYou) announced = event.language
        turn = event?.let {
            scope.launch {
                delay(CAPSULE_DURATION)
                advance()
                onChange()
            }
        }
    }
}
