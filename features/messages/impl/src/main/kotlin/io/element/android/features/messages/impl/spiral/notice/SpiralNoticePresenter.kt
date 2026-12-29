/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.notice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoMap
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeRoutes
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.messages.impl.spiral.ui.relayedSender
import io.element.android.features.messages.impl.timeline.di.TimelineItemEventContentKey
import io.element.android.features.messages.impl.timeline.di.TimelineItemPresenterFactory
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.spiral.timeline.SpiralNotice
import kotlinx.coroutines.launch

/**
 * What a notice card reads beyond its own event (W3 § 10.1, iOS `SpiralNoticeRoomTimelineView`).
 *
 * @property readerAi for «Replies need AI»: whether the reader allows AI. A failed read or no platform is [ReaderAi.NotAllowed], which
 *   offers the way to Settings.
 * @property relayedRoomName for a relayed note: the room's name, none when the room isn't known or has no name. Never its id.
 * @property relayedPersonName for a relayed note: the name on the profile of whoever it is from, none until it is read or when it has none.
 * @property isPlaceholderAllowed while [readerAi] is [ReaderAi.Unknown]: whether the device last knew a grant, for the size of the empty
 *   place only; it says and opens nothing.
 * @property eventSink the card's action.
 */
@Immutable
data class SpiralNoticeState(
    val readerAi: ReaderAi,
    val relayedRoomName: String?,
    val relayedPersonName: String?,
    val isPlaceholderAllowed: Boolean,
    val eventSink: (SpiralNoticeEvent) -> Unit,
) {
    enum class ReaderAi {
        /** The room's first read hasn't answered. */
        Unknown,
        NotAllowed,
        Allowed,
    }
}

sealed interface SpiralNoticeEvent {
    /** Settings → Privacy, whose first row is AI consent, over the room; Back comes back to it. */
    data object OpenAiSettings : SpiralNoticeEvent

    /** The room is in front again: a read that failed is tried again. */
    data object Resumed : SpiralNoticeEvent
}

@AssistedInject
class SpiralNoticePresenter(
    @Assisted private val content: SpiralNoticeContent,
    private val reads: SpiralNoticeReads,
    private val homeRoutes: HomeRoutes,
) : Presenter<SpiralNoticeState> {
    @AssistedFactory
    fun interface Factory : TimelineItemPresenterFactory<SpiralNoticeContent, SpiralNoticeState> {
        override fun create(content: SpiralNoticeContent): SpiralNoticePresenter
    }

    @Composable
    override fun present(): SpiralNoticeState {
        val notice = content.notice
        // A card scrolled in again starts from what the room knows (SpiralNoticeReads): no flash of the other body
        val readerAi by produceState(reads.readerAiNow(), notice) {
            if (notice !is SpiralNotice.AiConsentNeeded) return@produceState
            launch { reads.readConsent(noticeSentAt = content.sentAt) }
            reads.readerAi.collect { value = it }
        }
        val roomId = (notice as? SpiralNotice.RelayedToOwner)?.roomId
        val relayedRoomName by produceState(roomId?.let(reads::roomNameNow), roomId) {
            if (roomId != null) value = reads.roomName(roomId)
        }
        val personId = notice.relayedSender()
        // A read that failed, as with no network, is made again when the room is in front again
        var personReads by remember { mutableIntStateOf(0) }
        val relayedPersonName by produceState(personId?.let(reads::personNameNow), personId, personReads) {
            if (personId != null) value = reads.personName(personId)
        }
        val scope = rememberCoroutineScope()
        return SpiralNoticeState(
            readerAi = readerAi,
            relayedRoomName = relayedRoomName,
            relayedPersonName = relayedPersonName,
            isPlaceholderAllowed = notice is SpiralNotice.AiConsentNeeded && reads.isPlaceholderAllowed(),
            eventSink = { event ->
                when (event) {
                    SpiralNoticeEvent.OpenAiSettings -> homeRoutes.open(HomeRoute.Settings(SettingsTarget.Privacy))
                    SpiralNoticeEvent.Resumed -> if (notice is SpiralNotice.AiConsentNeeded) scope.launch { reads.readConsent() } else personReads++
                }
            },
        )
    }
}

@BindingContainer
@ContributesTo(RoomScope::class)
interface SpiralNoticePresenterBindingContainer {
    @Binds
    @IntoMap
    @TimelineItemEventContentKey(SpiralNoticeContent::class)
    fun bindSpiralNoticePresenterFactory(factory: SpiralNoticePresenter.Factory): TimelineItemPresenterFactory<*, *>
}
