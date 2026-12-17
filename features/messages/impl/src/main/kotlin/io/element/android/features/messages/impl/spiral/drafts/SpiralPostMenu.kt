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
    override fun showCode(draft: SpiralDraft) = drafts.showCode(draft)

    override fun change(post: SpiralPostContent) = starts.change(post)
}
