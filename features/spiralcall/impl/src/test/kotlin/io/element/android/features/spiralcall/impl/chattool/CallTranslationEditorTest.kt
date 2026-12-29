/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.agents.api.tools.CallTranslationGesture
import io.element.android.libraries.agents.api.tools.CallTranslationStep
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** What the page of a chat's call translation shows and saves. What the chat's tool is, and how a store goes, is Rust's (its vectors run on a device). */
@OptIn(ExperimentalCoroutinesApi::class)
class CallTranslationEditorTest {
    @Test
    fun `off, it starts as my language, and the first switch-on takes my assistant too, once`() = runTest {
        val page = page()
        assertThat(page.shown).isEqualTo(off("uk"))
        page.editor.setOn(true)
        runCurrent()
        assertThat(page.saves).containsExactly(on("uk"))

        page.editor.setFallback(false)
        runCurrent()
        page.editor.setOn(false)
        runCurrent()
        page.editor.setOn(true)
        runCurrent()
        // Switched on again, the person's own choice since stays
        assertThat(page.saves.last()).isEqualTo(listening("uk"))
    }

    @Test
    fun `with no assistant of mine in the chat it is wanted all the same, and only listening is what comes of it`() = runTest {
        val page = page(chat = chat(off("").copy(agentId = null), name = null))
        page.answer = { done(CallTranslationBlock.NoAssistant) }
        page.editor.setOn(true)
        runCurrent()
        assertThat(page.saves).containsExactly(on("uk"))
        assertThat(page.shown).isEqualTo(listening("uk"))
        assertThat(page.blocked).isEqualTo(CallTranslationBlock.NoAssistant)
    }

    @Test
    fun `refused for certain it only listens, and the reason is Rust's after each store, by the one before and the chat read since`() = runTest {
        val page = page()
        page.answer = { done(CallTranslationBlock.AiNotAllowed) }
        page.reason = { _, _, _ -> CallTranslationBlock.NotHere }
        page.editor.setOn(true)
        // Until Rust says another, the one before stands
        assertThat(page.blocked).isNull()
        runCurrent()
        assertThat(page.shown).isEqualTo(listening("uk"))
        assertThat(page.blocked).isEqualTo(CallTranslationBlock.NotHere)
        assertThat(page.isNotSaved).isFalse()
        assertThat(page.editor.state.value.isSaving).isFalse()

        // Whatever was changed, and however it ended, nothing is decided here
        val ends = listOf(done(), refused(CallTranslationBlock.CapReached), FAILED)
        for ((index, end) in ends.withIndex()) {
            page.answer = { end }
            val next = if (index % 2 == 0) CallTranslationBlock.CapReached else CallTranslationBlock.AiNotAllowed
            page.reason = { _, _, _ -> next }
            val before = page.blocked
            page.editor.setFallback(true)
            assertThat(page.blocked).isEqualTo(before)
            runCurrent()
            assertThat(page.asked.last()).isEqualTo(Asked(end, before, page.chat?.tool))
            assertThat(page.blocked).isEqualTo(next)
            page.chat = chat(listening("uk"))
            page.editor.load()
            runCurrent()
            page.reason = { _, _, _ -> CallTranslationBlock.AiNotAllowed }
            page.editor.setLanguage(if (index % 2 == 0) "pl" else "uk")
            runCurrent()
        }
        assertThat(page.changes.toSet()).containsExactly(CallTranslationChange.Switch, CallTranslationChange.Language, CallTranslationChange.AssistantRow)
    }

    @Test
    fun `a page that opens shows its read's own reason`() = runTest {
        val page = page(chat = chat(listening("uk").copy(agentId = null, blocked = CallTranslationBlock.NoAssistant), name = null))
        assertThat(page.blocked).isEqualTo(CallTranslationBlock.NoAssistant)
        assertThat(page.asked).isEmpty()
    }

