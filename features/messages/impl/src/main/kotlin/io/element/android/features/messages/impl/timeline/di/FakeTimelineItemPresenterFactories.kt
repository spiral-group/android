/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.di

import io.element.android.features.messages.impl.spiral.calltile.SpiralCallTileState
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardState
import io.element.android.features.messages.impl.spiral.posts.SpiralPostCardState
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLocationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContent
import io.element.android.features.messages.impl.timeline.model.event.ensureActiveLiveLocation
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.voiceplayer.api.VoiceMessageState
import io.element.android.libraries.voiceplayer.api.aVoiceMessageState

/**
 * A fake [TimelineItemPresenterFactories] for screenshot tests.
 */
fun aFakeTimelineItemPresenterFactories() = TimelineItemPresenterFactories(
    mapOf(
        Pair(
            TimelineItemLocationContent::class,
            TimelineItemPresenterFactory<TimelineItemLocationContent, TimelineItemLocationContent> { content ->
                Presenter { content.ensureActiveLiveLocation() }
            },
        ),
        Pair(
            TimelineItemVoiceContent::class,
            TimelineItemPresenterFactory<TimelineItemVoiceContent, VoiceMessageState> { Presenter { aVoiceMessageState() } },
        ),
        // AGENT-PLATFORM: a post's card as before any action is read
        Pair(
            SpiralPostContent::class,
            TimelineItemPresenterFactory<SpiralPostContent, SpiralPostCardState> { Presenter { SpiralPostCardState.NotRead } },
        ),
        // AGENT-PLATFORM: a call Rust has no answer for draws the plain ended tile (1.0.5)
        Pair(
            SpiralCallTileContent::class,
            TimelineItemPresenterFactory<SpiralCallTileContent, SpiralCallTileState> {
                Presenter { SpiralCallTileState(call = null, isDm = true, isOwnRing = false) }
            },
        ),
        // AGENT-PLATFORM: a draft's card that can go (I6 § 2.5)
        Pair(
            SpiralDraftContent::class,
            TimelineItemPresenterFactory<SpiralDraftContent, SpiralDraftCardState> {
                Presenter {
                    SpiralDraftCardState(
                        verdict = SpiralDraftCardState.Verdict.Sendable,
                        livePost = SpiralDraftCardState.LivePost.None,
                        isPublishing = false,
                        isRechecking = false,
                        preview = null,
                        eventSink = {},
                    )
                }
            },
        ),
    )
)
