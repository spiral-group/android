/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.welcome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import io.element.android.features.messages.impl.spiral.notice.ReaderConsent
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeReads
import io.element.android.features.messages.impl.timeline.di.TimelineItemEventContentKey
import io.element.android.features.messages.impl.timeline.di.TimelineItemPresenterFactory
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.model.toState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.spiralrules.people.AgentOwnershipState
import io.element.android.services.toolbox.api.strings.StringProvider
import kotlinx.coroutines.launch

/** What the welcome offers under its hello (W3 § 10.5). */
@Immutable
data class SpiralWelcomeState(val extras: SpiralWelcomeExtras, val eventSink: (SpiralWelcomeEvent) -> Unit)

sealed interface SpiralWelcomeEvent {
    /** Sends the starter's request as the person's own message. */
    data class SendStarter(val starter: SpiralWelcomeStarter) : SpiralWelcomeEvent

    /** Settings → Privacy, whose first row is AI consent, over the room. */
    data object OpenAiSettings : SpiralWelcomeEvent
}

/**
 * The welcome's extras (iOS `SpiralWelcomeWatch`). Anyone can post a notice, so only the person's own personal assistant's welcome, as their
 * agent spaces name it, gets extras. The starters go once the person has written, or sent one; the way to allow AI stays until it is allowed.
 * Whose the agent is is read only while one of the two may show.
 */
@AssistedInject
class SpiralWelcomePresenter(
    @Assisted private val content: SpiralWelcomeContent,
    private val agentsStore: AgentsStore,
    private val reads: SpiralNoticeReads,
    private val starts: SpiralWelcomeStarts,
    private val strings: StringProvider,
    private val homeRoutes: HomeRoutes,
) : Presenter<SpiralWelcomeState> {
    @AssistedFactory
    fun interface Factory : TimelineItemPresenterFactory<SpiralWelcomeContent, SpiralWelcomeState> {
        override fun create(content: SpiralWelcomeContent): SpiralWelcomePresenter
    }

    @Composable
    override fun present(): SpiralWelcomeState {
        val hasSent by starts.hasSent.collectAsState()
        val isUnanswered = content.awaitsOwner && !hasSent
        // A welcome scrolled in again starts from what the room knows of the consent, so nothing jumps
        val consent by produceState(reads.consentNow(), content.isPersonalAssistant) {
            if (!content.isPersonalAssistant) return@produceState
            launch { reads.readConsent() }
            reads.consent.collect { value = it }
        }
        val mayShow = content.isPersonalAssistant && (isUnanswered || consent == ReaderConsent.NotGranted)
        val isOwnAssistant by produceState(false, mayShow) {
            value = false
            if (!mayShow) return@produceState
            val shown = agentsStore.show(AgentsResource.Spaces)
            var hasAsked = false
            try {
                agentsStore.ownership(content.senderId).collect { ownership ->
                    // Read before and failed: the welcome asks again once while it shows (as the chats' menu), not on every failure
                    if (ownership == AgentOwnership.Unknown(isReading = false) && !hasAsked) {
                        hasAsked = true
                        agentsStore.refresh(AgentsResource.Spaces)
                    }
                    value = ownership.toState() == AgentOwnershipState.OwnAssistant
                }
            } finally {
                shown.close()
            }
        }
        val extras = SpiralWelcomeExtras.decide(isOwnAssistant = mayShow && isOwnAssistant, isUnanswered = isUnanswered, consent = consent)
        return SpiralWelcomeState(
            extras = extras,
            eventSink = { event ->
                when (event) {
                    is SpiralWelcomeEvent.SendStarter -> if (extras == SpiralWelcomeExtras.Starters) starts.send(strings.getString(event.starter.message))
                    SpiralWelcomeEvent.OpenAiSettings -> homeRoutes.open(HomeRoute.Settings(SettingsTarget.Privacy))
                }
            },
        )
    }
}

@BindingContainer
@ContributesTo(RoomScope::class)
interface SpiralWelcomePresenterBindingContainer {
    @Binds
    @IntoMap
    @TimelineItemEventContentKey(SpiralWelcomeContent::class)
    fun bindSpiralWelcomePresenterFactory(factory: SpiralWelcomePresenter.Factory): TimelineItemPresenterFactory<*, *>
}
