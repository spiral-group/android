/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.agents.api.tools.CallTranslationStep
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a store waits with for the person's word on AI, and goes on with after it. */
internal data class CallTranslationAsk(val wanted: CallTranslationTool, val change: CallTranslationChange)

/**
 * What the page of a chat's call translation shows and stores, as iOS's `CallTranslationToolScreenViewModel` does. It outlives the page's
 * composition, under the AI consent page, and what it saves outlives the page: Back right after a tap loses nothing.
 *
 * Whether the assistant is armed, who is asked about AI, what a refusal means and which reason stands after it is Rust's, told what the person
 * changed.
 *
 * Everything here runs on [scope]'s one thread, the main one.
 */
internal class CallTranslationEditor(
    private val agentId: AgentId,
    /** Null when the chat couldn't be read. */
    private val read: suspend () -> ChatCallTranslation?,
    private val store: Store,
    /** The reason to show after a store ([CallTranslationStore.reason]), by the one before and the chat read since; null when it wasn't. */
    private val reason: (CallTranslationStored.Ended, before: CallTranslationBlock?, chat: CallTranslationTool?) -> CallTranslationBlock?,
    /** The person's own language, as a catalog code: what the tool's starts as. Null when none is known. */
    private val myLanguage: suspend () -> String?,
    private val scope: CoroutineScope,
) {
    fun interface Store {
        /** [isAiAllowed]: the person's answer when the same store ended in the question; null for a new one. */
        suspend fun store(wanted: CallTranslationTool, change: CallTranslationChange, isAiAllowed: Boolean?): CallTranslationStored
    }

    enum class Reading { Out, Failed, Done }

    data class Shown(
        val reading: Reading = Reading.Out,
        /** After a read that failed: it stays said until this one ends. */
        val isReadingAgain: Boolean = false,
        val tool: CallTranslationTool = OFF,
        /** Why the person's assistant doesn't translate here: the read's word, and after each store Rust's. */
        val blocked: CallTranslationBlock? = null,
        val agentName: String? = null,
        val isSaving: Boolean = false,
        /** The last change failed, and what was before is back. */
        val isNotSaved: Boolean = false,
        /** What waits for the person's AI consent. */
        val awaitsAiConsent: CallTranslationAsk? = null,
    )

    /** What to put back when a store comes to nothing. */
    private data class Before(val tool: CallTranslationTool, val blocked: CallTranslationBlock?)

    private val mutableState = MutableStateFlow(Shown())
    val state: StateFlow<Shown> = mutableState.asStateFlow()

    /** What the chat has, as the last read or save left it; null while it has none. */
    private var stored: CallTranslationTool? = null

    /** It was switched on on this page: only the first time chooses «if nobody translates, my assistant does». */
    private var hasSwitchedOn = false

    /** Changed while a save was out: what is shown then is saved right after it. */
    private var waiting: CallTranslationChange? = null

    /** What to put back if the save that waits for the consent comes to nothing. */
    private var beforeConsent: Before? = null

    fun load() {
        mutableState.update { if (it.reading == Reading.Failed) it.copy(isReadingAgain = true) else it.copy(reading = Reading.Out) }
        scope.launch {
            val chat = read()
            val language = chat?.tool?.language?.ifEmpty { null } ?: chat?.let { myLanguage() }
            // Without a language nothing could be turned on: there is no catalog yet, which is a read too
            if (chat == null || language == null) {
                mutableState.update { it.copy(reading = Reading.Failed, isReadingAgain = false) }
            } else {
                stored = chat.tool.takeIf { it.isEnabled }
                show(chat, language, blocked = chat.tool.blocked)
                mutableState.update { it.copy(reading = Reading.Done, isReadingAgain = false) }
            }
        }
    }

    /** The first time, the assistant is wanted with it, also where there is none: Rust says why it doesn't translate. */
    fun setOn(isOn: Boolean) {
        val isFirst = isOn && stored == null && !hasSwitchedOn
        change(CallTranslationChange.Switch) { it.copy(isEnabled = isOn, translatesIfNobodyDoes = it.translatesIfNobodyDoes || isFirst) }
        hasSwitchedOn = hasSwitchedOn || isOn
    }

    fun setFallback(isOn: Boolean) = change(CallTranslationChange.AssistantRow) { it.copy(translatesIfNobodyDoes = isOn) }

    fun setLanguage(code: String) = change(CallTranslationChange.Language) { it.copy(language = code) }

    /** The person allowed AI, or not now: either way what they wanted is stored, with the assistant or without it. */
    fun aiConsentAnswered(isAllowed: Boolean, ask: CallTranslationAsk) {
        val before = beforeConsent
        beforeConsent = null
        mutableState.update { it.copy(awaitsAiConsent = null) }
        if (before != null) {
            saveAnswered(ask, isAllowed, before)
        } else {
            // The page was made again under the question (the process died): it reads the chat first
            scope.launch {
                val shown = state.first { it.reading != Reading.Out }
                if (shown.reading == Reading.Done) {
                    saveAnswered(ask, isAllowed, Before(shown.tool, shown.blocked))
                } else {
                    // Nothing to show it over, but they did answer
                    store.store(ask.wanted, ask.change, isAllowed)
                    load()
                }
            }
        }
    }

    private fun saveAnswered(ask: CallTranslationAsk, isAllowed: Boolean, before: Before) {
        mutableState.update { it.copy(tool = ask.wanted, isNotSaved = false) }
        save(ask.wanted, ask.change, before, isAiAllowed = isAllowed)
    }

    private fun change(change: CallTranslationChange, block: (CallTranslationTool) -> CallTranslationTool) {
        val state = mutableState.value
        if (state.reading != Reading.Done || state.awaitsAiConsent != null) return
        val next = block(state.tool)
        if (next == state.tool) return
        mutableState.update { it.copy(tool = next, isNotSaved = false) }
        if (state.isSaving) {
            waiting = firstOf(waiting, change)
        } else {
            save(next, change, Before(state.tool, state.blocked))
        }
    }

    /** The whole of it is stored each time, so what is shown last is what counts. */
    private fun save(wanted: CallTranslationTool, change: CallTranslationChange, before: Before, isAiAllowed: Boolean? = null) {
        mutableState.update { it.copy(isSaving = true) }
        scope.launch {
            when (val answer = store.store(wanted.copy(agentId = wanted.agentId ?: agentId), change, isAiAllowed)) {
                CallTranslationStored.NeedsAiConsent -> ask(change, before)
                is CallTranslationStored.Ended -> end(answer, wanted, before)
            }
        }
    }

    private suspend fun end(ended: CallTranslationStored.Ended, wanted: CallTranslationTool, before: Before) {
        fun now(chat: CallTranslationTool?) = reason(ended, before.blocked, chat)
        when (val step = ended.step) {
            is CallTranslationStep.Store -> {
                val kept = if (step.blocked == null) wanted else wanted.copy(translatesIfNobodyDoes = false)
                stored = kept.takeIf { it.isEnabled }
                // What waits goes on at once, with the chat not read in between
                if (!saveWaiting(Before(kept, now(chat = null)))) settle(kept, ::now)
            }
            is CallTranslationStep.Refused -> {
                giveUp()
                settle(before.tool, ::now)
            }
            is CallTranslationStep.Failed -> {
                giveUp()
                // It may have changed the chat part way (of two tools the first went, the second didn't): shown as it is now
                settle(before.tool, ::now, isNotSaved = true)
            }
        }
    }

    /** Nothing was stored for [change] yet: what waits with it is one store. */
    private fun ask(change: CallTranslationChange, before: Before) {
        val shown = mutableState.value.tool
        val all = firstOf(waiting, change)
        // A change made meanwhile may have taken the assistant out of it, and then nobody is asked
        val isWithoutAssistant = !shown.isEnabled || !shown.translatesIfNobodyDoes && all != CallTranslationChange.Language
        if (waiting != null && isWithoutAssistant) {
            waiting = all
            saveWaiting(before)
        } else {
            waiting = null
            beforeConsent = before
            mutableState.update { it.copy(awaitsAiConsent = CallTranslationAsk(shown, all)) }
        }
    }

    /** The chat as it is after a save, over [otherwise]; a change made while it was read wins over it. */
    private suspend fun settle(otherwise: CallTranslationTool, reason: (chat: CallTranslationTool?) -> CallTranslationBlock?, isNotSaved: Boolean = false) {
        val chat = read()
        if (chat != null) stored = chat.tool.takeIf { it.isEnabled }
        val blocked = reason(chat?.tool)
        if (saveWaiting(Before(otherwise, blocked))) return
        if (chat == null) {
            mutableState.update { it.copy(tool = otherwise, blocked = blocked) }
        } else {
            show(chat, language = otherwise.language, blocked = blocked)
        }
        mutableState.update { it.copy(isSaving = false, isNotSaved = isNotSaved) }
    }

    private fun saveWaiting(before: Before): Boolean {
        val change = waiting ?: return false
        waiting = null
        mutableState.update {
            // A language goes on from what the save before it came to
            val tool = if (change == CallTranslationChange.Language) it.tool.copy(translatesIfNobodyDoes = before.tool.translatesIfNobodyDoes) else it.tool
            it.copy(tool = tool, blocked = before.blocked)
        }
        save(mutableState.value.tool, change, before)
        return true
    }

    /** What waited goes with the save that was refused; with nothing stored yet, the next switch-on is the first again. */
    private fun giveUp() {
        waiting = null
        if (stored == null) hasSwitchedOn = false
    }

    /** Off, it keeps [language], which the next switch-on starts with. */
    private fun show(chat: ChatCallTranslation, language: String, blocked: CallTranslationBlock?) = mutableState.update {
        it.copy(
            tool = if (chat.tool.isEnabled) chat.tool else chat.tool.copy(language = language),
            blocked = blocked,
            agentName = chat.agentName ?: it.agentName,
        )
    }

    private fun firstOf(waiting: CallTranslationChange?, change: CallTranslationChange): CallTranslationChange =
        if (waiting == null) change else minOf(waiting, change)

    private companion object {
        val OFF = CallTranslationTool(isEnabled = false, language = "", translatesIfNobodyDoes = false, toolId = null, agentId = null, isEditable = true)
    }
}