    @Test
    fun `a chat that couldn't be read after a store is told to Rust as not read`() = runTest {
        val page = page(chat = chat(on("uk")))
        page.answer = {
            page.chat = null
            refused(CallTranslationBlock.AiNotAllowed)
        }
        page.editor.setLanguage("pl")
        runCurrent()
        assertThat(page.shown).isEqualTo(on("uk"))
        assertThat(page.asked).containsExactly(Asked(refused(CallTranslationBlock.AiNotAllowed), before = null, chat = null))
        assertThat(page.blocked).isEqualTo(CallTranslationBlock.AiNotAllowed)
        assertThat(page.isNotSaved).isFalse()
    }

    @Test
    fun `a language that waited behind the switch goes on from what that came to, and one with the row is the row's`() = runTest {
        val page = page()
        val first = CompletableDeferred<CallTranslationStored>()
        val second = CompletableDeferred<CallTranslationStored>()
        page.answer = { if (page.saves.size == 1) first.await() else second.await() }
        page.editor.setOn(true)
        runCurrent()
        page.editor.setLanguage("pl")
        page.reason = { ended, before, _ -> (ended.step as CallTranslationStep.Store).blocked ?: before }
        first.complete(done(CallTranslationBlock.CapReached))
        runCurrent()
        // Rust's word on the first, with no read in between: the second goes on from it
        assertThat(page.asked).containsExactly(Asked(done(CallTranslationBlock.CapReached), before = null, chat = null))
        assertThat(page.changes).containsExactly(CallTranslationChange.Switch, CallTranslationChange.Language).inOrder()
        assertThat(page.shown).isEqualTo(listening("pl"))
        assertThat(page.blocked).isEqualTo(CallTranslationBlock.CapReached)
        page.editor.setLanguage("de")
        page.editor.setFallback(true)
        second.complete(done())
        runCurrent()
        assertThat(page.changes.last()).isEqualTo(CallTranslationChange.AssistantRow)
        assertThat(page.saves.last()).isEqualTo(on("de"))
    }

    @Test
    fun `a chat that couldn't be read is not off, takes no change, and is read again`() = runTest {
        val page = page(chat = null)
        assertThat(page.editor.state.value.reading).isEqualTo(CallTranslationEditor.Reading.Failed)
        page.editor.setOn(true)
        page.editor.setLanguage("pl")
        runCurrent()
        assertThat(page.saves).isEmpty()

        page.chat = chat(on("pl"))
        page.editor.load()
        // Said until it is answered: without a network the message doesn't come and go
        assertThat(page.editor.state.value.reading).isEqualTo(CallTranslationEditor.Reading.Failed)
        assertThat(page.editor.state.value.isReadingAgain).isTrue()
        runCurrent()
        assertThat(page.editor.state.value.isReadingAgain).isFalse()
        assertThat(page.shown).isEqualTo(on("pl"))
        assertThat(page.editor.state.value.agentName).isEqualTo("Nova")
    }

    @Test
    fun `with no catalog at all there is no language to turn it on in, but one that is on shows`() = runTest {
        assertThat(page(myLanguage = null).editor.state.value.reading).isEqualTo(CallTranslationEditor.Reading.Failed)
        assertThat(page(chat = chat(on("pl")), myLanguage = null).shown).isEqualTo(on("pl"))
    }

    @Test
    fun `a change that failed is put back and says so, whatever the server said, until the next`() = runTest {
        val page = page(chat = chat(on("uk")))
        page.answer = { FAILED }
        page.editor.setLanguage("pl")
        assertThat(page.shown.language).isEqualTo("pl")
        assertThat(page.editor.state.value.isSaving).isTrue()
        runCurrent()
        assertThat(page.shown).isEqualTo(on("uk"))
        assertThat(page.editor.state.value.isSaving).isFalse()
        assertThat(page.isNotSaved).isTrue()
        assertThat(page.blocked).isNull()
        page.editor.setLanguage("de")
        assertThat(page.isNotSaved).isFalse()
        runCurrent()
        assertThat(page.isNotSaved).isTrue()
    }

