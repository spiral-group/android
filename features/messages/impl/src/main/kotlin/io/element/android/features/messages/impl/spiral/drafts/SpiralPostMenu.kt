/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import timber.log.Timber

/** The message menu's two interactive-post actions (I6 § 2.5.6, § 2.8): a draft's «Code», and «Change» on the person's own post. */
interface SpiralPostMenu {
    fun showCode(draft: SpiralDraft)
    fun change(post: SpiralPostContent)
}

@ContributesBinding(RoomScope::class)
class DefaultSpiralPostMenu(
    private val drafts: SpiralDraftActions,
    private val starts: SpiralPostStarts,
) : SpiralPostMenu {
    override fun showCode(draft: SpiralDraft) {
        drafts.showCode(draft)
    }

    /**
     * «Change», as the post opens at the tap: the menu offered it as the post opened when the menu was made, and a room encrypted while
     * it showed turns a post that came in the clear into one that isn't opened (rings-and-clear-posts-1.0.5 § B3a). Its card says so
     * by then; the tap starts nothing, as a draft's stray tap.
     */
    override fun change(post: SpiralPostContent) {
        if (drafts.opening(post.cameInClear) != SpiralPostOpening.Opens) {
            Timber.d("«Change» on a post that no longer opens here starts nothing")
            return
        }
        starts.change(post)
    }
}
