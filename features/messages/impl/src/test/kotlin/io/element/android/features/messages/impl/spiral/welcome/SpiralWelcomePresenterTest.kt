/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.welcome

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.cash.turbine.Event
import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeReads
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.toolbox.api.strings.StringProvider
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** W3 § 10.5, iOS `SpiralWelcomeWatch` and `sendWelcomeStarter`: what the welcome offers, read only while it may, and one starter sent. */
class SpiralWelcomePresenterTest {
    private val assistant = UserId("@assistant-anna:spiral.md")
    private val awaiting = SpiralWelcomeContent("Anna", isPersonalAssistant = true, senderId = assistant, plainBody = null, awaitsOwner = true)
    private val granted = AiConsent(granted = true, currentVersion = "2", decidedVersion = "2")
    private val refused = AiConsent(granted = false, currentVersion = "2", decidedVersion = "2")

    private val sent = mutableListOf<Pair<String, String?>>()
    private val timeline = FakeTimeline().apply {
        sendMessageLambda = { body, html, _, _, _ ->
            sent += body to html
            Result.success(Unit)
        }
    }

    /** Each starter's message by its key, so the test sees which was sent. */
    private val strings = object : StringProvider by FakeStringProvider() {
        override fun getString(resId: Int): String = when (resId) {
            SpiralStrings.notice_welcome_starter_summary_message -> "Sum up a chat for me"
            SpiralStrings.notice_welcome_starter_contact_message -> "Remember something about a contact for me"
            else -> "Set a reminder for me"
        }
    }

    private fun store(ownership: AgentOwnership = AgentOwnership.Own(anAgentCard(userId = assistant))) =
        FakeAgentsStore().apply { givenOwnership(assistant, ownership) }

    private fun consent(read: () -> AiConsentRead): FakeAiConsentService {
        lateinit var service: FakeAiConsentService
        service = FakeAiConsentService(refreshResult = { read().also { if (it is AiConsentRead.Known) service.value.value = it.consent } })
        return service
    }

    private fun TestScope.starts() = SpiralWelcomeStarts(FakeJoinedRoom(liveTimeline = timeline, roomCoroutineScope = this))

    private fun TestScope.presenter(
        content: SpiralWelcomeContent = awaiting,
        store: FakeAgentsStore = store(),
        reads: SpiralNoticeReads = SpiralNoticeReads(consent { AiConsentRead.Known(granted) }, FakeMatrixClient()),
        starts: SpiralWelcomeStarts = starts(),
        routes: FakeHomeRoutes = FakeHomeRoutes(),
    ) = SpiralWelcomePresenter(content, store, reads, starts, strings, routes)