    @Test
    fun `a failure that changed the chat part way shows the chat as it is, and one that can't be read what was before`() = runTest {
        val page = page(chat = chat(on("uk")))
        page.answer = {
            page.chat = chat(on("de"), name = "Juno")
            FAILED
        }
        page.editor.setOn(false)
        runCurrent()
        assertThat(page.shown).isEqualTo(on("de"))
        assertThat(page.editor.state.value.agentName).isEqualTo("Juno")

        page.answer = {
            page.chat = null
            FAILED
        }
        page.editor.setOn(false)
        runCurrent()
        assertThat(page.shown).isEqualTo(on("de"))
    }

    @Test
    fun `a change made during a save shows at once and is saved right after it, whole`() = runTest {
        val page = page()
        val first = CompletableDeferred<CallTranslationStored>()
        page.answer = { if (page.saves.size == 1) first.await() else done() }
        page.editor.setOn(true)
        runCurrent()
        page.editor.setLanguage("pl")
        page.editor.setFallback(false)
        runCurrent()
        assertThat(page.shown).isEqualTo(listening("pl"))
        assertThat(page.saves).hasSize(1)
        first.complete(done())
        runCurrent()
        assertThat(page.saves).containsExactly(on("uk"), listening("pl")).inOrder()
        assertThat(page.shown).isEqualTo(listening("pl"))
        assertThat(page.editor.state.value.isSaving).isFalse()
    }

    @Test
    fun `a change made while the chat is read after a save wins over that read`() = runTest {
        val page = page()
        val reread = CompletableDeferred<Unit>()
        page.beforeRead = { reread.await() }
        page.editor.setOn(true)
        runCurrent()
        page.editor.setLanguage("pl")
        page.beforeRead = {}
        reread.complete(Unit)
        runCurrent()
        assertThat(page.saves).containsExactly(on("uk"), on("pl")).inOrder()
        assertThat(page.shown).isEqualTo(on("pl"))
    }

    @Test
    fun `a refusal takes the change waiting on it along, and the next switch-on is the first again`() = runTest {
        val page = page()
        val first = CompletableDeferred<CallTranslationStored>()
        page.answer = { first.await() }
        page.editor.setOn(true)
        runCurrent()
        page.editor.setLanguage("pl")
        first.complete(FAILED)
        runCurrent()
        assertThat(page.saves).hasSize(1)
        assertThat(page.shown).isEqualTo(off("uk"))

        page.answer = { done() }
        page.editor.setOn(true)
        runCurrent()
        assertThat(page.saves.last()).isEqualTo(on("uk"))
    }

    @Test
    fun `without AI allowed it asks, holding still, and a yes saves the same again`() = runTest {
        val page = page()
        page.answer = { isAiAllowed -> if (isAiAllowed == true) done() else CallTranslationStored.NeedsAiConsent }
        page.editor.setOn(true)
        runCurrent()
        val ask = checkNotNull(page.editor.state.value.awaitsAiConsent)
        assertThat(ask).isEqualTo(CallTranslationAsk(on("uk"), CallTranslationChange.Switch))
        assertThat(page.editor.state.value.isSaving).isTrue()
        page.editor.setLanguage("pl")
        assertThat(page.shown).isEqualTo(on("uk"))

        page.editor.aiConsentAnswered(isAllowed = true, ask)
        runCurrent()
        assertThat(page.saves).containsExactly(on("uk"), on("uk"))
        assertThat(page.changes).containsExactly(CallTranslationChange.Switch, CallTranslationChange.Switch)
        assertThat(page.shown).isEqualTo(on("uk"))
        assertThat(page.editor.state.value.isSaving).isFalse()
        assertThat(page.isNotSaved).isFalse()
    }

