/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.composer

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spiralrules.feed.FeedTextCounter
import kotlin.time.Instant

/** The composer (W12 § 6.4). */
@Immutable
data class FeedComposerState(
    val ownUser: MatrixUser,
    val text: String,
    /** The draft is being read: the field waits, and Post with it. */
    val isLoading: Boolean,
    /** From 4,500 code points. */
    val counter: FeedTextCounter?,
    /** 1…5,000 code points, as the server counts them; the server decides the rest. */
    val canPost: Boolean,
    /** Post handed over or the page cancelled: the page is going, and the keyboard with it. */
    val isClosing: Boolean,
    val notice: FeedComposerNotice?,
    /** `null` while the rules sheet isn't up. */
    val rules: FeedRulesSheetState?,
    val dialog: FeedComposerDialog?,
    val eventSink: (FeedComposerEvent) -> Unit,
)

/** What the standing says; neither stops Post, the server decides. */
@Immutable
sealed interface FeedComposerNotice {
    data class Suspended(val until: Instant) : FeedComposerNotice

    data class DailyCap(val cap: Int) : FeedComposerNotice
}

@Immutable
data class FeedRulesSheetState(val isAccepting: Boolean, val hasFailed: Boolean)

@Immutable
sealed interface FeedComposerDialog {
    /** Back with text: keep editing, save the draft, or discard. */
    data object ConfirmCancel : FeedComposerDialog

    /** The server's rules are newer than this build's. */
    data object UpdateRequired : FeedComposerDialog

    /** The server's rules are older or unnamed, as mid-deploy: an update would change nothing. */
    data object RulesPaused : FeedComposerDialog
}

sealed interface FeedComposerEvent {
    data class TextChanged(val text: String) : FeedComposerEvent

    data object Post : FeedComposerEvent

    /** Back, or the close button. */
    data object Cancel : FeedComposerEvent

    data object SaveDraftAndClose : FeedComposerEvent

    data object DiscardAndClose : FeedComposerEvent

    data object DismissDialog : FeedComposerEvent

    data object AgreeToRules : FeedComposerEvent

    data object DeclineRules : FeedComposerEvent

    /** The page goes for another reason (a link, the system): the text as it is now is kept. */
    data object Stopped : FeedComposerEvent
}
