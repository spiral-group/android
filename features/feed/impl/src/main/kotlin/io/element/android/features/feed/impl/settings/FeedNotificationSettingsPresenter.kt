/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.feed.api.FeedAnswerStore
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.model.FeedNotificationSettings
import io.element.android.libraries.feed.api.model.FeedPushAudience
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Who a like, a comment or a reply on the person's posts pushes for (W12 § 6.11): the server's setting, read when the settings show.
 * One change at a time; a row moves on the server's answer, never before; a failed save says so and leaves it. A value newer than
 * this build is shown as "update", offers no choice, and goes back to the server as it came. The feed being off hides the section.
 * A failed save is a dialog here, not iOS's snackbar: the notification settings have no snackbar host (operator, 2026-12-01: kept).
 *
 * Whether the section is there is decided on the first frame by the feed's last answer for the account ([answers]; iOS 1.0.4,
 * `a510d778d`), so Sounds and Troubleshoot under it never move: on, the section waits with its rows; off, or nothing known, no section.
 * The read still runs and changes the section only on a different answer; a failed read leaves a hidden section hidden.
 */
class FeedNotificationSettingsPresenter(
    private val service: FeedService,
    private val answers: FeedAnswerStore,
    private val scope: CoroutineScope,
) : Presenter<FeedNotificationSettingsState> {
    @Composable
    override fun present(): FeedNotificationSettingsState {
        var content by remember { mutableStateOf(sectionOf(answers.isOn())) }
        var hasAnswer by remember { mutableStateOf(false) }
        // The first read ended without an answer while the section was hidden: shown later, it says so with Retry, never waits for nothing
        var endedUnanswered by remember { mutableStateOf(false) }
        val isLoaded by answers.isLoaded.collectAsState()
        var saving by remember { mutableStateOf<FeedPushKind?>(null) }
        var attempt by remember { mutableIntStateOf(0) }
        var isSaveFailed by remember { mutableStateOf(false) }

        // The account's file still being read on the first frame (the page restored straight after a process death): its answer decides,
        // unless the read answered first
        LaunchedEffect(isLoaded) {
            if (isLoaded && !hasAnswer) {
                val section = sectionOf(answers.isOn())
                content = if (section == FeedNotificationSettingsContent.Loading && endedUnanswered) FeedNotificationSettingsContent.Failed else section
            }
        }

        LaunchedEffect(attempt) {
            // A Retry is the person's, in a section that shows; the first read leaves the first frame's decision as it is
            if (attempt > 0) content = FeedNotificationSettingsContent.Loading
            // Opening the settings is a read nobody asked for: over the read window it waits once (W12 § 2.2); Retry doesn't
            when (val result = if (attempt == 0) readWaitingOutTheWindow() else service.notificationSettings()) {
                is FeedResult.Success -> {
                    hasAnswer = true
                    content = FeedNotificationSettingsContent.Loaded(result.value)
                    answers.keep(isOn = true)
                }
                is FeedResult.Failure -> if (result.error == FeedError.Unavailable) {
                    hasAnswer = true
                    content = FeedNotificationSettingsContent.Unavailable
                    answers.keep(isOn = false)
                } else if (content == FeedNotificationSettingsContent.Unavailable) {
                    // No answer: a section hidden on the last one stays hidden rather than appear with a Retry
                    endedUnanswered = true
                } else {
                    hasAnswer = true
                    content = FeedNotificationSettingsContent.Failed
                }
            }
        }

        fun set(kind: FeedPushKind, audience: FeedPushAudience) {
            val shown = (content as? FeedNotificationSettingsContent.Loaded)?.settings ?: return
            // One change at a time; a newer value isn't the person's to pick here
            if (saving != null || shown[kind] is FeedPushAudience.Other || shown[kind] == audience) return
            saving = kind
            scope.launch {
                // All three: the others as the server has them, a newer value too
                when (val result = service.setNotificationSettings(shown.with(kind, audience))) {
                    is FeedResult.Success -> content = FeedNotificationSettingsContent.Loaded(result.value)
                    is FeedResult.Failure -> isSaveFailed = true
                }
                saving = null
            }
        }

        fun handleEvent(event: FeedNotificationSettingsEvent) {
            when (event) {
                FeedNotificationSettingsEvent.Retry -> attempt++
                is FeedNotificationSettingsEvent.Set -> set(event.kind, event.audience)
                FeedNotificationSettingsEvent.DismissSaveFailed -> isSaveFailed = false
            }
        }

        val handler by rememberUpdatedState<(FeedNotificationSettingsEvent) -> Unit>(::handleEvent)
        val eventSink = remember { { event: FeedNotificationSettingsEvent -> handler(event) } }
        return FeedNotificationSettingsState(content = content, saving = saving, isSaveFailed = isSaveFailed, eventSink = eventSink)
    }

    /** On: the section, its rows waiting. Off, or nothing known: none, as prod's feed is until its release. */
    private fun sectionOf(isOn: Boolean?): FeedNotificationSettingsContent =
        if (isOn == true) FeedNotificationSettingsContent.Loading else FeedNotificationSettingsContent.Unavailable

    private suspend fun readWaitingOutTheWindow(): FeedResult<FeedNotificationSettings> {
        val first = service.notificationSettings()
        val limited = (first as? FeedResult.Failure)?.error as? FeedError.RateLimited ?: return first
        delay((limited.retryAfter ?: DEFAULT_WINDOW_WAIT).coerceIn(Duration.ZERO, MAX_WINDOW_WAIT))
        return service.notificationSettings()
    }
}

/** `Retry-After`, 0 to 30 s, 5 s without one (W12 § 2.2). */
private val DEFAULT_WINDOW_WAIT = 5.seconds
private val MAX_WINDOW_WAIT = 30.seconds

enum class FeedPushKind {
    Likes,
    Comments,
    Replies,
}

operator fun FeedNotificationSettings.get(kind: FeedPushKind): FeedPushAudience = when (kind) {
    FeedPushKind.Likes -> likes
    FeedPushKind.Comments -> comments
    FeedPushKind.Replies -> replies
}

internal fun FeedNotificationSettings.with(kind: FeedPushKind, audience: FeedPushAudience) = when (kind) {
    FeedPushKind.Likes -> copy(likes = audience)
    FeedPushKind.Comments -> copy(comments = audience)
    FeedPushKind.Replies -> copy(replies = audience)
}

@Immutable
data class FeedNotificationSettingsState(
    val content: FeedNotificationSettingsContent,
    /** The row whose change is on its way. */
    val saving: FeedPushKind?,
    /** The last change was refused or didn't arrive; the row stays as the server has it. */
    val isSaveFailed: Boolean,
    val eventSink: (FeedNotificationSettingsEvent) -> Unit,
)

@Immutable
sealed interface FeedNotificationSettingsContent {
    /** The rows are on their way, in a section that stays: the feed was on last time, or a Retry. */
    data object Loading : FeedNotificationSettingsContent

    data class Loaded(val settings: FeedNotificationSettings) : FeedNotificationSettingsContent

    data object Failed : FeedNotificationSettingsContent

    /** The feed is off, as it answered now or last time, or nothing is known of it yet: no section. */
    data object Unavailable : FeedNotificationSettingsContent
}

sealed interface FeedNotificationSettingsEvent {
    data object Retry : FeedNotificationSettingsEvent

    data class Set(val kind: FeedPushKind, val audience: FeedPushAudience) : FeedNotificationSettingsEvent

    data object DismissSaveFailed : FeedNotificationSettingsEvent
}
