/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.runtime.Immutable

/**
 * What a draft's face says under its title, what TalkBack reads for it, and whether it offers Retry: decided here together, once (iOS
 * `InteractiveDraftRoomTimelineView.face(of:opening:previewOffersRetry:)`, 1.0.5).
 *
 * @property note the line under the title: why it doesn't play here, or that its preview couldn't start; none otherwise.
 * @property label the face's spoken label: the title, the version, and the note.
 * @property offersRetry the face offers Retry, which starts the preview once more.
 */
@Immutable
internal data class SpiralDraftFace(val note: String?, val label: String, val offersRetry: Boolean) {
    /** The words a face may say, in the reader's language; [label] makes the spoken label from its parts (`a11y_spiral_app_post`). */
    class Words(val needsNewerApp: String, val failedToStart: String, val tryLater: String, val label: (String) -> String)

    companion object {
        /**
         * @param title the draft's title, first in the spoken label.
         * @param version «Version N», when the draft has one: the spoken label's second part.
         * @param opens the draft is to be opened here: it can go and has a preview. A draft refused, still being checked, or (on its own
         *   branch) sent in the clear has its own reason and nothing to retry.
         * @param needsNewerApp its preview was written for a runtime this app doesn't carry: it never starts here.
         * @param startsRanOut its preview's own restarts ran out (the registry's failure on a draft's cover, `SpiralPostCover.failure`).
         * @param isStarting a start of its preview runs now (`SpiralPostCover.isLoading`): after a reappearance or Retry, nothing is said
         *   of the failures before it.
         * @param fileUnavailable its code is a file that couldn't be read now: it says so, and Retry reads it again (iOS
         *   `screenPostTryAgainLater`, 1.0.5 large posts). A file that is gone has its reason under the bubble and nothing to retry.
         * @param words the words it says.
         */
        fun of(
            title: String,
            version: String?,
            opens: Boolean,
            needsNewerApp: Boolean,
            startsRanOut: Boolean,
            isStarting: Boolean,
            fileUnavailable: Boolean,
            words: Words,
        ): SpiralDraftFace {
            val previewOffersRetry = opens && !needsNewerApp && startsRanOut && !isStarting
            val readOffersRetry = fileUnavailable && !isStarting
            val offersRetry = previewOffersRetry || readOffersRetry
            val note = when {
                readOffersRetry -> words.tryLater
                needsNewerApp -> words.needsNewerApp
                previewOffersRetry -> words.failedToStart
                else -> null
            }
            return SpiralDraftFace(note = note, label = words.label(listOfNotNull(title, version, note).joinToString(", ")), offersRetry = offersRetry)
        }
    }
}
