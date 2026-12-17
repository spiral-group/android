/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.settings

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentPersona
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.agents.api.model.VisitorPolicy
import io.element.android.libraries.agents.api.model.VoiceLanguage
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentDetail
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anEditSchema
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AgentSettingsPresenterTest {
    private val store = FakeAgentsStore()
    private val snackbarDispatcher = SnackbarDispatcher()
    private val edits = mutableListOf<AgentEdit>()
    private var editResult: AgentsResult<Unit> = AgentsResult.Success(Unit)

    /** Holds each write until it is completed, when set. */
    private var gate: CompletableDeferred<Unit>? = null

    /** As [gate], but left to the test: an answer that comes after the page is gone. */
    private var lateAnswer: CompletableDeferred<Unit>? = null
    private val repository = object : AgentsRepository by FakeAgentsRepository() {
        override suspend fun editAgent(id: AgentId, edit: AgentEdit): AgentsResult<Unit> {
            edits += edit
            gate?.await()
            lateAnswer?.await()
            return editResult
        }
    }
    private val persona = AgentPersona(ownerDisplayName = "Ann", tone = "Calm", greeting = "Hello", visitorGreeting = "Good day")

    private fun givenRead(
        persona: AgentPersona? = this.persona,
        visitorPolicy: VisitorPolicy? = VisitorPolicy.AskFirst,
        schema: Boolean = true,
    ) {
        store.givenLoaded(
            AgentsResource.Agent(AN_AGENT_ID),
            anAgentPage(detail = anAgentDetail(persona = persona, visitorPolicy = visitorPolicy, isShownInSearch = false)),
        )
        if (schema) store.givenLoaded(AgentsResource.EditSchema(AN_AGENT_ID), anEditSchema(greeting = TextBounds(1, 8)))
    }

    @Test
    fun `the people page shows its rows from what is held, and reads the agent and the limits`() = runTest {
        givenRead()
        createAgentSettingsPresenter(AgentSettingsSection.People).testOnScreen {
            val state = awaitLast()
            assertThat(state.policy).isEqualTo(SettingSlot.Shown(VisitorPolicy.AskFirst, isEnabled = true))
            assertThat(state.search).isEqualTo(SettingSlot.Shown(false, isEnabled = true))
            assertThat(state.language).isEqualTo(SettingSlot.Hidden)
            assertThat(state.texts.keys).containsExactly(PersonaField.VisitorGreeting)
            assertThat(state.texts.getValue(PersonaField.VisitorGreeting)).isEqualTo(
                PersonaText(value = "Good day", count = 8, max = 500, issue = null, isEditable = true)
            )
            assertThat(state.hasText).isTrue()
            assertThat(store.shown).containsExactly(AgentsResource.Agent(AN_AGENT_ID), AgentsResource.EditSchema(AN_AGENT_ID))
        }
    }

    @Test
    fun `values not read yet hold their slots and take no tap`() = runTest {
        createAgentSettingsPresenter(AgentSettingsSection.People).testOnScreen {
            val state = awaitLast()
            assertThat(state.policy).isEqualTo(SettingSlot.Unread)
            assertThat(state.search).isEqualTo(SettingSlot.Unread)
            assertThat(state.texts.getValue(PersonaField.VisitorGreeting).value).isNull()
            assertThat(state.texts.getValue(PersonaField.VisitorGreeting).max).isNull()
            state.eventSink(AgentSettingsEvent.SetPolicy(VisitorPolicy.Reply))
            state.eventSink(AgentSettingsEvent.SetSearch(true))
            awaitLast()
            assertThat(edits).isEmpty()
        }
    }

    @Test
    fun `a value this build doesn't know hides its row`() = runTest {
        givenRead(visitorPolicy = null)
        createAgentSettingsPresenter(AgentSettingsSection.People).testOnScreen {
            assertThat(awaitLast().policy).isEqualTo(SettingSlot.Hidden)
        }
    }

    @Test
    fun `a choice is written at once with only itself, and one write at a time`() = runTest {
        givenRead()
        gate = CompletableDeferred()
        createAgentSettingsPresenter(AgentSettingsSection.People).testOnScreen {
            awaitLast().eventSink(AgentSettingsEvent.SetPolicy(VisitorPolicy.Reply))
            val writing = awaitLast()
            // The new value at once, and nothing else takes a tap meanwhile
            assertThat(writing.policy).isEqualTo(SettingSlot.Shown(VisitorPolicy.Reply, isEnabled = false))
            assertThat(writing.isWriting).isTrue()
            writing.eventSink(AgentSettingsEvent.SetSearch(true))
            awaitLast()
            gate?.complete(Unit)
            assertThat(awaitLast().isWriting).isFalse()
            assertThat(edits).containsExactly(AgentEdit(visitorPolicy = VisitorPolicy.Reply))
            // The store holds the write's answer; the same value again is no write
            store.givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(visitorPolicy = VisitorPolicy.Reply)))
            assertThat(awaitLast().policy).isEqualTo(SettingSlot.Shown(VisitorPolicy.Reply, isEnabled = true))
            awaitLast().eventSink(AgentSettingsEvent.SetPolicy(VisitorPolicy.Reply))
            awaitLast()
            assertThat(edits).hasSize(1)
        }
    }

    @Test
    fun `a choice outlives the page left before the server answered`() = runTest {
        givenRead()
        editResult = AgentsResult.Failure(AgentsError.Server(500))
        val answer = CompletableDeferred<Unit>().also { lateAnswer = it }
        launch {
            delay(10_000)
            answer.complete(Unit)
        }
        createAgentSettingsPresenter(AgentSettingsSection.People).testOnScreen {
            awaitLast().eventSink(AgentSettingsEvent.SetPolicy(VisitorPolicy.Off))
            awaitLast()
        }
        advanceTimeBy(20_000)
        runCurrent()
        // The failure is still said, and what the server holds read again
        assertThat(snackbarDispatcher.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_agent_edit_failure)
        assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
    }

    @Test
    fun `a failed choice steps back, says so, and reads the agent again`() = runTest {
        givenRead()
        editResult = AgentsResult.Failure(AgentsError.Server(500))
        createAgentSettingsPresenter(AgentSettingsSection.People).testOnScreen {
            awaitLast().eventSink(AgentSettingsEvent.SetSearch(true))
            val state = awaitLast()
            assertThat(state.search).isEqualTo(SettingSlot.Shown(false, isEnabled = true))
            assertThat(state.snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_agent_edit_failure)
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
            assertThat(edits).containsExactly(AgentEdit(isShownInSearch = true))
        }
    }

    @Test
    fun `the texts are closed until the agent and the limits are known`() = runTest {
        givenRead(schema = false)
        createAgentSettingsPresenter(AgentSettingsSection.Character).testOnScreen {
            val state = awaitLast()
            assertThat(state.texts.values.map { it.isEditable }).containsExactly(false, false, false)
            assertThat(state.texts.getValue(PersonaField.Greeting).value).isEqualTo("Hello")
            state.eventSink(AgentSettingsEvent.TextChanged(PersonaField.Greeting, "Hey"))
            assertThat(awaitLast().texts.getValue(PersonaField.Greeting).value).isEqualTo("Hello")
            assertThat(awaitLast().canSave).isFalse()
        }
    }

    @Test
    fun `only the changed texts are sent, trimmed, then Saved, and the page stays`() = runTest {
        givenRead()
        createAgentSettingsPresenter(AgentSettingsSection.Character).testOnScreen {
            assertThat(awaitLast().canSave).isFalse()
            awaitLast().eventSink(AgentSettingsEvent.TextChanged(PersonaField.Greeting, "  Hey  "))
            // The same words with other spaces are no change
            awaitLast().eventSink(AgentSettingsEvent.TextChanged(PersonaField.OwnerDisplayName, " Ann "))
            val changed = awaitLast()
            assertThat(changed.canSave).isTrue()
            changed.eventSink(AgentSettingsEvent.Save)
            val saved = awaitLast()
            assertThat(edits).containsExactly(AgentEdit(greeting = "Hey"))
            assertThat(saved.save).isEqualTo(AsyncAction.Uninitialized)
            assertThat(saved.snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_agent_settings_saved)
        }
    }

    @Test
    fun `an emptied or too long text blocks Save, an unchanged one never does`() = runTest {
        // The server's own owner name is longer than its limit: untouched, it blocks nothing
        givenRead(persona = persona.copy(ownerDisplayName = "A".repeat(70)))
        createAgentSettingsPresenter(AgentSettingsSection.Character).testOnScreen {
            assertThat(awaitLast().texts.getValue(PersonaField.OwnerDisplayName).issue).isNull()
            awaitLast().eventSink(AgentSettingsEvent.TextChanged(PersonaField.Greeting, "   "))
            val emptied = awaitLast()
            assertThat(emptied.texts.getValue(PersonaField.Greeting).issue).isEqualTo(PersonaIssue.Empty)
            assertThat(emptied.canSave).isFalse()
            emptied.eventSink(AgentSettingsEvent.TextChanged(PersonaField.Greeting, "Hello 👋 there"))
            val tooLong = awaitLast()
            // Code points: the emoji is one
            assertThat(tooLong.texts.getValue(PersonaField.Greeting).count).isEqualTo(13)
            assertThat(tooLong.texts.getValue(PersonaField.Greeting).issue).isEqualTo(PersonaIssue.TooLong)
            assertThat(tooLong.canSave).isFalse()
            tooLong.eventSink(AgentSettingsEvent.TextChanged(PersonaField.Greeting, "Hello 👋"))
            assertThat(awaitLast().canSave).isTrue()
        }
    }

    @Test
    fun `a preset tone is written at once as its words, and «Your own» only opens the field`() = runTest {
        givenRead()
        createAgentSettingsPresenter(AgentSettingsSection.Character).testOnScreen {
            // The tone it has already: no write
            awaitLast().eventSink(AgentSettingsEvent.SelectTone(" calm "))
            awaitLast().eventSink(AgentSettingsEvent.SelectTone(null))
            val custom = awaitLast()
            assertThat(custom.isToneCustom).isTrue()
            assertThat(edits).isEmpty()
            custom.eventSink(AgentSettingsEvent.TextChanged(PersonaField.Tone, "Warm"))
            awaitLast().eventSink(AgentSettingsEvent.SelectTone("Friendly"))
            val preset = awaitLast()
            assertThat(preset.isToneCustom).isFalse()
            assertThat(edits).containsExactly(AgentEdit(tone = "Friendly"))
            // The typed tone went with the preset: nothing is left to save
            assertThat(preset.canSave).isFalse()
        }
    }

    @Test
    fun `a failed save keeps what was typed, and what wasn't follows the server`() = runTest {
        givenRead()
        editResult = AgentsResult.Failure(AgentsError.Transport)
        createAgentSettingsPresenter(AgentSettingsSection.Character).testOnScreen {
            awaitLast().eventSink(AgentSettingsEvent.TextChanged(PersonaField.Greeting, "Hey"))
            awaitLast().eventSink(AgentSettingsEvent.Save)
            val failed = awaitLast()
            assertThat(failed.save).isInstanceOf(AsyncAction.Failure::class.java)
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
            store.givenLoaded(
                AgentsResource.Agent(AN_AGENT_ID),
                anAgentPage(detail = anAgentDetail(persona = persona.copy(ownerDisplayName = "Anna", greeting = "Hi"))),
            )
            val reread = awaitLast()
            assertThat(reread.texts.getValue(PersonaField.Greeting).value).isEqualTo("Hey")
            assertThat(reread.texts.getValue(PersonaField.OwnerDisplayName).value).isEqualTo("Anna")
            reread.eventSink(AgentSettingsEvent.ClearError)
            assertThat(awaitLast().canSave).isTrue()
        }
    }

    @Test
    fun `Back asks before discarding a change, and its Save leaves once saved`() = runTest {
        givenRead()
        createAgentSettingsPresenter(AgentSettingsSection.Character).testOnScreen {
            awaitLast().eventSink(AgentSettingsEvent.Back)
            assertThat(awaitLast().save).isEqualTo(AsyncAction.Success(Unit))
            awaitLast().eventSink(AgentSettingsEvent.ClearError)
            awaitLast().eventSink(AgentSettingsEvent.TextChanged(PersonaField.Greeting, "Hey"))
            awaitLast().eventSink(AgentSettingsEvent.Back)
            assertThat(awaitLast().save).isEqualTo(AsyncAction.ConfirmingCancellation)
            awaitLast().eventSink(AgentSettingsEvent.Save)
            assertThat(awaitLast().save).isEqualTo(AsyncAction.Success(Unit))
            assertThat(edits).containsExactly(AgentEdit(greeting = "Hey"))
        }
    }

    @Test
    fun `an agent never read and failed replaces the form, and Retry reads it again`() = runTest {
        store.givenRead(AgentsResource.Agent(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Transport))
        store.givenLoaded(AgentsResource.EditSchema(AN_AGENT_ID), anEditSchema())
        createAgentSettingsPresenter(AgentSettingsSection.People).testOnScreen {
            val state = awaitLast()
            assertThat(state.isUnavailable).isTrue()
            state.eventSink(AgentSettingsEvent.Retry)
            awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
        }
    }

    @Test
    fun `only the limits failed, so the values stay, the texts closed, and Retry reads the limits`() = runTest {
        givenRead(schema = false)
        store.givenRead(AgentsResource.EditSchema(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Server(500)))
        createAgentSettingsPresenter(AgentSettingsSection.Character).testOnScreen {
            val state = awaitLast()
            assertThat(state.isUnavailable).isFalse()
            assertThat(state.areBoundsFailed).isTrue()
            assertThat(state.texts.getValue(PersonaField.OwnerDisplayName).value).isEqualTo("Ann")
            assertThat(state.texts.getValue(PersonaField.OwnerDisplayName).isEditable).isFalse()
            state.eventSink(AgentSettingsEvent.Retry)
            awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.EditSchema(AN_AGENT_ID))
        }
    }

    @Test
    fun `the calls page writes the language at once and reads no limits`() = runTest {
        givenRead()
        createAgentSettingsPresenter(AgentSettingsSection.Calls).testOnScreen {
            val state = awaitLast()
            assertThat(state.hasText).isFalse()
            assertThat(state.language).isEqualTo(SettingSlot.Shown(VoiceLanguage.English, isEnabled = true))
            state.eventSink(AgentSettingsEvent.SetLanguage(VoiceLanguage.Ukrainian))
            awaitLast()
            assertThat(edits).containsExactly(AgentEdit(voiceLanguage = VoiceLanguage.Ukrainian))
            assertThat(store.shown).containsExactly(AgentsResource.Agent(AN_AGENT_ID))
        }
    }

    private var last: AgentSettingsState? = null

    private suspend fun AgentSettingsPresenter.testOnScreen(block: suspend TurbineTestContext<AgentSettingsState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            try {
                block()
            } finally {
                // A write held at the gate ends even when an assertion failed, so a red test can't hang
                gate?.complete(Unit)
            }
        }
    }

    private suspend fun TurbineTestContext<AgentSettingsState>.awaitLast(): AgentSettingsState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }

    private fun createAgentSettingsPresenter(section: AgentSettingsSection) = AgentSettingsPresenter(
        agentId = AN_AGENT_ID,
        section = section,
        store = store,
        repository = repository,
        snackbarDispatcher = snackbarDispatcher,
    )
}
