/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.yourdata

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.ListSessionsResponse
import io.element.android.libraries.agentplatform.api.model.VoiceSessionView
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.agentplatform.test.rest.FakeVoiceSessionsApi
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.paths.SessionPaths
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.time.Instant

/** W10 § 8.5: export rows, calls with their states, the file gone after the sheet. */
class YourDataPresenterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val snackbarDispatcher = SnackbarDispatcher()
    private val sessionObserver = FakeSessionObserver()

    @Test
    fun `calls load, and a failed first page says so with Retry, never as an empty list`() = runTest {
        var fail = true
        val presenter = createYourDataPresenter(calls = { _, _ ->
            if (fail) {
                AgentPlatformResult.Failure(
                    AgentPlatformError.Http(500)
                )
            } else {
                AgentPlatformResult.Success(ListSessionsResponse(listOf(aSession("1")), nextCursor = "next"))
            }
        })
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            assertThat(awaitItem().calls).isEqualTo(CallsState.Loading)
            val failed = awaitState { it.calls == CallsState.Failed }
            fail = false
            failed.eventSink(YourDataEvent.RetryCalls)
            val loaded = awaitState { it.calls is CallsState.Loaded }.calls as CallsState.Loaded
            assertThat(loaded.rows.map { it.id }).containsExactly("1")
            assertThat(loaded.nextCursor).isEqualTo("next")
        }
    }

    @Test
    fun `an export goes to the share sheet, one at a time, and its file goes when the sheet closes`() = runTest {
        val answer = CompletableDeferred<AgentPlatformResult<ResponseBody>>()
        var exports = 0
        val presenter = createYourDataPresenter(exportMe = {
            exports++
            answer.await()
        })
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            val ready = awaitState { it.calls is CallsState.Loaded }
            ready.eventSink(YourDataEvent.ExportAccount)
            val running = awaitState { it.exporting == ExportTarget.Account }
            running.eventSink(YourDataEvent.ExportAccount)
            running.eventSink(YourDataEvent.ExportCall("1"))
            answer.complete(AgentPlatformResult.Success("{}".toResponseBody()))
            val sharing = awaitState { it.shareFile != null }
            assertThat(sharing.exporting).isNull()
            val file = sharing.shareFile!!
            assertThat(file.exists()).isTrue()
            assertThat(exports).isEqualTo(1)

            sharing.eventSink(YourDataEvent.ShareClosed)
            assertThat(awaitItem().shareFile).isNull()
            advanceUntilIdle()
            assertThat(file.exists()).isFalse()
        }
    }

    @Test
    fun `a failed export says so and leaves no file`() = runTest {
        val presenter = createYourDataPresenter(exportMe = { AgentPlatformResult.Failure(AgentPlatformError.Http(503)) })
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitState { it.calls is CallsState.Loaded }.eventSink(YourDataEvent.ExportAccount)
            awaitState { it.exporting == ExportTarget.Account }
            assertThat(awaitState { it.exporting == null }.shareFile).isNull()
            assertThat(snackbarDispatcher.snackbarMessage.filterNotNull().first().messageResId).isEqualTo(SpiralStrings.screen_your_data_export_failed)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(folder.root.walk().filter { it.isFile }.toList()).isEmpty()
    }

    @Test
    fun `a file ready for the sheet survives a recreation, and the sheet's result then removes it`() = runTest {
        val presenter = createYourDataPresenter()
        val registry = SaveableStateRegistry(restoredValues = null) { true }
        var saved: Map<String, List<Any?>> = emptyMap()
        lateinit var file: java.io.File
        var current = registry
        // One root for both compositions: a saved value is found by its place in the composition
        val page = @Composable { presenter.presentWith(current) }
        moleculeFlow(RecompositionMode.Immediate, body = page).filterNotNull().test {
            awaitState { it.calls is CallsState.Loaded }.eventSink(YourDataEvent.ExportAccount)
            file = awaitState { it.shareFile != null }.shareFile!!
            saved = registry.performSave()
            cancelAndIgnoreRemainingEvents()
        }
        // The page comes back, after a process death too: the sheet's result reaches it
        current = SaveableStateRegistry(restoredValues = saved) { true }
        moleculeFlow(RecompositionMode.Immediate, body = page).filterNotNull().test {
            val back = awaitItem()
            assertThat(back.shareFile).isEqualTo(file)
            back.eventSink(YourDataEvent.ShareClosed)
            assertThat(awaitState { it.shareFile == null }.shareFile).isNull()
            advanceUntilIdle()
            assertThat(file.exists()).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The same place in a composition for both: the saved values are found by it. */
    @Composable
    private fun YourDataPresenter.presentWith(registry: SaveableStateRegistry): YourDataState? {
        // The outer composition reads it, so that each new state is emitted
        val state = remember { mutableStateOf<YourDataState?>(null) }
        CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { state.value = present() }
        return state.value
    }

    private suspend fun ReceiveTurbine<YourDataState>.awaitState(predicate: (YourDataState) -> Boolean): YourDataState {
        while (true) {
            val state = awaitItem()
            if (predicate(state)) return state
        }
    }

    private fun aSession(id: String) = VoiceSessionView(
        agentId = "agent",
        agentMxid = "@agent-1:spiral.md",
        createdAt = Instant.fromEpochSeconds(1_760_000_000),
        id = id,
        leavePolicy = "call_end",
        modeState = JsonObject(emptyMap()),
        roomId = "!room:spiral.md",
        state = "ended",
        voiceMode = "assistant",
        wasRoomMemberBefore = true,
        startedAt = Instant.fromEpochSeconds(1_760_000_000),
        endedAt = Instant.fromEpochSeconds(1_760_001_500),
    )

    private fun TestScope.createYourDataPresenter(
        calls: (Long?, String?) -> AgentPlatformResult<ListSessionsResponse> = { _, _ -> AgentPlatformResult.Success(ListSessionsResponse(emptyList())) },
        exportMe: suspend () -> AgentPlatformResult<ResponseBody> = { AgentPlatformResult.Success("{}".toResponseBody()) },
    ) = YourDataPresenter(
        client = FakeAgentPlatformClient(
            me = object : MeApi by FakeMeApi() {
                override suspend fun exportMe() = exportMe()
            },
            voiceSessions = FakeVoiceSessionsApi(listForOwnerResult = calls),
        ),
        matrixClient = FakeMatrixClient(),
        exports = PersonalDataExports(
            appCache = folder.root,
            dispatchers = testCoroutineDispatchers(),
            matrixClient = FakeMatrixClient(sessionPaths = SessionPaths(fileDirectory = folder.root, cacheDirectory = File(folder.root, "sessions/a"))),
            sessionObserver = sessionObserver,
            memory = PersonalDataExportsMemory(),
        ),
        snackbarDispatcher = snackbarDispatcher,
        appCoroutineScope = this,
    )
}
