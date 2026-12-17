/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.spiral.content.SpiralWords
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardState
import io.element.android.features.messages.impl.spiral.posts.SpiralPostCardState
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.rememberPresenter
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData

/** The content of a Spiral row drawn inside a bubble; [onLongClick] is the bubble's, for content that takes a tap of its own. */
@Composable
internal fun SpiralContentView(
    content: SpiralContent,
    itemKey: String,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    when (content) {
        is SpiralCallSummaryContent -> SpiralCallSummaryView(content, itemKey, onContentLayoutChange, modifier)
        is SpiralToolRowContent -> SpiralToolRowView(content = content, modifier = modifier)
        is SpiralPostContent -> {
            val presenter: Presenter<SpiralPostCardState> = LocalTimelineItemPresenterFactories.current.rememberPresenter(content)
            // A post's card that takes a tap keeps the bubble's long press: reply, react, delete
            SpiralPostView(content, presenter.present(), onContentLayoutChange, modifier, onLongClick)
        }
        is SpiralDraftContent -> {
            // Its row worked the state out for the line under the bubble too; a draft drawn outside a row works it out here
            val state = LocalSpiralDraftCard.current ?: rememberSpiralDraftCard(content)
            // A finger held on its preview opens the row's menu, «Code» among it (Q3)
            SpiralDraftView(content, state, onContentLayoutChange, modifier, onLongClick)
        }
        else -> SpiralLineView(content, onContentLayoutChange, modifier)
    }
}

/** [content]'s card state, from its presenter. */
@Composable
internal fun rememberSpiralDraftCard(content: SpiralDraftContent): SpiralDraftCardState {
    val presenter: Presenter<SpiralDraftCardState> = LocalTimelineItemPresenterFactories.current.rememberPresenter(content)
    return presenter.present()
}

/** A Spiral row that has no view of its own yet, as its one line. */
@Composable
private fun SpiralLineView(content: SpiralContent, onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit, modifier: Modifier = Modifier) {
    val resources = LocalContext.current.resources
    val text = remember(content, resources) { SpiralWords(resources).plainText(content) }
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyLgRegular,
        color = ElementTheme.colors.textPrimary,
        modifier = modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .onSizeChanged { onContentLayoutChange(ContentAvoidingLayoutData(contentWidth = it.width, contentHeight = it.height)) },
    )
}
