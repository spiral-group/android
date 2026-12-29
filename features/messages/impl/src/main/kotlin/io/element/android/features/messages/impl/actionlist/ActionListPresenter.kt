/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.actionlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.messages.impl.UserEventPermissions
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.actionlist.model.TimelineItemActionPostProcessor
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailureFactory
import io.element.android.features.messages.impl.spiral.actions.SpiralActionRules
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.emoji.api.recentemojis.GetRecentEmojis
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val MAX_REACTIONS = 10 // AGENT-PLATFORM

interface ActionListPresenter : Presenter<ActionListState> {
    interface Factory {
        fun create(
            postProcessor: TimelineItemActionPostProcessor,
            timelineMode: Timeline.Mode,
        ): ActionListPresenter
    }
}

@AssistedInject
class DefaultActionListPresenter(
    @Assisted
    private val postProcessor: TimelineItemActionPostProcessor,
    @Assisted
    private val timelineMode: Timeline.Mode,
    private val appPreferencesStore: AppPreferencesStore,
    private val room: BaseRoom,
    private val userSendFailureFactory: VerifiedUserSendFailureFactory,
    private val dateFormatter: DateFormatter,
    private val featureFlagService: FeatureFlagService,
    private val getRecentEmojis: GetRecentEmojis,
    private val postRules: SpiralPostArtifacts, // AGENT-PLATFORM: whether a post opens, for «Change» (rings-and-clear-posts-1.0.5 § B3a)
) : ActionListPresenter {
    @AssistedFactory
    @ContributesBinding(RoomScope::class)
    interface Factory : ActionListPresenter.Factory {
        override fun create(
            postProcessor: TimelineItemActionPostProcessor,
            timelineMode: Timeline.Mode,
        ): DefaultActionListPresenter
    }

    // AGENT-PLATFORM: iOS's tapbacks, with the same keys, so that both apps' reactions group (W3 § 15.1, decision 335)
    private val suggestedEmojis = persistentListOf("❤️", "👍️", "👎️", "😂", "‼️", "❓")

    @Composable
    override fun present(): ActionListState {
        val localCoroutineScope = rememberCoroutineScope()

        val target: MutableState<ActionListState.Target> = remember {
            mutableStateOf(ActionListState.Target.None)
        }

        val isDeveloperModeEnabled by remember {
            appPreferencesStore.isDeveloperModeEnabledFlow()
        }.collectAsState(initial = false)
        val pinnedEventIds by remember {
            room.roomInfoFlow.map { it.pinnedEventIds }
        }.collectAsState(initial = persistentListOf())

        val isThreadsEnabled = featureFlagService.isFeatureEnabledFlow(FeatureFlags.Threads).collectAsState(false)

        fun handleEvent(event: ActionListEvent) {
            when (event) {
                ActionListEvent.Clear -> target.value = ActionListState.Target.None
                is ActionListEvent.ComputeForMessage -> localCoroutineScope.computeForMessage(
                    timelineItem = event.event,
                    usersEventPermissions = event.userEventPermissions,
                    isDeveloperModeEnabled = isDeveloperModeEnabled,
                    pinnedEventIds = pinnedEventIds,
                    target = target,
                    isThreadsEnabled = isThreadsEnabled.value,
                    hasReaders = event.hasReaders, // AGENT-PLATFORM
                )
            }
        }

        return ActionListState(
            target = target.value,
            eventSink = ::handleEvent,
        )
    }

    private fun CoroutineScope.computeForMessage(
        timelineItem: TimelineItem.Event,
        usersEventPermissions: UserEventPermissions,
        isDeveloperModeEnabled: Boolean,
        pinnedEventIds: ImmutableList<EventId>,
        target: MutableState<ActionListState.Target>,
        isThreadsEnabled: Boolean,
        hasReaders: Boolean, // AGENT-PLATFORM
    ) = launch {
        target.value = ActionListState.Target.Loading(timelineItem)

        val actions = buildActions(
            timelineItem = timelineItem,
            usersEventPermissions = usersEventPermissions,
            isDeveloperModeEnabled = isDeveloperModeEnabled,
            isEventPinned = pinnedEventIds.contains(timelineItem.eventId),
            isThreadsEnabled = isThreadsEnabled,
            hasReaders = hasReaders, // AGENT-PLATFORM
        )

        // AGENT-PLATFORM (1.0.5): also an edit's, removal's or reaction's refusal, which the banner opens the same sheet for (was localSendState)
        val verifiedUserSendFailure = userSendFailureFactory.create(timelineItem.pendingSend()?.second)
        // AGENT-PLATFORM: none on a failed message, in the pinned list or on media screens (W3 § 15.1)
        val displayEmojiReactions = SpiralActionRules.canReact(
            item = timelineItem,
            permissions = usersEventPermissions,
            flags = actionFlags(isDeveloperModeEnabled, pinnedEventIds.contains(timelineItem.eventId), isThreadsEnabled, postOpens(timelineItem)),
        )

        if (actions.isNotEmpty() || displayEmojiReactions || verifiedUserSendFailure != VerifiedUserSendFailure.None) {
            val recentEmojis = getRecentEmojis().getOrNull()?.toImmutableList() ?: persistentListOf()
            target.value = ActionListState.Target.Success(
                event = timelineItem,
                sentTimeFull = dateFormatter.format(
                    timelineItem.sentTimeMillis,
                    DateFormatterMode.Full,
                    useRelative = true,
                ),
                displayEmojiReactions = displayEmojiReactions,
                verifiedUserSendFailure = verifiedUserSendFailure,
                actions = actions.toImmutableList(),
                // Merge suggested and recent emojis, removing duplicates and returning at most 10
                recentEmojis = (suggestedEmojis + recentEmojis).distinct()
                    .take(MAX_REACTIONS) // AGENT-PLATFORM: ten in all (W3 § 15.1)
                    .toImmutableList()
            )
        } else {
            target.value = ActionListState.Target.None
        }
    }

    private fun buildActions(
        timelineItem: TimelineItem.Event,
        usersEventPermissions: UserEventPermissions,
        isDeveloperModeEnabled: Boolean,
        isEventPinned: Boolean,
        isThreadsEnabled: Boolean,
        hasReaders: Boolean, // AGENT-PLATFORM
    ): List<TimelineItemAction> {
        // AGENT-PLATFORM: the menu's rules are Spiral's, in one place (W3 § 15.1, A15 § 9.1)
        val flags = actionFlags(isDeveloperModeEnabled, isEventPinned, isThreadsEnabled, postOpens(timelineItem))
        return SpiralActionRules.actions(timelineItem, usersEventPermissions, flags, hasReaders)
            .let(postProcessor::process)
    }

    // AGENT-PLATFORM: Rust's answer for a post with the room's encryption now; a failure of the SDK is no «opens»
    private fun postOpens(item: TimelineItem.Event): Boolean {
        val post = item.content as? SpiralPostContent ?: return true
        return runCatchingExceptions { postRules.opening(post.cameInClear, room.roomInfoFlow.value.isEncrypted) }.getOrNull() == SpiralPostOpening.Opens
    }

    // AGENT-PLATFORM
    private fun actionFlags(isDeveloperModeEnabled: Boolean, isEventPinned: Boolean, isThreadsEnabled: Boolean, postOpens: Boolean) =
        SpiralActionRules.Flags(
            timelineMode = timelineMode,
            isThreadsEnabled = isThreadsEnabled,
            isDeveloperModeEnabled = isDeveloperModeEnabled,
            isEventPinned = isEventPinned,
            postOpens = postOpens,
        )
}