    @Test
    fun `not now saves the same without the assistant, and says why it doesn't translate`() = runTest {
        val page = page()
        val answers = mutableListOf<Boolean?>()
        page.answer = { isAiAllowed ->
            answers += isAiAllowed
            if (isAiAllowed == false) done(CallTranslationBlock.AiNotAllowed) else CallTranslationStored.NeedsAiConsent
        }
        page.editor.setOn(true)
        runCurrent()
        page.editor.aiConsentAnswered(isAllowed = false, checkNotNull(page.editor.state.value.awaitsAiConsent))
        runCurrent()
        assertThat(answers).containsExactly(null, false).inOrder()
        assertThat(page.shown).isEqualTo(listening("uk"))
        assertThat(page.blocked).isEqualTo(CallTranslationBlock.AiNotAllowed)
        assertThat(page.isNotSaved).isFalse()
        assertThat(page.editor.state.value.isSaving).isFalse()
        // The row may ask again
        page.editor.setFallback(true)
        runCurrent()
        assertThat(page.editor.state.value.awaitsAiConsent).isEqualTo(CallTranslationAsk(on("uk"), CallTranslationChange.AssistantRow))
    }

    @Test
    fun `what was changed while the arm was out is asked for with it, as the first of them`() = runTest {
        val page = page(chat = chat(on("uk")))
        val first = CompletableDeferred<CallTranslationStored>()
        page.answer = { first.await() }
        page.editor.setLanguage("pl")
        runCurrent()
        page.editor.setLanguage("de")
        page.editor.setFallback(false)
        page.editor.setFallback(true)
        first.complete(CallTranslationStored.NeedsAiConsent)
        runCurrent()
        assertThat(page.editor.state.value.awaitsAiConsent).isEqualTo(CallTranslationAsk(on("de"), CallTranslationChange.AssistantRow))
        assertThat(page.saves).hasSize(1)
    }

    @Test
    fun `a language for a tool the page doesn't know of asks too`() = runTest {
        val page = page(chat = chat(listening("uk")))
        page.answer = { CallTranslationStored.NeedsAiConsent }
        page.editor.setLanguage("pl")
        runCurrent()
        assertThat(page.editor.state.value.awaitsAiConsent).isEqualTo(CallTranslationAsk(listening("pl"), CallTranslationChange.Language))
    }

    @Test
    fun `switched off while the arm was out, nobody is asked about AI`() = runTest {
        val page = page()
        val first = CompletableDeferred<CallTranslationStored>()
        page.answer = { if (page.saves.size == 1) first.await() else done() }
        page.editor.setOn(true)
        runCurrent()
        page.editor.setOn(false)
        first.complete(CallTranslationStored.NeedsAiConsent)
        runCurrent()
        assertThat(page.editor.state.value.awaitsAiConsent).isNull()
        assertThat(page.saves.last().isEnabled).isFalse()
        assertThat(page.editor.state.value.isSaving).isFalse()
    }

    @Test
    fun `a page made again under the question reads the chat first, then saves what was asked for, whatever the answer`() = runTest {
        for (isAllowed in listOf(true, false)) {
            val page = page()
            val made = CallTranslationEditor(AGENT, page::read, page::store, page::reasonAfter, { "uk" }, backgroundScope)
            made.load()
            made.aiConsentAnswered(isAllowed, CallTranslationAsk(on("pl"), CallTranslationChange.AssistantRow))
            assertThat(page.saves).isEmpty()
            runCurrent()
            assertThat(page.saves).containsExactly(on("pl"))
            assertThat(page.changes).containsExactly(CallTranslationChange.AssistantRow)
            assertThat(page.answers).containsExactly(isAllowed)
            assertThat(made.state.value.tool).isEqualTo(on("pl"))
        }
    }

    @Test
    fun `the answer isn't lost where that page can't read the chat`() = runTest {
        val page = page(chat = null)
        page.answer = { FAILED }
        page.editor.aiConsentAnswered(isAllowed = false, CallTranslationAsk(on("pl"), CallTranslationChange.Switch))
        runCurrent()
        assertThat(page.answers).containsExactly(false)
        assertThat(page.editor.state.value.reading).isEqualTo(CallTranslationEditor.Reading.Failed)
        assertThat(page.editor.state.value.isReadingAgain).isFalse()
    }

