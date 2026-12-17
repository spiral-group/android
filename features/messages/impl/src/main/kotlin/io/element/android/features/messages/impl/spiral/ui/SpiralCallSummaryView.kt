/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

private const val FOLDED_TEXT_LINES = 6
private const val FOLDED_ITEMS = 3
private const val FOLDED_ITEM_LINES = 2

/**
 * A call's summary inside its bubble (W3 § 10.4): the title, the text, a section per list. A long one is folded; whether it is open is
 * kept for the row's item in the timeline, not in the row, and its height isn't animated. TalkBack reads all of it, folded or not.
 */
@Composable
internal fun SpiralCallSummaryView(
    content: SpiralCallSummaryContent,
    itemKey: String,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = content.summary
    var isOpen by rememberSaveable(itemKey) { mutableStateOf(false) }
    val isFolded = summary.isLong && !isOpen
    val showMore = stringResource(R.string.screen_room_timeline_reactions_show_more)
    val showLess = stringResource(R.string.screen_room_timeline_reactions_show_less)
    val title = summary.title ?: stringResource(SpiralStrings.notice_summary_moved_title)
    val spokenText = listOfNotNull(
        title,
        summary.text,
        summary.decisionsTitle.takeIf { summary.decisions.isNotEmpty() },
        *summary.decisions.toTypedArray(),
        summary.actionItemsTitle.takeIf { summary.actionItems.isNotEmpty() },
        *summary.actionItems.toTypedArray(),
    ).joinToString("\n")
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .widthIn(max = 316.dp)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp)
            // TalkBack reads all of it, folded or not: the folded items aren't in the composition
            .clearAndSetSemantics {
                contentDescription = spokenText
                if (summary.isLong) {
                    customActions = listOf(CustomAccessibilityAction(if (isOpen) showLess else showMore) {
                        isOpen = !isOpen
                        true
                    })
                }
            }
            .onSizeChanged { onContentLayoutChange(ContentAvoidingLayoutData(contentWidth = it.width, contentHeight = it.height)) },
    ) {
        Text(
            text = title,
            style = spiralCardTitleStyle(),
            color = ElementTheme.colors.textPrimary,
        )
        Text(
            text = summary.text,
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textPrimary,
            maxLines = if (isFolded) FOLDED_TEXT_LINES else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
        )
        Section(summary.decisionsTitle, summary.decisions.toImmutableList(), isFolded)
        Section(summary.actionItemsTitle, summary.actionItems.toImmutableList(), isFolded)
        if (summary.isLong) {
            TextButton(text = if (isOpen) showLess else showMore, onClick = { isOpen = !isOpen }, size = ButtonSize.Small)
        }
    }
}

@Composable
private fun Section(title: String?, items: ImmutableList<String>, isFolded: Boolean) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        title?.let { Text(text = it, style = ElementTheme.typography.fontBodyMdMedium, color = ElementTheme.colors.textPrimary) }
        (if (isFolded) items.take(FOLDED_ITEMS) else items).forEach { item ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = "•", style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary)
                Text(
                    text = item,
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = if (isFolded) FOLDED_ITEM_LINES else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