    @Test
    fun `the own assistant's welcome offers the starters once a grant is read, nothing before`() = runTest {
        val store = store()
        presenter(store = store).test {
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.Starters)
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)
        }
    }

    @Test
    fun `without a grant it offers the way to allow AI, which opens Privacy`() = runTest {
        val routes = FakeHomeRoutes()
        presenter(reads = SpiralNoticeReads(consent { AiConsentRead.Known(refused) }, FakeMatrixClient()), routes = routes).test {
            skipItems(1)
            val state = awaitItem()
            assertThat(state.extras).isEqualTo(SpiralWelcomeExtras.AllowAi)
            state.eventSink(SpiralWelcomeEvent.OpenAiSettings)
            assertThat(routes.opened).containsExactly(HomeRoute.Settings(SettingsTarget.Privacy))
        }
    }

    @Test
    fun `a failed consent read still offers the starters`() = runTest {
        presenter(reads = SpiralNoticeReads(consent { AiConsentRead.Failed }, FakeMatrixClient())).test {
            skipItems(1)
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.Starters)
        }
    }

    @Test
    fun `a server without a platform offers nothing`() = runTest {
        presenter(reads = SpiralNoticeReads(consent { AiConsentRead.NoPlatform }, FakeMatrixClient())).test {
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
            advanceUntilIdle()
            val later = cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<SpiralWelcomeState>>().map { it.value.extras }
            assertThat(later.toSet() - SpiralWelcomeExtras.None).isEmpty()
        }
    }

    @Test
    fun `allowing AI in Settings turns «Allow AI» into the starters`() = runTest {
        val consent = consent { AiConsentRead.Known(refused) }
        presenter(reads = SpiralNoticeReads(consent, FakeMatrixClient())).test {
            skipItems(1)
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.AllowAi)
            consent.value.value = granted
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.Starters)
        }
    }

    @Test
    fun `a starter asked for under «Allow AI» sends nothing`() = runTest {
        val starts = starts()
        presenter(reads = SpiralNoticeReads(consent { AiConsentRead.Known(refused) }, FakeMatrixClient()), starts = starts).test {
            skipItems(1)
            val state = awaitItem()
            assertThat(state.extras).isEqualTo(SpiralWelcomeExtras.AllowAi)
            state.eventSink(SpiralWelcomeEvent.SendStarter(SpiralWelcomeStarter.Summary))
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(starts.hasSent.value).isFalse()
        assertThat(sent).isEmpty()
    }

    @Test
    fun `someone else's agent, another of mine, or one not yet known gets nothing`() = runTest {
        for (ownership in listOf(
            AgentOwnership.SomeoneElses,
            AgentOwnership.Own(anAgentCard(userId = assistant, kind = AgentKind.Other)),
            AgentOwnership.Unknown(isReading = true),
        )) {
            presenter(store = store(ownership)).test {
                assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
                advanceUntilIdle()
                val later = cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<SpiralWelcomeState>>().map { it.value.extras }
                assertThat(later.toSet() - SpiralWelcomeExtras.None).isEmpty()
            }
        }
    }

    @Test
    fun `whose the agent is, read before and failed, is asked again once while the welcome shows`() = runTest {
        val store = store(AgentOwnership.Unknown(isReading = false))
        presenter(store = store).test {
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
            store.givenOwnership(assistant, AgentOwnership.Unknown(isReading = true))
            store.givenOwnership(assistant, AgentOwnership.Unknown(isReading = false))
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(store.refreshed).containsExactly(AgentsResource.Spaces)
    }

    @Test
    fun `a welcome the person has answered offers nothing once AI is allowed, and doesn't ask whose the agent is`() = runTest {
        val store = store()
        presenter(content = awaiting.copy(awaitsOwner = false), store = store).test {
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
            advanceUntilIdle()
            val later = cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<SpiralWelcomeState>>().map { it.value.extras }
            assertThat(later.toSet() - SpiralWelcomeExtras.None).isEmpty()
        }
        assertThat(store.shown).isEmpty()
    }

    @Test
    fun `without a grant the way to allow AI stays after the person has written, and goes when they allow it`() = runTest {
        val consent = consent { AiConsentRead.Known(refused) }
        presenter(content = awaiting.copy(awaitsOwner = false), reads = SpiralNoticeReads(consent, FakeMatrixClient())).test {
            var state = awaitItem()
            while (state.extras != SpiralWelcomeExtras.AllowAi) state = awaitItem()
            consent.value.value = granted
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `«Allow AI» doesn't leave for a moment as the first message is written`() = runTest {
        val store = store()
        val reads = SpiralNoticeReads(consent { AiConsentRead.Known(refused) }, FakeMatrixClient())
        val starts = starts()
        var content by mutableStateOf(awaiting)
        // As the row: the rows pass stamps new content, and with it comes a new presenter in the same place
        val row = Presenter { remember(content) { presenter(content = content, store = store, reads = reads, starts = starts) }.present() }
        row.test {
            while (awaitItem().extras != SpiralWelcomeExtras.AllowAi) Unit
            content = awaiting.copy(awaitsOwner = false)
            advanceUntilIdle()
            val later = cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<SpiralWelcomeState>>().map { it.value.extras }
            assertThat(later).isNotEmpty()
            assertThat(later.toSet()).containsExactly(SpiralWelcomeExtras.AllowAi)
        }
    }

    @Test
    fun `an answered welcome of somebody else's assistant offers nothing, whatever the reader's consent`() = runTest {
        val reads = SpiralNoticeReads(consent { AiConsentRead.Known(refused) }, FakeMatrixClient())
        presenter(content = awaiting.copy(awaitsOwner = false), store = store(AgentOwnership.SomeoneElses), reads = reads).test {
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
            advanceUntilIdle()
            val later = cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<SpiralWelcomeState>>().map { it.value.extras }
            assertThat(later.toSet() - SpiralWelcomeExtras.None).isEmpty()
        }
    }

    @Test
    fun `a starter is sent once as plain text and hides the starters, a second tap and the row made again send nothing`() = runTest {
        val store = store()
        val starts = starts()
        presenter(store = store, starts = starts).test {
            skipItems(1)
            val state = awaitItem()
            assertThat(state.extras).isEqualTo(SpiralWelcomeExtras.Starters)
            state.eventSink(SpiralWelcomeEvent.SendStarter(SpiralWelcomeStarter.Summary))
            state.eventSink(SpiralWelcomeEvent.SendStarter(SpiralWelcomeStarter.Contact))
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
            cancelAndIgnoreRemainingEvents()
        }
        // The send outlives the row
        advanceUntilIdle()
        assertThat(sent).containsExactly("Sum up a chat for me" to null)
        assertThat(store.shown).isEmpty()
        // The row scrolled out and back before the echo: still the content that awaits the owner
        presenter(store = store, starts = starts).test {
            val state = awaitItem()
            assertThat(state.extras).isEqualTo(SpiralWelcomeExtras.None)
            state.eventSink(SpiralWelcomeEvent.SendStarter(SpiralWelcomeStarter.Summary))
            advanceUntilIdle()
            val later = cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<SpiralWelcomeState>>().map { it.value.extras }
            assertThat(later.toSet() - SpiralWelcomeExtras.None).isEmpty()
        }
        assertThat(sent).hasSize(1)
        assertThat(store.shown).isEmpty()
    }

    @Test
    fun `a send that fails offers the starters again`() = runTest {
        timeline.sendMessageLambda = { _, _, _, _, _ -> Result.failure(IllegalStateException("offline")) }
        presenter().test {
            skipItems(1)
            val state = awaitItem()
            state.eventSink(SpiralWelcomeEvent.SendStarter(SpiralWelcomeStarter.Reminder))
            assertThat(awaitItem().extras).isEqualTo(SpiralWelcomeExtras.None)
            // Shown again: whose the agent is and the consent come back from what the room knows
            while (true) {
                if (awaitItem().extras == SpiralWelcomeExtras.Starters) break
            }
        }
    }
}
