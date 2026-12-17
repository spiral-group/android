/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.yourdata

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.ResponseBody
import timber.log.Timber
import java.io.File
import java.time.Instant
import kotlin.time.toJavaInstant

/** As iOS asks for (`AgentPlatformService+PersonalData.swift`). */
internal const val CALLS_PAGE_SIZE = 50L

@Immutable
data class CallRow(
    val id: String,
    /** Null: the room isn't known here (`screen_your_data_call_unknown_room`). */
    val roomName: String?,
    val startedAt: Instant,
    /** Null: the call is ongoing. */
    val endedAt: Instant?,
    /** When the call began talking; null without one, and then no duration. */
    val talkStartedAt: Instant?,
)

@Immutable
sealed interface CallsState {
    data object Loading : CallsState

    /** The first page failed: the section says so, with Retry. A failure is never an empty list. */
    data object Failed : CallsState

    data class Loaded(val rows: ImmutableList<CallRow>, val nextCursor: String?, val isLoadingMore: Boolean) : CallsState
}

@Immutable
sealed interface ExportTarget {
    data object Account : ExportTarget

    data class Call(val id: String) : ExportTarget
}

@Immutable
data class YourDataState(
    /** The export being written: every export row waits. */
    val exporting: ExportTarget?,
    val calls: CallsState,
    /** A file ready for the share sheet. */
    val shareFile: File?,
    val eventSink: (YourDataEvent) -> Unit,
)

sealed interface YourDataEvent {
    data object ExportAccount : YourDataEvent
    data class ExportCall(val id: String) : YourDataEvent
    data object LoadMoreCalls : YourDataEvent
    data object RetryCalls : YourDataEvent

    /** The share sheet closed, whatever the person did there. */
    data object ShareClosed : YourDataEvent
}

/** Your data (W10 § 8.5): the account's export, each call's export, what the memory holds. */
@Inject
class YourDataPresenter(
    private val client: AgentPlatformClient,
    private val matrixClient: MatrixClient,
    private val exports: PersonalDataExports,
    private val snackbarDispatcher: SnackbarDispatcher,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) : Presenter<YourDataState> {
    @Composable
    override fun present(): YourDataState {
        val scope = rememberCoroutineScope()
        var exporting by remember { mutableStateOf<ExportTarget?>(null) }
        // Through a recreation and a process death: the sheet's result comes back to the new page, which then removes the file
        var sharePath by rememberSaveable { mutableStateOf<String?>(null) }
        var calls by remember { mutableStateOf<CallsState>(CallsState.Loading) }
        var firstPageReads by remember { mutableIntStateOf(0) }

        LaunchedEffect(firstPageReads) {
            calls = CallsState.Loading
            calls = loadCalls(cursor = null)?.let { (rows, next) -> CallsState.Loaded(rows, next, isLoadingMore = false) } ?: CallsState.Failed
        }

        fun export(target: ExportTarget, kind: PersonalDataExports.Kind, request: suspend () -> AgentPlatformResult<ResponseBody>) {
            if (exporting != null || sharePath != null) return
            exporting = target
            scope.launch {
                val file = when (val answer = request()) {
                    is AgentPlatformResult.Success -> runCatchingExceptions { exports.write(answer.value, kind) }
                        .onFailure { Timber.w("Could not write an export: ${it.javaClass.simpleName}") }
                        .getOrNull()
                    is AgentPlatformResult.Failure -> null.also { Timber.w("Could not fetch an export: ${answer.error.message}") }
                }
                exporting = null
                if (file == null) snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_your_data_export_failed)) else sharePath = file.path
            }
        }

        fun handle(event: YourDataEvent) {
            when (event) {
                YourDataEvent.ExportAccount -> export(ExportTarget.Account, PersonalDataExports.Kind.Account) { client.me.exportMe() }
                is YourDataEvent.ExportCall -> {
                    val row = (calls as? CallsState.Loaded)?.rows?.firstOrNull { it.id == event.id } ?: return
                    export(ExportTarget.Call(row.id), PersonalDataExports.Kind.Call(row.startedAt)) { client.voiceSessions.export(row.id) }
                }
                YourDataEvent.LoadMoreCalls -> {
                    val loaded = calls as? CallsState.Loaded ?: return
                    val cursor = loaded.nextCursor ?: return
                    if (loaded.isLoadingMore) return
                    calls = loaded.copy(isLoadingMore = true)
                    scope.launch {
                        val page = loadCalls(cursor)
                        val shown = calls as? CallsState.Loaded ?: return@launch
                        calls = if (page == null) {
                            snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_your_data_calls_load_failed))
                            shown.copy(isLoadingMore = false)
                        } else {
                            CallsState.Loaded((shown.rows + page.first).toImmutableList(), page.second, isLoadingMore = false)
                        }
                    }
                }
                YourDataEvent.RetryCalls -> firstPageReads++
                YourDataEvent.ShareClosed -> {
                    val path = sharePath ?: return
                    sharePath = null
                    appCoroutineScope.launch { exports.discard(File(path)) }
                }
            }
        }

        return YourDataState(
            exporting = exporting,
            calls = calls,
            shareFile = sharePath?.let(::File),
            eventSink = ::handle,
        )
    }

    /** The page and the next cursor; null when the read failed. */
    private suspend fun loadCalls(cursor: String?): Pair<ImmutableList<CallRow>, String?>? =
        when (val answer = client.voiceSessions.listForOwner(limit = CALLS_PAGE_SIZE, cursor = cursor)) {
            is AgentPlatformResult.Success -> answer.value.items.map { session ->
                CallRow(
                    id = session.id,
                    roomName = runCatchingExceptions { matrixClient.getRoom(RoomId(session.roomId))?.use { it.info().name } }.getOrNull(),
                    startedAt = (session.startedAt ?: session.createdAt).toJavaInstant(),
                    endedAt = session.endedAt?.toJavaInstant(),
                    talkStartedAt = session.startedAt?.toJavaInstant(),
                )
            }.toImmutableList() to answer.value.nextCursor
            is AgentPlatformResult.Failure -> null.also { Timber.w("Could not list the calls: ${answer.error.message}") }
        }
}
