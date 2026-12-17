/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.roomtools.api.RoomToolsBannerEvent
import io.element.android.features.roomtools.api.RoomToolsBannerState
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolsBannerItem
import io.element.android.libraries.agents.api.tools.ToolsSeedAgent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The room read taken for the banner, for tools whose event scrolled out of the window, and when that read started by the phone's clock. */
data class BannerSeed(val agents: List<ToolsSeedAgent>, val at: Long) {
    companion object {
        val None = BannerSeed(emptyList(), 0)
    }
}

/**
 * The banner's tools (W6 § 6), by the SDK's rules (`spiral_tools_banner`): the loaded timeline, and for agents it has no event of, the
 * seed. A seed that failed leaves the timeline alone, and a late one never blanks what is shown; an empty list after a timeline that said
 * something is a timeline being reset, not news. Which tool the banner says, and its rotation, are the app's (A10).
 *
 * The seed is read at open, retried when that read fails, and again for each local agent's re-join the rules name (A9b, as iOS): by the
 * join's event id, with the window's newest server time when the first read started as the floor, never the phone's clock against the
 * server's.
 */
@Inject
class RoomToolsBannerPresenter(
    private val room: JoinedRoom,
    private val client: AgentPlatformClient,
    private val rules: RoomToolsRules,
    private val dispatchers: CoroutineDispatchers,
    private val clock: SystemClock,
) : Presenter<RoomToolsBannerState> {
    @OptIn(FlowPreview::class)
    @Composable
    override fun present(): RoomToolsBannerState {
        val items by produceState(emptyList<ToolsBannerItem>()) {
            val ownUserId = room.sessionId.value
            val reader = ToolsTimelineReader(ownUserId, rules, room.spiral)
            val seeds = SeedReads(this, ownUserId)
            var hasRead = false
            try {
                combine(
                    room.liveTimeline.timelineItems
                        .filter { items -> items.isNotEmpty() || !hasRead }
                        .debounce(DEBOUNCE)
                        .onEach { hasRead = true },
                    seeds.seed,
                ) { items, seed -> items to seed }
                    .collect { (items, seed) ->
                        // One window at a time: the events are closed only between two of these
                        val floor = seeds.floor
                        val window = withContext(dispatchers.computation) {
                            val events = reader.read(items)
                            Window(
                                items = rules.banner(events, seed.agents, seed.at),
                                newest = if (floor == null) rules.newestServerTime(events) else null,
                                joins = rules.seedRejoins(events, ownUserId, notBeforeMs = floor),
                            )
                        }
                        value = window.items
                        seeds.onWindow(window)
                    }
            } finally {
                withContext(NonCancellable + dispatchers.computation) { reader.close() }
            }
        }
        var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
        val banner = remember(items, selectedId) { BannerSelection(selectedId = selectedId).withItems(items) }
        return RoomToolsBannerState(
            items = banner.items.toImmutableList(),
            selectedId = banner.selectedId,
            eventSink = { event ->
                when (event) {
                    RoomToolsBannerEvent.Rotate -> selectedId = banner.rotated().selectedId
                }
            },
        )
    }

    /** What the rules said of one window. [newest] only while the floor isn't taken; [joins] with it, or all of them before. */
    private class Window(val items: List<ToolsBannerItem>, val newest: Long?, val joins: List<String>)

    /**
     * The seed's reads (iOS `RoomScreenViewModel`, defect 13). Only the latest read lands: an older one finishing after it would put back the
     * seed it replaced. A failed read, the first one or a re-join's, is tried again after [RETRY_DELAYS] in turn, each attempt stamped with
     * its own start; a 403 or 404, or the last failure, gives up on it (for a re-join's joins, until a new re-join). The first read starts
     * with the first window that has a server time; that time is the floor, taken once, and no retry moves it. A newer read replaces the
     * retries of the one before, and leaving the room cancels them with the scope. The joins a read was for count as covered once it
     * lands or gives up. Touched only on the presenter's own coroutine.
     */
    private inner class SeedReads(private val scope: CoroutineScope, private val ownUserId: String) {
        val seed = MutableStateFlow(BannerSeed.None)

        /** The window's newest server time when the first read started; null until a window had one (a cold open waits for it). */
        var floor: Long? = null
            private set
        private val covered = HashSet<String>()
        private var pending: Set<String>? = null
        private var generation = 0
        private var job: Job? = null

        fun read(joins: Set<String>) {
            val current = ++generation
            pending = joins
            job?.cancel()
            job = scope.launch {
                for (attempt in 0..RETRY_DELAYS.size) {
                    // Stamped when the read starts: a removal during the read may be missing from it
                    val at = clock.epochMillis()
                    val read = readRoomTools()
                    if (current != generation) return@launch
                    if (read is SeedRead.Read || read == SeedRead.GiveUp || attempt == RETRY_DELAYS.size) {
                        pending = null
                        covered += joins
                        (read as? SeedRead.Read)?.let { seed.value = BannerSeed(rules.seed(it.value), at) }
                        return@launch
                    }
                    delay(RETRY_DELAYS[attempt])
                }
            }
        }

        fun onWindow(window: Window) {
            if (floor == null) {
                // The first read starts with the first window that has a server time (a cold open waits for it): that time is the floor,
                // taken as the read starts, and the window's joins are what it is for (tools.rs, spiral_tools_seed_rejoins)
                val newest = window.newest ?: return
                floor = newest
                covered += window.joins
                read(joins = emptySet())
                return
            }
            val unread = window.joins.toSet() - covered
            if (unread.isEmpty()) return
            val waiting = pending
            // A read already out for all of them is left alone; one that misses a newer join is replaced
            if (waiting != null && waiting.containsAll(unread)) return
            read(unread + waiting.orEmpty())
        }
    }

    private sealed interface SeedRead {
        data class Read(val value: RoomToolsRead) : SeedRead

        /** Worth another try. */
        data object Failed : SeedRead

        /** Forbidden or gone: no try will do better. */
        data object GiveUp : SeedRead
    }

    private suspend fun readRoomTools(): SeedRead = when (val result = client.tools.getRoomTools(room.roomId.value)) {
        is AgentPlatformResult.Failure -> {
            val status = (result.error as? AgentPlatformError.Http)?.status
            if (status == 403 || status == 404) SeedRead.GiveUp else SeedRead.Failed
        }
        is AgentPlatformResult.Success -> {
            val body = result.value
            // Closed however the read ends, a cancellation included
            try {
                withContext(dispatchers.io) { runCatchingExceptions { body.string() }.getOrNull() }
            } finally {
                body.close()
            }?.let(rules::parseRoomTools)?.let(SeedRead::Read) ?: SeedRead.Failed
        }
    }

    private companion object {
        val DEBOUNCE = 300.milliseconds

        /** As iOS's `restSeedRetryDelays`. */
        val RETRY_DELAYS = listOf(2.seconds, 8.seconds, 30.seconds)
    }
}