    private fun TestScope.page(chat: ChatCallTranslation? = chat(off("")), myLanguage: String? = "uk") = Page(this, chat, myLanguage).apply {
        editor.load()
        runCurrent()
    }

    /** A chat that keeps what is saved, unless [answer] says otherwise. */
    private class Page(test: TestScope, var chat: ChatCallTranslation?, myLanguage: String?) {
        val saves = mutableListOf<CallTranslationTool>()
        val changes = mutableListOf<CallTranslationChange>()
        val answers = mutableListOf<Boolean?>()
        var answer: suspend (isAiAllowed: Boolean?) -> CallTranslationStored = { done() }

        /** Rust's answer to which reason stands; by default the store's own. */
        var reason: (CallTranslationStored.Ended, before: CallTranslationBlock?, chat: CallTranslationTool?) -> CallTranslationBlock? = { ended, _, _ ->
            (ended.step as? CallTranslationStep.Store)?.blocked ?: (ended.step as? CallTranslationStep.Refused)?.block
        }
        val asked = mutableListOf<Asked>()
        var beforeRead: suspend () -> Unit = {}
        val editor = CallTranslationEditor(AGENT, ::read, ::store, ::reasonAfter, { myLanguage }, test.backgroundScope)
        val shown get() = editor.state.value.tool
        val blocked get() = editor.state.value.blocked
        val isNotSaved get() = editor.state.value.isNotSaved

        suspend fun read(): ChatCallTranslation? {
            beforeRead()
            return chat
        }

        fun reasonAfter(ended: CallTranslationStored.Ended, before: CallTranslationBlock?, chat: CallTranslationTool?): CallTranslationBlock? {
            asked += Asked(ended, before, chat)
            return reason(ended, before, chat)
        }

        suspend fun store(wanted: CallTranslationTool, change: CallTranslationChange, isAiAllowed: Boolean?): CallTranslationStored {
            saves += wanted
            changes += change
            answers += isAiAllowed
            return answer(isAiAllowed).also {
                val step = (it as? CallTranslationStored.Ended)?.step
                if (step is CallTranslationStep.Store) {
                    val kept = wanted.copy(translatesIfNobodyDoes = wanted.translatesIfNobodyDoes && step.blocked == null)
                    chat = chat(if (kept.isEnabled) kept else off(""))
                }
            }
        }
    }

    /** What Rust was asked for the reason with. */
    private data class Asked(val ended: CallTranslationStored, val before: CallTranslationBlock?, val chat: CallTranslationTool?)

    private companion object {
        val AGENT = AgentId.of("mine")

        /** Handed on as it is; which one is the store's to know. */
        val GESTURE = CallTranslationGesture.AssistantRow
        val FAILED = CallTranslationStored.Ended(CallTranslationStep.Failed(remembersNotNow = false), GESTURE)

        fun done(blocked: CallTranslationBlock? = null) =
            CallTranslationStored.Ended(CallTranslationStep.Store("uk", blocked, remembersNotNow = false), GESTURE)

        fun refused(block: CallTranslationBlock) = CallTranslationStored.Ended(CallTranslationStep.Refused(block, remembersNotNow = false), GESTURE)

        fun chat(tool: CallTranslationTool, name: String? = "Nova") = ChatCallTranslation(tool, name)

        fun off(language: String) = CallTranslationTool(
            isEnabled = false,
            language = language,
            translatesIfNobodyDoes = false,
            toolId = null,
            agentId = AGENT,
            isEditable = true,
        )

        fun on(language: String) = off(language).copy(isEnabled = true, translatesIfNobodyDoes = true)

        fun listening(language: String) = off(language).copy(isEnabled = true)
    }
}
